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
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.cstone1983.pantry.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Taps through the main screens the way a person would, on a fresh install. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AppFlowTest {
  @get:Rule val rule = createAndroidComposeRule<MainActivity>()

  private fun waitFor(matcher: SemanticsMatcher) {
    try {
      rule.waitUntilAtLeastOneExists(matcher, 10_000)
    } catch (e: Throwable) {
      val shown = rule.onAllNodes(SemanticsMatcher("anything") { true }, useUnmergedTree = true)
        .fetchSemanticsNodes()
        .mapNotNull { n ->
          (n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
            ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString())?.takeIf { it.isNotBlank() }
            ?.let { "$it @${n.boundsInRoot.top.toInt()}-${n.boundsInRoot.bottom.toInt()}" }
        }
      throw AssertionError("Never saw ${matcher.description}. On screen: $shown", e)
    }
  }

  private fun tab(label: String) = rule.onAllNodes(hasText(label) and hasClickAction()).onFirst().performClick()

  @Test fun addUseAndShop() {
    // Add milk by hand from the stock screen.
    waitFor(hasText("Show used up"))
    rule.onNodeWithContentDescription("Add by hand").performClick()
    waitFor(hasText("Add to stock"))
    rule.onNode(hasSetTextAction() and hasText("Item")).performTextInput("Milk")
    rule.onNode(hasText("Add") and hasClickAction()).performClick()
    waitFor(hasContentDescription("Use 1"))
    waitFor(hasText("Fridge", substring = true))

    // Robolectric's screen is short enough for the "added" message to cover the row: let it go, then use the only one: the message offers to put it on the list.
    rule.waitUntilDoesNotExist(hasText("Undo"), 10_000)
    rule.onNode(hasContentDescription("Use 1") and hasClickAction()).performClick()
    waitFor(hasText("Used Milk", substring = true))
    rule.onNodeWithText("Add to list").performClick()
    waitFor(hasText("Milk is on the list"))

    // The other screens open.
    tab("Use first")
    waitFor(hasText("7 days"))
    tab("Scan")
    waitFor(hasContentDescription("Type a barcode"))
    waitFor(hasText("Put away") and hasClickAction())

    // Shopping list: add a line by typing.
    tab("List")
    waitFor(hasText("Add low items"))
    waitFor(hasText("Milk"))
    rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("Bananas")
    rule.onNodeWithContentDescription("Add").performClick()
    waitFor(hasText("Bananas is on the list"))
  }

  @Test fun menuScreensOpen() {
    waitFor(hasText("Show used up"))
    rule.onNodeWithContentDescription("More").performClick()
    rule.onNodeWithText("Places").performClick()
    waitFor(hasText("Freezer"))
    rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    rule.onNodeWithContentDescription("More").performClick()
    rule.onNodeWithText("Settings").performClick()
    waitFor(hasText("Save backup", substring = true))
    rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    rule.onNodeWithContentDescription("More").performClick()
    rule.onNodeWithText("Activity history").performClick()
    waitFor(hasText("Activity history"))
  }

  @Test fun settingsPage() {
    waitFor(hasText("Show used up"))
    // The new place asked for is there on a fresh install.
    rule.onNodeWithContentDescription("Add by hand").performClick()
    waitFor(hasText("Add to stock"))
    rule.onNode(hasSetTextAction() and hasText("Item")).performTextInput("Cumin")
    rule.onNode(hasText("Add") and hasClickAction()).performClick()
    waitFor(hasContentDescription("Use 1"))

    rule.onNodeWithContentDescription("Settings").performClick()
    waitFor(hasText("Not signed in"))
    waitFor(hasText("Family group"))
    waitFor(hasText("Spice drawer", substring = true))
    waitFor(hasText("Light or dark"))

    // Every item, searchable, and back out one screen at a time.
    // Robolectric's screen is short, so scroll each row into view before tapping it.
    rule.onNodeWithText("All items").performScrollTo().performClick()
    waitFor(hasText("Name, brand or barcode"))
    waitFor(hasText("Cumin"))
    rule.onNode(hasSetTextAction()).performTextInput("zzz")
    waitFor(hasText("Nothing matches."))
    rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    waitFor(hasText("Light or dark"))

    rule.onNodeWithText("Places").performScrollTo().performClick()
    waitFor(hasContentDescription("Move Spice drawer up"))
    rule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    waitFor(hasText("Light or dark"))
    rule.onNodeWithText("Family group").performScrollTo().performClick()
    waitFor(hasText("Sign in to the household server in Settings first."))
  }

  @Test fun scanPagePicksAPlaceForAdding() {
    waitFor(hasText("Show used up"))
    tab("Scan")
    waitFor(hasText("Add") and hasClickAction())
    rule.onAllNodes(hasText("Add") and hasClickAction()).onFirst().performClick()
    waitFor(hasText("Usual place"))
    rule.onNode(hasText("Spice drawer") and hasClickAction()).performClick()
    waitFor(hasText("Adding to Spice drawer"))
  }
}
