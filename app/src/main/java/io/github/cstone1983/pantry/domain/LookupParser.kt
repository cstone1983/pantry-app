package io.github.cstone1983.pantry.domain

import org.json.JSONObject

/** What an online product database knows about a barcode. */
data class LookupResult(
  val name: String,
  val brand: String?,
  val size: String?,
  val categoryId: String,
  val source: String,
)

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
    return LookupResult(name, brand, size, guessFromTags(tags, name), "Open Food Facts")
  }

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
