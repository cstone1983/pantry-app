package io.github.cstone1983.pantry.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.cstone1983.pantry.PantryApp
import io.github.cstone1983.pantry.data.ActionResult
import io.github.cstone1983.pantry.data.BarcodeEntity
import io.github.cstone1983.pantry.data.BatchEntity
import io.github.cstone1983.pantry.data.EventEntity
import io.github.cstone1983.pantry.data.IMAGE_NONE
import io.github.cstone1983.pantry.data.IMAGE_OPEN_FOOD_FACTS
import io.github.cstone1983.pantry.data.IMAGE_OWN
import io.github.cstone1983.pantry.data.ListItemEntity
import io.github.cstone1983.pantry.data.LocationEntity
import io.github.cstone1983.pantry.data.ProductEntity
import io.github.cstone1983.pantry.data.PutAwayLine
import io.github.cstone1983.pantry.domain.Barcodes
import io.github.cstone1983.pantry.domain.ExpiryChoice
import io.github.cstone1983.pantry.domain.Level
import io.github.cstone1983.pantry.domain.LookupResult
import io.github.cstone1983.pantry.domain.ScanMode
import io.github.cstone1983.pantry.domain.ScanModes
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class BatchRow(val batch: BatchEntity, val product: ProductEntity, val location: LocationEntity?)

data class StockRow(val product: ProductEntity, val batches: List<BatchRow>) {
  val total: Int get() = batches.sumOf { it.batch.count }
  val nextExpiry: Long? get() = batches.mapNotNull { it.batch.expiresOn }.minOrNull()
}

data class UiState(
  val loaded: Boolean = false,
  val today: Long = 0,
  val locations: List<LocationEntity> = emptyList(),
  val products: List<ProductEntity> = emptyList(),
  val batches: List<BatchRow> = emptyList(),
  val list: List<ListItemEntity> = emptyList(),
  val events: List<EventEntity> = emptyList(),
  val barcodes: Map<String, List<String>> = emptyMap(),
) {
  val stock: List<StockRow> by lazy {
    val byProduct = batches.groupBy { it.product.id }
    products.map { StockRow(it, byProduct[it.id].orEmpty()) }
  }

  fun product(id: String?): ProductEntity? = products.firstOrNull { it.id == id }
}

/** A message under the screen, with Undo or "Add to list" when that makes sense. */
data class UiMessage(val text: String, val undoEventId: Long? = null, val addToListProductId: String? = null)

