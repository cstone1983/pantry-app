package io.github.cstone1983.pantry.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
  entities = [LocationEntity::class, ProductEntity::class, BarcodeEntity::class, BatchEntity::class, ListItemEntity::class, EventEntity::class],
  version = 1,
  exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class PantryDatabase : RoomDatabase() {
  abstract fun dao(): PantryDao

  companion object {
    fun open(context: Context): PantryDatabase =
      Room.databaseBuilder(context, PantryDatabase::class.java, "pantry.db").build()

    fun inMemory(context: Context): PantryDatabase =
      Room.inMemoryDatabaseBuilder(context, PantryDatabase::class.java).allowMainThreadQueries().build()
  }
}
