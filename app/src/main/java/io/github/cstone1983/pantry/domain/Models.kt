package io.github.cstone1983.pantry.domain

/** What a storage place is. Drives the freezer and thaw date rules. */
enum class LocationKind { PANTRY, FRIDGE, FREEZER, OTHER }

/** How much is left in an opened pack. Whole packs are counted; this is for the one in use. */
enum class Level { FULL, HALF, LOW }

/** What a scan does. Picked once, then every scan in a row does the same thing. */
enum class ScanMode(val label: String) {
  ADD("Add"),
  USE("Use up"),
  /** After shopping: each scan goes into stock and comes off the shopping list. */
  PUT_AWAY("Put away"),
  OPEN("Opened"),
  TOSS("Thrown out"),
  LIST("To list"),
}

/** What to do with a barcode the app hasn't seen, once it has a name. */
enum class NewItemAction { STOCK, LIST, SAVE }

enum class EventType { ADDED, USED, OPENED, TOSSED, MOVED, EDITED, DELETED, LIST_ADDED, LIST_EDITED, PUT_AWAY, UNDO, IMPORTED }

/** How the expiry date of new stock is chosen. */
sealed interface ExpiryChoice {
  /** Fill in a typical date from the item's own history or its category. */
  data object Suggested : ExpiryChoice
  /** No date: salt, sugar, paper towels. */
  data object None : ExpiryChoice
  /** A date the person picked, as an epoch day. */
  data class On(val epochDay: Long) : ExpiryChoice
}

/** Light or dark look, or whatever the phone is set to. */
enum class ThemeChoice(val label: String) { SYSTEM("Match phone"), LIGHT("Light"), DARK("Dark") }

/** How big the app's text is, on top of the phone's own text size. */
enum class TextSize(val label: String, val scale: Float) { STANDARD("Standard", 1f), LARGE("Larger", 1.15f), LARGEST("Largest", 1.3f) }
