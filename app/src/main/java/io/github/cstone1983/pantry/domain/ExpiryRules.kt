package io.github.cstone1983.pantry.domain

import kotlin.math.min

/** Date rules. Dates are epoch days (days since 1970-01-01 in the phone's time zone). */
object ExpiryRules {
  /** Days a category keeps in a kind of place, or null when there is no useful default. */
  fun shelfLifeDays(category: Category, kind: LocationKind): Int? = when (kind) {
    LocationKind.PANTRY, LocationKind.OTHER -> category.pantryDays ?: category.fridgeDays
    LocationKind.FRIDGE -> category.fridgeDays ?: category.pantryDays
    LocationKind.FREEZER -> category.freezerDays ?: DEFAULT_FREEZER_DAYS
  }

  /**
   * The date new stock gets. [productShelfLifeDays] is what this item usually lasts, learned from
   * dates picked by hand; it wins over the category outside the freezer.
   */
  fun resolve(
    choice: ExpiryChoice,
    category: Category,
    kind: LocationKind,
    today: Long,
    productShelfLifeDays: Int? = null,
    neverExpires: Boolean = false,
  ): Long? = when (choice) {
    is ExpiryChoice.On -> choice.epochDay
    ExpiryChoice.None -> null
    ExpiryChoice.Suggested -> when {
      neverExpires -> null
      kind != LocationKind.FREEZER && productShelfLifeDays != null -> today + productShelfLifeDays
      else -> shelfLifeDays(category, kind)?.let { today + it }
    }
  }

  /** Opening moves the date earlier for things that spoil once open; it never moves it later. */
  fun onOpened(current: Long?, category: Category, today: Long): Long? {
    val opened = category.openedDays ?: return current
    val limit = today + opened
    return if (current == null) limit else min(current, limit)
  }

  data class Moved(val expiresOn: Long?, val frozenOn: Long?)

  /**
   * Moving into the freezer resets the clock to a freezer life. Taking something out of the
   * freezer sets a short thawed life. Other moves keep the date.
   */
  fun onMoved(
    current: Long?,
    frozenOn: Long?,
    from: LocationKind,
    to: LocationKind,
    category: Category,
    today: Long,
    neverExpires: Boolean = false,
  ): Moved {
    if (neverExpires) return Moved(current, if (to == LocationKind.FREEZER) frozenOn ?: today else null)
    return when {
      from != LocationKind.FREEZER && to == LocationKind.FREEZER ->
        Moved(today + (category.freezerDays ?: DEFAULT_FREEZER_DAYS), today)
      from == LocationKind.FREEZER && to != LocationKind.FREEZER ->
        Moved(today + category.thawDays, null)
      else -> Moved(current, frozenOn)
    }
  }

  /** Learn how long an item lasts from a date picked by hand (not in the freezer, not past). */
  fun learnedShelfLife(picked: Long, today: Long, kind: LocationKind): Int? =
    if (kind == LocationKind.FREEZER || picked < today) null else (picked - today).toInt()

  const val DEFAULT_FREEZER_DAYS = 180
}
