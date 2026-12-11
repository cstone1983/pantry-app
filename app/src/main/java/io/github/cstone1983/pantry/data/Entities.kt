package io.github.cstone1983.pantry.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import io.github.cstone1983.pantry.domain.Level
import io.github.cstone1983.pantry.domain.LocationKind
import java.util.UUID

// Every row has a text id, an updatedAt time and a deleted flag instead of being removed, so a
// later version can sync these tables to a household server without changing their shape.

fun newId(): String = UUID.randomUUID().toString()

@Entity(tableName = "locations")
data class LocationEntity(
  @PrimaryKey val id: String = newId(),
  val name: String,
  val kind: LocationKind,
  val sortOrder: Int = 0,
  val updatedAt: Long = 0,
  val deleted: Boolean = false,
)

@Entity(tableName = "products", indices = [Index("name")])
data class ProductEntity(
  @PrimaryKey val id: String = newId(),
  val name: String,
  val brand: String? = null,
  val size: String? = null,
  val category: String = "other",
  val notes: String = "",
  /** Keep at least this many on hand; below it the item goes on the list. 0 = no minimum. */
  val minQty: Int = 0,
  /** Always wanted on hand: goes on the list when it runs out, without exact counting. */
  val staple: Boolean = false,
  val neverExpires: Boolean = false,
  /** How long it usually lasts outside the freezer, learned from dates picked by hand. */
  val shelfLifeDays: Int? = null,
  /** Where new stock of it goes by default (the last place it was put). */
  val defaultLocationId: String? = null,
  val updatedAt: Long = 0,
  val deleted: Boolean = false,
  /** File name of its picture in the app's own picture folder; null shows the category icon. */
  val imageFile: String? = null,
  /**
   * Where the picture came from: [IMAGE_OPEN_FOOD_FACTS] or [IMAGE_OWN]; [IMAGE_NONE] when the
   * person took it off, so the app doesn't fetch one again by itself.
   */
  val imageSource: String? = null,
  /** Open Food Facts' address for its photo, kept so it can be fetched again (new phone, restore). */
  val imageUrl: String? = null,
)

const val IMAGE_OPEN_FOOD_FACTS = "openfoodfacts"
const val IMAGE_OWN = "own"
const val IMAGE_NONE = "none"

/** Barcode memory: once a code is named it always means that product. Several codes per product. */
@Entity(tableName = "barcodes", indices = [Index("productId")])
data class BarcodeEntity(
  @PrimaryKey val code: String,
  val productId: String,
  val updatedAt: Long = 0,
  val deleted: Boolean = false,
)

/** One purchase of a product in one place, with its own dates. */
@Entity(tableName = "batches", indices = [Index("productId"), Index("locationId")])
data class BatchEntity(
  @PrimaryKey val id: String = newId(),
  val productId: String,
  val locationId: String,
  val count: Int,
  val level: Level = Level.FULL,
  /** Epoch days. */
  val expiresOn: Long? = null,
  val openedOn: Long? = null,
  val frozenOn: Long? = null,
  val addedOn: Long,
  val updatedAt: Long = 0,
  val deleted: Boolean = false,
)

@Entity(tableName = "list_items", indices = [Index("productId")])
data class ListItemEntity(
  @PrimaryKey val id: String = newId(),
  val name: String,
  val productId: String? = null,
  val qty: Int = 1,
  val note: String = "",
  val category: String = "other",
  val checked: Boolean = false,
  val createdAt: Long = 0,
  val updatedAt: Long = 0,
  val deleted: Boolean = false,
)

/**
 * Activity history. [undo] holds the rows as they were before the action (JSON), so the action
 * can be taken back; null when there is nothing to undo.
 */
@Entity(tableName = "events")
data class EventEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val at: Long,
  val type: String,
  val summary: String,
  val productId: String? = null,
  val undo: String? = null,
  val undone: Boolean = false,
)
