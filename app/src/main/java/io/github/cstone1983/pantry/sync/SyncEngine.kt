package io.github.cstone1983.pantry.sync

import androidx.room.withTransaction
import io.github.cstone1983.pantry.data.IMAGE_NONE
import io.github.cstone1983.pantry.data.PantryDatabase
import io.github.cstone1983.pantry.data.SyncShadowEntity
import io.github.cstone1983.pantry.data.put
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/** The household server's sync calls. [ServerClient] is the real one; tests use a fake. */
interface SyncApi {
  /**
   * Sends changes; each op is applied at most once per device. Returns `{applied, skipped, seq}`.
   * [pantry] is the pantry this phone holds, when it knows; the server refuses (409) when the
   * account now uses another one.
   */
  suspend fun push(device: String, ops: JSONArray, pantry: String?): JSONObject

  /**
   * Rows changed after [since]: `{records: [{table, id, fields, deleted, seq}], next, more, latest, pantry}`.
   * `pantry` names the pantry the signed-in account uses.
   */
  suspend fun pull(since: Long, limit: Int): JSONObject

  /** How many live rows each table has: `{locations: 3, ...}`. */
  suspend fun counts(): JSONObject
}

/** What one sync did. */
data class SyncReport(
  val sent: Int = 0,
  val received: Int = 0,
  /** The account now uses another pantry (added to or taken out of a family group), so this phone took that one in. */
  val pantryChanged: Boolean = false,
  /** Items whose picture changed elsewhere, to fetch for this phone. */
  val picturesToFetch: List<String> = emptyList(),
  /** Picture files that no item uses any more on this phone. */
  val filesToDelete: List<String> = emptyList(),
)

/**
 * Keeps this phone's rows and the household server's in step.
 *
 * Sending: each row is compared with its shadow (how the server last had it). New rows go whole;
 * changed fields go as "set", except counts, which go as "add" so two phones taking one each
 * leaves two fewer. A delete goes as "delete". The changes are saved in an outbox first and sent
 * with fixed ids, so sending again after a dropped connection never counts anything twice.
 *
 * Receiving: rows changed on the server since the last sync come back. A field this phone hasn't
 * changed takes the server's value; one it has changed keeps its own (and goes up next time); a
 * count keeps this phone's difference on top of the server's number.
 */
