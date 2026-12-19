package io.github.cstone1983.pantry.sync

import androidx.room.InvalidationTracker
import io.github.cstone1983.pantry.data.ImageStore
import io.github.cstone1983.pantry.data.PantryDatabase
import io.github.cstone1983.pantry.data.PantryRepository
import io.github.cstone1983.pantry.domain.Barcodes
import io.github.cstone1983.pantry.domain.ClaudeAnswer
import io.github.cstone1983.pantry.domain.Household
import io.github.cstone1983.pantry.domain.LookupParser
import io.github.cstone1983.pantry.domain.LookupResult
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** What the settings screen shows about the household server. */
data class SyncStatus(
  val signedIn: Boolean = false,
  /** Who the server says is signed in, once it has answered. */
  val user: String? = null,
  /** This phone's pantry is kept on the server. */
  val joined: Boolean = false,
  val running: Boolean = false,
  val lastSyncedAt: Long? = null,
  /** Why the last try didn't work, in plain words; null when it did. */
  val problem: String? = null,
  /** The live line is open: changes from other phones arrive within a second or two. */
  val live: Boolean = false,
  /** This phone and the server both have a pantry, so the owner picks which to keep. */
  val needsChoice: Boolean = false,
)

/**
 * Runs syncing for the whole app: a second after each change, when the app comes to the front,
 * live while it is on screen (the server says when another phone changed something), and on
 * request. Once signed in, a phone that isn't backed up yet starts by itself (see [connectIfNeeded]).
 * Also sends this phone's own photos up and fetches pictures changed elsewhere.
 */
