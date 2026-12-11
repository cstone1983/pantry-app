package io.github.cstone1983.pantry.domain

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

object Dates {
  fun today(clock: Clock): Long = LocalDate.now(clock).toEpochDay()

  fun format(epochDay: Long): String =
    LocalDate.ofEpochDay(epochDay).format(DateTimeFormatter.ofPattern("MMM d, yyyy"))

  fun formatShort(epochDay: Long): String =
    LocalDate.ofEpochDay(epochDay).format(DateTimeFormatter.ofPattern("MMM d"))

  /** "Expired 2 days ago", "Expires today", "Expires in 5 days", or a date when it is far off. */
  fun relative(expiresOn: Long, today: Long): String {
    val d = expiresOn - today
    return when {
      d < -1 -> "Expired ${-d} days ago"
      d == -1L -> "Expired yesterday"
      d == 0L -> "Expires today"
      d == 1L -> "Expires tomorrow"
      d <= 14 -> "Expires in $d days"
      else -> "Expires ${formatShort(expiresOn)}"
    }
  }

  /** A date as a short pill: "Today", "Tomorrow", "2 days ago", "In 5 days", or "Jan 4". */
  fun short(epochDay: Long, today: Long): String {
    val d = epochDay - today
    return when {
      d < -1 && d >= -14 -> "${-d} days ago"
      d == -1L -> "Yesterday"
      d == 0L -> "Today"
      d == 1L -> "Tomorrow"
      d in 2..6 -> "In $d days"
      else -> formatShort(epochDay)
    }
  }

  /** Epoch day to the UTC midnight milliseconds that Material's date picker works in. */
  fun toPickerMillis(epochDay: Long): Long = epochDay * 86_400_000L

  fun fromPickerMillis(millis: Long): Long = Math.floorDiv(millis, 86_400_000L)

  /** Milliseconds from [now] until the next [hour]:00 in [zone] (today's if it is still ahead). */
  fun millisUntilNextHour(now: Instant, zone: ZoneId, hour: Int): Long {
    val here = ZonedDateTime.ofInstant(now, zone)
    var next = here.withHour(hour).withMinute(0).withSecond(0).withNano(0)
    if (!next.isAfter(here)) next = next.plusDays(1)
    return next.toInstant().toEpochMilli() - now.toEpochMilli()
  }
}
