package io.github.cstone1983.pantry.lookup

import io.github.cstone1983.pantry.domain.Barcodes
import io.github.cstone1983.pantry.domain.LookupParser
import io.github.cstone1983.pantry.domain.LookupResult
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Looks up an unknown barcode: Open Food Facts first (free, open data), then UPCitemdb's free
 * trial endpoint as a backup for things that aren't food. Only runs for codes the app hasn't
 * seen; once named, a code is answered from the phone's own memory.
 */
class ProductLookup(private val timeoutMs: Int = 6000) {
  suspend fun lookup(code: String): LookupResult? = withContext(Dispatchers.IO) {
    lookupOpenFoodFacts(code)?.let { return@withContext it }
    for (form in Barcodes.lookupForms(code).filter { it.all(Char::isDigit) }) {
      get("https://api.upcitemdb.com/prod/trial/lookup?upc=$form")
        ?.let(LookupParser::parseUpcItemDb)?.let { return@withContext it }
    }
    null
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
