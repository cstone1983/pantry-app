package io.github.cstone1983.pantry.data

import androidx.room.withTransaction
import io.github.cstone1983.pantry.domain.Barcodes
import io.github.cstone1983.pantry.domain.Categories
import io.github.cstone1983.pantry.domain.Csv
import io.github.cstone1983.pantry.domain.Dates
import io.github.cstone1983.pantry.domain.EventType
import io.github.cstone1983.pantry.domain.ExpiryChoice
import io.github.cstone1983.pantry.domain.ExpiryRules
import io.github.cstone1983.pantry.domain.Level
import io.github.cstone1983.pantry.domain.LocationKind
import io.github.cstone1983.pantry.domain.QuickPicks
import io.github.cstone1983.pantry.domain.Restock
import java.time.Clock
import org.json.JSONObject

/** What an action did, for the message under the screen and its Undo button. */
data class ActionResult(
  val message: String,
  /** The history entry that Undo takes back, if the action changed anything. */
  val eventId: Long? = null,
  val productId: String? = null,
  /** The item is now out of stock. */
  val ranOut: Boolean = false,
  /** The item was put on the shopping list by its minimum or staples flag. */
  val addedToList: Boolean = false,
)

/** A picture to fetch: from its known address, or by looking up one of its barcodes. */
data class PictureJob(val productId: String, val url: String?, val codes: List<String>)

/** One line of the review step after shopping: where a bought item goes and how many. */
data class PutAwayLine(
  val listItemId: String,
  val name: String,
  val productId: String?,
  val category: String,
  val count: Int,
  val locationId: String,
  val expiry: ExpiryChoice = ExpiryChoice.Suggested,
  /** Take it off the list without adding stock (things that aren't tracked). */
  val skip: Boolean = false,
)

/**
 * Every change to the data goes through here, inside one database transaction, with an entry in
 * the activity history that can be undone. The UI only reads from the DAO's flows.
 */
class PantryRepository(val db: PantryDatabase, private val clock: Clock = Clock.systemDefaultZone()) {
  val dao: PantryDao = db.dao()

  private fun now(): Long = clock.millis()
  fun today(): Long = Dates.today(clock)

  // ---- Setup ----

  /** Puts in the three usual places the first time the app runs. */
  suspend fun seedIfEmpty() = db.withTransaction {
    if (dao.allLocations().isEmpty()) {
      val t = now()
      dao.upsertLocation(LocationEntity(name = "Pantry", kind = LocationKind.PANTRY, sortOrder = 0, updatedAt = t))
      dao.upsertLocation(LocationEntity(name = "Fridge", kind = LocationKind.FRIDGE, sortOrder = 1, updatedAt = t))
      dao.upsertLocation(LocationEntity(name = "Freezer", kind = LocationKind.FREEZER, sortOrder = 2, updatedAt = t))
    }
  }

  // ---- Locations ----

  suspend fun saveLocation(l: LocationEntity) = dao.upsertLocation(l.copy(name = l.name.trim(), updatedAt = now()))

  /**
   * Adds a place at the end unless one by that name is already there. Returns whether it was
   * added. Used for places an update brings in, so an existing one is never doubled.
   */
  suspend fun addPlaceIfMissing(name: String, kind: LocationKind): Boolean = db.withTransaction {
    val places = dao.locations()
    if (places.any { it.name.trim().equals(name.trim(), true) }) return@withTransaction false
    val order = (places.maxOfOrNull { it.sortOrder } ?: -1) + 1
    dao.upsertLocation(LocationEntity(name = name.trim(), kind = kind, sortOrder = order, updatedAt = now()))
    true
  }

  /** Moves a place one step up (or down) in the order the app lists places. */
  suspend fun movePlace(id: String, up: Boolean) = db.withTransaction {
    val places = dao.locations().toMutableList()
    val i = places.indexOfFirst { it.id == id }
    val j = if (up) i - 1 else i + 1
    if (i < 0 || j !in places.indices) return@withTransaction
    places.add(j, places.removeAt(i))
    val t = now()
    places.forEachIndexed { n, l -> if (l.sortOrder != n) dao.upsertLocation(l.copy(sortOrder = n, updatedAt = t)) }
  }

  /** Removes a place. Refused while stock is still in it, so nothing gets lost. */
  suspend fun deleteLocation(id: String): String? = db.withTransaction {
    if (dao.batches().any { it.locationId == id }) return@withTransaction "Move or use up what's in it first."
    if (dao.locations().size <= 1) return@withTransaction "Keep at least one place."
    dao.location(id)?.let { dao.upsertLocation(it.copy(deleted = true, updatedAt = now())) }
    null
  }

  // ---- Products and barcodes ----

