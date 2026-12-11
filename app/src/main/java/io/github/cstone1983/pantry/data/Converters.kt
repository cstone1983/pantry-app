package io.github.cstone1983.pantry.data

import androidx.room.TypeConverter
import io.github.cstone1983.pantry.domain.Level
import io.github.cstone1983.pantry.domain.LocationKind

class Converters {
  @TypeConverter fun kindToText(k: LocationKind): String = k.name
  @TypeConverter fun textToKind(s: String): LocationKind = runCatching { LocationKind.valueOf(s) }.getOrDefault(LocationKind.OTHER)
  @TypeConverter fun levelToText(l: Level): String = l.name
  @TypeConverter fun textToLevel(s: String): Level = runCatching { Level.valueOf(s) }.getOrDefault(Level.FULL)
}
