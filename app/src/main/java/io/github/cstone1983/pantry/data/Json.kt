package io.github.cstone1983.pantry.data

import io.github.cstone1983.pantry.domain.Level
import io.github.cstone1983.pantry.domain.LocationKind
import org.json.JSONArray
import org.json.JSONObject

/** Rows to and from JSON, for undo records and for backups. */
object Json {
  private fun JSONObject.optLongOrNull(k: String): Long? = if (!has(k) || isNull(k)) null else getLong(k)
  private fun JSONObject.optIntOrNull(k: String): Int? = if (!has(k) || isNull(k)) null else getInt(k)
  private fun JSONObject.optStringOrNull(k: String): String? = if (!has(k) || isNull(k)) null else getString(k)
  private fun JSONObject.putNullable(k: String, v: Any?): JSONObject = put(k, v ?: JSONObject.NULL)

  fun location(l: LocationEntity): JSONObject = JSONObject()
    .put("id", l.id).put("name", l.name).put("kind", l.kind.name).put("sortOrder", l.sortOrder)
    .put("updatedAt", l.updatedAt).put("deleted", l.deleted)

  fun locationFrom(o: JSONObject) = LocationEntity(
    id = o.getString("id"), name = o.getString("name"),
    kind = runCatching { LocationKind.valueOf(o.getString("kind")) }.getOrDefault(LocationKind.OTHER),
    sortOrder = o.optInt("sortOrder"), updatedAt = o.optLong("updatedAt"), deleted = o.optBoolean("deleted"),
  )

  fun product(p: ProductEntity): JSONObject = JSONObject()
    .put("id", p.id).put("name", p.name).putNullable("brand", p.brand).putNullable("size", p.size)
    .put("category", p.category).put("notes", p.notes).put("minQty", p.minQty).put("staple", p.staple)
    .put("neverExpires", p.neverExpires).putNullable("shelfLifeDays", p.shelfLifeDays)
    .putNullable("defaultLocationId", p.defaultLocationId).put("updatedAt", p.updatedAt).put("deleted", p.deleted)
    .putNullable("imageFile", p.imageFile).putNullable("imageSource", p.imageSource).putNullable("imageUrl", p.imageUrl)

  fun productFrom(o: JSONObject) = ProductEntity(
    id = o.getString("id"), name = o.getString("name"), brand = o.optStringOrNull("brand"),
    size = o.optStringOrNull("size"), category = o.optString("category", "other"), notes = o.optString("notes", ""),
    minQty = o.optInt("minQty"), staple = o.optBoolean("staple"), neverExpires = o.optBoolean("neverExpires"),
    shelfLifeDays = o.optIntOrNull("shelfLifeDays"), defaultLocationId = o.optStringOrNull("defaultLocationId"),
    updatedAt = o.optLong("updatedAt"), deleted = o.optBoolean("deleted"),
    imageFile = o.optStringOrNull("imageFile"), imageSource = o.optStringOrNull("imageSource"),
    imageUrl = o.optStringOrNull("imageUrl"),
  )

  fun barcode(b: BarcodeEntity): JSONObject = JSONObject()
    .put("code", b.code).put("productId", b.productId).put("updatedAt", b.updatedAt).put("deleted", b.deleted)

  fun barcodeFrom(o: JSONObject) = BarcodeEntity(
    code = o.getString("code"), productId = o.getString("productId"),
    updatedAt = o.optLong("updatedAt"), deleted = o.optBoolean("deleted"),
  )

  fun batch(b: BatchEntity): JSONObject = JSONObject()
    .put("id", b.id).put("productId", b.productId).put("locationId", b.locationId).put("count", b.count)
    .put("level", b.level.name).putNullable("expiresOn", b.expiresOn).putNullable("openedOn", b.openedOn)
    .putNullable("frozenOn", b.frozenOn).put("addedOn", b.addedOn).put("updatedAt", b.updatedAt).put("deleted", b.deleted)

