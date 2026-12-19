package io.github.cstone1983.pantry

import android.content.Context
import io.github.cstone1983.pantry.domain.ScanMode
import io.github.cstone1983.pantry.domain.TextSize
import io.github.cstone1983.pantry.domain.ThemeChoice
import io.github.cstone1983.pantry.sync.ServerAddress

/** Small preferences kept on the phone. */
class Settings(context: Context) {
  private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

  var remindersOn: Boolean
    get() = prefs.getBoolean("remindersOn", true)
    set(v) = prefs.edit().putBoolean("remindersOn", v).apply()

  /** Days ahead that count as "use soon". */
  var leadDays: Int
    get() = prefs.getInt("leadDays", 3)
    set(v) = prefs.edit().putInt("leadDays", v.coerceIn(0, 30)).apply()

  /** Hour of the day for the one grouped reminder. */
  var reminderHour: Int
    get() = prefs.getInt("reminderHour", 9)
    set(v) = prefs.edit().putInt("reminderHour", v.coerceIn(0, 23)).apply()

  var scanMode: ScanMode
    get() = runCatching { ScanMode.valueOf(prefs.getString("scanMode", null) ?: "USE") }.getOrDefault(ScanMode.USE)
    set(v) = prefs.edit().putString("scanMode", v.name).apply()

  /** When the Scan screen was last left (0: it's open, or was never opened). */
  var scanLeftAt: Long
    get() = prefs.getLong("scanLeftAt", 0L)
    set(v) = prefs.edit().putLong("scanLeftAt", v).apply()

  var askedNotifications: Boolean
    get() = prefs.getBoolean("askedNotifications", false)
    set(v) = prefs.edit().putBoolean("askedNotifications", v).apply()

  /** The household server's address (https). */
  var serverUrl: String
    get() = prefs.getString("serverUrl", null) ?: ServerAddress.DEFAULT
    set(v) = prefs.edit().putString("serverUrl", v).apply()

  /** Where scans in Add and Put away mode put things; null: each item's usual place. */
  var scanPlaceId: String?
    get() = prefs.getString("scanPlaceId", null)
    set(v) = prefs.edit().putString("scanPlaceId", v).apply()

  var theme: ThemeChoice
    get() = runCatching { ThemeChoice.valueOf(prefs.getString("theme", null) ?: "SYSTEM") }.getOrDefault(ThemeChoice.SYSTEM)
    set(v) = prefs.edit().putString("theme", v.name).apply()

  var textSize: TextSize
    get() = runCatching { TextSize.valueOf(prefs.getString("textSize", null) ?: "STANDARD") }.getOrDefault(TextSize.STANDARD)
    set(v) = prefs.edit().putString("textSize", v.name).apply()

  /** The tab the app opens on (a Tab name); Stock when unset. */
  var startTab: String
    get() = prefs.getString("startTab", null) ?: "STOCK"
    set(v) = prefs.edit().putString("startTab", v).apply()

  /** Pairs of items marked "Not the same" on the duplicates page (ItemMatch.pairKey), so they stop showing. */
  var notSamePairs: Set<String>
    get() = prefs.getStringSet("notSamePairs", null)?.toSet() ?: emptySet()
    set(v) = prefs.edit().putStringSet("notSamePairs", v.toSet()).apply()

  /** Places added once by an app update, so removing one later sticks. */
  fun placeAdded(name: String): Boolean = prefs.getBoolean("placeAdded:$name", false)
  fun markPlaceAdded(name: String) = prefs.edit().putBoolean("placeAdded:$name", true).apply()
}
