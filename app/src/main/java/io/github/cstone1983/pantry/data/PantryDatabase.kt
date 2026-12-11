package io.github.cstone1983.pantry.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
  entities = [LocationEntity::class, ProductEntity::class, BarcodeEntity::class, BatchEntity::class, ListItemEntity::class, EventEntity::class],
  version = 2,
  exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class PantryDatabase : RoomDatabase() {
  abstract fun dao(): PantryDao

  companion object {
    /** Version 2 adds an item's picture. Only new empty columns, so every existing row is kept. */
    val MIGRATION_1_2 = object : Migration(1, 2) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `products` ADD COLUMN `imageFile` TEXT")
        db.execSQL("ALTER TABLE `products` ADD COLUMN `imageSource` TEXT")
        db.execSQL("ALTER TABLE `products` ADD COLUMN `imageUrl` TEXT")
      }
    }

    val MIGRATIONS = arrayOf(MIGRATION_1_2)

    // No destructive fallback on purpose: if a migration were ever missing, the app should stop
    // rather than quietly wipe the pantry.
    fun open(context: Context): PantryDatabase =
      Room.databaseBuilder(context, PantryDatabase::class.java, "pantry.db").addMigrations(*MIGRATIONS).build()

    fun inMemory(context: Context): PantryDatabase =
      Room.inMemoryDatabaseBuilder(context, PantryDatabase::class.java).allowMainThreadQueries().build()
  }
}
