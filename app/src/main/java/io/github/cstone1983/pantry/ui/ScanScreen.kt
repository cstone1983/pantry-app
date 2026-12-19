@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.AddShoppingCart
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.RemoveCircle
import androidx.compose.material.icons.filled.ShoppingCartCheckout
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import io.github.cstone1983.pantry.domain.Categories
import io.github.cstone1983.pantry.domain.ClaudeAnswer
import io.github.cstone1983.pantry.domain.ExpiryChoice
import io.github.cstone1983.pantry.domain.ItemMatch
import io.github.cstone1983.pantry.domain.NewItemAction
import io.github.cstone1983.pantry.domain.ScanDebouncer
import io.github.cstone1983.pantry.domain.ScanMode
import io.github.cstone1983.pantry.domain.ScanModes
import java.util.concurrent.Executors

/** The camera reads barcodes; what each scan does is the mode picked below it. */
fun ScanMode.icon(): ImageVector = when (this) {
  ScanMode.ADD -> Icons.Filled.AddCircle
  ScanMode.USE -> Icons.Filled.RemoveCircle
  ScanMode.PUT_AWAY -> Icons.Filled.ShoppingCartCheckout
  ScanMode.OPEN -> Icons.Filled.LockOpen
  ScanMode.TOSS -> Icons.Filled.Delete
  ScanMode.LIST -> Icons.Filled.AddShoppingCart
}

/** What the mode is doing, as a short heading over the camera. */
fun ScanMode.doing(): String = when (this) {
  ScanMode.ADD -> "Adding"
  ScanMode.USE -> "Using up"
  ScanMode.PUT_AWAY -> "Putting away"
  ScanMode.OPEN -> "Opening"
  ScanMode.TOSS -> "Throwing out"
  ScanMode.LIST -> "Adding to the list"
}

/** The banner's second line when scans go to one chosen place. */
fun ScanMode.placeHint(place: String): String = when (this) {
  ScanMode.PUT_AWAY -> "Each scan adds 1 to $place and takes it off the list"
  else -> "Each scan adds 1 to $place, with the usual date"
}

fun ScanMode.hint(): String = when (this) {
  ScanMode.ADD -> "Each scan adds 1, with the usual place and date"
  ScanMode.USE -> "Each scan uses 1 up. Opened packs go first."
  ScanMode.PUT_AWAY -> "Each scan adds 1 to stock and takes it off the list"
  ScanMode.OPEN -> "Each scan marks 1 opened"
  ScanMode.TOSS -> "Each scan records 1 thrown out"
  ScanMode.LIST -> "Each scan puts the item on the shopping list"
}

/**
 * Pick a mode once, then scan items one after another: one scan, one action, no forms.
 * On a wide screen (the open Fold) the camera sits on the left and the controls on the right;
 * on a narrow one the controls sit under the camera. Either way they are outside the camera's box.
 */
