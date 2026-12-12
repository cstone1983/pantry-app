package io.github.cstone1983.pantry.data

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import io.github.cstone1983.pantry.domain.ImageScaling
import io.github.cstone1983.pantry.domain.ImageUrls
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Item pictures, kept as small JPEG files in the app's own folder so lists load offline and
 * nothing is fetched twice. Downloads, camera shots and gallery picks all come out the same:
 * turned upright, at most [MAX_SIDE] pixels on the long side.
 *
 * New pictures go to a temporary file first ([download], [importUri]); [adopt] moves one into
 * place for an item. Each adopted file gets a new name, so a replaced picture never shows stale.
 */
class ImageStore(
  val dir: File,
  private val tempDir: File,
  private val captureDir: File = File(tempDir, "captures"),
  private val timeoutMs: Int = 8000,
) {
  constructor(context: Context) : this(
    File(context.filesDir, "product_images"), File(context.cacheDir, "image_temp"), File(context.cacheDir, "captures"),
  )

  /** An empty file for the camera app to write a photo into (shared through the FileProvider). */
  fun newCaptureFile(): File {
    captureDir.mkdirs()
    return File(captureDir, "capture-${System.currentTimeMillis()}.jpg")
  }

  /** The picture file for [name], or null when there is none on this phone. */
  fun file(name: String?): File? {
    if (name.isNullOrBlank() || name.contains('/') || name.contains("..")) return null
    return File(dir, name).takeIf { it.isFile }
  }

  fun exists(name: String): Boolean = file(name) != null

  /** Fetches a picture from the household server (signed in); set by the app. */
  @Volatile var serverFetch: (suspend (String) -> ByteArray?)? = null

  /**
   * Downloads a picture to a temporary file: an Open Food Facts address, or the household
   * server's `/images/<id>`. Null when it can't.
   */
  suspend fun download(url: String): File? = withContext(Dispatchers.IO) {
    if (ServerPictures.isServerPath(url)) {
      val bytes = runCatching { serverFetch?.invoke(url) }.getOrNull() ?: return@withContext null
      return@withContext runCatching { writeTemp(normalize(bytes) ?: return@runCatching null) }.getOrNull()
    }
    if (!ImageUrls.isAllowed(url)) return@withContext null
    val bytes = runCatching {
      val c = URL(url).openConnection() as HttpURLConnection
      try {
        c.connectTimeout = timeoutMs
        c.readTimeout = timeoutMs
        c.setRequestProperty("User-Agent", "PantryApp/0.2 (Android)")
        if (c.responseCode !in 200..299) return@runCatching null
        // A redirect is only followed to another Open Food Facts address.
        if (!ImageUrls.isAllowed(c.url.toString())) return@runCatching null
        if (c.contentType?.startsWith("image/") == false) return@runCatching null
        c.inputStream.use { readCapped(it) }
      } finally {
        c.disconnect()
      }
    }.getOrNull() ?: return@withContext null
    runCatching { writeTemp(normalize(bytes) ?: return@runCatching null) }.getOrNull()
  }

  /** Copies a camera shot or a gallery pick to a temporary file. Null when it can't be read. */
  suspend fun importUri(resolver: ContentResolver, uri: Uri): File? = withContext(Dispatchers.IO) {
    runCatching {
      val bytes = resolver.openInputStream(uri)?.use { readCapped(it, MAX_INPUT_PHOTO) } ?: return@runCatching null
      writeTemp(normalize(bytes) ?: return@runCatching null)
    }.getOrNull()
  }

  /** Moves a temporary picture into place for an item and returns its file name. */
  suspend fun adopt(temp: File, productId: String): String? = withContext(Dispatchers.IO) {
    runCatching {
      if (!temp.isFile) return@runCatching null
      dir.mkdirs()
      val safeId = productId.filter { it.isLetterOrDigit() || it == '-' }.take(40)
      val name = "$safeId-${System.currentTimeMillis()}.jpg"
      val target = File(dir, name)
      if (!temp.renameTo(target)) {
        temp.copyTo(target, overwrite = true)
        temp.delete()
      }
      name
    }.getOrNull()
  }

  /** Removes a picture file that no item uses any more. */
  suspend fun delete(name: String?) = withContext(Dispatchers.IO) {
    file(name)?.delete()
  }

  /** Clears temporary pictures and camera shots left by a dialog that was closed. */
  suspend fun clearTemp() = withContext(Dispatchers.IO) {
    tempDir.listFiles()?.forEach { if (it.isFile) it.delete() }
    clearCaptures()
  }

  /** Camera shots are copied as soon as they are taken, so the originals can go. */
  suspend fun clearCaptures() = withContext(Dispatchers.IO) {
    captureDir.listFiles()?.forEach { if (it.isFile) it.delete() }
  }

  /** Reads a picture for the screen, decoded no bigger than needed for [targetPx]. */
  fun loadBitmap(name: String, targetPx: Int): Bitmap? = file(name)?.let { loadBitmapFile(it, targetPx) }

  fun loadBitmapFile(f: File, targetPx: Int): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(f.path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    val opts = BitmapFactory.Options().apply { inSampleSize = ImageScaling.sampleSize(bounds.outWidth, bounds.outHeight, targetPx) }
    BitmapFactory.decodeFile(f.path, opts)
  }.getOrNull()

  private fun writeTemp(jpeg: ByteArray): File {
    tempDir.mkdirs()
    val f = File.createTempFile("pic", ".jpg", tempDir)
    f.writeBytes(jpeg)
    return f
  }

  /** Decodes, turns upright, scales down and re-encodes as JPEG. Null when it isn't a picture. */
  private fun normalize(bytes: ByteArray): ByteArray? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val opts = BitmapFactory.Options().apply { inSampleSize = ImageScaling.sampleSize(bounds.outWidth, bounds.outHeight, MAX_SIDE) }
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
    val rotation = runCatching {
      when (ExifInterface(bytes.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
      }
    }.getOrDefault(0f)
    val (w, h) = ImageScaling.fit(decoded.width, decoded.height, MAX_SIDE)
    val m = Matrix().apply {
      postScale(w.toFloat() / decoded.width, h.toFloat() / decoded.height)
      if (rotation != 0f) postRotate(rotation)
    }
    val out = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
    return ByteArrayOutputStream().use { s ->
      out.compress(Bitmap.CompressFormat.JPEG, 85, s)
      if (out !== decoded) out.recycle()
      decoded.recycle()
      s.toByteArray()
    }
  }

  private fun readCapped(input: InputStream, cap: Int = MAX_DOWNLOAD): ByteArray? {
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
    const val MAX_SIDE = 640
    private const val MAX_DOWNLOAD = 3 * 1024 * 1024
    private const val MAX_INPUT_PHOTO = 30 * 1024 * 1024
  }
}
