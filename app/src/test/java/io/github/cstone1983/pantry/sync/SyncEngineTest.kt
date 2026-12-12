package io.github.cstone1983.pantry.sync

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.cstone1983.pantry.data.PantryDatabase
import io.github.cstone1983.pantry.data.PantryRepository
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The household server's sync rules, kept in memory: the same ones server/api/pantry/sync.py has. */
class FakeServer : SyncApi {
  private class Rec(val fields: JSONObject, var deleted: Boolean, var seq: Long)

  private val records = LinkedHashMap<Pair<String, String>, Rec>()
  private val applied = HashSet<String>()
  private var seq = 0L

  /** Applies the next push, then loses the answer, like a dropped connection. */
  var dropNextAnswer = false
  var pushes = 0

  /** The pantry the signed-in account uses, as the server names it; null for a server from before pantries. */
  var pantry: String? = null

  override suspend fun push(device: String, ops: JSONArray, pantry: String?): JSONObject {
    if (this.pantry != null && pantry != null && pantry != this.pantry) throw ServerError(409, "This account now uses another pantry")
    pushes++
    var n = 0
    for (i in 0 until ops.length()) {
      val op = ops.getJSONObject(i)
      if (!applied.add(device + ":" + op.getString("op"))) continue
      val key = op.getString("table") to op.getString("id")
      val rec = records.getOrPut(key) { Rec(JSONObject(), false, 0) }
      when (op.getString("kind")) {
        "set" -> op.getJSONObject("fields").let { f -> f.keys().forEach { k -> rec.fields.put(k, f.get(k)) } }
        "add" -> {
          val k = op.getString("field")
          val was = rec.fields.opt(k) as? Number
          rec.fields.put(k, (was?.toLong() ?: 0L) + op.getLong("by"))
        }
        "delete" -> rec.deleted = true
        "undelete" -> rec.deleted = false
      }
      rec.seq = ++seq
      n++
    }
    if (dropNextAnswer) {
      dropNextAnswer = false
      throw IOException("connection dropped")
    }
    return JSONObject().put("applied", n).put("seq", seq)
  }

  override suspend fun pull(since: Long, limit: Int): JSONObject {
    val rows = records.entries.filter { it.value.seq > since }.sortedBy { it.value.seq }
    val page = rows.take(limit)
    val out = JSONArray()
    page.forEach { (k, r) ->
      out.put(
        JSONObject().put("table", k.first).put("id", k.second).put("fields", JSONObject(r.fields.toString()))
          .put("deleted", r.deleted).put("seq", r.seq),
      )
    }
    return JSONObject().put("records", out).put("next", page.lastOrNull()?.value?.seq ?: since)
      .put("more", rows.size > limit).put("latest", seq).apply { pantry?.let { put("pantry", it) } }
  }

  /** Copies a row under a new id with an old change number, like a row of another pantry a phone never saw. */
  fun copyAsOld(table: String, name: String, newId: String, newName: String, oldSeq: Long) {
    val from = records.entries.first { it.key.first == table && it.value.fields.optString("name") == name }.value
    records[table to newId] = Rec(JSONObject(from.fields.toString()).put("name", newName), false, oldSeq)
  }

  override suspend fun counts(): JSONObject {
    val o = JSONObject()
    SyncTables.names.forEach { t -> o.put(t, records.count { it.key.first == t && !it.value.deleted }) }
    return o
  }