@Composable
fun ScanScreen(vm: MainViewModel, state: UiState) {
  val context = LocalContext.current
  val mode by vm.scanMode.collectAsStateWithLifecycle()
  val newItem by vm.newItem.collectAsStateWithLifecycle()
  val scans by vm.scans.collectAsStateWithLifecycle()
  val notice by vm.modeNotice.collectAsStateWithLifecycle()
  val chosenPlace by vm.scanPlace.collectAsStateWithLifecycle()
  // Add and Put away can send a run of scans to one place; the other modes don't put anything anywhere.
  val placesApply = mode == ScanMode.ADD || mode == ScanMode.PUT_AWAY
  val place = state.locations.firstOrNull { it.id == chosenPlace }
  var hasCamera by remember {
    mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
  }
  val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasCamera = it }
  LaunchedEffect(Unit) { if (!hasCamera) askCamera.launch(Manifest.permission.CAMERA) }
  var typing by remember { mutableStateOf(false) }
  var doneShopping by remember { mutableStateOf(false) }
  var torch by remember { mutableStateOf(false) }
  val debouncer = remember { ScanDebouncer() }
  val beeper = remember { runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 60) }.getOrNull() }
  DisposableEffect(Unit) { onDispose { beeper?.release() } }

  // Tell the view model when the screen is in use, so the mode only resets after time away.
  val owner = LocalLifecycleOwner.current
  DisposableEffect(owner) {
    val observer = LifecycleEventObserver { _, e ->
      when (e) {
        Lifecycle.Event.ON_START -> vm.onScanScreen(true)
        Lifecycle.Event.ON_STOP -> vm.onScanScreen(false)
        else -> Unit
      }
    }
    owner.lifecycle.addObserver(observer)
    onDispose {
      owner.lifecycle.removeObserver(observer)
      vm.onScanScreen(false)
    }
  }

  val onCode: (String) -> Unit = { code ->
    if (debouncer.accept(code, System.currentTimeMillis())) {
      runCatching { beeper?.startTone(ToneGenerator.TONE_PROP_BEEP, 120) }
      vm.onScanned(code)
    }
  }
  // Produce, bulk food, leftovers: a photo instead of a barcode, for Claude to name.
  val noBarcodePhoto = rememberPhotoActions(vm.images, onPicked = { vm.startNoBarcode(it, mode) }, onError = { vm.say(it) })
  val camera: @Composable (Modifier) -> Unit = { m ->
    CameraPanel(
      hasCamera = hasCamera, active = newItem == null, torch = torch, mode = mode,
      placeName = if (placesApply) place?.name else null,
      onTorch = { torch = !torch }, onType = { typing = true },
      onNoBarcode = if (mode in NO_BARCODE_MODES) ({ noBarcodePhoto.takePhoto() }) else null,
      onAllow = { askCamera.launch(Manifest.permission.CAMERA) }, onCode = onCode, modifier = m,
    )
  }
  val wide = LocalConfiguration.current.screenWidthDp >= WIDE_DP

  if (wide) {
    Row(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
      camera(Modifier.weight(1.15f).fillMaxHeight())
      Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
        ModePicker(mode, wrap = true) { vm.setScanMode(it) }
        if (placesApply) PlacePicker(state, place?.id, wrap = true) { vm.setScanPlace(it) }
        notice?.let { ModeNotice(it) { vm.dismissModeNotice() } }
        if (mode == ScanMode.PUT_AWAY) DoneShoppingButton { doneShopping = true }
        ScanLog(vm, scans, max = 8)
      }
    }
  } else {
    Column(Modifier.fillMaxSize()) {
      camera(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp))
      ModePicker(mode, wrap = false) { vm.setScanMode(it) }
      if (placesApply) PlacePicker(state, place?.id, wrap = false) { vm.setScanPlace(it) }
      notice?.let { ModeNotice(it) { vm.dismissModeNotice() } }
      if (mode == ScanMode.PUT_AWAY) DoneShoppingButton { doneShopping = true }
      ScanLog(vm, scans, max = 1)
    }
  }

  if (typing) TypeBarcodeDialog(onDismiss = { typing = false }) { vm.onScanned(it); typing = false }
  if (doneShopping) DoneShoppingDialog(vm, state) { doneShopping = false }
  newItem?.let { NewItemDialog(vm, state, it, startPlaceId = if (placesApply) place?.id else null) }
}

