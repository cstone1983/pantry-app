package io.github.cstone1983.pantry.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExpiryRulesTest {
  private val today = 20_000L
  private val dairy = Categories.get("dairy")
  private val canned = Categories.get("canned")
  private val meat = Categories.get("meat")

  @Test fun suggestedUsesCategoryAndPlace() {
    assertEquals(today + 14, ExpiryRules.resolve(ExpiryChoice.Suggested, dairy, LocationKind.FRIDGE, today))
    assertEquals(today + 730, ExpiryRules.resolve(ExpiryChoice.Suggested, canned, LocationKind.PANTRY, today))
    assertEquals(today + 180, ExpiryRules.resolve(ExpiryChoice.Suggested, meat, LocationKind.FREEZER, today))
  }

  @Test fun cannedInFridgeFallsBackToPantryLife() {
    assertEquals(today + 730, ExpiryRules.resolve(ExpiryChoice.Suggested, canned, LocationKind.FRIDGE, today))
  }

  @Test fun freezerFallsBackToDefaultWhenCategoryHasNone() {
    assertEquals(today + ExpiryRules.DEFAULT_FREEZER_DAYS, ExpiryRules.resolve(ExpiryChoice.Suggested, canned, LocationKind.FREEZER, today))
  }

  @Test fun learnedShelfLifeWinsOutsideFreezer() {
    assertEquals(today + 9, ExpiryRules.resolve(ExpiryChoice.Suggested, dairy, LocationKind.FRIDGE, today, productShelfLifeDays = 9))
    assertEquals(today + 90, ExpiryRules.resolve(ExpiryChoice.Suggested, dairy, LocationKind.FREEZER, today, productShelfLifeDays = 9))
  }

  @Test fun neverExpiresAndExplicitChoices() {
    assertNull(ExpiryRules.resolve(ExpiryChoice.Suggested, dairy, LocationKind.FRIDGE, today, neverExpires = true))
    assertNull(ExpiryRules.resolve(ExpiryChoice.None, dairy, LocationKind.FRIDGE, today))
    assertEquals(5L, ExpiryRules.resolve(ExpiryChoice.On(5), dairy, LocationKind.FRIDGE, today))
  }

  @Test fun householdHasNoDate() {
    assertNull(ExpiryRules.resolve(ExpiryChoice.Suggested, Categories.get("household"), LocationKind.OTHER, today))
  }

  @Test fun openingOnlyMovesDateEarlier() {
    assertEquals(today + 7, ExpiryRules.onOpened(today + 30, dairy, today))
    assertEquals(today + 2, ExpiryRules.onOpened(today + 2, dairy, today))
    assertEquals(today + 7, ExpiryRules.onOpened(null, dairy, today))
    // Categories with no opened rule keep their date.
    assertEquals(today + 3, ExpiryRules.onOpened(today + 3, meat, today))
  }

  @Test fun freezingResetsClockAndThawingShortensIt() {
    val frozen = ExpiryRules.onMoved(today + 2, null, LocationKind.FRIDGE, LocationKind.FREEZER, meat, today)
    assertEquals(today + 180, frozen.expiresOn)
    assertEquals(today, frozen.frozenOn)

    val thawed = ExpiryRules.onMoved(frozen.expiresOn, frozen.frozenOn, LocationKind.FREEZER, LocationKind.FRIDGE, meat, today + 30)
    assertEquals(today + 32, thawed.expiresOn)
    assertNull(thawed.frozenOn)

    val shelf = ExpiryRules.onMoved(today + 9, null, LocationKind.PANTRY, LocationKind.FRIDGE, canned, today)
    assertEquals(today + 9, shelf.expiresOn)
  }

  @Test fun neverExpiringItemsKeepNoDateWhenMoved() {
    val m = ExpiryRules.onMoved(null, null, LocationKind.PANTRY, LocationKind.FREEZER, canned, today, neverExpires = true)
    assertNull(m.expiresOn)
  }

  @Test fun learningIgnoresFreezerAndPastDates() {
    assertEquals(10, ExpiryRules.learnedShelfLife(today + 10, today, LocationKind.FRIDGE))
    assertNull(ExpiryRules.learnedShelfLife(today + 10, today, LocationKind.FREEZER))
    assertNull(ExpiryRules.learnedShelfLife(today - 1, today, LocationKind.PANTRY))
  }

  @Test fun everyCategoryHasAUniqueIdAndAisle() {
    assertEquals(Categories.all.size, Categories.all.map { it.id }.toSet().size)
    assertEquals(Categories.all.size, Categories.all.map { it.aisle }.toSet().size)
    assertEquals("other", Categories.get("nope").id)
    assertEquals("other", Categories.get(null).id)
  }

  @Test fun quickPicksUseRealCategories() {
    val ids = Categories.all.map { it.id }.toSet()
    QuickPicks.items.forEach { (name, cat) -> assert(cat in ids) { "$name has unknown category $cat" } }
    assertEquals("dairy", QuickPicks.categoryFor(" milk "))
    assertNull(QuickPicks.categoryFor("caviar"))
  }
}
