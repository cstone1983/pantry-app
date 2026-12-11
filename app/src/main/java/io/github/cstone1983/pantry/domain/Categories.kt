package io.github.cstone1983.pantry.domain

/**
 * A food category with typical storage times in days. A null time means the category is not
 * normally kept there, or has no useful date. The figures are rough household guidance in the
 * spirit of the USDA FoodKeeper tables: they only fill in a starting date that is easy to change.
 *
 * [aisle] orders the shopping list in the order most stores are walked.
 */
data class Category(
  val id: String,
  val label: String,
  val aisle: Int,
  val pantryDays: Int?,
  val fridgeDays: Int?,
  val freezerDays: Int?,
  /** Days it keeps once opened (in the fridge for most things). */
  val openedDays: Int?,
  /** Days it keeps in the fridge after it comes out of the freezer. */
  val thawDays: Int = 2,
  /** Where new stock goes when the item has no place of its own yet. */
  val home: LocationKind,
)

object Categories {
  val all: List<Category> = listOf(
    Category("produce", "Produce", 1, 7, 7, 240, null, 1, LocationKind.FRIDGE),
    Category("bakery", "Bakery", 2, 5, 10, 90, null, 2, LocationKind.PANTRY),
    Category("deli", "Deli", 3, null, 7, 60, 4, 2, LocationKind.FRIDGE),
    Category("meat", "Meat", 4, null, 3, 180, null, 2, LocationKind.FRIDGE),
    Category("seafood", "Seafood", 5, null, 2, 120, null, 1, LocationKind.FRIDGE),
    Category("dairy", "Dairy & eggs", 6, null, 14, 90, 7, 2, LocationKind.FRIDGE),
    Category("canned", "Canned & jarred", 7, 730, null, null, 4, 2, LocationKind.PANTRY),
    Category("dry", "Pasta, rice & grains", 8, 365, null, null, 180, 2, LocationKind.PANTRY),
    Category("baking", "Baking", 9, 365, null, null, 180, 2, LocationKind.PANTRY),
    Category("spices", "Spices & seasonings", 10, 730, null, null, 365, 2, LocationKind.PANTRY),
    Category("condiments", "Condiments & sauces", 11, 365, 180, null, 60, 2, LocationKind.PANTRY),
    Category("breakfast", "Cereal & breakfast", 12, 270, null, null, 60, 2, LocationKind.PANTRY),
    Category("snacks", "Snacks", 13, 120, null, null, 14, 2, LocationKind.PANTRY),
    Category("beverages", "Drinks", 14, 270, 14, null, 7, 2, LocationKind.PANTRY),
    Category("frozen", "Frozen", 15, null, 3, 240, null, 2, LocationKind.FREEZER),
    Category("leftovers", "Leftovers", 16, null, 4, 90, null, 2, LocationKind.FRIDGE),
    Category("household", "Household", 17, null, null, null, null, 2, LocationKind.OTHER),
    Category("other", "Other", 18, 180, 7, 180, 7, 2, LocationKind.PANTRY),
  )

  private val byId = all.associateBy { it.id }

  val OTHER: Category = byId.getValue("other")

  fun get(id: String?): Category = byId[id] ?: OTHER
}

/** Common items without a barcode, so they can be added with one tap. */
object QuickPicks {
  val items: List<Pair<String, String>> = listOf(
    "Apples" to "produce", "Bananas" to "produce", "Oranges" to "produce", "Lemons" to "produce",
    "Grapes" to "produce", "Strawberries" to "produce", "Potatoes" to "produce", "Onions" to "produce",
    "Garlic" to "produce", "Carrots" to "produce", "Celery" to "produce", "Lettuce" to "produce",
    "Tomatoes" to "produce", "Cucumbers" to "produce", "Peppers" to "produce", "Broccoli" to "produce",
    "Avocados" to "produce", "Mushrooms" to "produce",
    "Chicken breasts" to "meat", "Ground beef" to "meat", "Pork chops" to "meat", "Steak" to "meat",
    "Bacon" to "meat", "Sausage" to "meat", "Fish fillets" to "seafood", "Shrimp" to "seafood",
    "Milk" to "dairy", "Eggs" to "dairy", "Butter" to "dairy", "Cheese" to "dairy", "Yogurt" to "dairy",
    "Bread" to "bakery", "Bagels" to "bakery", "Tortillas" to "bakery",
    "Deli turkey" to "deli", "Deli ham" to "deli",
    "Rice" to "dry", "Pasta" to "dry", "Flour" to "baking", "Sugar" to "baking",
    "Coffee" to "beverages", "Leftovers" to "leftovers",
  )

  fun categoryFor(name: String): String? =
    items.firstOrNull { it.first.equals(name.trim(), ignoreCase = true) }?.second
}