/** The camera in a rounded box, with the mode over it and the light and keyboard buttons. */
@Composable
private fun CameraPanel(
  hasCamera: Boolean,
  active: Boolean,
  torch: Boolean,
  mode: ScanMode,
  placeName: String?,
  onTorch: () -> Unit,
  onType: () -> Unit,
  /** Take a photo of something with no barcode; null in modes where that makes no sense. */
  onNoBarcode: (() -> Unit)?,
  onAllow: () -> Unit,
  onCode: (String) -> Unit,
  modifier: Modifier,
) {
  Box(modifier.testTag("camera").clip(RoundedCornerShape(24.dp)).background(Color(0xFF0B0D0C))) {
    if (hasCamera) {
      CameraScanner(active = active, torch = torch, onCode = onCode, modifier = Modifier.fillMaxSize())
      Viewfinder(Modifier.fillMaxSize())
    } else {
      Column(
        Modifier.align(Alignment.Center).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text("The camera is needed to scan barcodes.", color = Color.White)
        Button(onClick = onAllow) { Text("Allow camera") }
      }
    }
    if (onNoBarcode != null) {
      Surface(
        onClick = onNoBarcode,
        shape = RoundedCornerShape(22.dp),
        color = Color(0xB810130F),
        contentColor = Color.White,
        modifier = Modifier.align(Alignment.TopStart).padding(12.dp).height(44.dp).testTag("noBarcode"),
      ) {
        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
          Icon(Icons.Filled.CameraAlt, null, Modifier.size(18.dp))
          Text("No barcode", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelLarge)
        }
      }
    }
    Row(Modifier.align(Alignment.TopEnd).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      OverlayButton(Icons.Filled.Keyboard, "Type a barcode", onType)
      if (hasCamera) OverlayButton(if (torch) Icons.Filled.FlashlightOff else Icons.Filled.FlashlightOn, "Light", onTorch)
    }
    ModeBanner(mode, placeName, Modifier.align(Alignment.BottomStart).padding(12.dp))
  }
}

@Composable
private fun OverlayButton(icon: ImageVector, label: String, onClick: () -> Unit) {
  IconButton(
    onClick = onClick,
    colors = IconButtonDefaults.iconButtonColors(containerColor = Color(0xB810130F), contentColor = Color.White),
    modifier = Modifier.size(44.dp),
  ) { Icon(icon, label) }
}

/** Corner marks in the middle of the camera, where the barcode goes. */
@Composable
private fun Viewfinder(modifier: Modifier) {
  val accent = Color(0xFF7FD6A0)
  Canvas(modifier) {
    val w = size.width * 0.7f
    val h = minOf(size.height * 0.4f, w * 0.6f)
    val left = (size.width - w) / 2
    val top = (size.height - h) / 2
    val arm = minOf(w, h) * 0.18f
    val stroke = 4.dp.toPx()
    fun corner(x: Float, y: Float, dx: Float, dy: Float) {
      drawLine(accent, Offset(x, y), Offset(x + dx * arm, y), stroke, StrokeCap.Round)
      drawLine(accent, Offset(x, y), Offset(x, y + dy * arm), stroke, StrokeCap.Round)
    }
    corner(left, top, 1f, 1f)
    corner(left + w, top, -1f, 1f)
    corner(left, top + h, 1f, -1f)
    corner(left + w, top + h, -1f, -1f)
  }
}

