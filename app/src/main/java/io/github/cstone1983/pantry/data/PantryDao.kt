package io.github.cstone1983.pantry.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface PantryDao {
  // Locations
  @Query("SELECT * FROM locations WHERE deleted = 0 ORDER BY sortOrder, name")
  fun observeLocations(): Flow<List<LocationEntity>>

  @Query("SELECT * FROM locations WHERE deleted = 0 ORDER BY sortOrder, name")
  suspend fun locations(): List<LocationEntity>

  @Query("SELECT * FROM locations WHERE id = :id")
  suspend fun location(id: String): LocationEntity?

  @Upsert suspend fun upsertLocation(l: LocationEntity)

  // Products
  @Query("SELECT * FROM products WHERE deleted = 0 ORDER BY name COLLATE NOCASE")
  fun observeProducts(): Flow<List<ProductEntity>>

  @Query("SELECT * FROM products WHERE deleted = 0 ORDER BY name COLLATE NOCASE")
  suspend fun products(): List<ProductEntity>

  @Query("SELECT * FROM products WHERE id = :id")
  suspend fun product(id: String): ProductEntity?

  @Query("SELECT * FROM products WHERE deleted = 0 AND name = :name COLLATE NOCASE LIMIT 1")
  suspend fun productByName(name: String): ProductEntity?

  @Upsert suspend fun upsertProduct(p: ProductEntity)

  // Barcodes
  @Query("SELECT * FROM barcodes WHERE code = :code AND deleted = 0")
  suspend fun barcode(code: String): BarcodeEntity?

  /** The row for a code even when it was taken off, for syncing. */
  @Query("SELECT * FROM barcodes WHERE code = :code")
  suspend fun barcodeAny(code: String): BarcodeEntity?

  @Query("SELECT * FROM barcodes WHERE productId = :productId AND deleted = 0 ORDER BY code")
  suspend fun barcodesFor(productId: String): List<BarcodeEntity>

  @Query("SELECT * FROM barcodes WHERE deleted = 0")
  fun observeBarcodes(): Flow<List<BarcodeEntity>>

  @Upsert suspend fun upsertBarcode(b: BarcodeEntity)

  // Batches
  @Query("SELECT * FROM batches WHERE deleted = 0 AND count > 0")
  fun observeBatches(): Flow<List<BatchEntity>>

  @Query("SELECT * FROM batches WHERE deleted = 0 AND count > 0")
  suspend fun batches(): List<BatchEntity>

  @Query("SELECT * FROM batches WHERE id = :id")
  suspend fun batch(id: String): BatchEntity?

  @Query("SELECT * FROM batches WHERE productId = :productId AND deleted = 0 AND count > 0")
  suspend fun batchesFor(productId: String): List<BatchEntity>

  @Upsert suspend fun upsertBatch(b: BatchEntity)

  // Shopping list
  @Query("SELECT * FROM list_items WHERE deleted = 0 ORDER BY createdAt")
  fun observeList(): Flow<List<ListItemEntity>>

  @Query("SELECT * FROM list_items WHERE deleted = 0 ORDER BY createdAt")
  suspend fun listItems(): List<ListItemEntity>

  @Query("SELECT * FROM list_items WHERE id = :id")
  suspend fun listItem(id: String): ListItemEntity?

  @Upsert suspend fun upsertListItem(i: ListItemEntity)

  // Events
  @Insert suspend fun insertEvent(e: EventEntity): Long

  @Update suspend fun updateEvent(e: EventEntity)

  @Query("SELECT * FROM events ORDER BY id DESC LIMIT :limit")
  fun observeEvents(limit: Int = 200): Flow<List<EventEntity>>

  @Query("SELECT * FROM events WHERE id = :id")
  suspend fun event(id: Long): EventEntity?

  @Query("SELECT * FROM events WHERE undo IS NOT NULL AND undone = 0 ORDER BY id DESC LIMIT 1")
  suspend fun lastUndoable(): EventEntity?

  // Whole tables, for backup and restore
  @Query("SELECT * FROM locations") suspend fun allLocations(): List<LocationEntity>
  @Query("SELECT * FROM products") suspend fun allProducts(): List<ProductEntity>
  @Query("SELECT * FROM barcodes") suspend fun allBarcodes(): List<BarcodeEntity>
  @Query("SELECT * FROM batches") suspend fun allBatches(): List<BatchEntity>
  @Query("SELECT * FROM list_items") suspend fun allListItems(): List<ListItemEntity>
  @Query("DELETE FROM locations") suspend fun clearLocations()
  @Query("DELETE FROM products") suspend fun clearProducts()
  @Query("DELETE FROM barcodes") suspend fun clearBarcodes()
  @Query("DELETE FROM batches") suspend fun clearBatches()
  @Query("DELETE FROM list_items") suspend fun clearListItems()
  @Query("DELETE FROM events") suspend fun clearEvents()
}
