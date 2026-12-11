package io.github.cstone1983.pantry.domain

/** Ignores the same code seen again within [windowMs], since the camera reports it every frame. */
class ScanDebouncer(private val windowMs: Long = 2500) {
  private var lastCode: String? = null
  private var lastAt = Long.MIN_VALUE

  fun accept(code: String, now: Long): Boolean {
    if (code == lastCode && now - lastAt < windowMs) {
      lastAt = now
      return false
    }
    lastCode = code
    lastAt = now
    return true
  }

  fun reset() {
    lastCode = null
    lastAt = Long.MIN_VALUE
  }
}

object ScanModes {
  /**
   * Away from the Scan screen this long, any mode drops back to "use up", so a stray scan days
   * later does the expected thing. It never changes while the Scan screen is open.
   */
  const val TIMEOUT_MS = 30 * 60 * 1000L

  /** The mode to use on coming back to the Scan screen, having left it at [leftAt] (null: never left). */
  fun onReturn(selected: ScanMode, leftAt: Long?, now: Long, timeoutMs: Long = TIMEOUT_MS): ScanMode =
    if (selected != ScanMode.USE && leftAt != null && now - leftAt > timeoutMs) ScanMode.USE else selected

  /** What the new-barcode window offers first: the list in "to list" mode, stock in every other. */
  fun newItemAction(mode: ScanMode): NewItemAction = if (mode == ScanMode.LIST) NewItemAction.LIST else NewItemAction.STOCK
}
