@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package io.github.cstone1983.pantry.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import io.github.cstone1983.pantry.data.IMAGE_OPEN_FOOD_FACTS
import io.github.cstone1983.pantry.data.ProductEntity
import io.github.cstone1983.pantry.domain.Dates
import io.github.cstone1983.pantry.domain.ExpiryChoice
import io.github.cstone1983.pantry.domain.Level
import java.text.DateFormat
import java.util.Date

/** One item: its piles in each place with quick actions, then its settings. */
@Composable
fun ProductScreen(vm: MainViewModel, state: UiState, productId: String, onBack: () -> Unit) {
  val product = state.product(productId)
  if (product == null) {
    // Deleted (or not loaded yet): go back once the data says it's gone.
    LaunchedEffect(state.loaded) { if (state.loaded) onBack() }
    return
  }
  val batches = state.batches.filter { it.product.id == productId }.sortedWith(compareBy({ it.location?.sortOrder }, { it.batch.expiresOn ?: Long.MAX_VALUE }))
  var adding by remember { mutableStateOf(false) }
  var deleting by remember { mutableStateOf(false) }
  var merging by remember { mutableStateOf(false) }
  val lead = vm.settings.leadDays

  Column(Modifier.fillMaxSize()) {
    TopAppBar(
      title = { Text(product.name) },
      navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
    )
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      PictureHeader(vm, state, product)
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${batches.sumOf { it.batch.count }} in stock", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = { vm.addProductToList(productId) }) { Text("Add to list") }
        Button(onClick = { adding = true }, modifier = Modifier.padding(start = 8.dp)) { Text("Add stock") }
      }
      batches.forEach { BatchCard(vm, state, it, lead) }

      ProductSettings(vm, product)

      val codes = state.barcodes[productId].orEmpty()
      Text("Barcodes", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
      if (codes.isEmpty()) Text("None yet. Scan it to remember its barcode.", color = MaterialTheme.colorScheme.onSurfaceVariant)
      codes.forEach { c ->
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(c, modifier = Modifier.weight(1f))
          IconButton(onClick = { vm.detachBarcode(c) }) { Icon(Icons.Filled.Close, "Forget this barcode") }
        }
      }

      val history = state.events.filter { it.productId == productId }.take(10)
      if (history.isNotEmpty()) {
        Text("Recent", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        history.forEach { e ->
          Text(
            "${fmt.format(Date(e.at))}  ${e.summary}${if (e.undone) " (undone)" else ""}",
            style = MaterialTheme.typography.bodySmall,
          )
        }
      }

      if (state.products.size > 1) {
        TextButton(onClick = { merging = true }) { Text("Merge with another item") }
      }
      TextButton(onClick = { deleting = true }) { Text("Delete this item", color = MaterialTheme.colorScheme.error) }
      Text("")
    }
  }

  if (adding) AddStockDialog(vm, state, product) { adding = false }
  if (merging) MergePickDialog(vm, state, product) { merging = false }
  if (deleting) {
    ConfirmDialog(
      "Delete ${product.name}?", "This removes the item and everything of it in stock. You can undo it right after.",
      "Delete", { deleting = false },
    ) { vm.deleteProduct(productId) }
  }
}

/** The item's picture, with ways to take one, pick one, fetch Open Food Facts' one, or remove it. */
@Composable
private fun PictureHeader(vm: MainViewModel, state: UiState, product: ProductEntity) {
  val fetching by vm.fetchingPictures.collectAsStateWithLifecycle()
  val photos = rememberPhotoActions(vm.images, onPicked = { vm.setOwnPhoto(product.id, it) }, onError = { vm.say(it) })
  val hasPicture = product.imageFile != null && vm.images.exists(product.imageFile)
  val hasCodes = state.barcodes[product.id].orEmpty().isNotEmpty()
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    ProductPicture(
      vm.images, product.imageFile, product.category, 140.dp,
      contentScale = if (hasPicture) ContentScale.Fit else ContentScale.Crop,
    )
    Column(Modifier.weight(1f)) {
      Text(
        when {
          product.id in fetching -> "Getting the picture…"
          hasPicture && product.imageSource == IMAGE_OPEN_FOOD_FACTS -> "Photo: Open Food Facts contributors (CC BY-SA)"
          hasPicture -> "Your photo"
          else -> "No picture yet"
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      TextButton(onClick = photos.takePhoto) { Text(if (hasPicture) "Take a new photo" else "Take photo") }
      TextButton(onClick = photos.choosePhoto) { Text("Choose from photos") }
      if (hasCodes && !(hasPicture && product.imageSource == IMAGE_OPEN_FOOD_FACTS)) {
        TextButton(enabled = product.id !in fetching, onClick = { vm.fetchPicture(product.id) }) { Text("Get from Open Food Facts") }
      }
      if (hasPicture) {
        TextButton(onClick = { vm.removePicture(product.id) }) { Text("Remove picture") }
      }
    }
  }
}

@Composable
private fun BatchCard(vm: MainViewModel, state: UiState, row: BatchRow, lead: Int) {
  val b = row.batch
  var moving by remember { mutableStateOf(false) }
  var editing by remember { mutableStateOf(false) }
  Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${row.location?.name ?: "?"} · ${b.count}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        b.expiresOn?.let { Text(Dates.relative(it, state.today), color = expiryColor(it, state.today, lead)) }
      }
      val notes = buildList {
        b.openedOn?.let { add("Opened ${Dates.formatShort(it)}") }
        b.frozenOn?.let { add("Frozen ${Dates.formatShort(it)}") }
        add("Added ${Dates.formatShort(b.addedOn)}")
      }
      Text(notes.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      if (b.openedOn != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Level.entries.forEach { l ->
            FilterChip(selected = b.level == l, onClick = { vm.setLevel(b.id, l) }, label = { Text(l.name.lowercase().replaceFirstChar { it.uppercase() }) })
          }
        }
      }
      FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(onClick = { vm.use(row.product.id, b.id) }) { Text("Use 1") }
        if (b.openedOn == null) TextButton(onClick = { vm.open(row.product.id, b.id) }) { Text("Opened") }
        TextButton(onClick = { vm.toss(row.product.id, b.id) }) { Text("Threw out") }
        androidx.compose.foundation.layout.Box {
          TextButton(onClick = { moving = true }) { Text("Move") }
          DropdownMenu(expanded = moving, onDismissRequest = { moving = false }) {
            state.locations.filter { it.id != b.locationId }.forEach { l ->
              DropdownMenuItem(text = { Text("All to ${l.name}") }, onClick = { moving = false; vm.move(b.id, l.id) })
              if (b.count > 1) DropdownMenuItem(text = { Text("1 to ${l.name}") }, onClick = { moving = false; vm.move(b.id, l.id, 1) })
            }
          }
        }
        TextButton(onClick = { editing = true }) { Text("Edit") }
      }
    }
  }
  if (editing) EditBatchDialog(vm, state, row) { editing = false }
}

