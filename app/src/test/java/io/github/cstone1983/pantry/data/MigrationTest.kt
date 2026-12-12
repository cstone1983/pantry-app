package io.github.cstone1983.pantry.data

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * A phone that has the first version keeps everything after the picture update: builds a
 * version 1 database exactly as the saved schema describes it, then opens it with the app.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class MigrationTest {
  private fun schema(version: Int): JSONObject {
    val rel = "schemas/io.github.cstone1983.pantry.data.PantryDatabase/$version.json"
    val f = listOf(File(rel), File("app/$rel")).first { it.exists() }
    return JSONObject(f.readText()).getJSONObject("database")
  }

  private fun createVersion(version: Int, context: Context, name: String) {
    val path = context.getDatabasePath(name).also { it.parentFile?.mkdirs(); it.delete() }
    val db = SQLiteDatabase.openOrCreateDatabase(path, null)
    val s = schema(version)
    val entities = s.getJSONArray("entities")
    for (i in 0 until entities.length()) {
      val e = entities.getJSONObject(i)
      val table = e.getString("tableName")
      db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
      val indices = e.optJSONArray("indices") ?: continue
      for (j in 0 until indices.length()) db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
    }
    val setup = s.getJSONArray("setupQueries")
    for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
    db.execSQL("INSERT INTO locations (id, name, kind, sortOrder, updatedAt, deleted) VALUES ('l1', 'Pantry', 'PANTRY', 0, 1, 0)")
    db.execSQL(
      "INSERT INTO products (id, name, brand, size, category, notes, minQty, staple, neverExpires, shelfLifeDays, " +
        "defaultLocationId, updatedAt, deleted) VALUES ('p1', 'Rice', 'Acme', '2 lb', 'dry', 'top shelf', 1, 1, 0, 365, 'l1', 5, 0)",
    )
    db.execSQL("INSERT INTO barcodes (code, productId, updatedAt, deleted) VALUES ('0016000275287', 'p1', 5, 0)")
    db.version = version
    db.close()
  }

  @Test fun version1DataSurvivesThePictureUpdate() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val name = "migration-test.db"
    createVersion(1, context, name)

    val db = Room.databaseBuilder(context, PantryDatabase::class.java, name)
      .addMigrations(*PantryDatabase.MIGRATIONS)
      .allowMainThreadQueries()
      .build()
    try {
      val dao = db.dao()
      val p = dao.product("p1")!!
      assertEquals("Rice", p.name)
      assertEquals("Acme", p.brand)
      assertEquals("2 lb", p.size)
      assertEquals("top shelf", p.notes)
      assertEquals(1, p.minQty)
      assertTrue(p.staple)
      assertEquals(365, p.shelfLifeDays)
      assertEquals("l1", p.defaultLocationId)
      assertNull(p.imageFile)
      assertNull(p.imageSource)
      assertNull(p.imageUrl)
      assertEquals("p1", dao.barcode("0016000275287")!!.productId)
      assertEquals(listOf("Pantry"), dao.allLocations().map { it.name })

      // And the new columns work.
      val repo = PantryRepository(db)
      repo.setImage("p1", "rice.jpg", IMAGE_OPEN_FOOD_FACTS, "https://images.openfoodfacts.org/rice.jpg")
      assertEquals("rice.jpg", dao.product("p1")!!.imageFile)
    } finally {
      db.close()
      context.deleteDatabase(name)
    }
  }

  @Test fun version2DataSurvivesTheServerUpdate() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val name = "migration-test-2.db"
    createVersion(2, context, name)

    val db = Room.databaseBuilder(context, PantryDatabase::class.java, name)
      .addMigrations(*PantryDatabase.MIGRATIONS)
      .allowMainThreadQueries()
      .build()
    try {
      val dao = db.dao()
      assertEquals("Rice", dao.product("p1")!!.name)
      assertEquals("p1", dao.barcode("0016000275287")!!.productId)
      // The new sync tables start empty and work.
      val sync = db.syncDao()
      assertTrue(sync.shadows().isEmpty())
      assertNull(sync.get("joined"))
      sync.put("joined", "1")
      sync.upsertShadow(SyncShadowEntity("products", "p1", "{}", false))
      assertEquals("1", sync.get("joined"))
      assertFalse(sync.shadow("products", "p1")!!.deleted)
    } finally {
      db.close()
      context.deleteDatabase(name)
    }
  }
}
