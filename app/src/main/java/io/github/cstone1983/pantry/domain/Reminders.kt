package io.github.cstone1983.pantry.domain

/** The one grouped expiry note a day, instead of a ping per item. */
data class ReminderSummary(val expired: List<String>, val soon: List<String>) {
  val title: String
    get() = buildList {
      if (soon.isNotEmpty()) add("${soon.size} to use soon")
      if (expired.isNotEmpty()) add("${expired.size} expired")
    }.joinToString(", ")

  val text: String get() = (soon + expired).take(6).joinToString(", ") +
    if (soon.size + expired.size > 6) " and ${soon.size + expired.size - 6} more" else ""

  companion object {
    /** [items] are (name, expiry epoch day). Returns null when there is nothing to say. */
    fun build(items: List<Pair<String, Long>>, today: Long, leadDays: Int): ReminderSummary? {
      val sorted = items.sortedBy { it.second }
      val expired = sorted.filter { it.second < today }.map { it.first }.distinct()
      val soon = sorted.filter { it.second in today..(today + leadDays) }.map { it.first }.distinct()
      return if (expired.isEmpty() && soon.isEmpty()) null else ReminderSummary(expired, soon)
    }
  }
}
