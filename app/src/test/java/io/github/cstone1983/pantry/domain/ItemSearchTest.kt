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

  @Test fun readsThePeopleList() {
    val people = Household.parsePeople(
      JSONObject(
        """{"people":[{"username":"chris","name":"Chris","owner":true,"you":true},""" +
          """{"username":"kid1","name":"Anna","member":true},{"username":"zed","name":""},{"username":"bad name"},{},""" +
          """{"username":"jessy","name":"Jessy","elsewhere":true}]}""",
      ),
    )
    assertEquals(listOf("chris", "kid1", "zed", "jessy"), people.map { it.username })
    assertFalse(people[0].pickable)
    assertFalse(people[1].pickable)
    assertTrue(people[2].pickable)
    assertFalse(people[3].pickable)
    assertEquals("zed", people[2].shown)
    assertTrue(Household.parsePeople(JSONObject("{}")).isEmpty())
  }

  @Test fun searchFindsByNameOrSignInNameWithNewPeopleFirst() {
    val people = listOf(
      Household.Person("chris", "Chris Stone", owner = true, member = false, you = true),
      Household.Person("kid1", "Anna Stone", owner = false, member = true, you = false),
      Household.Person("bstone", "Ben Stone", owner = false, member = false, you = false),
      Household.Person("jessy", "", owner = false, member = false, you = false),
    )
    assertEquals(listOf("bstone", "jessy", "kid1", "chris"), Household.filterPeople(people, "").map { it.username })
    assertEquals(listOf("bstone", "kid1", "chris"), Household.filterPeople(people, " STONE ").map { it.username })
    assertEquals(listOf("jessy"), Household.filterPeople(people, "jes").map { it.username })
    assertTrue(Household.filterPeople(people, "nobody").isEmpty())
  }
}
