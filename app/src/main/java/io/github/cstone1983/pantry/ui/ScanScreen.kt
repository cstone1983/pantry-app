@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.cstone1983.pantry.ui

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn as AndroidXOptIn
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import io.github.cstone1983.pantry.domain.Categories
import io.github.cstone1983.pantry.domain.ExpiryChoice
import io.github.cstone1983.pantry.domain.ScanDebouncer
import io.github.cstone1983.pantry.domain.ScanMode
import java.util.concurrent.Executors

/** Pick a mode once, then scan items one after another: one scan, one action, no forms. */
@Composable
fun ScanScreen(vm: MainViewModel, state: UiState) {
  val context = LocalContext.current
  val mode by vm.scanMode.collectAsStateWithLifecycle()
  val newItem by vm.newItem.collectAsStateWithLifecycle()
  var hasCamera by remember {
    mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
  }
  val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasCamera = it }
  LaunchedEffect(Unit) { if (!hasCamera) askCamera.launch(Manifest.permission.CAMERA) }
  var typed by remember { mutableStateOf("") }
  var torch by remember { mutableStateOf(false) }
  val debouncer = remember { ScanDebouncer() }
  val beeper = remember { runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 60) }.getOrNull() }
  DisposableEffect(Unit) { onDispose { beeper?.release() } }

  Column(Modifier.fillMaxSize()) {
    Row(
      Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      ScanMode.entries.forEach { m -> FilterChip(selected = mode == m, onClick = { vm.setScanMode(m) }, label = { Text(m.label) }) }
    }
    Text(
      when (mode) {
        ScanMode.ADD -> "Each scan adds one to stock, with the usual place and date."
        ScanMode.USE -> "Each scan uses one up. Opened packs go first, then the oldest."
        ScanMode.OPEN -> "Each scan marks one opened, which moves its date earlier where that matters."
        ScanMode.TOSS -> "Each scan records one thrown out."
        ScanMode.LIST -> "Each scan puts the item on the shopping list."
      },
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(horizontal = 16.dp),
    )
    Box(Modifier.weight(1f).fillMaxWidth().padding(12.dp)) {
      if (hasCamera) {
        CameraScanner(
          active = newItem == null,
          torch = torch,
          onCode = { code ->
            if (debouncer.accept(code, System.currentTimeMillis())) {
              runCatching { beeper?.startTone(ToneGenerator.TONE_PROP_BEEP, 120) }
              vm.onScanned(code)
            }
          },
          modifier = Modifier.fillMaxSize(),
        )
        FilledIconButton(onClick = { torch = !torch }, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) {
          Icon(if (torch) Icons.Filled.FlashlightOff else Icons.Filled.FlashlightOn, "Light")
        }
      } else {
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
          Text("The camera is needed to scan barcodes.")
          Button(onClick = { askCamera.launch(Manifest.permission.CAMERA) }) { Text("Allow camera") }
        }
      }
    }
    Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
      OutlinedTextField(
        value = typed, onValueChange = { typed = it.filter { c -> !c.isWhitespace() } }, singleLine = true,
        placeholder = { Text("Or type a barcode") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { if (typed.isNotBlank()) { vm.onScanned(typed); typed = "" } }),
        modifier = Modifier.weight(1f),
      )
      TextButton(enabled = typed.isNotBlank(), onClick = { vm.onScanned(typed); typed = "" }) { Text("Go") }
    }
  }

  newItem?.let { NewItemDialog(vm, state, it) }
}

/** Camera preview that reports barcodes. Analysis pauses while [active] is false. */
@Composable
private fun CameraScanner(active: Boolean, torch: Boolean, onCode: (String) -> Unit, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val owner = LocalLifecycleOwner.current
  val previewView = remember { PreviewView(context) }
  val activeNow = rememberUpdatedState(active)
  val callback = rememberUpdatedState(onCode)
  var camera by remember { mutableStateOf<Camera?>(null) }

  DisposableEffect(owner) {
    val executor = Executors.newSingleThreadExecutor()
    val scanner = BarcodeScanning.getClient(
      BarcodeScannerOptions.Builder().setBarcodeFormats(
        Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E,
        Barcode.FORMAT_CODE_128, Barcode.FORMAT_CODE_39, Barcode.FORMAT_QR_CODE,
      ).build(),
    )
    val future = ProcessCameraProvider.getInstance(context)
    future.addListener({
      val provider = runCatching { future.get() }.getOrNull() ?: return@addListener
      val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
      val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
      analysis.setAnalyzer(executor) { proxy -> analyze(proxy, scanner, activeNow.value) { callback.value(it) } }
      runCatching {
        provider.unbindAll()
        camera = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
      }
    }, ContextCompat.getMainExecutor(context))
    onDispose {
      runCatching { future.get().unbindAll() }
      scanner.close()
      executor.shutdown()
    }
  }
  LaunchedEffect(camera, torch) { camera?.cameraControl?.enableTorch(torch) }
  AndroidView(factory = { previewView }, modifier = modifier)
}

