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
import io.github.cstone1983.pantry.domain.Categories
import io.github.cstone1983.pantry.domain.ClaudeAnswer
import io.github.cstone1983.pantry.domain.ExpiryChoice
import io.github.cstone1983.pantry.domain.Household
import io.github.cstone1983.pantry.domain.ItemMatch
import io.github.cstone1983.pantry.domain.Level
import io.github.cstone1983.pantry.domain.LocationKind
import io.github.cstone1983.pantry.domain.LookupResult
import io.github.cstone1983.pantry.domain.NewItemAction
import io.github.cstone1983.pantry.domain.ScanMode
import io.github.cstone1983.pantry.domain.ScanModes
import io.github.cstone1983.pantry.domain.TextSize
import io.github.cstone1983.pantry.domain.ThemeChoice
import io.github.cstone1983.pantry.sync.ServerError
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

/** The family group page: what the server last said, and whether a call is running. */
data class FamilyState(val household: Household? = null, val busy: Boolean = false, val problem: String? = null)

/** The add-someone picker: people on the sign-in server, or why they couldn't be listed. */
data class PeopleState(val loading: Boolean = false, val people: List<Household.Person>? = null, val problem: String? = null)

/** The design choices from Settings. */
data class Look(val theme: ThemeChoice = ThemeChoice.SYSTEM, val textSize: TextSize = TextSize.STANDARD)

/** A message under the screen, with Undo or "Add to list" when that makes sense. */
data class UiMessage(val text: String, val undoEventId: Long? = null, val addToListProductId: String? = null)

/** Where asking Claude about a new barcode stands. */
enum class ClaudeStep {
  /** Not asked: the item was found elsewhere, or Claude can't be reached from this phone. */
  OFF,
  ASKING_BARCODE,
  /** Claude didn't know the barcode: a photo of the front is next. */
  NEEDS_PHOTO,
  READING_PHOTO,
  /** Claude named it; the owner accepts, fixes or turns it down. */
  ANSWERED,
  /** The owner kept Claude's answer and can still change it before saving. */
  USED,
  /** Claude couldn't name it from the photo either. */
  NOT_KNOWN,
  TURNED_DOWN,
  FAILED,
}

/**
 * An unknown barcode waiting to be named, or (with [noBarcode]) a photo of something that has no
 * barcode at all, such as produce, bulk food or leftovers. Then [code] is empty.
 */
data class NewItemState(
  val code: String,
  val mode: ScanMode,
  val noBarcode: Boolean = false,
  val lookingUp: Boolean = true,
  val found: LookupResult? = null,
  /** Open Food Facts' photo, once downloaded. Kept even after taking one's own, to switch back. */
  val downloaded: File? = null,
  /** A photo just taken or picked. */
  val own: File? = null,
  /** Save [own] rather than [downloaded]. */
  val useOwn: Boolean = false,
  val fetchingPicture: Boolean = false,
  val claude: ClaudeStep = ClaudeStep.OFF,
  val claudeAnswer: ClaudeAnswer? = null,
  /** Why asking Claude didn't work, in plain words, when [claude] is FAILED. */
  val claudeProblem: String? = null,
) {
  /** The picture that will be saved with the item. */
  val picture: File? get() = if (useOwn && own != null) own else downloaded
  val pictureIsOwn: Boolean get() = useOwn && own != null
}

/** One scan on the Scan screen this session, newest first, with what it did. */
data class ScanEntry(
  val seq: Long,
  val productId: String?,
  val name: String,
  val imageFile: String?,
  val category: String?,
  /** The mode to repeat for "One more"; null when repeating makes no sense. */
  val mode: ScanMode?,
  val text: String,
  val eventId: Long?,
  /** The item ran out and isn't on the list: offer to add it. */
  val offerList: Boolean = false,
  val undone: Boolean = false,
)

