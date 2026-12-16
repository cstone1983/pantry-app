package io.github.cstone1983.pantry.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BarcodesTest {
  @Test fun upcAIsStoredAsEan13() {
    assertEquals("0036000291452", Barcodes.normalize("036000291452"))
    assertEquals("0036000291452", Barcodes.normalize(" 0036000291452 "))
    assertEquals("ABC-123", Barcodes.normalize("ABC-123"))
    assertNull(Barcodes.normalize("   "))
  }

  @Test fun checkDigits() {
    assertTrue(Barcodes.isValidGtin("036000291452"))
    assertTrue(Barcodes.isValidGtin("4006381333931"))
    assertTrue(Barcodes.isValidGtin("96385074"))
    assertFalse(Barcodes.isValidGtin("4006381333932"))
    assertFalse(Barcodes.isValidGtin("12345"))
    assertFalse(Barcodes.isValidGtin("40063813339a1"))
  }

  @Test fun upcEExpansion() {
    assertEquals("042100005264", Barcodes.expandUpcE("04252614"))
    assertNull(Barcodes.expandUpcE("94252614"))
    assertNull(Barcodes.expandUpcE("0425261"))
  }

  @Test fun lookupFormsIncludeUpcA() {
    assertEquals(listOf("0036000291452", "036000291452"), Barcodes.lookupForms("0036000291452"))
    assertEquals(listOf("04252614", "042100005264", "0042100005264"), Barcodes.lookupForms("04252614"))
  }

  @Test fun serverFormSkipsShortAndLetterCodes() {
    // A Penzeys jar read as 21632: too short for the server or any online list.
    assertNull(Barcodes.serverForm("21632"))
    assertNull(Barcodes.serverForm("ABC-123"))
    assertEquals("0199284503458", Barcodes.serverForm("0199284503458"))
    assertEquals("05242616", Barcodes.serverForm("05242616"))
    assertEquals("123456", Barcodes.serverForm("123456"))
  }

  @Test fun claudeStartForANewBarcode() {
    assertEquals(ClaudeStart.NONE, ClaudeStart.of(found = true, signedIn = true, code = "0199284503458"))
    assertEquals(ClaudeStart.SIGN_IN, ClaudeStart.of(found = false, signedIn = false, code = "0199284503458"))
    assertEquals(ClaudeStart.BARCODE, ClaudeStart.of(found = false, signedIn = true, code = "0199284503458"))
    // A short store code goes straight to the front photo instead of being skipped.
    assertEquals(ClaudeStart.PHOTO, ClaudeStart.of(found = false, signedIn = true, code = "21632"))
    assertEquals(ClaudeStart.SIGN_IN, ClaudeStart.of(found = false, signedIn = false, code = "21632"))
  }
}