/** Says what a scan will do right now, over the camera picture. */
@Composable
private fun ModeBanner(mode: ScanMode, placeName: String?, modifier: Modifier) {
  Row(
    modifier.background(Color(0xB810130F), RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(Modifier.size(32.dp).background(Color(0xFF7FD6A0), CircleShape), contentAlignment = Alignment.Center) {
      Icon(mode.icon(), null, tint = Color(0xFF10130F), modifier = Modifier.size(20.dp))
    }
    Column(Modifier.padding(start = 10.dp)) {
      Text(mode.doing() + (placeName?.let { " to $it" } ?: ""), color = Color.White, style = MaterialTheme.typography.titleSmall)
      Text(if (placeName != null) mode.placeHint(placeName) else mode.hint(), color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall)
    }
  }
}

/** The mode buttons, always outside the camera's box. */
@Composable
private fun ModePicker(mode: ScanMode, wrap: Boolean, onPick: (ScanMode) -> Unit) {
  GroupLabel("Mode", modifier = Modifier.padding(top = 4.dp))
  val chip: @Composable (ScanMode) -> Unit = { m -> PillChip(selected = mode == m, onClick = { onPick(m) }, label = m.label, icon = m.icon()) }
  if (wrap) {
    FlowRow(
      Modifier.fillMaxWidth().testTag("modes").padding(horizontal = 16.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) { ScanMode.entries.forEach { chip(it) } }
  } else {
    Row(
      Modifier.fillMaxWidth().testTag("modes").horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) { ScanMode.entries.forEach { chip(it) } }
  }
}

/**
 * Where Add and Put away scans go: each item's usual place, or one place for a whole run (a bag
 * of spices into the spice drawer). Goes back to the usual place with the mode, after time away.
 */
@Composable
private fun PlacePicker(state: UiState, placeId: String?, wrap: Boolean, onPick: (String?) -> Unit) {
  GroupLabel("Put in", modifier = Modifier.padding(top = 4.dp))
  val chips: @Composable () -> Unit = {
    PillChip(selected = placeId == null, onClick = { onPick(null) }, label = "Usual place")
    state.locations.forEach { l -> PillChip(selected = placeId == l.id, onClick = { onPick(l.id) }, label = l.name) }
  }
  if (wrap) {
    FlowRow(
      Modifier.fillMaxWidth().testTag("places").padding(horizontal = 16.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) { chips() }
  } else {
    Row(
      Modifier.fillMaxWidth().testTag("places").horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) { chips() }
  }
}

/** The note shown when the mode went back to "use up" by itself. */
@Composable
private fun ModeNotice(text: String, onDismiss: () -> Unit) {
  Row(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
      .background(pantryColors.warnBg, RoundedCornerShape(16.dp)).padding(start = 14.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(text, color = pantryColors.warn, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    TextButton(onClick = onDismiss) { Text("OK") }
  }
}

@Composable
private fun DoneShoppingButton(onClick: () -> Unit) {
  OutlinedButton(
    onClick = onClick, border = BorderStroke(1.dp, pantryColors.line),
    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
  ) { Text("Done shopping") }
}

/** The last scan (and, with room, the ones before it), each with Undo and "One more". */
@Composable
private fun ScanLog(vm: MainViewModel, scans: List<ScanEntry>, max: Int) {
  val last = scans.firstOrNull()
  GroupLabel("Last scan")
  if (last == null) {
    Text(
      "Nothing scanned yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp),
    )
    return
  }
  GroupCard(Modifier.padding(bottom = 8.dp)) { ScanRow(vm, last, big = true) }
  val earlier = scans.drop(1).take(max - 1)
  if (earlier.isNotEmpty()) {
    GroupLabel("Earlier", scans.size - 1)
    GroupCard(Modifier.padding(bottom = 16.dp)) {
      earlier.forEachIndexed { i, e ->
        if (i > 0) RowDivider()
        ScanRow(vm, e, big = false)
      }
    }
  }
}

@Composable
private fun ScanRow(vm: MainViewModel, e: ScanEntry, big: Boolean) {
  Column(Modifier.fillMaxWidth().padding(12.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      ProductPicture(vm.images, e.imageFile, e.category, if (big) 48.dp else 40.dp)
      Column(Modifier.weight(1f).padding(start = 12.dp)) {
        Text(e.name, style = if (big) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
          e.text, style = MaterialTheme.typography.bodySmall,
          color = if (e.undone) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
          fontWeight = if (e.undone) FontWeight.Normal else FontWeight.SemiBold,
          maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
      }
    }
    if (!e.undone && (e.eventId != null || e.offerList)) {
      Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
        if (e.offerList && e.productId != null) TextButton(onClick = { vm.addProductToList(e.productId) }) { Text("Add to list") }
        if (big && e.mode != null) TextButton(onClick = { vm.repeatScan(e) }) { Text("One more") }
        if (e.eventId != null) TextButton(onClick = { vm.undoScan(e) }) { Text("Undo") }
      }
    }
  }
}

@Composable
private fun TypeBarcodeDialog(onDismiss: () -> Unit, onGo: (String) -> Unit) {
  var typed by remember { mutableStateOf("") }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Type a barcode") },
    text = {
      OutlinedTextField(
        value = typed, onValueChange = { typed = it.filter { c -> !c.isWhitespace() } }, singleLine = true,
        placeholder = { Text("The numbers under the bars") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { if (typed.isNotBlank()) onGo(typed) }),
        modifier = Modifier.fillMaxWidth(),
      )
    },
    confirmButton = { TextButton(enabled = typed.isNotBlank(), onClick = { onGo(typed) }) { Text("Go") } },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}

/** After putting the shopping away: what's still on the list, to keep or take off. */
@Composable
private fun DoneShoppingDialog(vm: MainViewModel, state: UiState, onDismiss: () -> Unit) {
  val left = state.list
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(if (left.isEmpty()) "All put away" else "Still on the list") },
    text = {
      if (left.isEmpty()) {
        Text("Nothing is left on the shopping list.")
      } else {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text("You didn't scan these. Keep them on the list for next time, or take them off?")
          left.forEach { Text("• " + (if (it.qty > 1) "${it.qty} × " else "") + it.name) }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = { if (left.isNotEmpty()) vm.clearFromList(left.map { it.id }); onDismiss() }) {
        Text(if (left.isEmpty()) "OK" else "Take them off")
      }
    },
    dismissButton = { if (left.isNotEmpty()) TextButton(onClick = onDismiss) { Text("Keep them") } },
  )
}

/** Camera preview that reports barcodes. Analysis pauses while [active] is false. */
@Composable
private fun CameraScanner(active: Boolean, torch: Boolean, onCode: (String) -> Unit, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val owner = LocalLifecycleOwner.current
  // A TextureView rather than the default SurfaceView. A SurfaceView ignores the rounded box it
  // sits in: scaled to fill, it spilled past the box on the open Fold and blanked the mode
  // buttons drawn above it.
  val previewView = remember {
    PreviewView(context).apply {
      implementationMode = PreviewView.ImplementationMode.COMPATIBLE
      scaleType = PreviewView.ScaleType.FILL_CENTER
    }
  }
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

/**
 * The photo for a new item. Open Food Facts' photo shows large with a choice to keep it or take
 * one's own; with no photo, taking one is the main button.
 */
@Composable
private fun NewItemPicture(vm: MainViewModel, pending: NewItemState, category: String, photos: PhotoActions) {
  Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
    val shown = pending.picture
    Box(Modifier.size(160.dp), contentAlignment = Alignment.Center) {
      when {
        shown != null -> PreviewPicture(vm.images, shown, 160.dp)
        pending.fetchingPicture -> Box(
          Modifier.size(160.dp).background(pantryColors.thumb, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center,
        ) { CircularProgressIndicator() }
        else -> ProductPicture(vm.images, null, category, 160.dp)
      }
    }
    val pictureFrom = pending.found?.source ?: pending.claudeAnswer?.foundOn ?: "Open Food Facts"
    Text(
      when {
        pending.pictureIsOwn -> "Your photo"
        pending.downloaded != null -> "Photo from $pictureFrom"
        pending.fetchingPicture -> "Getting the photo from $pictureFrom…"
        else -> "No photo found. Take one so it's easy to spot in your lists."
      },
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(top = 6.dp),
    )
    val hasDownloaded = pending.downloaded != null
    Row(
      Modifier.fillMaxWidth().padding(top = 6.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      when {
        // The downloaded photo is the one: keeping it is already chosen; one's own is one tap away.
        hasDownloaded && !pending.pictureIsOwn -> {
          FilledTonalButton(onClick = {}) {
            Icon(Icons.Filled.CheckCircle, null, Modifier.size(18.dp))
            Text("Use this photo", Modifier.padding(start = 6.dp))
          }
          OutlinedButton(onClick = photos.takePhoto) { Text("Take my own") }
        }
        pending.pictureIsOwn -> {
          OutlinedButton(onClick = photos.takePhoto) { Text("Retake") }
          if (hasDownloaded) OutlinedButton(onClick = { vm.useOwnNewItemPhoto(false) }) { Text("Use theirs") }
        }
        else -> {
          Button(onClick = photos.takePhoto) {
            Icon(Icons.Filled.CameraAlt, null, Modifier.size(18.dp))
            Text("Take my own", Modifier.padding(start = 6.dp))
          }
        }
      }
    }
    TextButton(onClick = photos.choosePhoto) { Text("Choose from your photos") }
  }
}

/** What Claude saw about a loose item, in a few words; null for packaged things. */
internal fun looseText(a: ClaudeAnswer): String? {
  if (!a.loose && a.count <= 1) return null
  val counted = when {
    a.count <= 0 -> null
    a.unit == null || a.unit == "each" -> "${a.count} counted in the photo"
    else -> "${a.count} ${a.unit}${if (a.count == 1) "" else "s"} counted in the photo"
  }
  return listOfNotNull(if (a.loose) "Sold loose" else null, counted).joinToString(", ").ifEmpty { null }
}

/**
 * Claude's part of the new-barcode window: asking, the request for a front photo, and Claude's
 * answer to accept or turn down. Accepting only fills the fields; the item saves with Save.
 */
@Composable
private fun ClaudePanel(vm: MainViewModel, pending: NewItemState, onUse: (ClaudeAnswer) -> Unit, frontPhoto: PhotoActions) {
  val step = pending.claude
  if (step == ClaudeStep.OFF || step == ClaudeStep.TURNED_DOWN) return
  val muted = MaterialTheme.colorScheme.onSurfaceVariant
  Column(
    Modifier.fillMaxWidth().background(pantryColors.thumb, RoundedCornerShape(12.dp)).padding(12.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    when (step) {
      ClaudeStep.ASKING_BARCODE, ClaudeStep.READING_PHOTO -> Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Text(
          when {
            step == ClaudeStep.ASKING_BARCODE -> "Claude is looking this barcode up online…"
            pending.noBarcode -> "Claude is looking at your photo…"
            else -> "Claude is reading the label…"
          },
          style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 8.dp),
        )
      }
      ClaudeStep.NEEDS_PHOTO -> {
        Text(
          "Claude couldn't find this barcode online. Take a photo of the front and Claude will read the label.",
          style = MaterialTheme.typography.bodySmall,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
          Button(onClick = frontPhoto.takePhoto) {
            Icon(Icons.Filled.CameraAlt, null, Modifier.size(18.dp))
            Text("Photo of the front", Modifier.padding(start = 6.dp))
          }
          TextButton(onClick = frontPhoto.choosePhoto) { Text("Choose one") }
        }
      }
      ClaudeStep.ANSWERED -> pending.claudeAnswer?.let { a ->
        Text("Claude thinks this is", style = MaterialTheme.typography.labelMedium, color = muted)
        Text(a.name, style = MaterialTheme.typography.titleSmall)
        listOfNotNull(a.brand, a.size).joinToString(", ").takeIf { it.isNotEmpty() }?.let {
          Text(it, style = MaterialTheme.typography.bodySmall)
        }
        a.foundOn?.let { Text("Found on $it", style = MaterialTheme.typography.bodySmall, color = muted) }
        looseText(a)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = muted) }
        if (a.confidence < 0.85) {
          Text("Claude isn't fully sure, so check it before you save.", style = MaterialTheme.typography.bodySmall, color = muted)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          Button(onClick = { onUse(a); vm.useClaudeAnswer() }) { Text("Use this") }
          TextButton(onClick = { vm.turnDownClaudeAnswer() }) { Text("Not it") }
        }
      }
      ClaudeStep.USED -> Text(
        "Filled in from Claude. Change anything that's wrong, then save.",
        style = MaterialTheme.typography.bodySmall, color = muted,
      )
      ClaudeStep.NOT_KNOWN -> Text(
        if (pending.noBarcode) "Claude couldn't tell what this is. Retake the photo closer, or give it a name yourself."
        else "Claude couldn't tell what this is from the photo. Give it a name yourself.",
        style = MaterialTheme.typography.bodySmall, color = muted,
      )
      ClaudeStep.FAILED -> Text(pending.claudeProblem ?: "Couldn't reach Claude.", style = MaterialTheme.typography.bodySmall, color = muted)
      ClaudeStep.OFF, ClaudeStep.TURNED_DOWN -> Unit
    }
  }
}

/**
 * A barcode the app hasn't seen: name it once (filled in from the lookup), then put it in stock,
 * on the list, or just save it. The choice starts on what the scan mode suggests.
 */
@Composable
internal fun NewItemDialog(vm: MainViewModel, state: UiState, pending: NewItemState, startPlaceId: String?) {
  val found = pending.found
  var name by remember(pending.code) { mutableStateOf("") }
  var category by remember(pending.code) { mutableStateOf("other") }
  var locationId by remember(pending.code) { mutableStateOf(startPlaceId) }
  var count by remember(pending.code) { mutableStateOf(1) }
  var expiry by remember(pending.code) { mutableStateOf<ExpiryChoice>(ExpiryChoice.Suggested) }
  var linking by remember(pending.code) { mutableStateOf(false) }
  var filled by remember(pending.code) { mutableStateOf(false) }
  var action by remember(pending.code) { mutableStateOf(ScanModes.newItemAction(pending.mode)) }
  var brand by remember(pending.code) { mutableStateOf("") }
  var size by remember(pending.code) { mutableStateOf("") }
  val usingClaude = pending.claude == ClaudeStep.USED
  // A loose item (produce, bulk) is counted by the piece, so Claude's count and unit matter more than a size.
  val loose = usingClaude && pending.claudeAnswer?.loose == true
  val unit = pending.claudeAnswer?.takeIf { usingClaude }?.unit?.takeIf { it != "each" }
  // Saving under the exact name of a saved item adds to that item (PantryRepository.createProduct).
  val known = name.trim().takeIf { it.isNotEmpty() }?.let { n -> state.products.firstOrNull { it.name.equals(n, ignoreCase = true) } }
  // Items "It's different" was said to, in this dialog.
  var notThese by remember(pending.code) { mutableStateOf(setOf<String>()) }
  // What the lookup or Claude called it, to look for an item already saved under another wording.
  val likeName = name.ifBlank { pending.claudeAnswer?.name.orEmpty() }.trim()
  val likeBrand = brand.ifBlank { found?.brand ?: pending.claudeAnswer?.brand.orEmpty() }.trim().ifEmpty { null }
  val like = likeName.takeIf { it.isNotEmpty() }?.let { ItemMatch.Item("", it, likeBrand) }
  val suggestion = if (known != null || like == null || pending.lookingUp) null else {
    ItemMatch.matches(like, state.matchItems()).firstOrNull { it.item.id !in notThese }?.let { state.product(it.item.id) }
  }
  LaunchedEffect(found) {
    if (found != null && !filled) {
      filled = true
      if (name.isBlank()) name = found.name
      category = found.categoryId
    }
  }
  val photos = rememberPhotoActions(vm.images, onPicked = { vm.setNewItemPhoto(it) }, onError = { vm.say(it) })
  val frontPhoto = rememberPhotoActions(vm.images, onPicked = { vm.identifyFromPhoto(it) }, onError = { vm.say(it) })
  val placeId = locationId
    ?: (state.locations.firstOrNull { it.kind == Categories.get(category).home } ?: state.locations.firstOrNull())?.id
  val kind = state.locations.firstOrNull { it.id == placeId }?.kind

  AlertDialog(
    onDismissRequest = { vm.dismissNewItem() },
    title = { Text(if (linking) "Which item is this?" else if (pending.noBarcode) "No barcode" else "New barcode") },
    text = {
      Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!pending.noBarcode) {
          Text(pending.code, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (linking) {
          ItemPicker(state, like, excludeId = null) { vm.linkNewItem(it.id) }
        } else {
          when {
            pending.noBarcode -> if (pending.claude == ClaudeStep.OFF) Text(
              "Give it a name. Sign in to the household server in Settings and Claude can name it from the photo.",
              style = MaterialTheme.typography.bodySmall,
            )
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
          ClaudePanel(vm, pending, onUse = { a ->
            name = a.name
            brand = a.brand.orEmpty()
            size = a.size.orEmpty()
            category = a.categoryId
            if (a.count > 0) count = a.count
          }, frontPhoto = frontPhoto)
          // With no barcode, a new photo is a new question for Claude, not just a new picture.
          if (!pending.lookingUp) NewItemPicture(vm, pending, category, if (pending.noBarcode) frontPhoto else photos)
          suggestion?.let { same ->
            // Its own usual place, unless a place was picked here or on the Scan screen.
            val samePlace = locationId
              ?: same.defaultLocationId?.takeIf { id -> state.locations.any { it.id == id } }
              ?: placeId
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.medium) {
              Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Is this ${same.name}? You have ${state.inStock(same.id)} in stock.", style = MaterialTheme.typography.bodyMedium)
                Text(
                  if (pending.noBarcode) "Yes adds to that item instead of making a new one."
                  else "Yes adds to that item and remembers this barcode for it.",
                  style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                  Button(
                    enabled = samePlace != null,
                    onClick = {
                      vm.saveNewItem(
                        name.trim().ifEmpty { same.name }, category, samePlace!!, count, expiry, action,
                        brand = brand, size = size, intoProductId = same.id,
                      )
                    },
                  ) {
                    Text(
                      when (action) {
                        NewItemAction.STOCK -> "Yes, add to it"
                        NewItemAction.LIST -> "Yes, list it"
                        NewItemAction.SAVE -> "Yes, same item"
                      },
                    )
                  }
                  TextButton(onClick = { notThese = notThese + same.id }) { Text("It's different") }
                }
              }
            }
          }
          OutlinedTextField(
            name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
          )
          known?.let {
            Text(
              if (pending.noBarcode) "You already have ${it.name}. Saving adds to it."
              else "You already have ${it.name}. Saving adds to it and remembers this barcode for it.",
              style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          if (usingClaude && !loose && known == null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedTextField(brand, { brand = it }, label = { Text("Brand") }, singleLine = true, modifier = Modifier.weight(1f))
              OutlinedTextField(size, { size = it }, label = { Text("Size") }, singleLine = true, modifier = Modifier.weight(1f))
            }
          }
          CategoryPicker(category, { category = it })
          Text("Then", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            val choices = listOf(NewItemAction.STOCK to "Add to stock", NewItemAction.LIST to "Put on list", NewItemAction.SAVE to "Just save")
            choices.forEachIndexed { i, (a, label) ->
              SegmentedButton(
                selected = action == a, onClick = { action = a },
                shape = SegmentedButtonDefaults.itemShape(i, choices.size),
                icon = {},
              ) { Text(label, maxLines = 1, style = MaterialTheme.typography.labelMedium) }
            }
          }
          when (action) {
            NewItemAction.STOCK -> {
              LocationPicker(state.locations, placeId, { locationId = it })
              CountStepper(count, { count = it }, label = unit?.let { "How many (by the $it)" } ?: "How many")
              if (loose) {
                Text(
                  "Count it the way you use it up: each piece, or a bag or bunch as 1.",
                  style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
              ExpiryField(expiry, suggestedExpiry(category, kind, state.today), state.today) { expiry = it }
              if (pending.mode == ScanMode.PUT_AWAY) {
                Text(
                  "It comes off the shopping list too, if it's on it.",
                  style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
            NewItemAction.LIST -> CountStepper(count, { count = it })
            NewItemAction.SAVE -> Text(
              "The app will know it next time. It won't be in stock or on the list.",
              style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          if (state.products.isNotEmpty() && known == null) {
            TextButton(onClick = { linking = true }) { Text("It's an item I already have") }
          }
        }
      }
    },
    confirmButton = {
      if (!linking) {
        Button(
          enabled = name.isNotBlank() && placeId != null,
          onClick = { vm.saveNewItem(name.trim(), category, placeId!!, count, expiry, action, brand = brand, size = size) },
        ) {
          Text(
            when (action) {
              NewItemAction.STOCK -> if (pending.mode == ScanMode.PUT_AWAY) "Save and put away" else "Save and add"
              NewItemAction.LIST -> "Save and list"
              NewItemAction.SAVE -> "Save"
            },
          )
        }
      }
    },
    dismissButton = {
      TextButton(onClick = { if (linking) linking = false else vm.dismissNewItem() }) { Text(if (linking) "Back" else "Cancel") }
    },
  )
}
