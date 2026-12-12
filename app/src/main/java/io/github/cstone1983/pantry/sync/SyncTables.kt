package io.github.cstone1983.pantry.sync

import io.github.cstone1983.pantry.data.Json
import io.github.cstone1983.pantry.data.PantryDao
import org.json.JSONObject

/** One row as the household server sees it: its id, its synced fields and its deleted flag. */
data class SyncRow(val id: String, val fields: JSONObject, val deleted: Boolean)

/**
 * Which tables sync and how a row turns into server fields and back. The activity history stays
 * on each phone, and so does an item's picture file (each phone keeps its own copy).
 */
object SyncTables {
  const val LOCATIONS = "locations"
  const val PRODUCTS = "products"
  const val BARCODES = "barcodes"
  const val BATCHES = "batches"
  const val LIST_ITEMS = "list_items"

  val names = listOf(LOCATIONS, PRODUCTS, BARCODES, BATCHES, LIST_ITEMS)

  /** Fields that change by adding and taking away, so two phones' changes both count. */
  private val additive = mapOf(BATCHES to setOf("count"), LIST_ITEMS to setOf("qty"))

  /** Fields that belong to this phone only. */
  private val localOnly = mapOf(PRODUCTS to setOf("imageFile"))

  fun isAdditive(table: String, field: String) = additive[table]?.contains(field) == true

  fun keyField(table: String) = if (table == BARCODES) "code" else "id"

  /** The row's full JSON (every column), the way backups write it. */
  suspend fun localJson(dao: PantryDao, table: String, id: String): JSONObject? = when (table) {
    LOCATIONS -> dao.location(id)?.let(Json::location)
    PRODUCTS -> dao.product(id)?.let(Json::product)
    BARCODES -> dao.barcodeAny(id)?.let(Json::barcode)
    BATCHES -> dao.batch(id)?.let(Json::batch)
    LIST_ITEMS -> dao.listItem(id)?.let(Json::listItem)
    else -> null
  }

  suspend fun allLocalJson(dao: PantryDao, table: String): List<JSONObject> = when (table) {
    LOCATIONS -> dao.allLocations().map(Json::location)
    PRODUCTS -> dao.allProducts().map(Json::product)
    BARCODES -> dao.allBarcodes().map(Json::barcode)
    BATCHES -> dao.allBatches().map(Json::batch)
    LIST_ITEMS -> dao.allListItems().map(Json::listItem)
    else -> emptyList()
  }

  /** Splits a full row into what the server keeps. */
  fun toRow(table: String, full: JSONObject): SyncRow {
    val key = keyField(table)
    val fields = JSONObject()
    val skip = setOf(key, "deleted") + localOnly[table].orEmpty()
    for (k in full.keys()) if (k !in skip) fields.put(k, full.opt(k))
    return SyncRow(full.getString(key), fields, full.optBoolean("deleted"))
  }

  /**
   * Writes a row from synced fields, keeping this phone's own fields from [local]. Throws when
   * the fields don't make a valid row (say, a name is missing); the caller skips that row.
   */
  suspend fun write(dao: PantryDao, table: String, id: String, fields: JSONObject, deleted: Boolean, local: JSONObject?) {
    val full = JSONObject()
    for (k in fields.keys()) full.put(k, fields.opt(k))
    localOnly[table]?.forEach { k -> full.put(k, local?.opt(k) ?: JSONObject.NULL) }
    full.put(keyField(table), id).put("deleted", deleted)
    when (table) {
      LOCATIONS -> dao.upsertLocation(Json.locationFrom(full))
      PRODUCTS -> dao.upsertProduct(Json.productFrom(full))
      BARCODES -> dao.upsertBarcode(Json.barcodeFrom(full))
      BATCHES -> dao.upsertBatch(Json.batchFrom(full))
      LIST_ITEMS -> dao.upsertListItem(Json.listItemFrom(full))
    }
  }

  /** Two JSON values mean the same: numbers by value, and a missing value is null. */
  fun same(a: Any?, b: Any?): Boolean {
    val x = if (a == JSONObject.NULL) null else a
    val y = if (b == JSONObject.NULL) null else b
    if (x is Number && y is Number) return x.toDouble() == y.toDouble()
    return x == y
  }
}
