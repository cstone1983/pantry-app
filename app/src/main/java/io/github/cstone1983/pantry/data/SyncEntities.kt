package io.github.cstone1983.pantry.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert

/**
 * How a row looked on the household server the last time this phone heard about it: its synced
 * fields as JSON and its deleted flag. Comparing a row with its shadow tells what changed here
 * since, so only those fields go to the server, and a count goes as a difference ("2 fewer").
 */
@Entity(tableName = "sync_shadow", primaryKeys = ["tbl", "id"])
data class SyncShadowEntity(
  val tbl: String,
  val id: String,
  val fields: String,
  val deleted: Boolean,
)

/** Small values for syncing, kept in the database so they always match the shadows. */
@Entity(tableName = "sync_state")
data class SyncStateEntity(
  @PrimaryKey val name: String,
  val value: String,
)

@Dao
interface SyncDao {
  @Query("SELECT * FROM sync_shadow") suspend fun shadows(): List<SyncShadowEntity>

  @Query("SELECT * FROM sync_shadow WHERE tbl = :tbl AND id = :id")
  suspend fun shadow(tbl: String, id: String): SyncShadowEntity?

  @Upsert suspend fun upsertShadow(s: SyncShadowEntity)

  @Query("DELETE FROM sync_shadow") suspend fun clearShadows()

  @Query("SELECT value FROM sync_state WHERE name = :name") suspend fun get(name: String): String?

  @Upsert suspend fun put(s: SyncStateEntity)

  @Query("DELETE FROM sync_state WHERE name = :name") suspend fun remove(name: String)

  @Query("DELETE FROM sync_state WHERE name LIKE 'img:%'") suspend fun clearPictureNotes()
}

suspend fun SyncDao.put(name: String, value: String) = put(SyncStateEntity(name, value))