  fun field(table: String, id: String, k: String): Any? = records[table to id]?.fields?.opt(k)
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class SyncEngineTest {
  private class Phone(server: SyncApi, pageSize: Int = 1000) {
    val clock: Clock = Clock.fixed(Instant.parse("2026-12-11T15:00:00Z"), ZoneId.of("America/New_York"))
    val db = PantryDatabase.inMemory(ApplicationProvider.getApplicationContext())
    val repo = PantryRepository(db, clock)
    val engine = SyncEngine(db, server, pageSize = pageSize, batchRows = 3)
    val dao = db.dao()
  }

  private val server = FakeServer()
  private val phones = ArrayList<Phone>()

  private fun phone(pageSize: Int = 1000) = Phone(server, pageSize).also { phones += it }

  @After fun tearDown() = phones.forEach { it.db.close() }

  /** Phone A with some stock, moved to the empty server. */
  private suspend fun startWithA(): Phone {
    val a = phone()
    a.repo.seedIfEmpty()
    val rice = a.repo.createProduct("Rice", "dry", brand = "Acme", barcode = "0016000275287")
    a.repo.addStock(rice.id, count = 3)
    a.repo.addToList("Eggs", qty = 2)
    assertTrue(a.engine.joinEmptyServer())
    a.engine.sync()
    return a
  }

  private suspend fun riceOn(p: Phone) = p.dao.products().first { it.name == "Rice" }
  private suspend fun riceCount(p: Phone) = p.dao.batchesFor(riceOn(p).id).sumOf { it.count }

  @Test fun movingToAnEmptyServerSendsEverything() = runBlocking {
    val a = startWithA()
    assertEquals(a.engine.localCounts(), a.engine.serverCounts())
    assertEquals(1, a.engine.serverCounts()[SyncTables.PRODUCTS])
    assertEquals(3, a.engine.serverCounts()[SyncTables.LOCATIONS])
    // Small parts (3 rows each here) still get everything up.
    assertTrue(server.pushes > 1)
    // A second phone can't "move" onto a server that has a pantry.
    assertFalse(phone().engine.joinEmptyServer())
  }

  @Test fun aSecondPhoneTakesTheHouseholdPantry() = runBlocking {
    startWithA()
    val b = phone()
    b.repo.seedIfEmpty() // its own three starting places, which the household's replace
    b.engine.replaceWithServer()
    assertTrue(b.engine.isJoined())
    assertEquals(3, b.dao.locations().size)
    assertEquals("Acme", riceOn(b).brand)
    assertEquals(3, riceCount(b))
    assertEquals(riceOn(b).id, b.dao.allBarcodes().single().productId)
    assertEquals(listOf("Eggs"), b.dao.listItems().map { it.name })
  }

  @Test fun twoPhonesUsingOneEachLeavesTwoFewer() = runBlocking {
    val a = startWithA()
    val b = phone().also { it.engine.replaceWithServer() }
    a.repo.consume(riceOn(a).id)
    b.repo.consume(riceOn(b).id)
    a.engine.sync()
    b.engine.sync()
    a.engine.sync()
    assertEquals(1, riceCount(a))
    assertEquals(1, riceCount(b))
  }

  @Test fun editsToDifferentFieldsBothStay() = runBlocking {
    val a = startWithA()
    val b = phone().also { it.engine.replaceWithServer() }
    a.repo.updateProduct(riceOn(a).copy(notes = "top shelf"))
    b.repo.updateProduct(riceOn(b).copy(minQty = 2))
    a.engine.sync()
    b.engine.sync()
    a.engine.sync()
    for (p in listOf(a, b)) {
      assertEquals("top shelf", riceOn(p).notes)
      assertEquals(2, riceOn(p).minQty)
    }
  }

  @Test fun aDroppedConnectionNeverCountsTwice() = runBlocking {
    val a = startWithA()
    a.repo.consume(riceOn(a).id)
    server.dropNextAnswer = true
    try {
      a.engine.sync()
      fail("the dropped answer should fail the sync")
    } catch (e: IOException) {
      // expected
    }
    a.engine.sync()
    val batch = a.dao.batchesFor(riceOn(a).id).single()
    assertEquals(2L, (server.field(SyncTables.BATCHES, batch.id, "count") as Number).toLong())
    assertEquals(2, riceCount(a))
  }

  @Test fun removalsReachTheOtherPhone() = runBlocking {
    val a = startWithA()
    val b = phone().also { it.engine.replaceWithServer() }
    a.repo.removeFromList(a.dao.listItems().single().id)
    a.engine.sync()
    b.engine.sync()
    assertTrue(b.dao.listItems().isEmpty())
    assertTrue(b.dao.allListItems().single().deleted)
    assertEquals(0, a.engine.serverCounts()[SyncTables.LIST_ITEMS])
  }

  @Test fun pictureFilesStayOnEachPhone() = runBlocking {
    val a = startWithA()
    val rice = riceOn(a)
    a.repo.setImage(rice.id, "rice-a.jpg", "own", "/images/0123456789abcdef0123456789abcdef")
    a.engine.sync()
    assertNull(server.field(SyncTables.PRODUCTS, rice.id, "imageFile"))

    val b = phone()
    val report = b.engine.replaceWithServer()
    assertEquals(listOf(rice.id), report.picturesToFetch)
    assertNull(riceOn(b).imageFile)
    b.repo.setLocalImageFile(rice.id, "rice-b.jpg", "/images/0123456789abcdef0123456789abcdef")
    // The copy B fetched is noted as the server's, so B doesn't send it back as a new photo.
    assertTrue(b.repo.photosToUpload { true }.isEmpty())

    b.repo.updateProduct(riceOn(b).copy(notes = "from B"))
    b.engine.sync()
    a.engine.sync()
    assertEquals("rice-a.jpg", riceOn(a).imageFile)
    assertEquals("rice-b.jpg", riceOn(b).imageFile)
    assertEquals("from B", riceOn(a).notes)
  }

  @Test fun takingAPictureOffReachesTheOtherPhone() = runBlocking {
    val a = startWithA()
    val rice = riceOn(a)
    a.repo.setImage(rice.id, "rice-a.jpg", "openfoodfacts", "https://images.openfoodfacts.org/rice.jpg")
    a.engine.sync()
    val b = phone().also { it.engine.replaceWithServer() }
    b.repo.setLocalImageFile(rice.id, "rice-b.jpg", null)
    b.repo.setImage(rice.id, null, "none")
    b.engine.sync()
    val report = a.engine.sync()
    assertEquals(listOf("rice-a.jpg"), report.filesToDelete)
    assertNull(riceOn(a).imageFile)
  }

  @Test fun pullingComesInPages() = runBlocking {
    startWithA()
    val b = phone(pageSize = 2)
    b.engine.replaceWithServer()
    assertEquals(b.engine.localCounts(), b.engine.serverCounts())
    val c = phone(pageSize = 2)
    c.engine.replaceWithServer()
    c.repo.addToList("Milk")
    c.engine.sync()
    b.engine.sync()
    assertEquals(setOf("Eggs", "Milk"), b.dao.listItems().map { it.name }.toSet())
  }

  @Test fun nothingIsSentWhenNothingChanged() = runBlocking {
    val a = startWithA()
    val before = server.pushes
    a.engine.sync()
    a.engine.sync()
    assertEquals(before, server.pushes)
  }

  @Test fun aPhoneWhoseAccountMovedPantryStartsOverWithTheNewOne() = runBlocking {
    server.pantry = "u:kid"
    val a = startWithA()
    // The account joins a family group: the group's pantry has a row this phone never saw.
    server.copyAsOld(SyncTables.LIST_ITEMS, "Eggs", "group-bread", "Bread", oldSeq = 1)
    server.pantry = "house"
    a.repo.addToList("Milk") // goes up first, and the server turns it away
    val report = a.engine.sync()
    assertTrue(report.pantryChanged)
    assertTrue("Bread" in a.dao.listItems().map { it.name })
    assertEquals(a.engine.localCounts(), a.engine.serverCounts())
    // From now on it syncs normally with the new pantry.
    a.repo.addToList("Butter")
    assertFalse(a.engine.sync().pantryChanged)
    assertEquals(a.engine.localCounts(), a.engine.serverCounts())
  }

  @Test fun aPhoneWithNothingToSendNoticesTheNewPantryWhenItReads() = runBlocking {
    server.pantry = "u:kid"
    val a = startWithA()
    server.copyAsOld(SyncTables.LIST_ITEMS, "Eggs", "group-bread", "Bread", oldSeq = 1)
    server.pantry = "house"
    assertTrue(a.engine.sync().pantryChanged)
    assertTrue("Bread" in a.dao.listItems().map { it.name })
  }

  @Test fun aPhoneFromBeforePantriesJustLearnsItsPantry() = runBlocking {
    val a = startWithA() // the server named no pantry
    server.pantry = "house"
    a.repo.addToList("Milk")
    val report = a.engine.sync()
    assertFalse(report.pantryChanged)
    assertEquals(setOf("Eggs", "Milk"), a.dao.listItems().map { it.name }.toSet())
    a.repo.addToList("Butter")
    assertFalse(a.engine.sync().pantryChanged)
  }
}
