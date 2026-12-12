package io.github.cstone1983.pantry.lookup

import io.github.cstone1983.pantry.domain.Barcodes
import io.github.cstone1983.pantry.domain.LookupParser
import io.github.cstone1983.pantry.domain.LookupResult
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Looks up an unknown barcode. When the phone is signed in to the household server, the server
 * answers (it asks Open Food Facts, Kroger and UPCitemdb, and remembers what it found). Without
 * the server, or when it can't be reached, the phone asks Open Food Facts (free, open data) and
 * then UPCitemdb's free trial endpoint itself. Only runs for codes the app hasn't seen; once
 * named, a code is answered from the phone's own memory.
 *
 * [server] throws when the server can't answer (signed out, offline); that falls back here.
 */
class ProductLookup(
  private val timeoutMs: Int = 6000,
  private val server: (suspend (String) -> LookupResult?)? = null,
) {
  suspend fun lookup(code: String): LookupResult? = withContext(Dispatchers.IO) {
    if (server != null) {
      val answer = runCatching { server.invoke(code) }
      if (answer.isSuccess) return@withContext answer.getOrNull()
    }
    lookupOpenFoodFacts(code)?.let { return@withContext it }
    for (form in Barcodes.lookupForms(code).filter { it.all(Char::isDigit) }) {
      get("https://api.upcitemdb.com/prod/trial/lookup?upc=$form")
        ?.let(LookupParser::parseUpcItemDb)?.let { return@withContext it }
    }
    null
  }

  /** A photo for a known item: the household server's, else Open Food Facts'. */
  suspend fun lookupPicture(code: String): String? = withContext(Dispatchers.IO) {
    if (server != null) {
      runCatching { server.invoke(code) }.getOrNull()?.imageUrl?.let { return@withContext it }
    }
    lookupOpenFoodFacts(code)?.imageUrl
  }

  /** Open Food Facts only: its answer is the one that can carry a photo. */
  suspend fun lookupOpenFoodFacts(code: String): LookupResult? = withContext(Dispatchers.IO) {
    for (form in Barcodes.lookupForms(code).filter { it.all(Char::isDigit) }) {
      get("https://world.openfoodfacts.org/api/v2/product/$form.json?fields=product_name,product_name_en,generic_name,brands,quantity,categories_tags,image_front_url,image_url,image_front_small_url,image_small_url,selected_images")
        ?.let(LookupParser::parseOpenFoodFacts)?.let { return@withContext it }
    }
    null
  }

  private fun get(url: String): String? = runCatching {
    val c = URL(url).openConnection() as HttpURLConnection
    try {
      c.connectTimeout = timeoutMs
      c.readTimeout = timeoutMs
      c.setRequestProperty("User-Agent", "PantryApp/0.1 (Android)")
      c.setRequestProperty("Accept", "application/json")
      if (c.responseCode !in 200..299) null else c.inputStream.bufferedReader().use { it.readText() }
    } finally {
      c.disconnect()
    }
  }.getOrNull()
}
