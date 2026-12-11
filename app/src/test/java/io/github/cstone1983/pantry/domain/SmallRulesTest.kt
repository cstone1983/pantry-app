package io.github.cstone1983.pantry.domain

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmallRulesTest {
  @Test fun restockCountsLowPacksAsGone() {
    assertEquals(2, Restock.effectiveCount(listOf(2 to Level.FULL, 1 to Level.LOW)))
    assertEquals(1, Restock.effectiveCount(listOf(1 to Level.HALF)))
    assertEquals(0, Restock.effectiveCount(listOf(1 to Level.LOW)))
    assertEquals(0, Restock.effectiveCount(emptyList()))
  }

  @Test fun restockNeeded() {
    assertEquals(2, Restock.needed(minQty = 2, staple = false, effective = 0))
    assertEquals(1, Restock.needed(minQty = 2, staple = true, effective = 1))
    assertEquals(0, Restock.needed(minQty = 2, staple = false, effective = 2))
    assertEquals(1, Restock.needed(minQty = 0, staple = true, effective = 0))
    assertEquals(0, Restock.needed(minQty = 0, staple = true, effective = 1))
    assertEquals(0, Restock.needed(minQty = 0, staple = false, effective = 0))
  }

  @Test fun reminderGroupsIntoOneNote() {
    val today = 100L
    val s = ReminderSummary.build(listOf("Milk" to 101L, "Ham" to 98L, "Rice" to 400L, "Eggs" to 103L), today, 3)!!
    assertEquals(listOf("Milk", "Eggs"), s.soon)
    assertEquals(listOf("Ham"), s.expired)
    assertEquals("2 to use soon, 1 expired", s.title)
    assertEquals("Milk, Eggs, Ham", s.text)
    assertNull(ReminderSummary.build(listOf("Rice" to 400L), today, 3))
    val many = ReminderSummary.build((1..8).map { "Item $it" to today }, today, 3)!!
    assertTrue(many.text.endsWith("and 2 more"))
  }

  @Test fun debouncerIgnoresRepeatsButAllowsNewCodes() {
    val d = ScanDebouncer(1000)
    assertTrue(d.accept("A", 0))
    assertFalse(d.accept("A", 500))
    assertFalse(d.accept("A", 1400)) // still in view, keeps being ignored
    assertTrue(d.accept("B", 1500))
    assertTrue(d.accept("A", 1600))
    assertTrue(d.accept("A", 2700))
    d.reset()
    assertTrue(d.accept("A", 2701))
  }

  @Test fun scanModeGoesBackToUseUpOnlyAfterTimeAway() {
    // Still on the Scan screen: never changes, however long.
    assertEquals(ScanMode.ADD, ScanModes.onReturn(ScanMode.ADD, null, Long.MAX_VALUE))
    // Back after a short break: kept.
    assertEquals(ScanMode.PUT_AWAY, ScanModes.onReturn(ScanMode.PUT_AWAY, 0, 10 * 60_000L))
    assertEquals(ScanMode.ADD, ScanModes.onReturn(ScanMode.ADD, 0, ScanModes.TIMEOUT_MS))
    // Back after more than 30 minutes away: use up.
    assertEquals(ScanMode.USE, ScanModes.onReturn(ScanMode.ADD, 0, ScanModes.TIMEOUT_MS + 1))
    assertEquals(ScanMode.USE, ScanModes.onReturn(ScanMode.USE, 0, Long.MAX_VALUE))
    assertEquals(30 * 60_000L, ScanModes.TIMEOUT_MS)
  }

  @Test fun newBarcodeChoiceFollowsTheMode() {
    assertEquals(NewItemAction.LIST, ScanModes.newItemAction(ScanMode.LIST))
    ScanMode.entries.filter { it != ScanMode.LIST }.forEach { assertEquals(NewItemAction.STOCK, ScanModes.newItemAction(it)) }
  }

  @Test fun shortDates() {
    assertEquals("Today", Dates.short(100, 100))
    assertEquals("Tomorrow", Dates.short(101, 100))
    assertEquals("Yesterday", Dates.short(99, 100))
    assertEquals("2 days ago", Dates.short(98, 100))
    assertEquals("In 5 days", Dates.short(105, 100))
  }

  @Test fun csvEscaping() {
    assertEquals("a,\"b,c\",\"say \"\"hi\"\"\",\r\n", Csv.write(listOf("a", "b,c", "say \"hi\"", ""), emptyList()))
    assertEquals("x\r\n1,\r\n", Csv.write(listOf("x"), listOf(listOf("1", null))))
  }

  @Test fun relativeDates() {
    assertEquals("Expired 3 days ago", Dates.relative(97, 100))
    assertEquals("Expired yesterday", Dates.relative(99, 100))
    assertEquals("Expires today", Dates.relative(100, 100))
    assertEquals("Expires tomorrow", Dates.relative(101, 100))
    assertEquals("Expires in 14 days", Dates.relative(114, 100))
    assertTrue(Dates.relative(20_000, 100).startsWith("Expires "))
  }

  @Test fun pickerMillisRoundTrip() {
    assertEquals(20_000L, Dates.fromPickerMillis(Dates.toPickerMillis(20_000)))
    assertEquals(-1L, Dates.fromPickerMillis(-1))
  }

  @Test fun nextReminderTime() {
    val zone = ZoneId.of("America/New_York")
    val at8 = Instant.parse("2026-12-11T13:00:00Z") // 8:00 in New York
    assertEquals(3_600_000L, Dates.millisUntilNextHour(at8, zone, 9))
    val at10 = Instant.parse("2026-12-11T15:00:00Z") // 10:00, so tomorrow at 9
    assertEquals(23 * 3_600_000L, Dates.millisUntilNextHour(at10, zone, 9))
  }
}
