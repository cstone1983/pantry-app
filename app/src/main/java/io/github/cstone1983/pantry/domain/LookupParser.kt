package io.github.cstone1983.pantry.domain

import org.json.JSONObject

/** What an online product database knows about a barcode. */
data class LookupResult(
  val name: String,
  val brand: String?,
  val size: String?,
  val categoryId: String,
  val source: String,
  /**
   * A front photo of the pack: an Open Food Facts address checked by [ImageUrls.isAllowed], or the
   * household server's own copy (`/images/<id>`).
   */
  val imageUrl: String? = null,
)

/**
 * Claude's answer about a barcode nobody else knew, from the household server's `/identify` calls.
 * Shown to the owner to accept, fix or turn down; nothing is saved until they do.
 */
data class ClaudeAnswer(
  /** Claude is sure enough to name it; when false the other fields are empty. */
  val known: Boolean,
  val name: String,
  val brand: String?,
  val size: String?,
  /** Claude's own words for the kind of item, for example "canned beans". */
  val categoryText: String,
  /** Our category, guessed from [categoryText] and the name. */
  val categoryId: String,
  val confidence: Double,
  /** From the barcode alone, or from a photo of the front. */
  val fromPhoto: Boolean,
  val source: String,
  /** The server's copy of the photo Claude read (`/images/<id>`), for photo answers. */
  val image: String?,
  /** For barcode answers, the https page Claude found the barcode listed on. */
  val foundAt: String? = null,
  /** Photo with no barcode only: sold loose, by the piece or by weight (produce, bulk bins). */
  val loose: Boolean = false,
  /** Photo with no barcode only: how many pieces Claude counted in the photo; 0 when it couldn't tell. */
  val count: Int = 0,
  /** Photo with no barcode only: what one counted piece is ("each", "bunch", "bag"), or null. */
  val unit: String? = null,
) {
  /** The site [foundAt] is on, without a leading "www.", for showing as "Found on …". */
  val foundOn: String?
    get() = foundAt?.let { runCatching { java.net.URI(it).host }.getOrNull() }?.removePrefix("www.")?.takeIf { it.isNotEmpty() }
}

/** Which picture addresses the app will download: Open Food Facts' own image servers, over https. */
object ImageUrls {
  fun isAllowed(url: String?): Boolean {
    if (url.isNullOrBlank() || url.length > 500) return false
    val u = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: return false
    if (!u.scheme.equals("https", ignoreCase = true)) return false
    if (u.userInfo != null || (u.port != -1 && u.port != 443)) return false
    val host = u.host?.lowercase() ?: return false
    return host == "openfoodfacts.org" || host.endsWith(".openfoodfacts.org")
  }
}

/** Parses Open Food Facts and UPCitemdb answers. No network here, so it is easy to test. */
object LookupParser {
  /** Open Food Facts API v2 `/api/v2/product/<code>.json`. */
  fun parseOpenFoodFacts(body: String): LookupResult? {
    val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
    if (root.optInt("status", 0) != 1) return null
    val p = root.optJSONObject("product") ?: return null
    val name = listOf("product_name", "product_name_en", "generic_name", "generic_name_en")
      .map { p.optString(it, "").trim() }
      .firstOrNull { it.isNotEmpty() } ?: return null
    val brand = p.optString("brands", "").split(',').map { it.trim() }.firstOrNull { it.isNotEmpty() }
    val size = p.optString("quantity", "").trim().ifEmpty { null }
    val tags = buildList {
      p.optJSONArray("categories_tags")?.let { a -> for (i in 0 until a.length()) add(a.optString(i)) }
      if (isEmpty()) addAll(p.optString("categories", "").split(','))
    }
    return LookupResult(name, brand, size, guessFromTags(tags, name), "Open Food Facts", frontImage(p))
  }

