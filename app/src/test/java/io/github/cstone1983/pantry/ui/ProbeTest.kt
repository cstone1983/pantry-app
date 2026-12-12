package io.github.cstone1983.pantry.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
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

  /** Everything shown over the next few seconds, to catch messages that come and go. */
  private fun seen(ms: Long = 6_000): Set<String> {
    val all = linkedSetOf<String>()
    val end = System.currentTimeMillis() + ms
    while (System.currentTimeMillis() < end) {
      rule.mainClock.advanceTimeBy(100)
      rule.onAllNodes(SemanticsMatcher("anything") { true }, useUnmergedTree = true).fetchSemanticsNodes().forEach { n ->
        (n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
          ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString())?.let { all += it }
      }
    }
    return all
  }

  @Test fun a_settingsAllItemsWithoutAdding() {
    w(hasText("Show used up"))
    rule.onNodeWithContentDescription("Settings").performClick()
    w(hasText("Light or dark"))
    rule.onNodeWithText("All items").performScrollTo().performClick()
    val got = seen()
    if ("Light or dark" in got && got.none { it.startsWith("No items yet") }) throw AssertionError("A: $got")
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

  @Test fun e_allItemsFromMenu() {
    w(hasText("Show used up"))
    rule.onNodeWithContentDescription("More").performClick()
    rule.onNodeWithText("All items").performClick()
    val got = seen()
    if (got.none { it.startsWith("No items yet") }) throw AssertionError("E: $got")
  }

  @Test fun f_useAfterDialog() {
    w(hasText("Show used up"))
    rule.onNodeWithContentDescription("Add by hand").performClick()
    w(hasText("Add to stock"))
    rule.onNode(hasSetTextAction() and hasText("Item")).performTextInput("Milk")
    rule.onNode(hasText("Add") and hasClickAction()).performClick()
    w(hasContentDescription("Use 1"))
    rule.waitUntilDoesNotExist(hasText("Undo"), 10_000)
    rule.onNode(hasContentDescription("Use 1") and hasClickAction()).performClick()
    val got = seen()
    if (got.none { it.startsWith("Used Milk") }) throw AssertionError("F: $got")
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
