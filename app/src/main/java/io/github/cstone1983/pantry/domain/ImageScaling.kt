package io.github.cstone1983.pantry.domain

import kotlin.math.max
import kotlin.math.roundToInt

/** Sizes for item pictures. Kept free of Android so it is easy to test. */
object ImageScaling {
  /**
   * The largest power-of-two step down that still leaves the long side at least [target]
   * pixels, so a big camera photo isn't decoded at full size.
   */
  fun sampleSize(width: Int, height: Int, target: Int): Int {
    if (width <= 0 || height <= 0 || target <= 0) return 1
    val long = max(width, height)
    var s = 1
    while (long / (s * 2) >= target) s *= 2
    return s
  }

  /** Width and height scaled down so the long side is at most [maxSide]; never scaled up. */
  fun fit(width: Int, height: Int, maxSide: Int): Pair<Int, Int> {
    val long = max(width, height)
    if (long <= maxSide || long <= 0) return width to height
    val f = maxSide.toDouble() / long
    return max(1, (width * f).roundToInt()) to max(1, (height * f).roundToInt())
  }
}
