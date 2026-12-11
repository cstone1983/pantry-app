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
  /** After a few idle minutes any mode drops back to "use up", so a stray scan does the expected thing. */
  const val TIMEOUT_MS = 5 * 60 * 1000L

  fun effective(selected: ScanMode, lastActivityAt: Long, now: Long, timeoutMs: Long = TIMEOUT_MS): ScanMode =
    if (selected != ScanMode.USE && now - lastActivityAt > timeoutMs) ScanMode.USE else selected
}
