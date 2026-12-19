package io.github.cstone1983.pantry.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ItemMatchTest {
  private fun item(id: String, name: String, brand: String? = null) = ItemMatch.Item(id, name, brand)

  // The two pairs in Chris's pantry on Dec 19 2026: Open Food Facts' name against Claude's.
  @Test fun sameWordsInAnotherOrderMatch() {
    val m = ItemMatch.compare(item("new", "Traditional Italian Sauce", "Prego"), item("p1", "Italian Sauce Traditional", "Prego"))
    assertEquals(ItemMatch.Kind.SAME_WORDS, m?.kind)
  }

  @Test fun oneNameInsideTheOtherMatches() {
    val m = ItemMatch.compare(item("new", "Crunchy Taco Shells", "Old El Paso"), item("p1", "Taco Shells", "Old El Paso"))
    assertEquals(ItemMatch.Kind.FEWER_WORDS, m?.kind)
    assertEquals(1, m?.extraWords)
  }

  @Test fun differentBrandsNeverMatch() {
    assertNull(ItemMatch.compare(item("new", "Cheesy Taco", "Cheez-It"), item("p1", "Taco Shells", "Old El Paso")))
    assertNull(ItemMatch.compare(item("new", "Italian Sauce Traditional", "Ragu"), item("p1", "Traditional Italian Sauce", "Prego")))
  }

  @Test fun differentKindsDontMatch() {
    assertNull(ItemMatch.compare(item("new", "Soft Taco Shells", "Old El Paso"), item("p1", "Crunchy Taco Shells", "Old El Paso")))
    assertNull(ItemMatch.compare(item("new", "Medium Taco Sauce", "Ortega"), item("p1", "Taco Shells", "Ortega")))
  }

  @Test fun sizesPluralsAndCaseDontCount() {
    assertNotNull(ItemMatch.compare(item("new", "TACO SHELL 18 ct"), item("p1", "Taco shells, 6.89oz")))
    assertEquals(setOf("taco", "shell"), ItemMatch.words("Taco Shells 18 ct (6.89 oz)"))
    assertEquals(setOf("cherry", "tomato"), ItemMatch.words("Cherry Tomatoes"))
  }

  @Test fun aBrandWrittenIntoTheNameCounts() {
    val m = ItemMatch.compare(item("new", "Italian Sauce Traditional", "Prego"), item("p1", "Prego Traditional Italian Sauce"))
    assertEquals(ItemMatch.Kind.SAME_WORDS, m?.kind)
    assertTrue(m!!.sameBrand)
  }

  @Test fun oneSharedWordIsTooLittleWithoutTheBrand() {
    assertNull(ItemMatch.compare(item("new", "Chocolate Milk"), item("p1", "Milk")))
    assertNotNull(ItemMatch.compare(item("new", "Sauce", "Prego"), item("p1", "Traditional Sauce", "Prego")))
  }

  @Test fun closestMatchComesFirst() {
    val items = listOf(item("a", "Crunchy Taco Shells", "Old El Paso"), item("b", "Taco Shells", "Old El Paso"), item("c", "Salsa"))
    assertEquals(listOf("b", "a"), ItemMatch.matches(item("", "Taco Shells", "Old El Paso"), items).map { it.item.id })
  }

  @Test fun pairsSkipTheOnesMarkedDifferent() {
    val items = listOf(
      item("p1", "Italian Sauce Traditional", "Prego"), item("p2", "Traditional Italian Sauce", "Prego"),
      item("t1", "Taco Shells", "Old El Paso"), item("t2", "Crunchy Taco Shells", "Old El Paso"),
      item("m", "Milk"),
    )
    val pairs = ItemMatch.likelyPairs(items)
    assertEquals(setOf(ItemMatch.pairKey("p1", "p2"), ItemMatch.pairKey("t1", "t2")), pairs.map { it.key }.toSet())
    assertEquals(listOf(ItemMatch.pairKey("p1", "p2")), ItemMatch.likelyPairs(items, setOf(ItemMatch.pairKey("t2", "t1"))).map { it.key })
  }
}
