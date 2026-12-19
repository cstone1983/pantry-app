package io.github.cstone1983.pantry.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.cstone1983.pantry.domain.EventType
import io.github.cstone1983.pantry.domain.ExpiryChoice
import io.github.cstone1983.pantry.domain.Level
import io.github.cstone1983.pantry.domain.LocationKind
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class PantryRepositoryTest {
  private lateinit var db: PantryDatabase
  private lateinit var repo: PantryRepository
  private val zone = ZoneId.of("America/New_York")
  private val clock = Clock.fixed(Instant.parse("2026-12-11T15:00:00Z"), zone)
  private val today = LocalDate.of(2026, 12, 11).toEpochDay()
  private lateinit var pantry: LocationEntity
  private lateinit var fridge: LocationEntity
  private lateinit var freezer: LocationEntity

  @Before fun setUp() = runBlocking {
    db = PantryDatabase.inMemory(ApplicationProvider.getApplicationContext())
    repo = PantryRepository(db, clock)
    repo.seedIfEmpty()
    val places = repo.dao.locations()
    pantry = places.first { it.kind == LocationKind.PANTRY }
    fridge = places.first { it.kind == LocationKind.FRIDGE }
    freezer = places.first { it.kind == LocationKind.FREEZER }
  }

  @After fun tearDown() = db.close()

  private suspend fun stock(productId: String) = repo.dao.batchesFor(productId)
  private suspend fun total(productId: String) = stock(productId).sumOf { it.count }
  private suspend fun openList() = repo.dao.listItems().filter { !it.checked }

  @Test fun seedsThreePlacesOnce() = runBlocking {
    repo.seedIfEmpty()
    assertEquals(listOf("Pantry", "Fridge", "Freezer"), repo.dao.locations().map { it.name })
  }

  @Test fun aPlaceIsAddedOnceAtTheEnd() = runBlocking {
    assertTrue(repo.addPlaceIfMissing("Spice drawer", LocationKind.PANTRY))
    assertFalse(repo.addPlaceIfMissing("spice drawer ", LocationKind.PANTRY))
    assertEquals(listOf("Pantry", "Fridge", "Freezer", "Spice drawer"), repo.dao.locations().map { it.name })
  }

  @Test fun placesMoveUpAndDown() = runBlocking {
    repo.movePlace(freezer.id, up = true)
    assertEquals(listOf("Pantry", "Freezer", "Fridge"), repo.dao.locations().map { it.name })
    repo.movePlace(pantry.id, up = true) // already first: nothing changes
    repo.movePlace(pantry.id, up = false)
    assertEquals(listOf("Freezer", "Pantry", "Fridge"), repo.dao.locations().map { it.name })
  }

  @Test fun productsAreFoundByNameAndRememberedBarcode() = runBlocking {
    val a = repo.createProduct("Milk", barcode = "036000291452")
    val b = repo.createProduct("  milk ")
    assertEquals(a.id, b.id)
    assertEquals("dairy", a.category) // from the common foods list
    assertEquals(a.id, repo.productForBarcode("0036000291452")?.id)
    assertEquals(a.id, repo.productForBarcode("036000291452")?.id)
    assertNull(repo.productForBarcode("123"))
    // A second code for the same item.
    repo.attachBarcode("4006381333931", a.id)
    assertEquals(a.id, repo.productForBarcode("4006381333931")?.id)
    repo.detachBarcode("4006381333931")
    assertNull(repo.productForBarcode("4006381333931"))
  }

  @Test fun addStockFillsDatesAndPlacesAndMergesPiles() = runBlocking {
    val milk = repo.createProduct("Milk")
    val r = repo.addStock(milk.id)
    assertNotNull(r.eventId)
    var piles = stock(milk.id)
    assertEquals(1, piles.size)
    assertEquals(fridge.id, piles[0].locationId) // dairy lives in the fridge
    assertEquals(today + 14, piles[0].expiresOn)
    assertEquals(today, piles[0].addedOn)

    repo.addStock(milk.id, count = 2)
    piles = stock(milk.id)
    assertEquals(1, piles.size)
    assertEquals(3, piles[0].count)

    // A date picked by hand is learned for next time, and the place is remembered.
    repo.addStock(milk.id, pantry.id, 1, ExpiryChoice.On(today + 9))
    val learned = repo.dao.product(milk.id)!!
    assertEquals(9, learned.shelfLifeDays)
    assertEquals(pantry.id, learned.defaultLocationId)
    repo.addStock(milk.id)
    assertTrue(stock(milk.id).any { it.locationId == pantry.id && it.expiresOn == today + 9 && it.count == 2 })
  }

  @Test fun freezerStockGetsFreezerDate() = runBlocking {
    val beef = repo.createProduct("Ground beef")
    repo.addStock(beef.id, freezer.id)
    val pile = stock(beef.id).single()
    assertEquals(today + 180, pile.expiresOn)
    assertEquals(today, pile.frozenOn)
  }

  @Test fun neverExpiresHasNoDate() = runBlocking {
    val salt = repo.createProduct("Salt", "spices")
    repo.updateProduct(salt.copy(neverExpires = true))
    repo.addStock(salt.id)
    assertNull(stock(salt.id).single().expiresOn)
  }

  @Test fun usingTakesOpenedThenSoonestFirst() = runBlocking {
    val yog = repo.createProduct("Yogurt")
    repo.addStock(yog.id, fridge.id, 1, ExpiryChoice.On(today + 10))
    repo.addStock(yog.id, fridge.id, 1, ExpiryChoice.On(today + 3))
    repo.addStock(yog.id, fridge.id, 1, ExpiryChoice.On(today + 20))
    repo.consume(yog.id)
    assertEquals(setOf(today + 10, today + 20), stock(yog.id).map { it.expiresOn }.toSet())

    // Open the one dated +20 directly; it should be used next even though +10 is sooner.
    val late = stock(yog.id).first { it.expiresOn == today + 20 }
    repo.open(yog.id, late.id)
    repo.consume(yog.id)
    assertEquals(listOf(today + 10), stock(yog.id).map { it.expiresOn })
  }

  @Test fun usingAcrossPilesAndRunningOut() = runBlocking {
    val eggs = repo.createProduct("Eggs")
    repo.addStock(eggs.id, fridge.id, 2, ExpiryChoice.On(today + 5))
    repo.addStock(eggs.id, fridge.id, 1, ExpiryChoice.On(today + 8))
    val r1 = repo.consume(eggs.id, count = 2)
    assertFalse(r1.ranOut)
    assertEquals(1, total(eggs.id))
    val r2 = repo.consume(eggs.id)
    assertTrue(r2.ranOut)
    assertFalse(r2.addedToList)
    val r3 = repo.consume(eggs.id)
    assertNull(r3.eventId)
    assertEquals("No Eggs in stock", r3.message)
  }

  @Test fun tossingIsRecordedSeparately() = runBlocking {
    val bread = repo.createProduct("Bread")
    repo.addStock(bread.id)
    val r = repo.consume(bread.id, tossed = true)
    assertEquals(EventType.TOSSED.name, repo.dao.event(r.eventId!!)!!.type)
  }

  @Test fun minimumPutsItemOnListOnce() = runBlocking {
    val pb = repo.createProduct("Peanut butter", "condiments")
    repo.updateProduct(pb.copy(minQty = 2))
    // Nothing in stock: saving the minimum already lists it.
    assertEquals(2, openList().single { it.productId == pb.id }.qty)
    repo.removeFromList(openList().single().id)

    repo.addStock(pb.id, pantry.id, 3)
    assertTrue(openList().isEmpty())
    repo.consume(pb.id)
    assertTrue(openList().isEmpty()) // 2 left, still at the minimum
    val r = repo.consume(pb.id)
    assertTrue(r.addedToList)
    assertEquals(1, openList().single().qty)
    repo.consume(pb.id)
    assertEquals(1, openList().size) // not listed twice
  }

  @Test fun stapleGoesOnListWhenItRunsOut() = runBlocking {
    val coffee = repo.createProduct("Coffee")
    repo.addStock(coffee.id)
    repo.updateProduct(repo.dao.product(coffee.id)!!.copy(staple = true))
    assertTrue(openList().isEmpty())
    val r = repo.consume(coffee.id)
    assertTrue(r.ranOut)
    assertTrue(r.addedToList)
    assertEquals("Coffee", openList().single().name)
  }

  @Test fun openingSplitsOneOffAndMovesDateEarlier() = runBlocking {
    val sour = repo.createProduct("Sour cream", "dairy")
    repo.addStock(sour.id, fridge.id, 3, ExpiryChoice.On(today + 30))
    repo.open(sour.id)
    val piles = stock(sour.id)
    assertEquals(2, piles.size)
    val opened = piles.single { it.openedOn != null }
    assertEquals(1, opened.count)
    assertEquals(today + 7, opened.expiresOn)
    assertEquals(2, piles.single { it.openedOn == null }.count)
    assertEquals("No unopened Sour cream in stock", run {
      repo.open(sour.id); repo.open(sour.id); repo.open(sour.id).message
    })
  }

  @Test fun lowLevelCountsAsGoneForRestock() = runBlocking {
    val ketchup = repo.createProduct("Ketchup", "condiments")
    repo.addStock(ketchup.id, pantry.id, 1)
    repo.updateProduct(repo.dao.product(ketchup.id)!!.copy(minQty = 1))
    assertTrue(openList().isEmpty())
    val pile = stock(ketchup.id).single()
    repo.setLevel(pile.id, Level.HALF)
    assertTrue(openList().isEmpty())
    val opened = stock(ketchup.id).single()
    assertNotNull(opened.openedOn)
    assertEquals(today + 60, opened.expiresOn) // condiments keep 60 days open
    val r = repo.setLevel(opened.id, Level.LOW)
    assertTrue(r.addedToList)
    assertEquals("Ketchup", openList().single().name)
  }

  @Test fun movingIntoAndOutOfTheFreezer() = runBlocking {
    val chicken = repo.createProduct("Chicken breasts")
    repo.addStock(chicken.id, fridge.id, 4)
    val pile = stock(chicken.id).single()
    assertEquals(today + 3, pile.expiresOn)

    repo.move(pile.id, freezer.id, 3)
    val piles = stock(chicken.id)
    assertEquals(1, piles.single { it.locationId == fridge.id }.count)
    val frozen = piles.single { it.locationId == freezer.id }
    assertEquals(3, frozen.count)
    assertEquals(today + 180, frozen.expiresOn)
    assertEquals(today, frozen.frozenOn)

    repo.move(frozen.id, fridge.id, 1)
    val thawed = stock(chicken.id).single { it.locationId == fridge.id && it.frozenOn == null && it.expiresOn == today + 2 }
    assertEquals(1, thawed.count)
    assertEquals("Chicken breasts is already in Freezer", repo.move(frozen.id, freezer.id).message)
  }

  @Test fun undoPutsEverythingBack() = runBlocking {
    val pasta = repo.createProduct("Pasta")
    repo.updateProduct(pasta.copy(staple = true))
    repo.removeFromList(openList().single().id)
    repo.addStock(pasta.id, pantry.id, 1)
    val r = repo.consume(pasta.id)
    assertTrue(r.addedToList)
    assertEquals(0, total(pasta.id))

    val u = repo.undo(r.eventId)
    assertEquals("Undid: Used 1 × Pasta", u.message)
    assertEquals(1, total(pasta.id))
    assertTrue(openList().isEmpty())
    assertTrue(repo.dao.event(r.eventId!!)!!.undone)
    // Undoing twice does nothing.
    assertEquals("Nothing to undo", repo.undo(r.eventId).message)

    // Undo of an add removes the new pile.
    repo.addStock(pasta.id, freezer.id, 2)
    assertEquals(3, total(pasta.id))
    repo.undo()
    assertEquals(1, total(pasta.id))
  }

  @Test fun undoDeleteProduct() = runBlocking {
    val rice = repo.createProduct("Rice")
    repo.addStock(rice.id, pantry.id, 2)
    val r = repo.deleteProduct(rice.id)
    assertTrue(repo.dao.products().none { it.id == rice.id })
    assertEquals(0, total(rice.id))
    repo.undo(r.eventId)
    assertTrue(repo.dao.products().any { it.id == rice.id })
    assertEquals(2, total(rice.id))
  }

  @Test fun listMergesRepeatsAndKeepsNotes() = runBlocking {
    repo.addToList("Bananas", note = "ripe")
    repo.addToList("bananas", qty = 2, note = "green")
    val item = openList().single()
    assertEquals(3, item.qty)
    assertEquals("ripe; green", item.note)
    assertEquals("produce", item.category)
    repo.setChecked(item.id, true)
    repo.addToList("Bananas")
    assertEquals(2, repo.dao.listItems().size) // the checked one is in the cart, a new line starts
  }

  @Test fun putAwayAddsStockAndLearnsNewItems() = runBlocking {
    val milk = repo.createProduct("Milk")
    repo.addToList("Milk", milk.id, 2)
    repo.addToList("Fresh basil")
    repo.addToList("Paper towels")
    val items = repo.dao.listItems().associateBy { it.name }
    items.values.forEach { repo.setChecked(it.id, true) }

    val r = repo.putAway(
      listOf(
        PutAwayLine(items.getValue("Milk").id, "Milk", milk.id, "dairy", 2, fridge.id),
        PutAwayLine(items.getValue("Fresh basil").id, "Fresh basil", null, "produce", 1, fridge.id, ExpiryChoice.On(today + 5)),
        PutAwayLine(items.getValue("Paper towels").id, "Paper towels", null, "household", 1, pantry.id, skip = true),
      ),
    )
    assertEquals("Put away 3 into stock", r.message)
    assertTrue(repo.dao.listItems().isEmpty())
    assertEquals(2, total(milk.id))
    val basil = repo.dao.productByName("fresh basil")!!
    assertEquals("produce", basil.category)
    assertEquals(fridge.id, basil.defaultLocationId)
    assertEquals(today + 5, stock(basil.id).single().expiresOn)
    assertNull(repo.dao.productByName("Paper towels"))

    // One undo takes the whole trip back.
    repo.undo(r.eventId)
    assertEquals(3, repo.dao.listItems().size)
    assertEquals(0, total(milk.id))
    assertNull(repo.dao.productByName("Fresh basil"))
  }

  @Test fun putAwayScanAddsOneAndTakesOneOffTheList() = runBlocking {
    val cereal = repo.createProduct("Cereal", "breakfast")
    repo.addToList("Cereal", cereal.id, qty = 2)
    val r1 = repo.putAwayScan(cereal.id)
    assertEquals(1, total(cereal.id))
    assertEquals(1, repo.dao.listItems().single().qty)
    assertTrue(r1.message, r1.message.contains("1 still on the list"))

    val r2 = repo.putAwayScan(cereal.id)
    assertEquals(2, total(cereal.id))
    assertTrue(repo.dao.listItems().isEmpty())
    assertTrue(r2.message, r2.message.contains("off the list"))

    // One Undo takes back both halves of the last scan.
    repo.undo(r2.eventId)
    assertEquals(1, total(cereal.id))
    assertEquals(1, repo.dao.listItems().single().qty)
    assertEquals(EventType.PUT_AWAY.name, repo.dao.event(r2.eventId!!)!!.type)
  }

  @Test fun putAwayScanMatchesListLinesByNameAndPrefersTheCart() = runBlocking {
    repo.addToList("Oat milk")
    val typed = repo.dao.listItems().single()
    repo.setChecked(typed.id, true)
    val milk = repo.createProduct("Oat milk", "dairy")
    repo.putAwayScan(milk.id)
    assertTrue(repo.dao.listItems().isEmpty())
    assertEquals(fridge.id, stock(milk.id).single().locationId)
  }

  @Test fun putAwayScanOfSomethingNotListedJustStocksIt() = runBlocking {
    val beans = repo.createProduct("Beans", "canned")
    val r = repo.putAwayScan(beans.id, count = 3, locationId = pantry.id)
    assertEquals(3, total(beans.id))
    assertTrue(r.message, r.message.contains("wasn't on the list"))
  }

  @Test fun leftoverListLinesComeOffTogether() = runBlocking {
    repo.addToList("Eggs")
    repo.addToList("Bread")
    val ids = repo.dao.listItems().map { it.id }
    val r = repo.clearFromList(ids)
    assertTrue(repo.dao.listItems().isEmpty())
    repo.undo(r.eventId)
    assertEquals(2, repo.dao.listItems().size)
  }

  @Test fun restockAllListsEverythingShort() = runBlocking {
    val a = repo.createProduct("Flour")
    val b = repo.createProduct("Sugar")
    repo.updateProduct(a.copy(minQty = 1))
    repo.updateProduct(b.copy(minQty = 1))
    repo.dao.listItems().forEach { repo.removeFromList(it.id) }
    val r = repo.restockAll()
    assertEquals("Added 2 low items to the list", r.message)
    assertEquals("Nothing is below its minimum", repo.restockAll().message)
  }

  @Test fun editingAndRemovingPiles() = runBlocking {
    val cheese = repo.createProduct("Cheese")
    repo.addStock(cheese.id, fridge.id, 2)
    val pile = stock(cheese.id).single()
    repo.editBatch(pile.id, 5, today + 1)
    assertEquals(5, stock(cheese.id).single().count)
    assertEquals(today + 1, stock(cheese.id).single().expiresOn)
    repo.editBatch(pile.id, 0, null)
    assertTrue(stock(cheese.id).isEmpty())
  }

  @Test fun placesWithStockCannotBeRemoved() = runBlocking {
    val beans = repo.createProduct("Beans", "canned")
    repo.addStock(beans.id, pantry.id)
    assertEquals("Move or use up what's in it first.", repo.deleteLocation(pantry.id))
    val shed = LocationEntity(name = "Garage shelf", kind = LocationKind.PANTRY, sortOrder = 5)
    repo.saveLocation(shed)
    assertNull(repo.deleteLocation(shed.id))
    assertTrue(repo.dao.locations().none { it.id == shed.id })
  }

  @Test fun backupRoundTrip() = runBlocking {
    val milk = repo.createProduct("Milk", barcode = "036000291452")
    repo.addStock(milk.id, fridge.id, 2, ExpiryChoice.On(today + 4))
    repo.updateProduct(repo.dao.product(milk.id)!!.copy(minQty = 1, notes = "whole, \"the big one\""))
    repo.open(milk.id)
    repo.addToList("Bread", qty = 2, note = "rye")
    val json = repo.exportBackup()

    // Change things, then restore.
    repo.consume(milk.id, count = 2)
    repo.addToList("Cake")
    assertEquals("Restored 1 items from the backup", repo.importBackup(json).message)

    assertEquals(2, total(milk.id))
    assertNotNull(stock(milk.id).single { it.openedOn != null })
    val restored = repo.dao.product(milk.id)!!
    assertEquals("whole, \"the big one\"", restored.notes)
    assertEquals(1, restored.minQty)
    assertEquals(milk.id, repo.productForBarcode("036000291452")?.id)
    assertEquals(setOf("Bread"), repo.dao.listItems().map { it.name }.toSet())
    assertEquals(3, repo.dao.locations().size)
  }

  @Test fun badBackupsChangeNothing() = runBlocking {
    val milk = repo.createProduct("Milk")
    repo.addStock(milk.id)
    assertEquals("That file isn't a pantry backup", repo.importBackup("not json").message)
    assertEquals("That file isn't a pantry backup", repo.importBackup("""{"app":"other"}""").message)
    assertEquals("That backup has no places in it", repo.importBackup("""{"app":"pantry","locations":[]}""").message)
    assertEquals(1, total(milk.id))
  }

  @Test fun csvExport() = runBlocking {
    val milk = repo.createProduct("Milk", brand = "Hood")
    repo.addStock(milk.id, fridge.id, 2, ExpiryChoice.On(today + 4))
    val csv = repo.exportCsv()
    val lines = csv.trim().lines()
    assertEquals("item,brand,category,place,count,level,expires,opened,added", lines[0].trim())
    assertEquals("Milk,Hood,Dairy & eggs,Fridge,2,full,2026-12-15,,2026-12-11", lines[1].trim())
  }

  @Test fun everyActionIsInTheHistory() = runBlocking {
    val milk = repo.createProduct("Milk")
    repo.addStock(milk.id)
    repo.consume(milk.id)
    assertEquals(EventType.USED.name, repo.dao.lastUndoable()?.type)
    repo.undo()
    assertEquals(EventType.ADDED.name, repo.dao.lastUndoable()?.type)
  }

  // ---- Pictures ----

  @Test fun setImageReturnsTheFileItReplaced() = runBlocking {
    val milk = repo.createProduct("Milk", barcode = "036000291452")
    assertNull(repo.setImage(milk.id, "a.jpg", IMAGE_OPEN_FOOD_FACTS, "https://images.openfoodfacts.org/a.jpg"))
    assertEquals("a.jpg", repo.setImage(milk.id, "b.jpg", IMAGE_OWN))
    val p = repo.dao.product(milk.id)!!
    assertEquals("b.jpg", p.imageFile)
    assertEquals(IMAGE_OWN, p.imageSource)
    // The Open Food Facts address is kept for later.
    assertEquals("https://images.openfoodfacts.org/a.jpg", p.imageUrl)
    assertEquals("b.jpg", repo.setImage(milk.id, null, IMAGE_NONE))
    assertNull(repo.dao.product(milk.id)!!.imageFile)
    assertNull(repo.setImage("no-such-item", "c.jpg", IMAGE_OWN))
  }

  @Test fun editsAndUndoLeaveThePictureAlone() = runBlocking {
    val milk = repo.createProduct("Milk")
    repo.setImage(milk.id, "a.jpg", IMAGE_OWN)
    // An edit made from a copy read before the picture was set doesn't take it away.
    val edit = repo.updateProduct(milk.copy(minQty = 2))
    assertEquals("a.jpg", repo.dao.product(milk.id)!!.imageFile)
    // A new picture after the edit; undoing the edit keeps it (the old file may be gone).
    repo.setImage(milk.id, "b.jpg", IMAGE_OWN)
    repo.undo(edit.eventId)
    val p = repo.dao.product(milk.id)!!
    assertEquals(0, p.minQty)
    assertEquals("b.jpg", p.imageFile)
  }

  @Test fun deletingAndRestoringAnItemKeepsItsPicture() = runBlocking {
    val milk = repo.createProduct("Milk")
    repo.setImage(milk.id, "a.jpg", IMAGE_OPEN_FOOD_FACTS)
    val r = repo.deleteProduct(milk.id)
    repo.undo(r.eventId)
    val p = repo.dao.product(milk.id)!!
    assertFalse(p.deleted)
    assertEquals("a.jpg", p.imageFile)
  }

  @Test fun whichItemsGetAPictureFetched() = runBlocking {
    val scanned = repo.createProduct("Cereal", barcode = "016000275287")
    val byHand = repo.createProduct("Apples")
    val own = repo.createProduct("Jam", barcode = "4006381333931")
    repo.setImage(own.id, "own.jpg", IMAGE_OWN)
    val removed = repo.createProduct("Soup", barcode = "051000012616")
    repo.setImage(removed.id, null, IMAGE_NONE, "https://images.openfoodfacts.org/soup.jpg")
    val restored = repo.createProduct("Pasta", barcode = "076808280708")
    repo.setImage(restored.id, "gone.jpg", IMAGE_OPEN_FOOD_FACTS, "https://images.openfoodfacts.org/pasta.jpg")
    val failed = repo.createProduct("Rice", barcode = "0074312000140")
    repo.setImage(failed.id, null, null, "https://images.openfoodfacts.org/rice.jpg")
    val fine = repo.createProduct("Tea", barcode = "0070177067809")
    repo.setImage(fine.id, "tea.jpg", IMAGE_OPEN_FOOD_FACTS, "https://images.openfoodfacts.org/tea.jpg")

    // own.jpg is missing too, but an own photo can't be fetched again; tea.jpg is on the phone.
    val jobs = repo.picturesToFetch { it == "tea.jpg" }.associateBy { it.productId }
    assertEquals(setOf(scanned.id, restored.id, failed.id), jobs.keys)
    assertEquals(listOf("0016000275287"), jobs.getValue(scanned.id).codes)
    assertNull(jobs.getValue(scanned.id).url)
    assertEquals("https://images.openfoodfacts.org/pasta.jpg", jobs.getValue(restored.id).url)
    assertEquals("https://images.openfoodfacts.org/rice.jpg", jobs.getValue(failed.id).url)
    assertFalse(byHand.id in jobs)
  }

  @Test fun backupsCarryPictureDetails() = runBlocking {
    val milk = repo.createProduct("Milk", barcode = "036000291452")
    repo.setImage(milk.id, "a.jpg", IMAGE_OPEN_FOOD_FACTS, "https://images.openfoodfacts.org/a.jpg")
    val backup = repo.exportBackup()
    repo.setImage(milk.id, null, IMAGE_NONE)
    repo.importBackup(backup)
    val p = repo.dao.product(milk.id)!!
    assertEquals("a.jpg", p.imageFile)
    assertEquals(IMAGE_OPEN_FOOD_FACTS, p.imageSource)
    assertEquals("https://images.openfoodfacts.org/a.jpg", p.imageUrl)
  }

  @Test fun oldBackupsWithoutPicturesStillRestore() = runBlocking {
    val old = """{"app":"pantry","version":1,
      "locations":[{"id":"l1","name":"Pantry","kind":"PANTRY","sortOrder":0,"updatedAt":1,"deleted":false}],
      "products":[{"id":"p1","name":"Rice","brand":null,"size":null,"category":"dry","notes":"","minQty":0,"staple":false,
        "neverExpires":false,"shelfLifeDays":null,"defaultLocationId":null,"updatedAt":1,"deleted":false}],
      "barcodes":[],"batches":[],"listItems":[]}"""
    repo.importBackup(old)
    val p = repo.dao.product("p1")!!
    assertEquals("Rice", p.name)
    assertNull(p.imageFile)
    assertNull(p.imageUrl)
  }

  @Test fun mergingJoinsStockBarcodesAndListAndCanBeUndone() = runBlocking {
    val a = repo.createProduct("Italian Sauce Traditional", brand = "Prego", barcode = "0051000025494")
    val b = repo.createProduct("Traditional Italian Sauce", brand = "Prego", barcode = "0645999943206")
    repo.addStock(a.id, pantry.id, 1)
    repo.addStock(b.id, fridge.id, 2)
    repo.addToList(b.name, b.id, 1)
    repo.addToList(a.name, a.id, 2)

    val r = repo.mergeProducts(a.id, b.id, "Traditional Italian Sauce")
    assertNotNull(r.eventId)
    assertEquals(3, total(a.id))
    assertEquals(setOf(pantry.id, fridge.id), stock(a.id).map { it.locationId }.toSet())
    assertEquals(0, total(b.id))
    assertTrue(repo.dao.product(b.id)!!.deleted)
    assertEquals("Traditional Italian Sauce", repo.dao.product(a.id)!!.name)
    assertEquals(a.id, repo.productForBarcode("0051000025494")?.id)
    assertEquals(a.id, repo.productForBarcode("0645999943206")?.id)
    val lines = openList()
    assertEquals(1, lines.size)
    assertEquals(3, lines.single().qty)
    assertEquals(a.id, lines.single().productId)

    repo.undo(r.eventId)
    assertEquals(1, total(a.id))
    assertEquals(2, total(b.id))
    assertEquals("Italian Sauce Traditional", repo.dao.product(a.id)!!.name)
    assertFalse(repo.dao.product(b.id)!!.deleted)
    assertEquals(b.id, repo.productForBarcode("0645999943206")?.id)
    assertEquals(setOf(a.id, b.id), openList().map { it.productId }.toSet())
  }

  @Test fun mergingKeepsTheKeptItemsSettingsAndFillsGaps() = runBlocking {
    val a = repo.createProduct("Taco Shells", brand = "Old El Paso")
    val b = repo.createProduct("Crunchy Taco Shells", size = "18 shells")
    repo.updateProduct(repo.dao.product(b.id)!!.copy(minQty = 2, staple = true))
    repo.mergeProducts(a.id, b.id)
    val kept = repo.dao.product(a.id)!!
    assertEquals("Taco Shells", kept.name)
    assertEquals("Old El Paso", kept.brand)
    assertEquals("18 shells", kept.size)
    assertEquals(2, kept.minQty)
    assertTrue(kept.staple)
    assertEquals("That's the same item", repo.mergeProducts(a.id, a.id).message)
  }
}