/** Scan modes that a photo with no barcode can follow; the others ("use up", "opened", "thrown out") need an item already known. */
val NO_BARCODE_MODES = setOf(ScanMode.ADD, ScanMode.PUT_AWAY, ScanMode.LIST)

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

  /** Where Add and Put away scans go: a place id, or null for each item's usual place. */
  private val _scanPlace = MutableStateFlow(settings.scanPlaceId)
  val scanPlace: StateFlow<String?> = _scanPlace.asStateFlow()

  private val _look = MutableStateFlow(Look(settings.theme, settings.textSize))
  val look: StateFlow<Look> = _look.asStateFlow()
  private var onScanScreen = false

  /** A note on the Scan screen when the mode went back to "use up" by itself. */
  private val _modeNotice = MutableStateFlow<String?>(null)
  val modeNotice: StateFlow<String?> = _modeNotice.asStateFlow()

  /** What was scanned this session, newest first. */
  private val _scans = MutableStateFlow<List<ScanEntry>>(emptyList())
  val scans: StateFlow<List<ScanEntry>> = _scans.asStateFlow()
  private var scanSeq = 0L

  init {
    viewModelScope.launch {
      repo.seedIfEmpty()
      addPlacesOnce()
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

  /** Makes [otherId] part of [keepId], named [name]; see PantryRepository.mergeProducts. */
  fun mergeItems(keepId: String, otherId: String, name: String) = act { repo.mergeProducts(keepId, otherId, name) }

  /** Pairs marked "Not the same" on the duplicates page. */
  private val _notSame = MutableStateFlow(settings.notSamePairs)
  val notSame: StateFlow<Set<String>> = _notSame.asStateFlow()

  fun markNotSame(a: String, b: String) {
    val next = _notSame.value + ItemMatch.pairKey(a, b)
    settings.notSamePairs = next
    _notSame.value = next
  }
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
  fun clearFromList(itemIds: List<String>) = act { repo.clearFromList(itemIds) }
  fun restockAll() = act { repo.restockAll() }

  // ---- Places ----

  fun saveLocation(l: LocationEntity) = viewModelScope.launch { repo.saveLocation(l) }
  fun deleteLocation(id: String) = viewModelScope.launch {
    val problem = repo.deleteLocation(id)
    if (problem != null) say(problem) else if (_scanPlace.value == id) setScanPlace(null)
  }
  fun movePlace(id: String, up: Boolean) = viewModelScope.launch { repo.movePlace(id, up) }

  /** Places an update adds once (asked for by name); taking one out later keeps it out. */
  private suspend fun addPlacesOnce() {
    for ((name, kind) in PLACES_ADDED_ONCE) {
      if (settings.placeAdded(name)) continue
      runCatching { repo.addPlaceIfMissing(name, kind) }.onSuccess { settings.markPlaceAdded(name) }
    }
  }

  // ---- Look ----

  fun setTheme(t: ThemeChoice) {
    settings.theme = t
    _look.value = _look.value.copy(theme = t)
  }

  fun setTextSize(t: TextSize) {
    settings.textSize = t
    _look.value = _look.value.copy(textSize = t)
  }

  // ---- Scanning ----

  fun setScanMode(mode: ScanMode) {
    _scanMode.value = mode
    settings.scanMode = mode
    _modeNotice.value = null
  }

  fun setScanPlace(id: String?) {
    _scanPlace.value = id
    settings.scanPlaceId = id
  }

  /** The scan place, if it's still a place (it may have been removed, here or on another phone). */
  private fun scanPlaceNow(): String? = _scanPlace.value?.takeIf { id -> state.value.locations.any { it.id == id } }

  fun dismissModeNotice() {
    _modeNotice.value = null
  }

  /**
   * The Scan screen opened ([shown]) or was left. Coming back after a long time away puts the
   * mode back to "use up", with a note saying so; while the screen is open the mode never changes
   * by itself.
   */
  fun onScanScreen(shown: Boolean, now: Long = System.currentTimeMillis()) {
    if (shown) {
      if (onScanScreen) return
      onScanScreen = true
      val left = settings.scanLeftAt.takeIf { it > 0 }
      val mode = ScanModes.onReturn(_scanMode.value, left, now)
      if (mode != _scanMode.value) {
        val was = _scanMode.value
        _scanMode.value = mode
        settings.scanMode = mode
        // The place goes back to each item's usual one too, so a later Add doesn't land in the spice drawer.
        setScanPlace(null)
        _modeNotice.value = "Back to Use up after a while away (it was ${was.label})"
      }
      settings.scanLeftAt = 0
    } else {
      if (!onScanScreen) return
      onScanScreen = false
      settings.scanLeftAt = now
    }
  }

  private fun recordScan(r: ActionResult, p: ProductEntity?, mode: ScanMode?, fallbackName: String = "") {
    val offerList = r.ranOut && !r.addedToList && r.productId != null &&
      state.value.list.none { it.productId == r.productId && !it.checked }
    val entry = ScanEntry(
      seq = ++scanSeq, productId = p?.id ?: r.productId, name = p?.name ?: fallbackName, imageFile = p?.imageFile,
      category = p?.category, mode = mode.takeIf { r.eventId != null }, text = r.message, eventId = r.eventId,
      offerList = offerList,
    )
    _scans.value = (listOf(entry) + _scans.value).take(30)
  }

  /** Does the last scan's action once more, for a second pack of the same thing. */
  fun repeatScan(entry: ScanEntry) {
    val id = entry.productId ?: return
    val mode = entry.mode ?: return
    viewModelScope.launch {
      val p = repo.dao.product(id)?.takeIf { !it.deleted } ?: return@launch
      actOn(p, mode)
    }
  }

  /** Takes back one scan from the Scan screen's list. */
  fun undoScan(entry: ScanEntry) {
    val id = entry.eventId ?: return
    viewModelScope.launch {
      val r = runCatching { repo.undo(id) }.getOrElse { ActionResult("Something went wrong: ${it.message}") }
      _scans.value = _scans.value.map { if (it.seq == entry.seq) it.copy(undone = true, text = r.message) else it }
    }
  }

  /** Called for each new code the camera (or the type-in box) reads. */
  fun onScanned(raw: String) {
    val code = Barcodes.normalize(raw) ?: return
    if (_newItem.value != null) return
    val mode = _scanMode.value
    viewModelScope.launch {
      val p = repo.productForBarcode(code)
      if (p != null) {
        actOn(p, mode)
      } else {
        _newItem.value = NewItemState(code, mode)
        val found = runCatching { pantry.lookup.lookup(code) }.getOrNull()
        val url = found?.imageUrl
        val askClaude = found == null && pantry.sync.auth.signedIn.value
        _newItem.value = _newItem.value?.takeIf { it.code == code }?.copy(
          lookingUp = false, found = found, fetchingPicture = url != null,
          claude = if (askClaude) ClaudeStep.ASKING_BARCODE else ClaudeStep.OFF,
        )
        if (askClaude) askClaudeAboutBarcode(code)
        if (url != null) {
          val file = images.download(url)
          val now = _newItem.value
          if (now != null && now.code == code) {
            _newItem.value = now.copy(downloaded = file ?: now.downloaded, fetchingPicture = false)
          } else {
            file?.delete()
          }
        }
      }
    }
  }

  // ---- Claude, for barcodes no database knows ----

  /** Claude tries the barcode alone first; when it doesn't know it, the dialog asks for a photo. */
  private suspend fun askClaudeAboutBarcode(code: String) {
    val answer = runCatching { pantry.sync.identifyByBarcode(code) }
    val now = _newItem.value?.takeIf { it.code == code && it.claude == ClaudeStep.ASKING_BARCODE } ?: return
    val a = answer.getOrNull()
    _newItem.value = when {
      // Not set up, used up for today, or the server can't be reached: leave Claude out quietly.
      a == null -> now.copy(claude = ClaudeStep.OFF)
      a.known -> now.copy(claude = ClaudeStep.ANSWERED, claudeAnswer = a, fetchingPicture = a.image != null)
      else -> now.copy(claude = ClaudeStep.NEEDS_PHOTO)
    }
    // The product picture from the page Claude found the barcode on (the server's own copy).
    val picture = a?.takeIf { it.known }?.image ?: return
    val file = images.download(picture)
    val after = _newItem.value
    if (after != null && after.code == code && after.claudeAnswer == a) {
      _newItem.value = after.copy(downloaded = file ?: after.downloaded, fetchingPicture = false)
    } else {
      file?.delete()
    }
  }

  /**
   * A photo of the front, taken for Claude to read. It becomes the item's own picture too, and the
   * barcode is sent with it so the server can keep the answer for next time.
   */
  fun identifyFromPhoto(uri: Uri) {
    val code = _newItem.value?.code ?: return
    if (_newItem.value?.noBarcode == true && !pantry.sync.auth.signedIn.value) {
      // Not signed in: Claude can't be asked, so a new photo is only the item's picture.
      setNewItemPhoto(uri)
      return
    }
    viewModelScope.launch {
      val file = images.importUri(getApplication<Application>().contentResolver, uri)
      images.clearCaptures()
      if (file == null) {
        say("Couldn't read that picture")
        return@launch
      }
      val before = _newItem.value
      if (before == null || before.code != code) {
        file.delete()
        return@launch
      }
      if (before.own != file) before.own?.delete()
      _newItem.value = before.copy(own = file, useOwn = true, claude = ClaudeStep.READING_PHOTO, claudeAnswer = null, claudeProblem = null)
      askClaudeAboutPhoto(file)
    }
  }

  private fun claudeProblem(e: Throwable?): String = when {
    e is ServerError && e.status == 503 -> "Claude isn't available right now. Give it a name yourself."
    e is ServerError && e.status == 400 -> "Claude couldn't use that picture. Try another, or give it a name yourself."
    else -> "Couldn't reach Claude. Give it a name yourself."
  }

  /**
   * Something with no barcode: the photo just taken becomes the item's picture, and Claude (when
   * this phone is signed in to the household server) says what it is. Nothing saves until Save.
   * From the Scan screen it follows the scan mode where that adds something; anywhere else it adds to stock.
   */
  fun startNoBarcode(uri: Uri, mode: ScanMode = ScanMode.ADD) {
    if (_newItem.value != null) return
    val start = if (mode in NO_BARCODE_MODES) mode else ScanMode.ADD
    viewModelScope.launch {
      val file = images.importUri(getApplication<Application>().contentResolver, uri)
      images.clearCaptures()
      if (file == null) {
        say("Couldn't read that picture")
        return@launch
      }
      if (_newItem.value != null) {
        file.delete()
        return@launch
      }
      val askClaude = pantry.sync.auth.signedIn.value
      _newItem.value = NewItemState(
        code = "", mode = start, noBarcode = true, lookingUp = false, own = file, useOwn = true,
        claude = if (askClaude) ClaudeStep.READING_PHOTO else ClaudeStep.OFF,
      )
      if (askClaude) askClaudeAboutPhoto(file)
    }
  }

  /** Sends [file] to Claude for the dialog that's open now, and shows what came back. */
  private suspend fun askClaudeAboutPhoto(file: File) {
    val pending = _newItem.value ?: return
    val answer = runCatching {
      if (pending.noBarcode) pantry.sync.identifyItemPhoto(file) else pantry.sync.identifyByPhoto(pending.code, file)
    }
    val now = _newItem.value?.takeIf { it.code == pending.code && it.noBarcode == pending.noBarcode && it.own == file && it.claude == ClaudeStep.READING_PHOTO } ?: return
    val a = answer.getOrNull()
    _newItem.value = when {
      a == null -> now.copy(claude = ClaudeStep.FAILED, claudeProblem = claudeProblem(answer.exceptionOrNull()))
      a.known -> now.copy(claude = ClaudeStep.ANSWERED, claudeAnswer = a)
      else -> now.copy(claude = ClaudeStep.NOT_KNOWN, claudeAnswer = a)
    }
  }

  /** The owner keeps Claude's answer; it still waits for their Save, and they can change it first. */
  fun useClaudeAnswer() {
    val now = _newItem.value ?: return
    if (now.claude == ClaudeStep.ANSWERED && now.claudeAnswer != null) _newItem.value = now.copy(claude = ClaudeStep.USED)
  }

  /** Not it. A barcode guess leads on to a photo; after a photo, the owner names it. */
  fun turnDownClaudeAnswer() {
    val now = _newItem.value ?: return
    val fromPhoto = now.claudeAnswer?.fromPhoto == true
    // Claude is only asked when no lookup found the item, so a downloaded picture here came with its answer.
    val dropPicture = !fromPhoto && now.found == null && now.downloaded != null
    if (dropPicture) now.downloaded?.delete()
    _newItem.value = now.copy(
      claude = if (fromPhoto) ClaudeStep.TURNED_DOWN else ClaudeStep.NEEDS_PHOTO,
      claudeAnswer = null,
      downloaded = if (dropPicture) null else now.downloaded,
      fetchingPicture = if (!fromPhoto && now.found == null) false else now.fetchingPicture,
    )
  }

  /** After the owner saved an item with Claude's answer, the server remembers it for this barcode. */
  private fun rememberClaudeAnswer(code: String, answer: ClaudeAnswer, name: String, brand: String?, size: String?, category: String) {
    viewModelScope.launch {
      runCatching { pantry.sync.acceptIdentified(code, answer, name, brand, size, Categories.get(category).label) }
    }
  }

  private suspend fun actOn(p: ProductEntity, mode: ScanMode) {
    val r = runCatching {
      when (mode) {
        ScanMode.ADD -> repo.addStock(p.id, scanPlaceNow())
        ScanMode.USE -> repo.consume(p.id)
        ScanMode.PUT_AWAY -> repo.putAwayScan(p.id, locationId = scanPlaceNow())
        ScanMode.OPEN -> repo.open(p.id)
        ScanMode.TOSS -> repo.consume(p.id, tossed = true)
        ScanMode.LIST -> repo.addToList(p.name, p.id)
      }
    }.getOrElse { ActionResult("Something went wrong: ${it.message}") }
    recordScan(r, repo.dao.product(p.id) ?: p, mode)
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
      if (now.own != file) now.own?.delete()
      _newItem.value = now.copy(own = file, useOwn = true)
    }
  }

  /** In the new-barcode window: keep Open Food Facts' photo ([own] false) or the one just taken. */
  fun useOwnNewItemPhoto(own: Boolean) {
    val now = _newItem.value ?: return
    _newItem.value = now.copy(useOwn = own && now.own != null)
  }

  /**
   * Gives a newly named (or newly linked) item the dialog's picture, unless it already has one of
   * its own. Remembers Open Food Facts' address too, so the photo can be fetched again later.
   */
  private suspend fun attachPicture(p: ProductEntity, pending: NewItemState) {
    val url = pending.found?.imageUrl
    val file = pending.picture
    // The photo not chosen isn't needed.
    listOfNotNull(pending.downloaded, pending.own).filter { it != file }.forEach { it.delete() }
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

  /**
   * Names a new barcode, then puts it in stock, on the list, or nowhere yet, as picked. In "put
   * away" mode, going into stock also takes it off the list.
   */
  fun saveNewItem(
    name: String,
    category: String,
    locationId: String,
    count: Int,
    expiry: ExpiryChoice,
    action: NewItemAction = ScanModes.newItemAction(_newItem.value?.mode ?: ScanMode.ADD),
    /** Brand and size as shown when the owner kept Claude's answer; otherwise the lookup's. */
    brand: String? = null,
    size: String? = null,
    /** An item already saved that this is the same as: the barcode joins it instead of making a new one. */
    intoProductId: String? = null,
  ) {
    val pending = _newItem.value ?: return
    _newItem.value = null
    viewModelScope.launch {
      val r = runCatching {
        val found = pending.found
        val claude = pending.claudeAnswer?.takeIf { pending.claude == ClaudeStep.USED }
        val b = if (claude != null) brand?.trim()?.ifEmpty { null } else found?.brand
        val sz = if (claude != null) size?.trim()?.ifEmpty { null } else found?.size
        val into = intoProductId?.let { repo.dao.product(it) }?.takeIf { !it.deleted }
        val p = if (into != null) {
          if (!pending.noBarcode) repo.attachBarcode(pending.code, into.id)
          into
        } else {
          repo.createProduct(name, category, brand = b, size = sz, barcode = pending.code.takeUnless { pending.noBarcode })
        }
        if (claude != null && !pending.noBarcode) rememberClaudeAnswer(pending.code, claude, name, b, sz, category)
        if (into != null && (into.imageFile != null || into.imageSource == IMAGE_NONE)) {
          // The item already has its picture (or had it taken off): keep that one.
          pending.downloaded?.delete()
          pending.own?.delete()
        } else {
          runCatching { attachPicture(p, pending) }
        }
        val (result, mode) = when (action) {
          NewItemAction.STOCK ->
            if (pending.mode == ScanMode.PUT_AWAY) repo.putAwayScan(p.id, count, locationId, expiry) to ScanMode.PUT_AWAY
            else repo.addStock(p.id, locationId, count, expiry) to ScanMode.ADD
          NewItemAction.LIST -> repo.addToList(p.name, p.id, count) to ScanMode.LIST
          NewItemAction.SAVE -> ActionResult("Saved ${p.name}. It isn't in stock or on the list.", productId = p.id) to null
        }
        recordScan(result, repo.dao.product(p.id) ?: p, mode)
      }
      r.exceptionOrNull()?.let { say("Couldn't save it: ${it.message}") }
    }
  }

  /** The new barcode is another code for an item the app already knows. */
  fun linkNewItem(productId: String) {
    val pending = _newItem.value ?: return
    _newItem.value = null
    viewModelScope.launch {
      if (!pending.noBarcode) repo.attachBarcode(pending.code, productId)
      val p = repo.dao.product(productId) ?: return@launch
      // Only fill a gap: an item that has a picture keeps it.
      if (p.imageFile == null && p.imageSource != IMAGE_NONE) {
        runCatching { attachPicture(p, pending) }
      } else {
        pending.downloaded?.delete()
        pending.own?.delete()
      }
      actOn(p, pending.mode)
    }
  }

  fun dismissNewItem() {
    val pending = _newItem.value
    _newItem.value = null
    pending?.downloaded?.delete()
    pending?.own?.delete()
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
    say(if (ok) "Picture saved" else "No picture found for this item")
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
        val url = runCatching { pantry.lookup.lookupPicture(code) }.getOrNull() ?: continue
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
    val known = repo.dao.product(productId)?.imageUrl == url
    // The item's own known picture, fetched again for this phone: only the file is new.
    val old = if (known) repo.setLocalImageFile(productId, name, url) else repo.setImage(productId, name, IMAGE_OPEN_FOOD_FACTS, url)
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

  // ---- Household server ----

  val sync = pantry.sync
  val syncStatus = sync.status

  /** The sign-in screen, or null (with a message) when the sign-in server can't be reached. */
  suspend fun signInIntent(): android.content.Intent? = runCatching { sync.auth.signInIntent() }
    .onFailure { say("Couldn't reach the sign-in page. Check the connection and try again.") }
    .getOrNull()

  fun finishSignIn(data: android.content.Intent?) = viewModelScope.launch {
    val problem = sync.auth.finishSignIn(data)
    if (problem == null) {
      say("Signed in")
      sync.onSignedIn()
    } else {
      say("Not signed in: $problem")
    }
  }

  fun syncNow() = viewModelScope.launch { say(sync.syncNow() ?: "Up to date") }

  fun moveToServer() = viewModelScope.launch { say(sync.moveToServer()) }

  /** Starts backing up now, when it couldn't start by itself (the server didn't answer). */
  fun connectNow() = viewModelScope.launch { say(sync.connectIfNeeded() ?: sync.status.value.problem ?: "Backed up") }

  fun useHouseholdPantry() = viewModelScope.launch { say(sync.useHouseholdPantry()) }

  fun signOut() = viewModelScope.launch {
    sync.signOut()
    say("Signed out. Everything stays on this phone.")
  }

  // ---- Family group ----

  private val _family = MutableStateFlow(FamilyState())
  val family: StateFlow<FamilyState> = _family.asStateFlow()

  fun loadFamily() = familyCall { sync.household() }

  fun addFamilyMember(username: String, name: String) = familyCall(done = { "${name.ifBlank { username.trim() }} is in the family group" }) {
    sync.addMember(username, name)
  }

  private val _people = MutableStateFlow(PeopleState())
  val people: StateFlow<PeopleState> = _people.asStateFlow()

  /** Asks the server for the people on the sign-in server, each time the picker opens. */
  fun loadPeople() = viewModelScope.launch {
    _people.value = PeopleState(loading = true, people = _people.value.people)
    sync.people()
      .onSuccess { _people.value = PeopleState(people = it) }
      .onFailure { _people.value = PeopleState(problem = sync.problemText(it)) }
  }

  fun removeFamilyMember(username: String) = familyCall(done = { "$username is out of the family group" }) { sync.removeMember(username) }

  private fun familyCall(done: (() -> String)? = null, call: suspend () -> Result<Household>) = viewModelScope.launch {
    _family.value = _family.value.copy(busy = true)
    call()
      .onSuccess {
        _family.value = FamilyState(household = it)
        done?.let { d -> say(d()) }
      }
      .onFailure { _family.value = _family.value.copy(busy = false, problem = sync.problemText(it)) }
  }

  /** Whether the server already has a pantry: null when it can't be reached. */
  suspend fun serverHasPantry(): Boolean? = sync.serverCounts()?.values?.any { it > 0 }

  /** This phone has items of its own worth keeping (not just the three starting places). */
  suspend fun phoneHasItems(): Boolean = repo.dao.products().isNotEmpty() || repo.dao.listItems().isNotEmpty()

  // ---- Backup ----

  suspend fun exportBackup(): String = repo.exportBackup()
  suspend fun exportCsv(): String = repo.exportCsv()
  fun importBackup(text: String) = act { repo.importBackup(text) }
}

/** Places brought in by an update, added once if missing. */
private val PLACES_ADDED_ONCE = listOf("Spice drawer" to LocationKind.PANTRY)