  fun batchFrom(o: JSONObject) = BatchEntity(
    id = o.getString("id"), productId = o.getString("productId"), locationId = o.getString("locationId"),
    count = o.getInt("count"), level = runCatching { Level.valueOf(o.getString("level")) }.getOrDefault(Level.FULL),
    expiresOn = o.optLongOrNull("expiresOn"), openedOn = o.optLongOrNull("openedOn"), frozenOn = o.optLongOrNull("frozenOn"),
    addedOn = o.optLong("addedOn"), updatedAt = o.optLong("updatedAt"), deleted = o.optBoolean("deleted"),
  )

  fun listItem(i: ListItemEntity): JSONObject = JSONObject()
    .put("id", i.id).put("name", i.name).putNullable("productId", i.productId).put("qty", i.qty).put("note", i.note)
    .put("category", i.category).put("checked", i.checked).put("createdAt", i.createdAt)
    .put("updatedAt", i.updatedAt).put("deleted", i.deleted)

  fun listItemFrom(o: JSONObject) = ListItemEntity(
    id = o.getString("id"), name = o.getString("name"), productId = o.optStringOrNull("productId"),
    qty = o.optInt("qty", 1), note = o.optString("note", ""), category = o.optString("category", "other"),
    checked = o.optBoolean("checked"), createdAt = o.optLong("createdAt"), updatedAt = o.optLong("updatedAt"),
    deleted = o.optBoolean("deleted"),
  )

  fun <T> array(items: List<T>, f: (T) -> JSONObject): JSONArray = JSONArray().also { a -> items.forEach { a.put(f(it)) } }

  fun <T> list(a: JSONArray?, f: (JSONObject) -> T): List<T> =
    if (a == null) emptyList() else (0 until a.length()).map { f(a.getJSONObject(it)) }
}

/**
 * Collects how rows looked before an action. A row the action creates is recorded as deleted, so
 * putting every recorded row back undoes the whole action. Only the first state of a row counts.
 */
class UndoRecord {
  private val batches = LinkedHashMap<String, BatchEntity>()
  private val listItems = LinkedHashMap<String, ListItemEntity>()
  private val products = LinkedHashMap<String, ProductEntity>()
  private val barcodes = LinkedHashMap<String, BarcodeEntity>()

  fun before(b: BatchEntity) { batches.putIfAbsent(b.id, b) }
  fun created(b: BatchEntity) { batches.putIfAbsent(b.id, b.copy(deleted = true)) }
  fun before(i: ListItemEntity) { listItems.putIfAbsent(i.id, i) }
  fun created(i: ListItemEntity) { listItems.putIfAbsent(i.id, i.copy(deleted = true)) }
  fun before(p: ProductEntity) { products.putIfAbsent(p.id, p) }
  fun created(p: ProductEntity) { products.putIfAbsent(p.id, p.copy(deleted = true)) }
  fun before(b: BarcodeEntity) { barcodes.putIfAbsent(b.code, b) }

  val isEmpty: Boolean get() = batches.isEmpty() && listItems.isEmpty() && products.isEmpty() && barcodes.isEmpty()

  fun toJson(): String = JSONObject()
    .put("batches", Json.array(batches.values.toList(), Json::batch))
    .put("listItems", Json.array(listItems.values.toList(), Json::listItem))
    .put("products", Json.array(products.values.toList(), Json::product))
    .put("barcodes", Json.array(barcodes.values.toList(), Json::barcode))
    .toString()

  data class Parsed(
    val batches: List<BatchEntity>,
    val listItems: List<ListItemEntity>,
    val products: List<ProductEntity>,
    /** Barcodes as they were; only merging items moves them. Older history entries have none. */
    val barcodes: List<BarcodeEntity> = emptyList(),
  )

  companion object {
    fun parse(json: String): Parsed {
      val o = JSONObject(json)
      return Parsed(
        Json.list(o.optJSONArray("batches"), Json::batchFrom),
        Json.list(o.optJSONArray("listItems"), Json::listItemFrom),
        Json.list(o.optJSONArray("products"), Json::productFrom),
        Json.list(o.optJSONArray("barcodes"), Json::barcodeFrom),
      )
    }
  }
}
