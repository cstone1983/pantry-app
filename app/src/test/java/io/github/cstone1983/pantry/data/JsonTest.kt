package io.github.cstone1983.pantry.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.cstone1983.pantry.domain.Level
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class JsonTest {
  @Test fun rowsSurviveARoundTripIncludingNulls() {
    val b = BatchEntity(productId = "p", locationId = "l", count = 2, level = Level.LOW, expiresOn = 5, openedOn = null, frozenOn = 3, addedOn = 1, updatedAt = 9)
    assertEquals(b, Json.batchFrom(Json.batch(b)))
    val p = ProductEntity(name = "A", brand = null, size = "1 lb", minQty = 2, staple = true, shelfLifeDays = null, defaultLocationId = "x")
    assertEquals(p, Json.productFrom(Json.product(p)))
    val pic = p.copy(imageFile = "f.jpg", imageSource = IMAGE_OWN, imageUrl = "https://images.openfoodfacts.org/f.jpg")
    assertEquals(pic, Json.productFrom(Json.product(pic)))
    val i = ListItemEntity(name = "B", productId = null, qty = 3, note = "n", category = "dairy", checked = true, createdAt = 4)
    assertEquals(i, Json.listItemFrom(Json.listItem(i)))
  }

  @Test fun undoRecordKeepsFirstStateAndMarksCreatedRowsDeleted() {
    val u = UndoRecord()
    val b = BatchEntity(productId = "p", locationId = "l", count = 2, addedOn = 1)
    u.before(b)
    u.before(b.copy(count = 1))
    val made = BatchEntity(productId = "p", locationId = "l", count = 1, addedOn = 1)
    u.created(made)
    val parsed = UndoRecord.parse(u.toJson())
    assertEquals(2, parsed.batches.first { it.id == b.id }.count)
    assertEquals(true, parsed.batches.first { it.id == made.id }.deleted)
  }

  @Test fun undoRecordKeepsBarcodesAndOlderRecordsHaveNone() {
    val u = UndoRecord()
    u.before(BarcodeEntity(code = "0051000025494", productId = "p1", updatedAt = 5))
    assertEquals(listOf(BarcodeEntity(code = "0051000025494", productId = "p1", updatedAt = 5)), UndoRecord.parse(u.toJson()).barcodes)
    assertEquals(emptyList<BarcodeEntity>(), UndoRecord.parse("{\"batches\":[],\"listItems\":[],\"products\":[]}").barcodes)
  }
}