  suspend fun productForBarcode(raw: String): ProductEntity? {
    val code = Barcodes.normalize(raw) ?: return null
    val b = dao.barcode(code) ?: return null
    return dao.product(b.productId)?.takeIf { !it.deleted }
  }

  /** Makes a new item, or returns the one that already has this name. */
  suspend fun createProduct(
    name: String,
    category: String = QuickPicks.categoryFor(name) ?: "other",
    brand: String? = null,
    size: String? = null,
    barcode: String? = null,
  ): ProductEntity = db.withTransaction {
    val clean = name.trim()
    require(clean.isNotEmpty()) { "Name is empty" }
    val p = dao.productByName(clean) ?: ProductEntity(
      name = clean, brand = brand?.trim()?.ifEmpty { null }, size = size?.trim()?.ifEmpty { null },
      category = category, updatedAt = now(),
    ).also { dao.upsertProduct(it) }
    if (barcode != null) attachBarcode(barcode, p.id)
    p
  }

  /** Remembers that this barcode means this item; the person's choice wins over any earlier one. */
  suspend fun attachBarcode(raw: String, productId: String) {
    val code = Barcodes.normalize(raw) ?: return
    dao.upsertBarcode(BarcodeEntity(code = code, productId = productId, updatedAt = now()))
  }

  suspend fun detachBarcode(code: String) {
    dao.barcode(code)?.let { dao.upsertBarcode(it.copy(deleted = true, updatedAt = now())) }
  }

  /** Saves edits to an item (name, minimum, staple...), then checks whether it now belongs on the list. */
  suspend fun updateProduct(p: ProductEntity): ActionResult = db.withTransaction {
    val before = dao.product(p.id) ?: return@withTransaction ActionResult("Item not found")
    val undo = UndoRecord().apply { before(before) }
    // Pictures change only through setImage, so an edit made on an older copy can't undo one.
    dao.upsertProduct(
      p.copy(
        name = p.name.trim().ifEmpty { before.name }, updatedAt = now(),
        imageFile = before.imageFile, imageSource = before.imageSource, imageUrl = before.imageUrl,
      ),
    )
    val listed = restockProduct(p.id, undo)
    val id = event(EventType.EDITED, "Edited ${p.name}", p.id, undo)
    ActionResult("Saved ${p.name}", id, p.id, addedToList = listed)
  }

  /** Removes an item and everything of it in stock. Can be undone. */
  suspend fun deleteProduct(productId: String): ActionResult = db.withTransaction {
    val p = dao.product(productId) ?: return@withTransaction ActionResult("Item not found")
    val undo = UndoRecord().apply { before(p) }
    dao.batchesFor(productId).forEach { undo.before(it); dao.upsertBatch(it.copy(deleted = true, updatedAt = now())) }
    dao.upsertProduct(p.copy(deleted = true, updatedAt = now()))
    val id = event(EventType.DELETED, "Deleted ${p.name}", productId, undo)
    ActionResult("Deleted ${p.name}", id, productId)
  }

