package io.github.cstone1983.pantry.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
  entities = [
    LocationEntity::class, ProductEntity::class, BarcodeEntity::class, BatchEntity::class, ListItemEntity::class, EventEntity::class,
    SyncShadowEntity::class, SyncStateEntity::class,
  ],
  version = 3,
  exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class PantryDatabase : RoomDatabase() {
  abstract fun dao(): PantryDao
  abstract fun syncDao(): SyncDao

  companion object {
    /** Version 2 adds an item's picture. Only new empty columns, so every existing row is kept. */
    val MIGRATION_1_2 = object : Migration(1, 2) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `products` ADD COLUMN `imageFile` TEXT")
        db.execSQL("ALTER TABLE `products` ADD COLUMN `imageSource` TEXT")
        db.execSQL("ALTER TABLE `products` ADD COLUMN `imageUrl` TEXT")
      }
    }

    /** Version 3 adds the household-server bookkeeping. New tables only; nothing else changes. */
    val MIGRATION_2_3 = object : Migration(2, 3) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          "CREATE TABLE IF NOT EXISTS `sync_shadow` (`tbl` TEXT NOT NULL, `id` TEXT NOT NULL, `fields` TEXT NOT NULL, " +
            "`deleted` INTEGER NOT NULL, PRIMARY KEY(`tbl`, `id`))",
        )
        db.execSQL("CREATE TABLE IF NOT EXISTS `sync_state` (`name` TEXT NOT NULL, `value` TEXT NOT NULL, PRIMARY KEY(`name`))")
      }
    }

    val MIGRATIONS = arrayOf(MIGRATION_1_2, MIGRATION_2_3)

    // No destructive fallback on purpose: if a migration were ever missing, the app should stop
    // rather than quietly wipe the pantry.
    fun open(context: Context): PantryDatabase =
      Room.databaseBuilder(context, PantryDatabase::class.java, "pantry.db").addMigrations(*MIGRATIONS).build()

    fun inMemory(context: Context): PantryDatabase =
      Room.inMemoryDatabaseBuilder(context, PantryDatabase::class.java).allowMainThreadQueries().build()
  }
}
