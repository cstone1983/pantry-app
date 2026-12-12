package io.github.cstone1983.pantry.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.cstone1983.pantry.MainActivity
import io.github.cstone1983.pantry.domain.ExpiryChoice
import androidx.lifecycle.ViewModelProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Temporary: narrows down which taps stop working. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ProbeTest {
  @get:Rule val rule = createAndroidComposeRule<MainActivity>()
  private fun w(m: SemanticsMatcher) = rule.waitUntilAtLeastOneExists(m, 8_000)

  @Test fun a_settingsAllItemsWithoutAdding() {
    w(hasText("Show used up"))
    rule.onNodeWithContentDescription("Settings").performClick()
    w(hasText("Light or dark"))
    rule.onNodeWithText("All items").performScrollTo().performClick()
    w(hasText("All items") and hasText("Name, brand or barcode").not())
    w(hasText("No items yet", substring = true))
  }

  @Test fun b_settingsActivityHistoryWithoutAdding() {
    w(hasText("Show used up"))
    rule.onNodeWithContentDescription("Settings").performClick()
    w(hasText("Light or dark"))
    rule.onNodeWithText("Activity history").performScrollTo().performClick()
    w(hasText("Light or dark").not() and hasText("Activity history"))
    rule.waitUntilDoesNotExist(hasText("Light or dark"), 8_000)
  }

  @Test fun c_chipAfterAdding() {
    w(hasText("Show used up"))
    rule.onNodeWithContentDescription("Add by hand").performClick()
    w(hasText("Add to stock"))
    rule.onNode(hasSetTextAction() and hasText("Item")).performTextInput("Milk")
    rule.onNode(hasText("Add") and hasClickAction()).performClick()
    w(hasContentDescription("Use 1"))
    rule.waitUntilDoesNotExist(hasText("Undo"), 10_000)
    rule.onNode(hasText("Pantry") and hasClickAction()).performClick()
    rule.waitUntilDoesNotExist(hasContentDescription("Use 1"), 8_000)
  }

  @Test fun d_useWithoutDialog() {
    w(hasText("Show used up"))
    rule.activityRule.scenario.onActivity { a ->
      val vm = ViewModelProvider(a)[MainViewModel::class.java]
      val fridge = vm.state.value.locations.first { it.name == "Fridge" }.id
      vm.addNew("Milk", "dairy", fridge, 1, ExpiryChoice.None)
    }
    w(hasContentDescription("Use 1"))
    rule.waitUntilDoesNotExist(hasText("Undo"), 10_000)
    rule.onNode(hasContentDescription("Use 1") and hasClickAction()).performClick()
    w(hasText("Used Milk", substring = true))
  }
}