/** An unknown barcode waiting to be named. */
data class NewItemState(
  val code: String,
  val mode: ScanMode,
  val lookingUp: Boolean = true,
  val found: LookupResult? = null,
  /** A picture waiting to be saved with the item: Open Food Facts' photo or one just taken. */
  val picture: File? = null,
  val pictureIsOwn: Boolean = false,
  val fetchingPicture: Boolean = false,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
  private val pantry = app as PantryApp
  val repo = pantry.repository
  val settings = pantry.settings
  val images = pantry.images

  private data class Raw(
    val locations: List<LocationEntity>,
    val products: List<ProductEntity>,
    val batches: List<BatchEntity>,
    val list: List<ListItemEntity>,
  )

  val state: StateFlow<UiState> = combine(
    combine(repo.dao.observeLocations(), repo.dao.observeProducts(), repo.dao.observeBatches(), repo.dao.observeList()) { a, b, c, d -> Raw(a, b, c, d) },
    repo.dao.observeEvents(),
    repo.dao.observeBarcodes(),
  ) { raw, events, codes: List<BarcodeEntity> ->
    val products = raw.products.associateBy { it.id }
    val places = raw.locations.associateBy { it.id }
    UiState(
      loaded = true,
      today = repo.today(),
      locations = raw.locations,
      products = raw.products,
      batches = raw.batches.mapNotNull { b -> products[b.productId]?.let { BatchRow(b, it, places[b.locationId]) } },
      list = raw.list,
      events = events,
      barcodes = codes.groupBy({ it.productId }, { it.code }),
    )
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UiState())

  private val messageChannel = Channel<UiMessage>(Channel.BUFFERED)
  val messages = messageChannel.receiveAsFlow()

  private val _newItem = MutableStateFlow<NewItemState?>(null)
  val newItem: StateFlow<NewItemState?> = _newItem.asStateFlow()

  /** Which items are fetching a picture right now, so their page can show it's working. */
  private val _fetchingPictures = MutableStateFlow<Set<String>>(emptySet())
  val fetchingPictures: StateFlow<Set<String>> = _fetchingPictures.asStateFlow()

  /** Progress of "Get missing pictures" in settings: null when it isn't running. */
  private val _bulkPictures = MutableStateFlow<String?>(null)
  val bulkPictures: StateFlow<String?> = _bulkPictures.asStateFlow()
  private var bulkJob: Job? = null

  private val _scanMode = MutableStateFlow(settings.scanMode)
  val scanMode: StateFlow<ScanMode> = _scanMode.asStateFlow()
  private var lastScanActivity = System.currentTimeMillis()

  init {
    viewModelScope.launch {
      repo.seedIfEmpty()
      repo.restockAll()
    }
  }

  fun say(text: String) {
    messageChannel.trySend(UiMessage(text))
  }

  private fun act(block: suspend () -> ActionResult) {
    viewModelScope.launch {
      val r = runCatching { block() }.getOrElse { ActionResult("Something went wrong: ${it.message}") }
      report(r)
    }
  }

  private fun report(r: ActionResult) {
    val offerList = r.ranOut && !r.addedToList && r.productId != null &&
      state.value.list.none { it.productId == r.productId && !it.checked }
    messageChannel.trySend(UiMessage(r.text(), r.eventId, if (offerList) r.productId else null))
  }

  private fun ActionResult.text() = message

  // ---- Stock ----

  fun addNew(name: String, category: String, locationId: String, count: Int, expiry: ExpiryChoice, barcode: String? = null) = act {
    val p = repo.createProduct(name, category, barcode = barcode)
    repo.addStock(p.id, locationId, count, expiry)
  }

  fun addStock(productId: String, locationId: String?, count: Int = 1, expiry: ExpiryChoice = ExpiryChoice.Suggested) =
    act { repo.addStock(productId, locationId, count, expiry) }

  fun use(productId: String, batchId: String? = null, count: Int = 1) = act { repo.consume(productId, count, batchId = batchId) }
  fun toss(productId: String, batchId: String? = null, count: Int = 1) = act { repo.consume(productId, count, tossed = true, batchId = batchId) }
  fun open(productId: String, batchId: String? = null) = act { repo.open(productId, batchId) }
  fun setLevel(batchId: String, level: Level) = act { repo.setLevel(batchId, level) }
  fun move(batchId: String, toLocationId: String, count: Int? = null) = act { repo.move(batchId, toLocationId, count) }
  fun editBatch(batchId: String, count: Int, expiresOn: Long?) = act { repo.editBatch(batchId, count, expiresOn) }
  fun updateProduct(p: ProductEntity) = act { repo.updateProduct(p) }
  fun deleteProduct(productId: String) = act { repo.deleteProduct(productId) }
  fun detachBarcode(code: String) = viewModelScope.launch { repo.detachBarcode(code) }
  fun undo(eventId: Long? = null) = act { repo.undo(eventId) }

  // ---- List ----

  fun addToList(name: String, productId: String? = null, qty: Int = 1, note: String = "") =
    act { repo.addToList(name, productId, qty, note) }

  fun addProductToList(productId: String) {
    val p = state.value.product(productId) ?: return
    addToList(p.name, p.id)
  }

  fun setChecked(itemId: String, checked: Boolean) = viewModelScope.launch { repo.setChecked(itemId, checked) }
  fun updateListItem(item: ListItemEntity) = viewModelScope.launch { repo.updateListItem(item) }
  fun removeFromList(itemId: String) = act { repo.removeFromList(itemId) }
  fun putAway(lines: List<PutAwayLine>) = act { repo.putAway(lines) }
  fun restockAll() = act { repo.restockAll() }

  // ---- Places ----

  fun saveLocation(l: LocationEntity) = viewModelScope.launch { repo.saveLocation(l) }
  fun deleteLocation(id: String) = viewModelScope.launch { repo.deleteLocation(id)?.let { say(it) } }

  // ---- Scanning ----

  fun setScanMode(mode: ScanMode) {
    _scanMode.value = mode
    settings.scanMode = mode
    lastScanActivity = System.currentTimeMillis()
  }

  /** Called for each new code the camera (or the type-in box) reads. */
  fun onScanned(raw: String) {
    val code = Barcodes.normalize(raw) ?: return
    if (_newItem.value != null) return
    val now = System.currentTimeMillis()
    val mode = ScanModes.effective(_scanMode.value, lastScanActivity, now)
    if (mode != _scanMode.value) {
      _scanMode.value = mode
      settings.scanMode = mode
    }
    lastScanActivity = now
    viewModelScope.launch {
      val p = repo.productForBarcode(code)
      if (p != null) {
        actOn(p, mode)
      } else {
        _newItem.value = NewItemState(code, mode)
        val found = runCatching { pantry.lookup.lookup(code) }.getOrNull()
        val url = found?.imageUrl
        _newItem.value = _newItem.value?.takeIf { it.code == code }?.copy(lookingUp = false, found = found, fetchingPicture = url != null)
        if (url != null) {
          val file = images.download(url)
          val now = _newItem.value
          if (now != null && now.code == code && !now.pictureIsOwn) {
            _newItem.value = now.copy(picture = file ?: now.picture, fetchingPicture = false)
          } else {
            file?.delete()
          }
        }
      }
    }
  }

  private suspend fun actOn(p: ProductEntity, mode: ScanMode) {
    val r = runCatching {
      when (mode) {
        ScanMode.ADD -> repo.addStock(p.id)
        ScanMode.USE -> repo.consume(p.id)
        ScanMode.OPEN -> repo.open(p.id)
        ScanMode.TOSS -> repo.consume(p.id, tossed = true)
        ScanMode.LIST -> repo.addToList(p.name, p.id)
      }
    }.getOrElse { ActionResult("Something went wrong: ${it.message}") }
    report(r)
  }

  /** A photo taken (or picked) in the new-barcode dialog, used instead of Open Food Facts' one. */
  fun setNewItemPhoto(uri: Uri) {
    val code = _newItem.value?.code ?: return
    viewModelScope.launch {
      val file = images.importUri(getApplication<Application>().contentResolver, uri)
      images.clearCaptures()
      if (file == null) {
        say("Couldn't read that picture")
        return@launch
      }
      val now = _newItem.value
      if (now == null || now.code != code) {
        file.delete()
        return@launch
      }
      if (now.picture != file) now.picture?.delete()
      _newItem.value = now.copy(picture = file, pictureIsOwn = true, fetchingPicture = false)
    }
  }

  /**
   * Gives a newly named (or newly linked) item the dialog's picture, unless it already has one of
   * its own. Remembers Open Food Facts' address too, so the photo can be fetched again later.
   */
  private suspend fun attachPicture(p: ProductEntity, pending: NewItemState) {
    val url = pending.found?.imageUrl
    val file = pending.picture
    val hasOwn = p.imageFile != null && images.exists(p.imageFile)
    if ((hasOwn || p.imageSource == IMAGE_NONE) && !pending.pictureIsOwn) {
      file?.delete()
      if (url != null && p.imageUrl == null) repo.setImage(p.id, p.imageFile, p.imageSource, url)
      return
    }
    val name = file?.let { images.adopt(it, p.id) }
    when {
      name != null -> {
        val old = repo.setImage(p.id, name, if (pending.pictureIsOwn) IMAGE_OWN else IMAGE_OPEN_FOOD_FACTS, url)
        images.delete(old)
      }
      // The photo didn't come in time (or failed): fetch it now, in the background.
      url != null -> {
        repo.setImage(p.id, p.imageFile, p.imageSource, url)
        fetchPictureFrom(p.id, url)
      }
    }
  }

  /** Names a new barcode and then does what the scan mode says. */
  fun saveNewItem(name: String, category: String, locationId: String, count: Int, expiry: ExpiryChoice) {
    val pending = _newItem.value ?: return
    _newItem.value = null
    viewModelScope.launch {
      val found = pending.found
      val p = repo.createProduct(name, category, brand = found?.brand, size = found?.size, barcode = pending.code)
      runCatching { attachPicture(p, pending) }
      val r = when (pending.mode) {
        ScanMode.ADD -> repo.addStock(p.id, locationId, count, expiry)
        ScanMode.LIST -> repo.addToList(p.name, p.id, count)
        else -> ActionResult("Saved ${p.name}. It isn't in stock yet.", productId = p.id, ranOut = true)
      }
      report(r)
    }
  }

  /** The new barcode is another code for an item the app already knows. */
  fun linkNewItem(productId: String) {
    val pending = _newItem.value ?: return
    _newItem.value = null
    viewModelScope.launch {
      repo.attachBarcode(pending.code, productId)
      val p = repo.dao.product(productId) ?: return@launch
      // Only fill a gap: an item that has a picture keeps it.
      if (p.imageFile == null && p.imageSource != IMAGE_NONE) runCatching { attachPicture(p, pending) } else pending.picture?.delete()
      actOn(p, pending.mode)
    }
  }

  fun dismissNewItem() {
    val pending = _newItem.value
    _newItem.value = null
    pending?.picture?.delete()
    viewModelScope.launch { images.clearCaptures() }
  }

  // ---- Pictures ----

  /** Puts a photo from the camera or the phone's pictures on an item, replacing what it had. */
  fun setOwnPhoto(productId: String, uri: Uri) = viewModelScope.launch {
    val file = images.importUri(getApplication<Application>().contentResolver, uri)
    images.clearCaptures()
    val name = file?.let { images.adopt(it, productId) }
    if (name == null) {
      file?.delete()
      say("Couldn't read that picture")
      return@launch
    }
    val old = repo.setImage(productId, name, IMAGE_OWN)
    images.delete(old)
    say("Picture saved")
  }

  /** Takes the picture off; the app won't fetch one by itself again for this item. */
  fun removePicture(productId: String) = viewModelScope.launch {
    val old = repo.setImage(productId, null, IMAGE_NONE)
    images.delete(old)
    say("Picture removed")
  }

  /** Gets the item's photo from Open Food Facts: its known address, else a lookup of its barcodes. */
  fun fetchPicture(productId: String) = viewModelScope.launch {
    val ok = fetchPictureNow(productId)
    say(if (ok) "Picture from Open Food Facts saved" else "Open Food Facts has no picture of this item")
  }

  private fun fetchPictureFrom(productId: String, url: String) = viewModelScope.launch {
    fetchPictureNow(productId, url)
  }

  private suspend fun fetchPictureNow(productId: String, knownUrl: String? = null, codes: List<String>? = null): Boolean {
    if (productId in _fetchingPictures.value) return false
    _fetchingPictures.value = _fetchingPictures.value + productId
    try {
      val p = repo.dao.product(productId) ?: return false
      val candidates = buildList {
        knownUrl?.let { add(it) }
        p.imageUrl?.let { add(it) }
      }.distinct()
      for (url in candidates) if (savePicture(productId, url)) return true
      for (code in codes ?: repo.dao.barcodesFor(productId).map { it.code }) {
        val url = runCatching { pantry.lookup.lookupOpenFoodFacts(code) }.getOrNull()?.imageUrl ?: continue
        if (url !in candidates && savePicture(productId, url)) return true
      }
      return false
    } finally {
      _fetchingPictures.value = _fetchingPictures.value - productId
    }
  }

  private suspend fun savePicture(productId: String, url: String): Boolean {
    val temp = images.download(url) ?: return false
    val name = images.adopt(temp, productId) ?: return false.also { temp.delete() }
    val old = repo.setImage(productId, name, IMAGE_OPEN_FOOD_FACTS, url)
    images.delete(old)
    return true
  }

  /** Fetches pictures for scanned items that have none, a few seconds apart to go easy on the site. */
  fun fetchMissingPictures() {
    if (bulkJob?.isActive == true) return
    bulkJob = viewModelScope.launch {
      try {
        val jobs = repo.picturesToFetch { images.exists(it) }
        if (jobs.isEmpty()) {
          say("Every scanned item already has a picture")
          return@launch
        }
        var got = 0
        jobs.forEachIndexed { i, job ->
          _bulkPictures.value = "Getting pictures: ${i + 1} of ${jobs.size}"
          if (fetchPictureNow(job.productId, job.url, job.codes)) got++
          delay(700)
        }
        say("Got $got picture${if (got == 1) "" else "s"} for ${jobs.size} item${if (jobs.size == 1) "" else "s"}")
      } finally {
        _bulkPictures.value = null
      }
    }
  }

  // ---- Backup ----

  suspend fun exportBackup(): String = repo.exportBackup()
  suspend fun exportCsv(): String = repo.exportCsv()
  fun importBackup(text: String) = act { repo.importBackup(text) }
}
