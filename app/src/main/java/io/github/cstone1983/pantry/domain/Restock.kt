package io.github.cstone1983.pantry.domain

/** Restock minimums and the staples flag decide what goes on the list by itself. */
object Restock {
  /**
   * Packs on hand for restock purposes. A pack marked low is as good as gone, so it doesn't
   * count; one marked half still does.
   */
  fun effectiveCount(batches: List<Pair<Int, Level>>): Int =
    batches.sumOf { (count, level) -> if (level == Level.LOW) count - 1 else count }.coerceAtLeast(0)

  /** How many to put on the list, or 0 when there are enough. */
  fun needed(minQty: Int, staple: Boolean, effective: Int): Int = when {
    minQty > 0 && effective < minQty -> minQty - effective
    staple && effective <= 0 -> 1
    else -> 0
  }
}