class SyncManager(
  private val db: PantryDatabase,
  private val repo: PantryRepository,
  private val images: ImageStore,
  val auth: AuthManager,
  serverUrl: () -> String,
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  val client = ServerClient(serverUrl, { auth.accessToken() })
  val engine = SyncEngine(db, client)
  private val runLock = Mutex()
  private val connectLock = Mutex()
  private var pending: Job? = null
  @Volatile private var foreground = false
  private val link = LiveLink(
    scope,
    listen = { onEvent -> client.listen(onEvent) },
    myDevice = { engine.deviceId() },
    onChanged = { delayMs -> requestSync(delayMs) },
    onLive = { on -> _status.update { it.copy(live = on) } },
  )

  private val _status = MutableStateFlow(SyncStatus(signedIn = auth.signedIn.value))
  val status: StateFlow<SyncStatus> = _status.asStateFlow()

  /** Starts watching for changes. Call once. */
  fun start() {
    images.serverFetch = { path -> if (auth.signedIn.value) client.image(path) else null }
    db.invalidationTracker.addObserver(object : InvalidationTracker.Observer(SyncTables.names.toTypedArray()) {
      override fun onInvalidated(tables: Set<String>) = requestSync()
    })
    scope.launch {
      auth.signedIn.collect { on ->
        _status.update { it.copy(signedIn = on, user = if (on) it.user else null) }
        updateLive()
      }
    }
    scope.launch {
      _status.update { it.copy(joined = engine.isJoined()) }
      updateLive()
      requestSync(0)
      connectIfNeeded()
    }
  }

  /** The app came on screen (true) or left it (false). The live line is open only while on screen. */
  fun setForeground(on: Boolean) {
    foreground = on
    updateLive()
    if (on) scope.launch { connectIfNeeded() }
  }

  private fun updateLive() {
    val s = _status.value
    if (foreground && s.signedIn && s.joined) link.start() else link.stop()
  }

  /**
   * Starts backing up by itself when signed in and this phone isn't yet: an empty server takes
   * this phone's pantry; an empty phone (new or reset) takes the server's. When both have one,
   * nothing is replaced and Settings asks. Returns a line to show, or null when nothing was done.
   */
  suspend fun connectIfNeeded(): String? {
    if (!auth.signedIn.value || engine.isJoined()) return null
    if (!connectLock.tryLock()) return null
    try {
      if (engine.isJoined()) return null
      val counts = serverCounts()
      if (counts == null) {
        _status.update { it.copy(problem = "Couldn't reach the household server, so this phone isn't backed up yet") }
        return null
      }
      val phoneHas = repo.dao.products().isNotEmpty() || repo.dao.listItems().isNotEmpty()
      return when (JoinPlan.decide(counts.values.any { it > 0 }, phoneHas)) {
        JoinPlan.SEND -> moveToServer()
        JoinPlan.TAKE -> useHouseholdPantry()
        JoinPlan.ASK -> {
          _status.update { it.copy(needsChoice = true, problem = null) }
          null
        }
      }
    } finally {
      connectLock.unlock()
    }
  }

  /** Syncs soon. Several changes close together make one sync. */
  fun requestSync(delayMs: Long = 1000) {
    if (!auth.signedIn.value) return
    pending?.cancel()
    pending = scope.launch {
      delay(delayMs)
      if (engine.isJoined()) runCatching { syncNow() }
    }
  }

  /** Syncs now. Returns null when it worked, else why not. */
  suspend fun syncNow(): String? = runLock.withLock {
    if (!engine.isJoined()) return@withLock "This phone isn't using the household server yet"
    _status.update { it.copy(running = true) }
    val problem = try {
      uploadPhotos()
      val report = engine.sync()
      afterSync(report)
      null
    } catch (e: Exception) {
      explain(e)
    }
    _status.update {
      it.copy(running = false, problem = problem, lastSyncedAt = if (problem == null) System.currentTimeMillis() else it.lastSyncedAt)
    }
    problem
  }

  /** Asks the server who is signed in, to show it. */
  suspend fun refreshUser(): String? = try {
    val name = client.me().optString("username").ifBlank { null }
    _status.update { it.copy(user = name, problem = null) }
    null
  } catch (e: Exception) {
    explain(e).also { p -> _status.update { it.copy(problem = p) } }
  }

  /** How many live rows the server has per table, or null when it can't be reached. */
  suspend fun serverCounts(): Map<String, Int>? = runCatching { engine.serverCounts() }.getOrNull()

  /**
   * First time with an empty server: sends this whole pantry up, then checks that the server
   * has as many places, items, codes, batches and list lines as the phone.
   */
  suspend fun moveToServer(): String = runLock.withLock {
    try {
      if (!engine.joinEmptyServer()) return@withLock "The household server already has a pantry. Use that one on this phone instead."
      _status.update { it.copy(joined = true, running = true, needsChoice = false) }
      updateLive()
      uploadPhotos()
      afterSync(engine.sync())
      val here = engine.localCounts()
      val there = engine.serverCounts()
      _status.update { it.copy(running = false, problem = null, lastSyncedAt = System.currentTimeMillis()) }
      if (here == there) "Your pantry is on the household server: ${here[SyncTables.PRODUCTS]} items, all checked."
      else "Sent, but the counts don't match yet (phone ${describe(here)}; server ${describe(there)}). Tap Sync now to try again."
    } catch (e: Exception) {
      val p = explain(e)
      _status.update { it.copy(running = false, problem = p) }
      "Couldn't move it: $p"
    }
  }

  /** Takes the household's pantry on this phone, in place of what is here. Back up first. */
  suspend fun useHouseholdPantry(): String = runLock.withLock {
    try {
      _status.update { it.copy(running = true) }
      val report = engine.replaceWithServer()
      afterSync(report)
      _status.update {
        it.copy(joined = true, running = false, problem = null, needsChoice = false, lastSyncedAt = System.currentTimeMillis())
      }
      updateLive()
      "This phone now uses the household pantry: ${engine.localCounts()[SyncTables.PRODUCTS]} items."
    } catch (e: Exception) {
      val p = explain(e)
      _status.update { it.copy(running = false, problem = p) }
      "Couldn't get the household pantry: $p. Nothing on this phone changed."
    }
  }

  /** Stops using the server on this phone. What is on the phone stays. */
  suspend fun signOut() = runLock.withLock {
    pending?.cancel()
    link.stop()
    auth.signOut()
    _status.update { SyncStatus().copy(joined = engine.isJoined()) }
  }

  fun onSignedIn() {
    link.reset()
    scope.launch {
      refreshUser()
      updateLive()
      requestSync(0)
      connectIfNeeded()
    }
  }

  /** The server's answer for a barcode. Throws when the server can't be used, so the phone asks by itself. */
  suspend fun lookup(code: String): LookupResult? {
    if (!auth.signedIn.value) throw NotSignedIn()
    val forms = Barcodes.lookupForms(code).filter { it.length in 6..14 && it.all(Char::isDigit) }.take(3)
    if (forms.isEmpty()) throw IOException("Not a barcode the server looks up")
    for (form in forms) {
      LookupParser.parseServer(client.lookup(form))?.let { return it }
    }
    return null
  }

  /** The barcode as the server takes it: the first digits-only form, as [lookup] sends. */
  private fun serverForm(code: String): String {
    if (!auth.signedIn.value) throw NotSignedIn()
    return Barcodes.lookupForms(code).firstOrNull { it.length in 6..14 && it.all(Char::isDigit) }
      ?: throw IOException("Not a barcode the server looks up")
  }

  /** Asks Claude what this barcode is. Throws when the server or Claude can't be used. */
  suspend fun identifyByBarcode(code: String): ClaudeAnswer =
    LookupParser.parseClaude(client.identifyBarcode(serverForm(code))) ?: throw IOException("The server's answer wasn't readable")

  /** Sends a photo of the front for Claude to read. Throws when the server or Claude can't be used. */
  suspend fun identifyByPhoto(code: String, photo: File): ClaudeAnswer =
    LookupParser.parseClaude(client.identifyPhoto(serverForm(code), photo)) ?: throw IOException("The server's answer wasn't readable")

  /** Sends a photo of something with no barcode for Claude to name. Throws when the server or Claude can't be used. */
  suspend fun identifyItemPhoto(photo: File): ClaudeAnswer {
    if (!auth.signedIn.value) throw NotSignedIn()
    return LookupParser.parseClaude(client.identifyItem(photo)) ?: throw IOException("The server's answer wasn't readable")
  }

  /** Tells the server the owner kept Claude's answer (as they fixed it), so it knows the barcode next time. */
  suspend fun acceptIdentified(code: String, answer: ClaudeAnswer, name: String, brand: String?, size: String?, category: String) {
    val body = JSONObject()
      .put("name", name)
      .put("brand", brand.orEmpty())
      .put("size", size.orEmpty())
      .put("category", category)
      .put("source", answer.source)
    answer.image?.let { body.put("image", it) }
    answer.foundAt?.let { body.put("found_at", it) }
    client.acceptIdentified(serverForm(code), body)
  }

  /** The family group, or a plain reason it couldn't be read. */
  suspend fun household(): Result<Household> = runCatching { Household.parse(client.household()) }

  suspend fun addMember(username: String, name: String): Result<Household> =
    runCatching { Household.parse(client.addMember(username.trim(), name.trim())) }

  /** The people on the sign-in server, for the owner's picker. */
  suspend fun people(): Result<List<Household.Person>> = runCatching { Household.parsePeople(client.people()) }

  suspend fun removeMember(username: String): Result<Household> =
    runCatching { Household.parse(client.removeMember(username)) }

  private suspend fun uploadPhotos() {
    for ((productId, file) in repo.photosToUpload { images.exists(it) }) {
      val f = images.file(file) ?: continue
      val path = client.uploadImage(f)
      repo.setUploadedImage(productId, file, path)
    }
  }

  private suspend fun afterSync(report: SyncReport) {
    report.filesToDelete.forEach { images.delete(it) }
    for (id in report.picturesToFetch) {
      val p = repo.dao.product(id) ?: continue
      val url = p.imageUrl ?: continue
      val temp = images.download(url) ?: continue
      val name = images.adopt(temp, id) ?: continue.also { temp.delete() }
      images.delete(repo.setLocalImageFile(id, name, url))
    }
  }

  private fun describe(counts: Map<String, Int>) =
    "${counts[SyncTables.PRODUCTS]} items, ${counts[SyncTables.BATCHES]} batches, ${counts[SyncTables.LIST_ITEMS]} list lines"

  /** A failed server call in plain words. */
  fun problemText(e: Throwable): String = if (e is Exception) explain(e) else "Something went wrong"

  private fun explain(e: Exception): String = when (e) {
    is NotSignedIn -> "Sign in to the household server"
    is ServerError -> when (e.status) {
      401 -> "Sign in again"
      403 -> "This account isn't allowed on the household server"
      else -> e.message ?: "The household server had a problem"
    }
    is IOException -> "Couldn't reach the household server"
    else -> e.message ?: "Something went wrong"
  }
}