class SyncEngine(
  private val db: PantryDatabase,
  private val api: SyncApi,
  private val pageSize: Int = 1000,
  private val batchRows: Int = 400,
) {
  private val dao = db.dao()
  private val sync = db.syncDao()
  private val mutex = Mutex()

  suspend fun deviceId(): String = db.withTransaction {
    sync.get(DEVICE) ?: UUID.randomUUID().toString().also { sync.put(DEVICE, it) }
  }

  suspend fun isJoined(): Boolean = sync.get(JOINED) == "1"

  suspend fun lastSeq(): Long = sync.get(LAST_SEQ)?.toLongOrNull() ?: 0L

  /** Live rows per table on this phone, to compare with [SyncApi.counts]. */
  suspend fun localCounts(): Map<String, Int> = SyncTables.names.associateWith { t ->
    SyncTables.allLocalJson(dao, t).count { !it.optBoolean("deleted") }
  }

  /** Live rows per table on the server. */
  suspend fun serverCounts(): Map<String, Int> {
    val o = api.counts()
    return SyncTables.names.associateWith { o.optInt(it, 0) }
  }

  /**
   * Starts syncing with a server that has nothing yet: everything on this phone goes up as it
   * is. Refused (false) when the server already has a pantry.
   */
  suspend fun joinEmptyServer(): Boolean = mutex.withLock {
    if (serverCounts().values.any { it > 0 }) return@withLock false
    sync.put(JOINED, "1")
    true
  }

  /**
   * Swaps this phone's pantry for the household's. Everything is fetched first, so a dropped
   * connection leaves the phone as it was. The caller saves a backup before this.
   */
  suspend fun replaceWithServer(): SyncReport = mutex.withLock { replaceLocked() }

  private suspend fun replaceLocked(): SyncReport {
    val records = ArrayList<JSONObject>()
    var since = 0L
    var latest = 0L
    var pantry: String? = null
    while (true) {
      val page = api.pull(since, pageSize)
      val got = page.optJSONArray("records") ?: JSONArray()
      for (i in 0 until got.length()) records += got.getJSONObject(i)
      latest = maxOf(latest, page.optLong("latest"))
      if (pantry == null) pantry = page.optString("pantry").ifBlank { null }
      val next = page.optLong("next", since)
      if (!page.optBoolean("more") || next <= since) break
      since = next
    }
    val files = ArrayList<String>()
    val pictures = ArrayList<String>()
    db.withTransaction {
      dao.allProducts().mapNotNullTo(files) { it.imageFile }
      dao.clearBatches(); dao.clearListItems(); dao.clearBarcodes(); dao.clearProducts(); dao.clearLocations(); dao.clearEvents()
      sync.clearShadows()
      sync.clearPictureNotes()
      sync.remove(OUTBOX)
      for (r in records) {
        val table = r.optString("table")
        if (table !in SyncTables.names) continue
        val id = r.optString("id")
        if (id.isEmpty()) continue
        val fields = r.optJSONObject("fields") ?: JSONObject()
        val deleted = r.optBoolean("deleted")
        val ok = runCatching { SyncTables.write(dao, table, id, fields, deleted, null) }.isSuccess
        if (!ok) continue
        sync.upsertShadow(SyncShadowEntity(table, id, fields.toString(), deleted))
        if (table == SyncTables.PRODUCTS && !deleted && !fields.isNull("imageUrl") && fields.optString("imageSource") != IMAGE_NONE) {
          pictures += id
        }
      }
      sync.put(LAST_SEQ, latest.toString())
      sync.put(JOINED, "1")
      if (pantry != null) sync.put(PANTRY, pantry) else sync.remove(PANTRY)
    }
    return SyncReport(received = records.size, picturesToFetch = pictures, filesToDelete = files)
  }

  /** Sends this phone's changes, then takes in everyone else's. */
  suspend fun sync(): SyncReport = mutex.withLock {
    check(isJoined()) { "This phone isn't using the household server yet" }
    val device = deviceId()
    try {
      var sent = sendOutbox(device)
      // Send in parts so one request stays small; each part shrinks what is left.
      for (part in 0 until MAX_PARTS) {
        if (!prepareOutbox()) break
        sent += sendOutbox(device)
      }
      pull().copy(sent = sent)
    } catch (e: PantryChanged) {
      // This account now uses another pantry: start over with it. Its stock already moved on the
      // server, so only changes not yet sent from here are left behind.
      replaceLocked().copy(pantryChanged = true)
    }
  }

  /** The account now uses a pantry other than the one this phone holds. */
  private class PantryChanged : Exception()

  /** Works out what changed here into the outbox. False when nothing did. */
  private suspend fun prepareOutbox(): Boolean = db.withTransaction {
    val shadows = sync.shadows().associateBy { it.tbl to it.id }
    val ops = JSONArray()
    val newShadows = JSONArray()
    var rows = 0
    val seen = HashSet<Pair<String, String>>()
    outer@ for (table in SyncTables.names) {
      for (full in SyncTables.allLocalJson(dao, table)) {
        val row = SyncTables.toRow(table, full)
        seen += table to row.id
        val shadow = shadows[table to row.id]
        val changes = diff(table, row, shadow)
        if (changes.isEmpty()) continue
        changes.forEach { ops.put(it) }
        newShadows.put(shadowJson(table, row.id, row.fields, row.deleted))
        if (++rows >= batchRows) break@outer
      }
    }
    // Rows gone from this phone altogether (a restored backup): delete them on the server.
    if (rows < batchRows) for ((key, shadow) in shadows) {
      if (key in seen || shadow.deleted) continue
      ops.put(op(key.first, key.second, "delete"))
      newShadows.put(shadowJson(key.first, key.second, JSONObject(shadow.fields), true))
      if (++rows >= batchRows) break
    }
    if (ops.length() == 0) return@withTransaction false
    sync.put(OUTBOX, JSONObject().put("ops", ops).put("shadows", newShadows).toString())
    true
  }

  private fun diff(table: String, row: SyncRow, shadow: SyncShadowEntity?): List<JSONObject> {
    if (shadow == null) {
      return buildList {
        add(op(table, row.id, "set").put("fields", row.fields))
        if (row.deleted) add(op(table, row.id, "delete"))
      }
    }
    val before = runCatching { JSONObject(shadow.fields) }.getOrDefault(JSONObject())
    val set = JSONObject()
    val out = ArrayList<JSONObject>()
    for (k in row.fields.keys()) {
      val now = row.fields.opt(k)
      val was = if (before.has(k)) before.opt(k) else null
      if (SyncTables.same(now, was)) continue
      if (SyncTables.isAdditive(table, k) && now is Number && was is Number) {
        out += op(table, row.id, "add").put("field", k).put("by", now.toLong() - was.toLong())
      } else {
        set.put(k, now ?: JSONObject.NULL)
      }
    }
    if (set.length() > 0) out.add(0, op(table, row.id, "set").put("fields", set))
    if (row.deleted != shadow.deleted) out += op(table, row.id, if (row.deleted) "delete" else "undelete")
    return out
  }

  /** Sends the saved outbox, if any, and records the rows as the server now has them. */
  private suspend fun sendOutbox(device: String): Int {
    val saved = sync.get(OUTBOX) ?: return 0
    val box = runCatching { JSONObject(saved) }.getOrNull()
    if (box == null) {
      sync.remove(OUTBOX)
      return 0
    }
    val ops = box.optJSONArray("ops") ?: JSONArray()
    // Fixed op ids: a part that already went through is skipped by the server.
    var i = 0
    while (i < ops.length()) {
      val part = JSONArray()
      val end = minOf(ops.length(), i + MAX_OPS)
      for (j in i until end) part.put(ops.get(j))
      try {
        api.push(device, part, sync.get(PANTRY))
      } catch (e: ServerError) {
        if (e.status == 409) throw PantryChanged()
        throw e
      }
      i = end
    }
    val shadows = box.optJSONArray("shadows") ?: JSONArray()
    db.withTransaction {
      for (j in 0 until shadows.length()) {
        val s = shadows.getJSONObject(j)
        sync.upsertShadow(
          SyncShadowEntity(s.getString("tbl"), s.getString("id"), s.getJSONObject("fields").toString(), s.optBoolean("deleted")),
        )
      }
      sync.remove(OUTBOX)
    }
    return shadows.length()
  }

  private suspend fun pull(): SyncReport {
    var since = lastSeq()
    var received = 0
    val pictures = LinkedHashSet<String>()
    val files = ArrayList<String>()
    while (true) {
      val page = api.pull(since, pageSize)
      val pantry = page.optString("pantry").ifBlank { null }
      if (pantry != null) {
        val held = sync.get(PANTRY)
        if (held == null) sync.put(PANTRY, pantry) else if (held != pantry) throw PantryChanged()
      }
      val records = page.optJSONArray("records") ?: JSONArray()
      val next = page.optLong("next", since)
      db.withTransaction {
        for (i in 0 until records.length()) {
          val r = records.getJSONObject(i)
          if (merge(r, pictures, files)) received++
        }
        if (next > since) sync.put(LAST_SEQ, next.toString())
      }
      if (!page.optBoolean("more") || next <= since) break
      since = next
    }
    return SyncReport(received = received, picturesToFetch = pictures.toList(), filesToDelete = files)
  }

  /** Takes one server row in, keeping what this phone changed meanwhile. */
  private suspend fun merge(r: JSONObject, pictures: MutableSet<String>, files: MutableList<String>): Boolean {
    val table = r.optString("table")
    if (table !in SyncTables.names) return false
    val id = r.optString("id")
    if (id.isEmpty()) return false
    val server = r.optJSONObject("fields") ?: JSONObject()
    val serverDeleted = r.optBoolean("deleted")
    val localFull = SyncTables.localJson(dao, table, id)
    val shadow = sync.shadow(table, id)
    val before = shadow?.let { runCatching { JSONObject(it.fields) }.getOrNull() }

    val merged = JSONObject()
    for (k in server.keys()) merged.put(k, server.opt(k))
    var deleted = serverDeleted
    if (localFull != null) {
      val local = SyncTables.toRow(table, localFull)
      for (k in local.fields.keys()) {
        val mine = local.fields.opt(k)
        val unchangedHere = before != null && before.has(k) && SyncTables.same(mine, before.opt(k))
        if (unchangedHere) {
          if (!merged.has(k)) merged.put(k, mine)
          continue
        }
        val was = before?.opt(k)
        val theirs = server.opt(k)
        if (SyncTables.isAdditive(table, k) && mine is Number && was is Number && theirs is Number) {
          merged.put(k, theirs.toLong() + (mine.toLong() - was.toLong()))
        } else {
          merged.put(k, mine)
        }
      }
      if (shadow == null || local.deleted != shadow.deleted) deleted = local.deleted
    }

    val ok = runCatching { SyncTables.write(dao, table, id, merged, deleted, localFull) }.isSuccess
    if (!ok) return false
    sync.upsertShadow(SyncShadowEntity(table, id, server.toString(), serverDeleted))

    if (table == SyncTables.PRODUCTS) {
      val oldUrl = localFull?.optStringOrNull("imageUrl")
      val newUrl = merged.optStringOrNull("imageUrl")
      val file = localFull?.optStringOrNull("imageFile")
      if (merged.optStringOrNull("imageSource") == IMAGE_NONE) {
        if (file != null) {
          dao.product(id)?.let { dao.upsertProduct(it.copy(imageFile = null)) }
          files += file
        }
      } else if (!deleted && newUrl != null && (newUrl != oldUrl || file == null)) {
        pictures += id
      }
    }
    return true
  }

  private fun JSONObject.optStringOrNull(k: String): String? = if (!has(k) || isNull(k)) null else optString(k)

  private fun op(table: String, id: String, kind: String) = JSONObject()
    .put("op", UUID.randomUUID().toString()).put("table", table).put("id", id).put("kind", kind)

  private fun shadowJson(table: String, id: String, fields: JSONObject, deleted: Boolean) = JSONObject()
    .put("tbl", table).put("id", id).put("fields", fields).put("deleted", deleted)

  companion object {
    private const val DEVICE = "deviceId"
    private const val JOINED = "joined"
    private const val LAST_SEQ = "lastSeq"
    private const val PANTRY = "pantry"
    private const val OUTBOX = "outbox"
    private const val MAX_OPS = 1500
    private const val MAX_PARTS = 50
  }
}
