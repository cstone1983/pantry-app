package io.github.cstone1983.pantry.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpRect
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.cstone1983.pantry.MainActivity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The Scan screen at the Fold's two sizes: the mode buttons must show, outside the camera's box.
 * (On the open Fold they used to vanish.) Sizes are the Fold's inner and cover screens in dp.
 */
@OptIn(ExperimentalTestApi::class)
abstract class ScanLayoutCheck {
  @get:Rule val rule = createAndroidComposeRule<MainActivity>()

  private fun DpRect.toRect() = Rect(left.value, top.value, right.value, bottom.value)

  protected fun openScan() {
    rule.waitUntilAtLeastOneExists(hasText("Scan") and hasClickAction(), 10_000)
    rule.onAllNodes(hasText("Scan") and hasClickAction()).onFirst().performClick()
    rule.waitUntilAtLeastOneExists(hasTestTag("modes"), 10_000)
  }

  protected fun checkModesOutsideCamera(wide: Boolean) {
    val camera = rule.onNode(hasTestTag("camera")).assertIsDisplayed().getBoundsInRoot().toRect()
    val modes = rule.onNode(hasTestTag("modes")).assertIsDisplayed().getBoundsInRoot().toRect()
    assertTrue("camera box has no size: $camera", camera.width > 100 && camera.height > 100)
    assertFalse("mode buttons $modes overlap the camera $camera", camera.overlaps(modes))
    if (wide) {
      assertTrue("on a wide screen the modes sit beside the camera", modes.left >= camera.right)
    } else {
      assertTrue("on a narrow screen the modes sit under the camera", modes.top >= camera.bottom)
    }
    // The first modes are on screen and tappable; on the wide screen every one is.
    val shown = if (wide) listOf("Add", "Use up", "Put away", "Opened", "Thrown out", "To list") else listOf("Add", "Use up", "Put away")
    shown.forEach { rule.onAllNodes(hasText(it) and hasClickAction()).onFirst().assertIsDisplayed() }
    rule.onNode(hasContentDescription("Type a barcode")).assertIsDisplayed()
    rule.onNode(hasText("LAST SCAN")).assertIsDisplayed()
    // In Add mode the No barcode button sits on the camera, clear of its other buttons.
    rule.onAllNodes(hasText("Add") and hasClickAction()).onFirst().performClick()
    rule.waitUntilAtLeastOneExists(hasTestTag("noBarcode"), 5_000)
    val noBarcode = rule.onNode(hasTestTag("noBarcode")).assertIsDisplayed().getBoundsInRoot().toRect()
    val typing = rule.onNode(hasContentDescription("Type a barcode")).getBoundsInRoot().toRect()
    assertTrue("No barcode $noBarcode sits inside the camera $camera", camera.contains(noBarcode.topLeft) && camera.contains(noBarcode.bottomRight))
    assertFalse("No barcode $noBarcode overlaps Type a barcode $typing", noBarcode.overlaps(typing))
  }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w841dp-h701dp-xhdpi")
class ScanLayoutOpenFoldTest : ScanLayoutCheck() {
  @Test fun modesShowBesideTheCamera() {
    openScan()
    checkModesOutsideCamera(wide = true)
  }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w701dp-h841dp-xhdpi")
class ScanLayoutOpenFoldUprightTest : ScanLayoutCheck() {
  @Test fun modesShowBesideTheCamera() {
    openScan()
    checkModesOutsideCamera(wide = true)
  }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w384dp-h854dp-xhdpi")
class ScanLayoutCoverScreenTest : ScanLayoutCheck() {
  @Test fun modesShowUnderTheCamera() {
    openScan()
    checkModesOutsideCamera(wide = false)
  }
}
