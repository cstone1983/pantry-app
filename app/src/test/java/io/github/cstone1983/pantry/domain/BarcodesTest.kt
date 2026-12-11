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
}