  /**
   * Makes two items one. [keepId] stays, named [name]: everything of [otherId] in stock moves to it
   * (each pile keeps its own place and dates, so the counts add up), its barcodes all scan as the
   * kept item, and its shopping-list lines join the kept item's. The kept item's picture and
   * settings win; the other only fills what the kept one doesn't have. Can be undone.
   */
  suspend fun mergeProducts(keepId: String, otherId: String, name: String? = null): ActionResult = db.withTransaction {
    if (keepId == otherId) return@withTransaction ActionResult("That's the same item")
    val keep = dao.product(keepId)?.takeIf { !it.deleted } ?: return@withTransaction ActionResult("Item not found")
    val other = dao.product(otherId)?.takeIf { !it.deleted } ?: return@withTransaction ActionResult("Item not found")
    val finalName = name?.trim()?.ifEmpty { null } ?: keep.name
    val undo = UndoRecord().apply { before(keep); before(other) }
    val t = now()

    val moved = dao.batchesFor(otherId)
    moved.forEach { undo.before(it); dao.upsertBatch(it.copy(productId = keepId, updatedAt = t)) }
    val codes = dao.barcodesFor(otherId)
    codes.forEach { undo.before(it); dao.upsertBarcode(it.copy(productId = keepId, updatedAt = t)) }

    val lines = dao.listItems()
    lines.filter { it.productId == otherId }.forEach { line ->
      undo.before(line)
      val joinable = if (line.checked) null else lines.firstOrNull { it.productId == keepId && !it.checked }
      if (joinable != null) {
        undo.before(joinable)
        val cur = dao.listItem(joinable.id) ?: joinable
        dao.upsertListItem(
          cur.copy(
            qty = cur.qty + line.qty,
            note = listOf(cur.note, line.note).filter { it.isNotBlank() }.distinct().joinToString("; "),
            updatedAt = t,
          ),
        )
        dao.upsertListItem(line.copy(deleted = true, updatedAt = t))
      } else {
        dao.upsertListItem(line.copy(productId = keepId, name = finalName, updatedAt = t))
      }
    }
    lines.filter { it.productId == keepId && it.name != finalName }.forEach {
      val cur = dao.listItem(it.id) ?: it
      if (!cur.deleted) { undo.before(it); dao.upsertListItem(cur.copy(name = finalName, updatedAt = t)) }
    }

    // The other item's picture moves over only when the kept one has none and wasn't cleared on purpose.
    val takePicture = keep.imageFile == null && keep.imageSource != IMAGE_NONE && other.imageFile != null
    dao.upsertProduct(
      keep.copy(
        name = finalName,
        brand = keep.brand ?: other.brand,
        size = keep.size ?: other.size,
        category = if (keep.category == "other") other.category else keep.category,
        notes = listOf(keep.notes, other.notes).filter { it.isNotBlank() }.distinct().joinToString("\n"),
        minQty = maxOf(keep.minQty, other.minQty),
        staple = keep.staple || other.staple,
        neverExpires = keep.neverExpires && other.neverExpires,
        shelfLifeDays = keep.shelfLifeDays ?: other.shelfLifeDays,
        defaultLocationId = keep.defaultLocationId ?: other.defaultLocationId,
        imageFile = if (takePicture) other.imageFile else keep.imageFile,
        imageSource = if (takePicture) other.imageSource else keep.imageSource,
        imageUrl = keep.imageUrl ?: other.imageUrl,
        updatedAt = t,
      ),
    )
    // The other item's file now belongs to the kept one, so the removed row lets go of it.
    dao.upsertProduct(other.copy(deleted = true, imageFile = if (takePicture) null else other.imageFile, updatedAt = t))
    val stockMoved = moved.sumOf { it.count }
    val id = event(EventType.EDITED, "Merged ${other.name} into $finalName", keepId, undo)
    val parts = buildList {
      if (stockMoved > 0) add("$stockMoved in stock moved over")
      if (codes.isNotEmpty()) add(if (codes.size == 1) "its barcode now scans as $finalName" else "its ${codes.size} barcodes now scan as $finalName")
    }
    ActionResult("Merged ${other.name} into $finalName" + (if (parts.isEmpty()) "" else ": " + parts.joinToString(", ")), id, keepId)
  }

  // ---- Pictures ----

  /**
   * Sets or clears an item's picture. [imageUrl] null keeps the address it had. Pictures are not
   * part of undo (the file is replaced on disk), so this makes no history entry. Returns the file
   * it replaced, for the caller to delete.
   */
  suspend fun setImage(productId: String, imageFile: String?, imageSource: String?, imageUrl: String? = null): String? =
    db.withTransaction {
      val p = dao.product(productId) ?: return@withTransaction null
      dao.upsertProduct(p.copy(imageFile = imageFile, imageSource = imageSource, imageUrl = imageUrl ?: p.imageUrl, updatedAt = now()))
      p.imageFile?.takeIf { it != imageFile }
    }

  /**
   * Puts a downloaded copy of the item's known picture in place. Only the phone's own file
   * changes, so nothing goes to the household server. A copy that came from the server is
   * noted, so it isn't sent back up as a new photo.
   */
  suspend fun setLocalImageFile(productId: String, imageFile: String, fromUrl: String?): String? = db.withTransaction {
    val p = dao.product(productId) ?: return@withTransaction null
    dao.upsertProduct(p.copy(imageFile = imageFile))
    if (fromUrl != null && ServerPictures.isServerPath(fromUrl)) db.syncDao().put("img:$imageFile", fromUrl)
    p.imageFile?.takeIf { it != imageFile }
  }

  /** Records where the household server keeps this item's own photo, once it is uploaded. */
  suspend fun setUploadedImage(productId: String, imageFile: String, serverPath: String) = db.withTransaction {
    val p = dao.product(productId) ?: return@withTransaction
    db.syncDao().put("img:$imageFile", serverPath)
    if (p.imageFile == imageFile) dao.upsertProduct(p.copy(imageUrl = serverPath, updatedAt = now()))
  }

  /** Own photos on this phone that the household server doesn't have yet. */
  suspend fun photosToUpload(fileExists: (String) -> Boolean): List<Pair<String, String>> {
    val sync = db.syncDao()
    return dao.products().mapNotNull { p ->
      val file = p.imageFile ?: return@mapNotNull null
      if (p.imageSource != IMAGE_OWN || !fileExists(file)) return@mapNotNull null
      if (sync.get("img:$file") != null) null else p.id to file
    }
  }

