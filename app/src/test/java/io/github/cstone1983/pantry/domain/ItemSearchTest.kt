package io.github.cstone1983.pantry.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

class ItemSearchTest {
  private val cumin = ItemSearch.Fields("Ground cumin", "McCormick", "1.5 oz", "Spices & seasonings", "", listOf("052100013573"))

  @Test fun everyWordHasToMatchSomewhere() {
    assertTrue(ItemSearch.matches("", cumin))
    assertTrue(ItemSearch.matches("cumin", cumin))
    assertTrue(ItemSearch.matches("mccormick cumin", cumin))
    assertTrue(ItemSearch.matches("spices", cumin))
    assertFalse(ItemSearch.matches("cumin paprika", cumin))
  }

  @Test fun barcodeDigitsFindTheItem() {
    assertTrue(ItemSearch.matches("13573", cumin))
    assertEquals("052100013573", ItemSearch.barcodeMatch("0521", cumin.barcodes))
    assertNull(ItemSearch.barcodeMatch("052", cumin.barcodes))
    assertNull(ItemSearch.barcodeMatch("99999", cumin.barcodes))
  }
}

class HouseholdTest {
  @Test fun readsTheServersAnswer() {
    val h = Household.parse(
      JSONObject("""{"you":"chris","owner":true,"owners":["chris"],"members":[{"username":"kid1","name":"Anna"},{"username":""}]}"""),
    )
    assertEquals("chris", h.you)
    assertTrue(h.youAreOwner)
    assertEquals(listOf("chris"), h.owners)
    assertEquals(listOf(Household.Member("kid1", "Anna")), h.members)
  }

  @Test fun missingPartsReadAsEmpty() {
    val h = Household.parse(JSONObject("{}"))
    assertFalse(h.youAreOwner)
    assertTrue(h.members.isEmpty() && h.owners.isEmpty())
  }

  @Test fun signInNames() {
    assertTrue(Household.validUsername("anna.stone"))
    assertTrue(Household.validUsername("anna@example.com"))
    assertFalse(Household.validUsername("two words"))
    assertFalse(Household.validUsername(""))
  }
}
