package io.github.cstone1983.pantry.sync

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** The server answered with an error; [status] 401 means signing in again. */
class ServerError(val status: Int, message: String) : IOException(message)

class NotSignedIn : IOException("Not signed in to the household server")

/**
 * Talks to the household pantry server. Every call carries a fresh sign-in token, so the server
 * knows it's someone allowed in. Only https addresses are used.
 */
class ServerClient(
  private val baseUrl: () -> String,
  private val token: suspend () -> String?,
  private val timeoutMs: Int = 20_000,
) : SyncApi {
  suspend fun me(): JSONObject = json("GET", "/me")

  /** What the server knows about a barcode (digits only). */
  suspend fun lookup(code: String): JSONObject {
    require(code.isNotEmpty() && code.all { it.isDigit() }) { "A barcode here is digits only" }
    return json("GET", "/lookup/$code")
  }

  /** A picture the server keeps, as JPEG bytes. */
  suspend fun image(path: String): ByteArray = call("GET", path, null, null, "image/jpeg")

  /** Uploads one of this phone's photos and returns the server's address for it. */
  suspend fun uploadImage(file: File): String {
    val (body, type) = photoForm(file)
    val o = JSONObject(String(call("POST", "/images", body, type, "application/json")))
    return o.getString("url")
  }

  /**
   * Asks Claude, through the server, what a barcode is. Claude can take a while, so these calls
   * wait longer than the others. A 503 means Claude isn't available (not set up, or used up today).
   */
  suspend fun identifyBarcode(code: String): JSONObject {
    require(code.isNotEmpty() && code.all { it.isDigit() }) { "A barcode here is digits only" }
    return JSONObject(String(call("POST", "/identify/$code/barcode", ByteArray(0), "application/json", "application/json", CLAUDE_TIMEOUT_MS)))
  }

  /** Sends a photo of the package front for Claude to read. The server keeps the photo. */
  suspend fun identifyPhoto(code: String, file: File): JSONObject {
    require(code.isNotEmpty() && code.all { it.isDigit() }) { "A barcode here is digits only" }
    val (body, type) = photoForm(file)
    return JSONObject(String(call("POST", "/identify/$code/photo", body, type, "application/json", CLAUDE_TIMEOUT_MS)))
  }

  /** Sends a photo of something with no barcode (produce, bulk, leftovers) for Claude to name. */
  suspend fun identifyItem(file: File): JSONObject {
    val (body, type) = photoForm(file)
    return JSONObject(String(call("POST", "/identify/item", body, type, "application/json", CLAUDE_TIMEOUT_MS)))
  }

  /** The owner confirmed (and maybe fixed) Claude's answer: the server remembers it for this barcode. */
  suspend fun acceptIdentified(code: String, answer: JSONObject): JSONObject {
    require(code.isNotEmpty() && code.all { it.isDigit() }) { "A barcode here is digits only" }
    return json("POST", "/identify/$code/accept", answer)
  }

  private fun photoForm(file: File): Pair<ByteArray, String> {
    val boundary = "pantry-" + UUID.randomUUID().toString()
    val body = ByteArrayOutputStream().use { out ->
      out.write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"photo.jpg\"\r\n".toByteArray())
      out.write("Content-Type: image/jpeg\r\n\r\n".toByteArray())
      out.write(file.readBytes())
      out.write("\r\n--$boundary--\r\n".toByteArray())
      out.toByteArray()
    }
    return body to "multipart/form-data; boundary=$boundary"
  }

  /** Who shares the house pantry. */
  suspend fun household(): JSONObject = json("GET", "/household")

  /** Owner only: adds someone by their sign-in name (or renames them). */
  suspend fun addMember(username: String, name: String): JSONObject =
    json("POST", "/household/members", JSONObject().put("username", username).put("name", name))

  /** Owner only: the people already on the sign-in server, to pick family members from. */
  suspend fun people(): JSONObject = json("GET", "/household/people")

  /** Owner only: takes someone out of the family group. */
  suspend fun removeMember(username: String): JSONObject =
    json("DELETE", "/household/members/" + java.net.URLEncoder.encode(username, "UTF-8").replace("+", "%20"))

  override suspend fun push(device: String, ops: JSONArray, pantry: String?): JSONObject =
    json("POST", "/sync/push", JSONObject().put("device", device).put("ops", ops).apply { if (pantry != null) put("pantry", pantry) })

  override suspend fun pull(since: Long, limit: Int): JSONObject = json("GET", "/sync/pull?since=$since&limit=$limit")

  override suspend fun counts(): JSONObject = json("GET", "/sync/counts")

  /**
   * Keeps /sync/events open and hands over each live notice until the server ends the stream
   * (it does every few minutes, so the next try carries a fresh sign-in). Throws [ServerError]
   * 404 when the server is older than live notices. Cancelling the caller closes the connection.
   */
  suspend fun listen(onEvent: (LiveEvents.Event) -> Unit) {
    val base = ServerAddress.clean(baseUrl()) ?: throw IOException("The household server's address isn't set")
    val bearer = token() ?: throw NotSignedIn()
    withContext(Dispatchers.IO) {
      val c = URL("$base/sync/events").openConnection() as HttpURLConnection
      // A blocking read doesn't notice cancelling; closing the connection ends it.
      val closer = launch {
        try {
          awaitCancellation()
        } finally {
          runCatching { c.disconnect() }
        }
      }
      try {
        c.instanceFollowRedirects = false
        c.connectTimeout = timeoutMs
        // The server pings every 20 seconds; no word for a minute means the line is dead.
        c.readTimeout = LIVE_READ_TIMEOUT_MS
        c.requestMethod = "GET"
        c.setRequestProperty("Authorization", "Bearer $bearer")
        c.setRequestProperty("Accept", "text/event-stream")
        c.setRequestProperty("Cache-Control", "no-cache")
        c.setRequestProperty("User-Agent", "PantryApp (Android)")
        val code = c.responseCode
        if (code !in 200..299) {
          val text = runCatching { c.errorStream?.use { readCapped(it, 4096) }?.let { String(it) } }.getOrNull().orEmpty()
          val detail = runCatching { JSONObject(text).optString("detail") }.getOrNull().orEmpty()
          throw ServerError(code, detail.ifBlank { "The household server answered $code" })
        }
        c.inputStream.bufferedReader().use { LiveEvents.read(it, onEvent = onEvent) }
      } finally {
        closer.cancel()
        c.disconnect()
      }
    }
  }

  private suspend fun json(method: String, path: String, body: JSONObject? = null): JSONObject {
    val bytes = call(method, path, body?.toString()?.toByteArray(), body?.let { "application/json" }, "application/json")
    return JSONObject(String(bytes))
  }

  private suspend fun call(
    method: String,
    path: String,
    body: ByteArray?,
    contentType: String?,
    accept: String,
    waitMs: Int = timeoutMs,
  ): ByteArray {
    val base = ServerAddress.clean(baseUrl()) ?: throw IOException("The household server's address isn't set")
    val bearer = token() ?: throw NotSignedIn()
    return withContext(Dispatchers.IO) {
      val c = URL(base + path).openConnection() as HttpURLConnection
      try {
        c.instanceFollowRedirects = false
        c.connectTimeout = timeoutMs
        c.readTimeout = waitMs
        c.requestMethod = method
        c.setRequestProperty("Authorization", "Bearer $bearer")
        c.setRequestProperty("Accept", accept)
        c.setRequestProperty("User-Agent", "PantryApp (Android)")
        if (body != null) {
          c.doOutput = true
          c.setRequestProperty("Content-Type", contentType ?: "application/octet-stream")
          c.setFixedLengthStreamingMode(body.size)
          c.outputStream.use { it.write(body) }
        }
        val code = c.responseCode
        if (code !in 200..299) {
          val text = runCatching { c.errorStream?.use { readCapped(it, 4096) }?.let { String(it) } }.getOrNull().orEmpty()
          val detail = runCatching { JSONObject(text).optString("detail") }.getOrNull().orEmpty()
          throw ServerError(code, detail.ifBlank { "The household server answered $code" })
        }
        c.inputStream.use { readCapped(it, MAX_BODY) } ?: throw IOException("The answer was too large")
      } finally {
        c.disconnect()
      }
    }
  }

  private fun readCapped(input: InputStream, cap: Int): ByteArray? {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    while (true) {
      val n = input.read(buf)
      if (n < 0) break
      out.write(buf, 0, n)
      if (out.size() > cap) return null
    }
    return out.toByteArray()
  }

  companion object {
    private const val MAX_BODY = 32 * 1024 * 1024
    /** The server gives Claude up to two minutes; wait a little longer than that. */
    private const val CLAUDE_TIMEOUT_MS = 150_000
    private const val LIVE_READ_TIMEOUT_MS = 60_000
  }
}

/** The server's address as typed in settings, checked: https only, no path, no trailing slash. */
object ServerAddress {
  const val DEFAULT = "https://pantry.stoneyshome.com"

  fun clean(typed: String?): String? {
    val t = typed?.trim()?.trimEnd('/') ?: return null
    val u = runCatching { java.net.URI(t) }.getOrNull() ?: return null
    if (!u.scheme.equals("https", ignoreCase = true)) return null
    if (u.host.isNullOrBlank() || u.userInfo != null || !u.rawQuery.isNullOrEmpty() || !u.rawFragment.isNullOrEmpty()) return null
    if (!u.rawPath.isNullOrEmpty()) return null
    return "https://" + u.host.lowercase() + if (u.port != -1 && u.port != 443) ":${u.port}" else ""
  }
}