  /**
   * Items that should get a picture from Open Food Facts: scanned items that never had one, and
   * Open Food Facts pictures whose file is gone (a restored backup, a new phone). Skips items
   * with their own photo and items whose picture was taken off by hand.
   */
  suspend fun picturesToFetch(fileExists: (String) -> Boolean): List<PictureJob> {
    val codes = dao.allBarcodes().filter { !it.deleted }.groupBy({ it.productId }, { it.code })
    return dao.products().mapNotNull { p ->
      val file = p.imageFile
      when {
        file != null && fileExists(file) -> null
        p.imageSource == IMAGE_NONE -> null
        // An own photo can only come back from the household server's copy.
        file != null && p.imageSource == IMAGE_OWN && !ServerPictures.isServerPath(p.imageUrl) -> null
        p.imageUrl != null -> PictureJob(p.id, p.imageUrl, emptyList())
        codes[p.id].isNullOrEmpty() -> null
        else -> PictureJob(p.id, null, codes.getValue(p.id))
      }
    }
  }

  // ---- Stock ----

  /** Where new stock of an item goes: its own place, else the usual place for its category. */
  suspend fun defaultLocationFor(p: ProductEntity): LocationEntity {
    val all = dao.locations()
    p.defaultLocationId?.let { id -> all.firstOrNull { it.id == id }?.let { return it } }
    val home = Categories.get(p.category).home
    return all.firstOrNull { it.kind == home }
      ?: all.firstOrNull { it.kind == LocationKind.PANTRY }
      ?: all.first()
  }

  suspend fun addStock(
    productId: String,
    locationId: String? = null,
    count: Int = 1,
    expiry: ExpiryChoice = ExpiryChoice.Suggested,
  ): ActionResult = db.withTransaction {
    val p = dao.product(productId) ?: return@withTransaction ActionResult("Item not found")
    val undo = UndoRecord()
    val (loc, expiresOn) = addStockInner(p, locationId, count, expiry, undo, rememberPlace = locationId != null)
    val id = event(EventType.ADDED, "Added ${count.coerceAtLeast(1)} × ${p.name} to ${loc.name}", p.id, undo)
    ActionResult("Added ${p.name} to ${loc.name}${expiresOn?.let { " · " + Dates.relative(it, today()) } ?: ""}", id, p.id)
  }

  private suspend fun addStockInner(
    product: ProductEntity,
    locationId: String?,
    count: Int,
    expiry: ExpiryChoice,
    undo: UndoRecord,
    rememberPlace: Boolean,
  ): Pair<LocationEntity, Long?> {
    val today = today()
    val loc = locationId?.let { dao.location(it)?.takeIf { l -> !l.deleted } } ?: defaultLocationFor(product)
    val cat = Categories.get(product.category)
    val expiresOn = ExpiryRules.resolve(expiry, cat, loc.kind, today, product.shelfLifeDays, product.neverExpires)
    val frozenOn = if (loc.kind == LocationKind.FREEZER) today else null

    // Learn from a date picked by hand, and from where it was put, so next time needs no input.
    var p = product
    if (expiry is ExpiryChoice.On) {
      ExpiryRules.learnedShelfLife(expiry.epochDay, today, loc.kind)?.let { p = p.copy(shelfLifeDays = it) }
    }
    if (rememberPlace) p = p.copy(defaultLocationId = loc.id)
    if (p != product) {
      undo.before(product)
      dao.upsertProduct(p.copy(updatedAt = now()))
    }

    val n = count.coerceAtLeast(1)
    // Same item, same place, same date, unopened: one pile, not many.
    val same = dao.batchesFor(p.id).firstOrNull {
      it.locationId == loc.id && it.expiresOn == expiresOn && it.openedOn == null && it.level == Level.FULL
    }
    if (same != null) {
      undo.before(same)
      dao.upsertBatch(same.copy(count = same.count + n, updatedAt = now()))
    } else {
      val b = BatchEntity(
        productId = p.id, locationId = loc.id, count = n, expiresOn = expiresOn,
        frozenOn = frozenOn, addedOn = today, updatedAt = now(),
      )
      undo.created(b)
      dao.upsertBatch(b)
    }
    return loc to expiresOn
  }

