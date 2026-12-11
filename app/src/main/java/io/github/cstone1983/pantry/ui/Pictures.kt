package io.github.cstone1983.pantry.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.BakeryDining
import androidx.compose.material.icons.filled.BrunchDining
import androidx.compose.material.icons.filled.Cake
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Eco
import androidx.compose.material.icons.filled.Grass
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.KebabDining
import androidx.compose.material.icons.filled.Kitchen
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.filled.LocalDrink
import androidx.compose.material.icons.filled.LocalPizza
import androidx.compose.material.icons.filled.LunchDining
import androidx.compose.material.icons.filled.Opacity
import androidx.compose.material.icons.filled.RiceBowl
import androidx.compose.material.icons.filled.SetMeal
import androidx.compose.material.icons.filled.ShoppingBasket
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import io.github.cstone1983.pantry.data.ImageStore
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The stand-in picture for an item that has no photo yet. */
fun categoryIcon(categoryId: String?): ImageVector = when (categoryId) {
  "produce" -> Icons.Filled.Eco
  "bakery" -> Icons.Filled.BakeryDining
  "deli" -> Icons.Filled.LunchDining
  "meat" -> Icons.Filled.KebabDining
  "seafood" -> Icons.Filled.SetMeal
  "dairy" -> Icons.Filled.LocalDrink
  "canned" -> Icons.Filled.Inventory2
  "dry" -> Icons.Filled.RiceBowl
  "baking" -> Icons.Filled.Cake
  "spices" -> Icons.Filled.Grass
  "condiments" -> Icons.Filled.Opacity
  "breakfast" -> Icons.Filled.BrunchDining
  "snacks" -> Icons.Filled.LocalPizza
  "beverages" -> Icons.Filled.LocalCafe
  "frozen" -> Icons.Filled.AcUnit
  "leftovers" -> Icons.Filled.Kitchen
  "household" -> Icons.Filled.CleaningServices
  else -> Icons.Filled.ShoppingBasket
}

/** Decoded pictures, so scrolling a list doesn't read the same files again. */
private object PictureCache {
  private val cache = object : LruCache<String, ImageBitmap>(16 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
  }

  fun get(key: String): ImageBitmap? = cache.get(key)
  fun put(key: String, value: ImageBitmap) {
    cache.put(key, value)
  }
}

/**
 * An item's picture, or its category icon when it has none (or the file isn't on this phone).
 * Small sizes crop to fill the square; the big one on the item's page shows the whole pack.
 */
@Composable
fun ProductPicture(
  images: ImageStore,
  imageFile: String?,
  categoryId: String?,
  size: Dp,
  modifier: Modifier = Modifier,
  contentScale: ContentScale = ContentScale.Crop,
) {
  val px = with(LocalDensity.current) { size.roundToPx() }.coerceAtLeast(1)
  val key = imageFile?.let { "$it@$px" }
  val bitmap by produceState(initialValue = key?.let { PictureCache.get(it) }, key) {
    value = if (key == null || imageFile == null) {
      null
    } else {
      PictureCache.get(key) ?: withContext(Dispatchers.IO) {
        images.loadBitmap(imageFile, px)?.asImageBitmap()
      }?.also { PictureCache.put(key, it) }
    }
  }
  val shape = RoundedCornerShape(if (size > 80.dp) 12.dp else 8.dp)
  Box(
    modifier.size(size).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant),
    contentAlignment = Alignment.Center,
  ) {
    val b = bitmap
    if (b != null) {
      Image(b, contentDescription = null, contentScale = contentScale, modifier = Modifier.fillMaxSize())
    } else {
      Icon(
        categoryIcon(categoryId), contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(size * 0.55f),
      )
    }
  }
}

/** A picture file shown before it belongs to an item (the new-barcode dialog's preview). */
@Composable
fun PreviewPicture(images: ImageStore, file: File, size: Dp, modifier: Modifier = Modifier) {
  val px = with(LocalDensity.current) { size.roundToPx() }.coerceAtLeast(1)
  val bitmap by produceState<ImageBitmap?>(null, file.path) {
    value = withContext(Dispatchers.IO) { images.loadBitmapFile(file, px)?.asImageBitmap() }
  }
  Box(
    modifier.size(size).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
    contentAlignment = Alignment.Center,
  ) {
    bitmap?.let { Image(it, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
  }
}

/** Ways to get a photo of an item: the camera app, or a picture already on the phone. */
class PhotoActions(val takePhoto: () -> Unit, val choosePhoto: () -> Unit)

/**
 * Sets up the camera and photo picker. [onPicked] gets the picture's address; it is only good
 * until it has been copied, which the view model does straight away.
 */
@Composable
fun rememberPhotoActions(images: ImageStore, onPicked: (Uri) -> Unit, onError: (String) -> Unit): PhotoActions {
  val context = LocalContext.current
  val picked = rememberUpdatedState(onPicked)
  val failed = rememberUpdatedState(onError)
  // Kept as text so it survives the activity being recreated while the camera app is open.
  var pending by rememberSaveable { mutableStateOf<String?>(null) }

  val take = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
    val uri = pending?.let(Uri::parse)
    pending = null
    if (ok && uri != null) picked.value(uri)
  }
  val choose = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
    if (uri != null) picked.value(uri)
  }

  fun launchCamera() {
    val ok = runCatching {
      val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", images.newCaptureFile())
      pending = uri.toString()
      take.launch(uri)
    }.isSuccess
    if (!ok) failed.value("Couldn't open the camera")
  }

  // The app declares the camera permission for scanning, so Android only lets the camera app
  // take a photo for it once that permission is granted.
  val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
    if (granted) launchCamera() else failed.value("The camera is needed to take a photo")
  }

  return remember(take, choose, askCamera) {
    PhotoActions(
      takePhoto = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
          launchCamera()
        } else {
          askCamera.launch(Manifest.permission.CAMERA)
        }
      },
      choosePhoto = {
        runCatching {
          choose.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }.onFailure { failed.value("Couldn't open your photos") }
      },
    )
  }
}