  /**
   * The best front photo: the normal display size first (about 400 px), then the small one, then
   * whatever `selected_images` lists for the front in any language.
   */
  fun frontImage(p: JSONObject): String? {
    val direct = listOf("image_front_url", "image_url", "image_front_small_url", "image_small_url")
      .map { p.optString(it, "").trim() }
    val selected = buildList {
      val front = p.optJSONObject("selected_images")?.optJSONObject("front")
      for (size in listOf("display", "small", "thumb")) {
        val byLang = front?.optJSONObject(size) ?: continue
        // English first, then any other language the photo was taken for.
        byLang.optString("en", "").trim().takeIf { it.isNotEmpty() }?.let { add(it) }
        val keys = byLang.keys()
        while (keys.hasNext()) add(byLang.optString(keys.next(), "").trim())
      }
    }
    return (direct + selected).firstOrNull { ImageUrls.isAllowed(it) }
  }

  /**
   * The household server's `/lookup/<code>` answer. Its picture is the server's own copy, named
   * like `/images/<id>`; anything else is left out.
   */
  fun parseServer(o: JSONObject): LookupResult? {
    if (!o.optBoolean("found")) return null
    val name = o.optString("name", "").trim().takeIf { it.isNotEmpty() && it != "null" } ?: return null
    fun text(k: String) = if (o.isNull(k)) null else o.optString(k, "").trim().ifEmpty { null }
    val tags = buildList {
      o.optJSONArray("categories")?.let { a -> for (i in 0 until a.length()) add(a.optString(i)) }
    }
    val image = text("image")?.takeIf { Regex("^/images/[0-9a-f]{32}$").matches(it) }
    return LookupResult(name, text("brand"), text("size"), guessFromTags(tags, name), text("source") ?: "Household server", image)
  }

  const val CLAUDE_BARCODE = "Claude (barcode)"
  const val CLAUDE_PHOTO = "Claude (photo)"

  /**
   * The household server's `/identify/<code>/barcode`, `/identify/<code>/photo` or `/identify/item` answer. Anything that isn't one
   * of the two Claude sources is not an answer. A name below Claude's bar never shows.
   */
  fun parseClaude(o: JSONObject): ClaudeAnswer? {
    val source = o.optString("source", "")
    if (source != CLAUDE_BARCODE && source != CLAUDE_PHOTO) return null
    fun text(k: String, max: Int) = if (o.isNull(k)) "" else o.optString(k, "").trim().take(max)
    val name = text("name", 120)
    val known = o.optBoolean("known", false) && name.isNotEmpty()
    val categoryText = text("category", 60)
    val image = text("image", 60).takeIf { Regex("^/images/[0-9a-f]{32}$").matches(it) }
    val confidence = o.optDouble("confidence", 0.0).let { if (it.isNaN()) 0.0 else it.coerceIn(0.0, 1.0) }
    val foundAt = text("found_at", 300).takeIf { known && source == CLAUDE_BARCODE && FOUND_AT.matches(it) }
    return ClaudeAnswer(
      known = known,
      name = if (known) name else "",
      brand = text("brand", 80).takeIf { known && it.isNotEmpty() },
      size = text("size", 40).takeIf { known && it.isNotEmpty() },
      categoryText = if (known) categoryText else "",
      categoryId = if (known) guessFromTags(listOf(categoryText), name) else "other",
      confidence = confidence,
      fromPhoto = source == CLAUDE_PHOTO,
      source = source,
      image = image,
      foundAt = foundAt,
      loose = known && o.optBoolean("loose", false),
      count = if (known) o.optInt("count", 0).coerceIn(0, 99) else 0,
      unit = text("unit", 20).lowercase().filter { it in 'a'..'z' || it == ' ' }.trim().takeIf { known && it.isNotEmpty() },
    )
  }

  /** A plain https page address: a host name, then an optional path, nothing else. */
  private val FOUND_AT = Regex("^https://([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}(/[A-Za-z0-9/._~%+-]*)?$")