  /**
   * Takes [count] of an item out of stock as used (or thrown out when [tossed]). Opened packs go
   * first, then the soonest to expire. [batchId] picks one pile; [locationId] limits to a place.
   */
  suspend fun consume(
    productId: String,
    count: Int = 1,
    tossed: Boolean = false,
    batchId: String? = null,
    locationId: String? = null,
  ): ActionResult = db.withTransaction {
    val p = dao.product(productId) ?: return@withTransaction ActionResult("Item not found")
    val all = dao.batchesFor(productId)
    val pool = when {
      batchId != null -> all.filter { it.id == batchId }
      locationId != null -> all.filter { it.locationId == locationId }
      else -> all
    }.sortedWith(useOrder)
    if (pool.isEmpty()) {
      return@withTransaction ActionResult("No ${p.name} in stock", productId = p.id, ranOut = all.isEmpty())
    }
    val undo = UndoRecord()
    var left = count.coerceAtLeast(1)
    var taken = 0
    for (b in pool) {
      if (left == 0) break
      val take = minOf(left, b.count)
      undo.before(b)
      val remaining = b.count - take
      dao.upsertBatch(b.copy(count = remaining, deleted = remaining == 0, updatedAt = now()))
      left -= take
      taken += take
    }
    val ranOut = dao.batchesFor(productId).isEmpty()
    val listed = restockProduct(productId, undo)
    val verb = if (tossed) "Threw out" else "Used"
    val type = if (tossed) EventType.TOSSED else EventType.USED
    val id = event(type, "$verb $taken × ${p.name}", p.id, undo)
    val tail = when {
      listed -> " · added to list"
      ranOut -> " · none left"
      else -> ""
    }
    ActionResult("$verb ${p.name}$tail", id, p.id, ranOut = ranOut, addedToList = listed)
  }

  /** Marks one pack opened. Things that spoil once open get an earlier date. */
  suspend fun open(productId: String, batchId: String? = null): ActionResult = db.withTransaction {
    val p = dao.product(productId) ?: return@withTransaction ActionResult("Item not found")
    val b = dao.batchesFor(productId)
      .filter { batchId == null || it.id == batchId }
      .filter { it.openedOn == null }
      .sortedWith(useOrder)
      .firstOrNull() ?: return@withTransaction ActionResult(
        if (batchId == null) "No unopened ${p.name} in stock" else "${p.name} is already open", productId = p.id,
      )
    val undo = UndoRecord()
    openOne(p, b, undo)
    val id = event(EventType.OPENED, "Opened ${p.name}", p.id, undo)
    ActionResult("Opened ${p.name}", id, p.id)
  }

  /** Splits one pack off [b] (or uses [b] if it's the only one) and marks it opened. Returns the opened pile. */
  private suspend fun openOne(p: ProductEntity, b: BatchEntity, undo: UndoRecord): BatchEntity {
    val today = today()
    val expires = if (p.neverExpires) b.expiresOn else ExpiryRules.onOpened(b.expiresOn, Categories.get(p.category), today)
    undo.before(b)
    return if (b.count > 1) {
      dao.upsertBatch(b.copy(count = b.count - 1, updatedAt = now()))
      val opened = b.copy(id = newId(), count = 1, openedOn = today, expiresOn = expires, updatedAt = now())
      undo.created(opened)
      dao.upsertBatch(opened)
      opened
    } else {
      val opened = b.copy(openedOn = today, expiresOn = expires, updatedAt = now())
      dao.upsertBatch(opened)
      opened
    }
  }

  /** Full, half or low for the pack in use. Saying how much is left means it's open. */
  suspend fun setLevel(batchId: String, level: Level): ActionResult = db.withTransaction {
    val b = dao.batch(batchId)?.takeIf { !it.deleted } ?: return@withTransaction ActionResult("Not found")
    val p = dao.product(b.productId) ?: return@withTransaction ActionResult("Item not found")
    val undo = UndoRecord()
    val target = if (b.openedOn == null && level != Level.FULL) openOne(p, b, undo) else b.also { undo.before(it) }
    dao.upsertBatch(target.copy(level = level, updatedAt = now()))
    val listed = restockProduct(p.id, undo)
    val label = level.name.lowercase()
    val id = event(EventType.EDITED, "${p.name} marked $label", p.id, undo)
    ActionResult("${p.name}: $label${if (listed) " · added to list" else ""}", id, p.id, addedToList = listed)
  }

  /** Moves [count] (default all) of a pile to another place, with the freezer and thaw date rules. */
  suspend fun move(batchId: String, toLocationId: String, count: Int? = null): ActionResult = db.withTransaction {
    val b = dao.batch(batchId)?.takeIf { !it.deleted } ?: return@withTransaction ActionResult("Not found")
    val p = dao.product(b.productId) ?: return@withTransaction ActionResult("Item not found")
    val from = dao.location(b.locationId)
    val to = dao.location(toLocationId) ?: return@withTransaction ActionResult("Place not found")
    if (b.locationId == to.id) return@withTransaction ActionResult("${p.name} is already in ${to.name}")
    val n = (count ?: b.count).coerceIn(1, b.count)
    val m = ExpiryRules.onMoved(
      b.expiresOn, b.frozenOn, from?.kind ?: LocationKind.OTHER, to.kind,
      Categories.get(p.category), today(), p.neverExpires,
    )
    val undo = UndoRecord()
    undo.before(b)
    if (n < b.count) {
      dao.upsertBatch(b.copy(count = b.count - n, updatedAt = now()))
      val moved = b.copy(id = newId(), count = n, locationId = to.id, expiresOn = m.expiresOn, frozenOn = m.frozenOn, updatedAt = now())
      undo.created(moved)
      dao.upsertBatch(moved)
    } else {
      dao.upsertBatch(b.copy(locationId = to.id, expiresOn = m.expiresOn, frozenOn = m.frozenOn, updatedAt = now()))
    }
    val id = event(EventType.MOVED, "Moved $n × ${p.name} to ${to.name}", p.id, undo)
    val date = m.expiresOn?.let { " · " + Dates.relative(it, today()) } ?: ""
    ActionResult("Moved ${p.name} to ${to.name}$date", id, p.id)
  }