@AndroidXOptIn(ExperimentalGetImage::class)
private fun analyze(
  proxy: androidx.camera.core.ImageProxy,
  scanner: com.google.mlkit.vision.barcode.BarcodeScanner,
  active: Boolean,
  onCode: (String) -> Unit,
) {
  val media = proxy.image
  if (media == null || !active) {
    proxy.close()
    return
  }
  val input = InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees)
  scanner.process(input)
    .addOnSuccessListener { codes -> codes.firstNotNullOfOrNull { it.rawValue }?.let(onCode) }
    .addOnCompleteListener { proxy.close() }
}

/** The picture that will be saved with a new item, with ways to take or pick a different one. */
@Composable
private fun NewItemPicture(vm: MainViewModel, pending: NewItemState, category: String, photos: PhotoActions) {
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    val file = pending.picture
    if (file != null) {
      PreviewPicture(vm.images, file, 96.dp)
    } else {
      ProductPicture(vm.images, null, category, 96.dp)
    }
    Column(Modifier.weight(1f)) {
      Text(
        when {
          pending.fetchingPicture -> "Getting the picture…"
          file != null && pending.pictureIsOwn -> "Your photo"
          file != null -> "Photo from Open Food Facts"
          else -> "No picture found. Take one so it's easy to spot in your lists."
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Row {
        TextButton(onClick = photos.takePhoto) { Text(if (file == null) "Take photo" else "Retake") }
        TextButton(onClick = photos.choosePhoto) { Text("Choose") }
      }
    }
  }
}

/** A barcode the app hasn't seen: name it once (filled in from the lookup), or link it to a known item. */
@Composable
private fun NewItemDialog(vm: MainViewModel, state: UiState, pending: NewItemState) {
  val found = pending.found
  var name by remember(pending.code) { mutableStateOf("") }
  var category by remember(pending.code) { mutableStateOf("other") }
  var locationId by remember(pending.code) { mutableStateOf<String?>(null) }
  var count by remember(pending.code) { mutableStateOf(1) }
  var expiry by remember(pending.code) { mutableStateOf<ExpiryChoice>(ExpiryChoice.Suggested) }
  var linking by remember(pending.code) { mutableStateOf(false) }
  var filled by remember(pending.code) { mutableStateOf(false) }
  LaunchedEffect(found) {
    if (found != null && !filled) {
      filled = true
      if (name.isBlank()) name = found.name
      category = found.categoryId
    }
  }
  val photos = rememberPhotoActions(vm.images, onPicked = { vm.setNewItemPhoto(it) }, onError = { vm.say(it) })
  val placeId = locationId
    ?: (state.locations.firstOrNull { it.kind == Categories.get(category).home } ?: state.locations.firstOrNull())?.id
  val kind = state.locations.firstOrNull { it.id == placeId }?.kind

  AlertDialog(
    onDismissRequest = { vm.dismissNewItem() },
    title = { Text(if (linking) "Which item is this?" else "New barcode") },
    text = {
      Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(pending.code, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (linking) {
          state.products.forEach { p -> TextButton(onClick = { vm.linkNewItem(p.id) }) { Text(p.name) } }
        } else {
          when {
            pending.lookingUp -> Row(verticalAlignment = Alignment.CenterVertically) {
              CircularProgressIndicator(Modifier.padding(end = 8.dp))
              Text("Looking it up…")
            }
            found != null -> Text(
              "Found on ${found.source}" + (found.brand?.let { ": $it" } ?: "") + (found.size?.let { ", $it" } ?: ""),
              style = MaterialTheme.typography.bodySmall,
            )
            else -> Text("Not found online. Give it a name and the app will remember it.", style = MaterialTheme.typography.bodySmall)
          }
          if (!pending.lookingUp) NewItemPicture(vm, pending, category, photos)
          OutlinedTextField(
            name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
          )
          CategoryPicker(category, { category = it })
          if (pending.mode == ScanMode.ADD) {
            LocationPicker(state.locations, placeId, { locationId = it })
            CountStepper(count, { count = it })
            ExpiryField(expiry, suggestedExpiry(category, kind, state.today), state.today) { expiry = it }
          } else if (pending.mode == ScanMode.LIST) {
            CountStepper(count, { count = it })
          }
          if (state.products.isNotEmpty()) {
            TextButton(onClick = { linking = true }) { Text("It's an item I already have") }
          }
        }
      }
    },
    confirmButton = {
      if (!linking) {
        TextButton(
          enabled = name.isNotBlank() && placeId != null,
          onClick = { vm.saveNewItem(name.trim(), category, placeId!!, count, expiry) },
        ) { Text(if (pending.mode == ScanMode.ADD) "Save and add" else "Save") }
      }
    },
    dismissButton = {
      TextButton(onClick = { if (linking) linking = false else vm.dismissNewItem() }) { Text(if (linking) "Back" else "Cancel") }
    },
  )
}
