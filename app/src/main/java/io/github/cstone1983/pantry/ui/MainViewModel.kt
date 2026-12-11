package io.github.cstone1983.pantry.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.cstone1983.pantry.PantryApp
import io.github.cstone1983.pantry.data.ActionResult
import io.github.cstone1983.pantry.data.BarcodeEntity
import io.github.cstone1983.pantry.data.BatchEntity
import io.github.cstone1983.pantry.data.EventEntity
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
import kotlinx.coroutines.channels.Channel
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
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
  private val pantry = app as PantryApp
  val repo = pantry.repository
  val settings = pantry.settings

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
        _newItem.value = _newItem.value?.takeIf { it.code == code }?.copy(lookingUp = false, found = found)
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

  /** Names a new barcode and then does what the scan mode says. */
  fun saveNewItem(name: String, category: String, locationId: String, count: Int, expiry: ExpiryChoice) {
    val pending = _newItem.value ?: return
    _newItem.value = null
    viewModelScope.launch {
      val found = pending.found
      val p = repo.createProduct(name, category, brand = found?.brand, size = found?.size, barcode = pending.code)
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
      actOn(p, pending.mode)
    }
  }

  fun dismissNewItem() {
    _newItem.value = null
  }

  // ---- Backup ----

  suspend fun exportBackup(): String = repo.exportBackup()
  suspend fun exportCsv(): String = repo.exportCsv()
  fun importBackup(text: String) = act { repo.importBackup(text) }
}