  /** Changes a pile's count or date by hand. A count of 0 removes it. */
  suspend fun editBatch(batchId: String, count: Int, expiresOn: Long?): ActionResult = db.withTransaction {
    val b = dao.batch(batchId)?.takeIf { !it.deleted } ?: return@withTransaction ActionResult("Not found")
    val p = dao.product(b.productId) ?: return@withTransaction ActionResult("Item not found")
    val undo = UndoRecord().apply { before(b) }
    val n = count.coerceAtLeast(0)
    dao.upsertBatch(b.copy(count = n, expiresOn = expiresOn, deleted = n == 0, updatedAt = now()))
    val listed = restockProduct(p.id, undo)
    val id = event(EventType.EDITED, "Edited ${p.name}", p.id, undo)
    ActionResult("Saved ${p.name}${if (listed) " · added to list" else ""}", id, p.id, addedToList = listed)
  }

  // ---- Shopping list ----

  /**
   * Adds to the list. If the item is already on it (not yet in the cart), the amounts add up
   * instead of making a second line.
   */
  suspend fun addToList(name: String, productId: String? = null, qty: Int = 1, note: String = ""): ActionResult =
    db.withTransaction {
      val product = productId?.let { dao.product(it) } ?: dao.productByName(name.trim())
      val clean = product?.name ?: name.trim()
      if (clean.isEmpty()) return@withTransaction ActionResult("Nothing to add")
      val undo = UndoRecord()
      val item = addToListInner(clean, product, qty, note, undo)
      val id = event(EventType.LIST_ADDED, "Added ${item.name} to the list", product?.id, undo)
      ActionResult("${item.name} is on the list", id, product?.id)
    }

  private suspend fun addToListInner(
    name: String,
    product: ProductEntity?,
    qty: Int,
    note: String,
    undo: UndoRecord,
  ): ListItemEntity {
    val open = dao.listItems().firstOrNull {
      !it.checked && (if (product != null) it.productId == product.id else it.productId == null && it.name.equals(name, true))
    }
    if (open != null) {
      undo.before(open)
      val merged = open.copy(
        qty = open.qty + qty.coerceAtLeast(1),
        note = listOf(open.note, note).filter { it.isNotBlank() }.distinct().joinToString("; "),
        updatedAt = now(),
      )
      dao.upsertListItem(merged)
      return merged
    }
    val item = ListItemEntity(
      name = name, productId = product?.id, qty = qty.coerceAtLeast(1), note = note.trim(),
      category = product?.category ?: QuickPicks.categoryFor(name) ?: "other",
      createdAt = now(), updatedAt = now(),
    )
    undo.created(item)
    dao.upsertListItem(item)
    return item
  }

  suspend fun setChecked(itemId: String, checked: Boolean) {
    dao.listItem(itemId)?.let { dao.upsertListItem(it.copy(checked = checked, updatedAt = now())) }
  }

  suspend fun updateListItem(item: ListItemEntity) {
    dao.upsertListItem(item.copy(name = item.name.trim(), qty = item.qty.coerceAtLeast(1), updatedAt = now()))
  }

  suspend fun removeFromList(itemId: String): ActionResult = db.withTransaction {
    val i = dao.listItem(itemId) ?: return@withTransaction ActionResult("Not found")
    val undo = UndoRecord().apply { before(i) }
    dao.upsertListItem(i.copy(deleted = true, updatedAt = now()))
    val id = event(EventType.LIST_EDITED, "Took ${i.name} off the list", i.productId, undo)
    ActionResult("Took ${i.name} off the list", id, i.productId)
  }