  /** UPCitemdb `/prod/trial/lookup?upc=<code>`. */
  fun parseUpcItemDb(body: String): LookupResult? {
    val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
    if (root.optString("code") != "OK") return null
    val item = root.optJSONArray("items")?.optJSONObject(0) ?: return null
    val title = item.optString("title", "").trim().ifEmpty { return null }
    val brand = item.optString("brand", "").trim().ifEmpty { null }
    val size = item.optString("size", "").trim().ifEmpty { null }
    // UPCitemdb categories run general to specific: "Food, Beverages & Tobacco > Food Items > Pasta".
    val tags = item.optString("category", "").split('>')
    return LookupResult(title, brand, size, guessFromTags(tags, title), "UPCitemdb")
  }

  private val rules: List<Pair<String, List<String>>> = listOf(
    "frozen" to listOf("frozen", "ice cream", "ice creams"),
    "canned" to listOf("canned", "tinned", "jarred", "preserves"),
    "household" to listOf("household", "cleaning", "paper towel", "paper towels", "toilet paper", "detergent", "detergents", "soap", "batteries", "trash bags"),
    "beverages" to listOf("beverage", "beverages", "drink", "drinks", "juice", "juices", "soda", "sodas", "coffee", "coffees", "tea", "teas", "waters", "beer", "beers", "wine", "wines"),
    "dairy" to listOf("dairy", "dairies", "milk", "milks", "cheese", "cheeses", "yogurt", "yogurts", "yoghurts", "butter", "butters", "cream", "creams", "egg", "eggs"),
    "seafood" to listOf("seafood", "seafoods", "fish", "fishes", "shrimp", "shrimps", "salmon", "tuna", "tunas"),
    "deli" to listOf("deli", "cold cuts", "hams", "salami", "salamis"),
    "meat" to listOf("meat", "meats", "beef", "pork", "chicken", "chickens", "poultry", "poultries", "sausage", "sausages", "bacon", "bacons"),
    "bakery" to listOf("bread", "breads", "bakery", "bagel", "bagels", "tortilla", "tortillas", "buns", "pastries"),
    "breakfast" to listOf("breakfast", "breakfasts", "breakfast cereals", "oatmeal", "oatmeals", "granola", "granolas", "mueslis"),
    "snacks" to listOf("snack", "snacks", "chips", "crisps", "cookie", "cookies", "biscuits", "crackers", "candies", "candy", "chocolate", "chocolates", "confectioneries"),
    "condiments" to listOf("condiment", "condiments", "sauce", "sauces", "spreads", "dressing", "dressings", "ketchup", "ketchups", "mustard", "mustards", "mayonnaise", "mayonnaises", "syrup", "syrups", "jam", "jams", "peanut butter", "peanut butters", "nut butter", "nut butters", "almond butter"),
    "spices" to listOf("spice", "spices", "herbs", "seasoning", "seasonings", "salt", "salts"),
    "baking" to listOf("baking", "flour", "flours", "sugar", "sugars", "yeast", "yeasts"),
    "dry" to listOf("pasta", "pastas", "dry pastas", "rice", "rices", "grains", "legumes", "beans", "noodle", "noodles"),
    "produce" to listOf("fruit", "fruits", "vegetable", "vegetables", "produce", "fresh vegetables", "fresh fruits"),
  )

  /** Tags run from general to specific, so the most specific tag that we recognise wins. */
  fun guessFromTags(tags: List<String>, name: String): String {
    for (tag in tags.asReversed()) {
      // Open Food Facts files nearly every food under "plant-based foods and beverages".
      if (tag.contains("foods-and-beverages") || tag.contains("foods and beverages")) continue
      val id = guessCategory(tag.substringAfter(':'))
      if (id != "other") return id
    }
    return guessCategory(name)
  }

  /** A best guess at our category from free text such as database category tags. */
  fun guessCategory(text: String): String {
    val words = text.lowercase().replace(Regex("[^a-z ]"), " ")
    val padded = " ${words.replace(Regex("\\s+"), " ")} "
    // Phrases first ("peanut butter", "ice cream"), so they beat their single words ("butter").
    for ((id, keys) in rules) if (keys.any { ' ' in it && padded.contains(" $it ") }) return id
    for ((id, keys) in rules) if (keys.any { ' ' !in it && padded.contains(" $it ") }) return id
    return "other"
  }
}
