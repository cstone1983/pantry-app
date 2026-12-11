package io.github.cstone1983.pantry.data

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class ImageStoreTest {
  private val root = Files.createTempDirectory("images").toFile()
  private val store = ImageStore(java.io.File(root, "keep"), java.io.File(root, "temp"))

  @Test fun adoptedPicturesAreKeptUnderASafeName() = runBlocking {
    val temp = java.io.File(root, "download.tmp").apply { writeBytes(byteArrayOf(1, 2, 3)) }
    val name = store.adopt(temp, "../evil/id 1")!!
    assertFalse(name.contains('/'))
    assertTrue(name.startsWith("evilid1-") && name.endsWith(".jpg"))
    assertFalse(temp.exists())
    assertTrue(store.exists(name))
    assertEquals(3L, store.file(name)!!.length())

    store.delete(name)
    assertFalse(store.exists(name))
    assertNull(store.adopt(java.io.File(root, "missing.tmp"), "p"))
  }

  @Test fun onlyFilesInsideThePictureFolderAreOpened() {
    java.io.File(root, "secret.txt").writeText("x")
    assertNull(store.file("../secret.txt"))
    assertNull(store.file("keep/../secret.txt"))
    assertNull(store.file(""))
    assertNull(store.file(null))
    assertNotNull(store.newCaptureFile())
  }
}