  /**
   * After shopping: every reviewed line goes into stock (creating the item if it's new, so it is
   * known next time) and comes off the list, all in one step that one Undo takes back.
   */
  suspend fun putAway(lines: List<PutAwayLine>): ActionResult = db.withTransaction {
    if (lines.isEmpty()) return@withTransaction ActionResult("Nothing to put away")
    val undo = UndoRecord()
    var stocked = 0
    for (line in lines) {
      val item = dao.listItem(line.listItemId)
      if (item != null && !item.deleted) {
        undo.before(item)
        dao.upsertListItem(item.copy(deleted = true, updatedAt = now()))
      }
      if (line.skip || line.count <= 0) continue
      val product = line.productId?.let { dao.product(it)?.takeIf { p -> !p.deleted } }
        ?: dao.productByName(line.name.trim())
        ?: ProductEntity(name = line.name.trim(), category = line.category, updatedAt = now()).also {
          undo.created(it)
          dao.upsertProduct(it)
        }
      addStockInner(product, line.locationId, line.count, line.expiry, undo, rememberPlace = true)
      stocked += line.count
    }
    val n = lines.size
    val id = event(EventType.PUT_AWAY, "Put away $n item${if (n == 1) "" else "s"} from the list", null, undo)
    ActionResult("Put away $stocked into stock", id)
  }

  /**
   * One scan while putting the shopping away: one into stock at its usual place and date, and one
   * off its line on the list (the line goes when it reaches zero). Something that wasn't on the
   * list just goes into stock. One Undo takes back both.
   */
  suspend fun putAwayScan(productId: String, count: Int = 1, locationId: String? = null, expiry: ExpiryChoice = ExpiryChoice.Suggested): ActionResult =
    db.withTransaction {
      val p = dao.product(productId)?.takeIf { !it.deleted } ?: return@withTransaction ActionResult("Item not found")
      val n = count.coerceAtLeast(1)
      val undo = UndoRecord()
      val (loc, expiresOn) = addStockInner(p, locationId, n, expiry, undo, rememberPlace = locationId != null)
      // Ticked lines (already in the cart) first, then open ones; matched by item, else by name.
      val line = dao.listItems()
        .filter { it.productId == p.id || (it.productId == null && it.name.equals(p.name, true)) }
        .sortedBy { if (it.checked) 0 else 1 }
        .firstOrNull()
      val listNote = if (line == null) {
        "wasn't on the list"
      } else {
        undo.before(line)
        val left = line.qty - n
        dao.upsertListItem(line.copy(qty = left.coerceAtLeast(1), deleted = left <= 0, updatedAt = now()))
        if (left <= 0) "off the list" else "$left still on the list"
      }
      val id = event(EventType.PUT_AWAY, "Put away $n × ${p.name} in ${loc.name}", p.id, undo)
      val date = expiresOn?.let { " · " + Dates.relative(it, today()) } ?: ""
      ActionResult("Put ${p.name} in ${loc.name}$date · $listNote", id, p.id)
    }

  /** Takes several lines off the list at once, with one Undo (what's left after shopping). */
  suspend fun clearFromList(itemIds: List<String>): ActionResult = db.withTransaction {
    val undo = UndoRecord()
    var n = 0
    for (itemId in itemIds) {
      val i = dao.listItem(itemId)?.takeIf { !it.deleted } ?: continue
      undo.before(i)
      dao.upsertListItem(i.copy(deleted = true, updatedAt = now()))
      n++
    }
    if (n == 0) return@withTransaction ActionResult("Nothing to take off")
    val what = "$n item${if (n == 1) "" else "s"}"
    val id = event(EventType.LIST_EDITED, "Took $what off the list", null, undo)
    ActionResult("Took $what off the list", id)
  }

  /** Puts every item that is below its minimum (or a staple that ran out) on the list. */
  suspend fun restockAll(): ActionResult = db.withTransaction {
    val undo = UndoRecord()
    val added = dao.products().count { restockProduct(it.id, undo) }
    if (added == 0) return@withTransaction ActionResult("Nothing is below its minimum")
    val id = event(EventType.LIST_ADDED, "Added $added low item${if (added == 1) "" else "s"} to the list", null, undo)
    ActionResult("Added $added low item${if (added == 1) "" else "s"} to the list", id)
  }

  /** Adds one item to the list if it's short and not already on it. True when it was added. */
  private suspend fun restockProduct(productId: String, undo: UndoRecord): Boolean {
    val p = dao.product(productId)?.takeIf { !it.deleted } ?: return false
    val effective = Restock.effectiveCount(dao.batchesFor(productId).map { it.count to it.level })
    val needed = Restock.needed(p.minQty, p.staple, effective)
    if (needed <= 0) return false
    if (dao.listItems().any { it.productId == productId && !it.checked }) return false
    addToListInner(p.name, p, needed, "", undo)
    return true
  }

  // ---- History and undo ----

  private suspend fun event(type: EventType, summary: String, productId: String?, undo: UndoRecord): Long =
    dao.insertEvent(
      EventEntity(at = now(), type = type.name, summary = summary, productId = productId, undo = if (undo.isEmpty) null else undo.toJson()),
    )