@Composable
private fun EditBatchDialog(vm: MainViewModel, state: UiState, row: BatchRow, onDismiss: () -> Unit) {
  var count by remember { mutableStateOf(row.batch.count) }
  var expiry by remember { mutableStateOf<ExpiryChoice>(row.batch.expiresOn?.let { ExpiryChoice.On(it) } ?: ExpiryChoice.None) }
  val suggested = suggestedExpiry(row.product.category, row.location?.kind, state.today, row.product)
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Edit ${row.product.name}") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        CountStepper(count, { count = it }, min = 0, label = "How many (0 removes it)")
        ExpiryField(expiry, suggested, state.today) { expiry = it }
      }
    },
    confirmButton = {
      TextButton(onClick = {
        val date = when (val e = expiry) {
          is ExpiryChoice.On -> e.epochDay
          ExpiryChoice.None -> null
          ExpiryChoice.Suggested -> suggested
        }
        vm.editBatch(row.batch.id, count, date)
        onDismiss()
      }) { Text("Save") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}

@Composable
private fun AddStockDialog(vm: MainViewModel, state: UiState, product: ProductEntity, onDismiss: () -> Unit) {
  val defaultPlace = product.defaultLocationId?.takeIf { id -> state.locations.any { it.id == id } }
    ?: state.batches.firstOrNull { it.product.id == product.id }?.batch?.locationId
    ?: state.locations.firstOrNull()?.id
  var locationId by remember { mutableStateOf(defaultPlace) }
  var count by remember { mutableStateOf(1) }
  var expiry by remember { mutableStateOf<ExpiryChoice>(ExpiryChoice.Suggested) }
  val kind = state.locations.firstOrNull { it.id == locationId }?.kind
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Add ${product.name}") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LocationPicker(state.locations, locationId, { locationId = it })
        CountStepper(count, { count = it })
        ExpiryField(expiry, suggestedExpiry(product.category, kind, state.today, product), state.today) { expiry = it }
      }
    },
    confirmButton = {
      TextButton(enabled = locationId != null, onClick = { vm.addStock(product.id, locationId, count, expiry); onDismiss() }) { Text("Add") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}

@Composable
private fun ProductSettings(vm: MainViewModel, product: ProductEntity) {
  var name by remember(product.id) { mutableStateOf(product.name) }
  var brand by remember(product.id) { mutableStateOf(product.brand ?: "") }
  var category by remember(product.id) { mutableStateOf(product.category) }
  var minQty by remember(product.id) { mutableStateOf(product.minQty) }
  var staple by remember(product.id) { mutableStateOf(product.staple) }
  var never by remember(product.id) { mutableStateOf(product.neverExpires) }
  var notes by remember(product.id) { mutableStateOf(product.notes) }
  val edited = product.copy(
    name = name.trim().ifEmpty { product.name }, brand = brand.trim().ifEmpty { null }, category = category,
    minQty = minQty, staple = staple, neverExpires = never, notes = notes,
  )

  Text("Item settings", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
  OutlinedTextField(
    name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
  )
  OutlinedTextField(brand, { brand = it }, label = { Text("Brand") }, singleLine = true, modifier = Modifier.fillMaxWidth())
  CategoryPicker(category, { category = it })
  CountStepper(minQty, { minQty = it }, min = 0, label = "Keep at least (0 = no minimum)")
  SwitchRow("Staple: always keep some", "Goes on the list when it runs out, without exact counting", staple) { staple = it }
  SwitchRow("Never expires", "Salt, sugar, paper towels", never) { never = it }
  OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
  if (edited != product) Button(onClick = { vm.updateProduct(edited) }) { Text("Save changes") }
}

@Composable
fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      Text(title)
      subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    Switch(checked = checked, onCheckedChange = onChange)
  }
}