  /** Takes back the given action, or the latest one that can be undone. */
  suspend fun undo(eventId: Long? = null): ActionResult = db.withTransaction {
    val e = (eventId?.let { dao.event(it) } ?: dao.lastUndoable())
      ?.takeIf { !it.undone && it.undo != null }
      ?: return@withTransaction ActionResult("Nothing to undo")
    val parsed = UndoRecord.parse(e.undo!!)
    parsed.products.forEach { old ->
      // Keep the picture it has now: the old one's file may be deleted already.
      val cur = dao.product(old.id)
      val restored = if (cur == null) old else old.copy(imageFile = cur.imageFile, imageSource = cur.imageSource, imageUrl = cur.imageUrl)
      dao.upsertProduct(restored.copy(updatedAt = now()))
    }
    parsed.batches.forEach { dao.upsertBatch(it.copy(updatedAt = now())) }
    parsed.listItems.forEach { dao.upsertListItem(it.copy(updatedAt = now())) }
    parsed.barcodes.forEach { dao.upsertBarcode(it.copy(updatedAt = now())) }
    dao.updateEvent(e.copy(undone = true))
    dao.insertEvent(EventEntity(at = now(), type = EventType.UNDO.name, summary = "Undid: ${e.summary}", productId = e.productId))
    ActionResult("Undid: ${e.summary}")
  }

  // ---- Backup ----

  /** Everything, as one JSON file, so the phone-only data can be saved somewhere safe. */
  suspend fun exportBackup(): String = db.withTransaction {
    JSONObject()
      .put("app", "pantry").put("version", 1).put("exportedAt", now())
      .put("locations", Json.array(dao.allLocations(), Json::location))
      .put("products", Json.array(dao.allProducts(), Json::product))
      .put("barcodes", Json.array(dao.allBarcodes(), Json::barcode))
      .put("batches", Json.array(dao.allBatches(), Json::batch))
      .put("listItems", Json.array(dao.allListItems(), Json::listItem))
      .toString(2)
  }

  /** Replaces everything with a backup. Fails without changing anything if the file isn't one. */
  suspend fun importBackup(text: String): ActionResult {
    val o = runCatching { JSONObject(text) }.getOrNull()
    if (o == null || o.optString("app") != "pantry") return ActionResult("That file isn't a pantry backup")
    val locations = Json.list(o.optJSONArray("locations"), Json::locationFrom)
    val products = Json.list(o.optJSONArray("products"), Json::productFrom)
    val barcodes = Json.list(o.optJSONArray("barcodes"), Json::barcodeFrom)
    val batches = Json.list(o.optJSONArray("batches"), Json::batchFrom)
    val list = Json.list(o.optJSONArray("listItems"), Json::listItemFrom)
    if (locations.none { !it.deleted }) return ActionResult("That backup has no places in it")
    db.withTransaction {
      dao.clearBatches(); dao.clearListItems(); dao.clearBarcodes(); dao.clearProducts(); dao.clearLocations(); dao.clearEvents()
      locations.forEach { dao.upsertLocation(it) }
      products.forEach { dao.upsertProduct(it) }
      barcodes.forEach { dao.upsertBarcode(it) }
      batches.forEach { dao.upsertBatch(it) }
      list.forEach { dao.upsertListItem(it) }
      dao.insertEvent(EventEntity(at = now(), type = EventType.IMPORTED.name, summary = "Restored a backup"))
    }
    return ActionResult("Restored ${products.count { !it.deleted }} items from the backup")
  }

  /** What's in stock, as a spreadsheet file. */
  suspend fun exportCsv(): String {
    val products = dao.allProducts().associateBy { it.id }
    val places = dao.allLocations().associateBy { it.id }
    val rows = dao.batches().mapNotNull { b ->
      val p = products[b.productId]?.takeIf { !it.deleted } ?: return@mapNotNull null
      listOf(
        p.name, p.brand, Categories.get(p.category).label, places[b.locationId]?.name, b.count.toString(),
        b.level.name.lowercase(), b.expiresOn?.let { java.time.LocalDate.ofEpochDay(it).toString() },
        b.openedOn?.let { java.time.LocalDate.ofEpochDay(it).toString() },
        java.time.LocalDate.ofEpochDay(b.addedOn).toString(),
      )
    }.sortedBy { it[0]?.lowercase() }
    return Csv.write(listOf("item", "brand", "category", "place", "count", "level", "expires", "opened", "added"), rows)
  }

  companion object {
    /** Opened first, then soonest to expire (no date last), then oldest. */
    val useOrder: Comparator<BatchEntity> = compareBy<BatchEntity> { if (it.openedOn != null) 0 else 1 }
      .thenBy { it.expiresOn ?: Long.MAX_VALUE }
      .thenBy { it.addedOn }
  }
}
