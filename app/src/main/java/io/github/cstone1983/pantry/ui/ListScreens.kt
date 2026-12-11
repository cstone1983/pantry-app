@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.cstone1983.pantry.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import io.github.cstone1983.pantry.data.ListItemEntity
import io.github.cstone1983.pantry.data.PutAwayLine
import io.github.cstone1983.pantry.domain.Categories
import io.github.cstone1983.pantry.domain.QuickPicks

/** The shopping list, grouped by store section; ticked items move to "In the cart". */
@Composable
fun ListScreen(vm: MainViewModel, state: UiState, onPutAway: () -> Unit) {
  var text by remember { mutableStateOf("") }
  var editing by remember { mutableStateOf<ListItemEntity?>(null) }
  val open = state.list.filter { !it.checked }
  val inCart = state.list.filter { it.checked }

  fun add() {
    val t = text.trim()
    if (t.isNotEmpty()) {
      vm.addToList(t, state.products.firstOrNull { it.name.equals(t, true) }?.id)
      text = ""
    }
  }

  Box(Modifier.fillMaxSize()) {
  Column(Modifier.fillMaxSize()) {
    Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
      OutlinedTextField(
        value = text, onValueChange = { text = it }, singleLine = true, placeholder = { Text("Add to the list") },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { add() }),
        shape = RoundedCornerShape(24.dp),
        colors = OutlinedTextFieldDefaults.colors(
          unfocusedContainerColor = pantryColors.card, focusedContainerColor = pantryColors.card,
          unfocusedBorderColor = pantryColors.line,
        ),
        modifier = Modifier.weight(1f),
      )
      IconButton(onClick = { add() }) { Icon(Icons.Filled.Add, "Add") }
    }
    // Type-ahead from things bought before and common foods.
    val q = text.trim()
    if (q.length >= 2) {
      val names = (state.products.map { it.name } + QuickPicks.items.map { it.first })
        .distinctBy { it.lowercase() }
        .filter { it.contains(q, true) && !it.equals(q, true) }
        .take(4)
      Row(Modifier.padding(horizontal = 8.dp)) {
        names.forEach { n ->
          TextButton(onClick = { vm.addToList(n, state.products.firstOrNull { it.name.equals(n, true) }?.id); text = "" }) { Text(n) }
        }
      }
    }
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      OutlinedButton(onClick = { vm.restockAll() }, border = BorderStroke(1.dp, pantryColors.line)) { Text("Add low items") }
    }
    if (state.loaded && state.list.isEmpty()) {
      Text(
        "The list is empty. Items below their minimum, and staples that run out, land here by themselves.",
        modifier = Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    LazyColumn(Modifier.fillMaxSize()) {
      open.groupBy { it.category }.toSortedMap(compareBy { Categories.get(it).aisle }).forEach { (cat, items) ->
        item(key = "cat-$cat") { GroupLabel(Categories.get(cat).label, items.size) }
        item(key = "card-$cat") {
          GroupCard {
            items.forEachIndexed { i, it ->
              if (i > 0) RowDivider()
              ListRow(vm, state, it) { editing = it }
            }
          }
        }
      }
      if (inCart.isNotEmpty()) {
        item(key = "cart") { GroupLabel("In the cart", inCart.size) }
        item(key = "card-cart") {
          GroupCard {
            inCart.forEachIndexed { i, it ->
              if (i > 0) RowDivider()
              ListRow(vm, state, it) { editing = it }
            }
          }
        }
      }
      item { Spacer(Modifier.padding(if (inCart.isNotEmpty()) 56.dp else 32.dp)) }
    }
  }
    if (inCart.isNotEmpty()) {
      Button(
        onClick = onPutAway,
        shape = RoundedCornerShape(26.dp),
        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(16.dp).height(52.dp),
      ) { Text("Put away ${inCart.size} item${if (inCart.size == 1) "" else "s"}", style = MaterialTheme.typography.titleMedium) }
    }
  }

  editing?.let { item -> EditListItemDialog(vm, item) { editing = null } }
}

@Composable
private fun ListRow(vm: MainViewModel, state: UiState, item: ListItemEntity, onEdit: () -> Unit) {
  Row(Modifier.fillMaxWidth().clickable(onClick = onEdit).padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    Checkbox(checked = item.checked, onCheckedChange = { vm.setChecked(item.id, it) })
    val product = state.product(item.productId)
    ProductPicture(vm.images, product?.imageFile, product?.category ?: item.category, 40.dp)
    Column(Modifier.weight(1f).padding(start = 12.dp)) {
      Text(
        (if (item.qty > 1) "${item.qty} × " else "") + item.name,
        style = MaterialTheme.typography.titleMedium,
        color = if (item.checked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        textDecoration = if (item.checked) TextDecoration.LineThrough else null,
      )
      if (item.note.isNotBlank()) Text(item.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    IconButton(onClick = { vm.removeFromList(item.id) }) {
      Icon(Icons.Filled.Delete, "Remove", tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

@Composable
private fun EditListItemDialog(vm: MainViewModel, item: ListItemEntity, onDismiss: () -> Unit) {
  var name by remember { mutableStateOf(item.name) }
  var qty by remember { mutableStateOf(item.qty) }
  var note by remember { mutableStateOf(item.note) }
  var category by remember { mutableStateOf(item.category) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Edit list item") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, enabled = item.productId == null)
        CountStepper(qty, { qty = it })
        OutlinedTextField(note, { note = it }, label = { Text("Note, like \"the big tub\"") })
        CategoryPicker(category, { category = it })
      }
    },
    confirmButton = {
      TextButton(onClick = {
        vm.updateListItem(item.copy(name = name.ifBlank { item.name }, qty = qty, note = note.trim(), category = category))
        onDismiss()
      }) { Text("Save") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}

/** Review step after shopping: amounts, places and dates for what was bought, then into stock. */
@Composable
fun PutAwayScreen(vm: MainViewModel, state: UiState, onBack: () -> Unit) {
  val checked = state.list.filter { it.checked }
  val lines = remember {
    mutableStateListOf<PutAwayLine>().apply {
      checked.forEach { item ->
        val p = state.product(item.productId) ?: state.products.firstOrNull { it.name.equals(item.name, true) }
        val cat = p?.category ?: item.category
        val place = p?.defaultLocationId?.takeIf { id -> state.locations.any { it.id == id } }
          ?: state.locations.firstOrNull { it.kind == Categories.get(cat).home }?.id
          ?: state.locations.firstOrNull()?.id ?: ""
        add(
          PutAwayLine(
            listItemId = item.id, name = p?.name ?: item.name, productId = p?.id, category = cat,
            count = item.qty, locationId = place, skip = cat == "household" && p == null,
          ),
        )
      }
    }
  }

  Column(Modifier.fillMaxSize()) {
    TopAppBar(
      title = { Text("Put away") },
      navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
      actions = {
        TextButton(enabled = lines.isNotEmpty(), onClick = { vm.putAway(lines.toList()); onBack() }) { Text("Done") }
      },
    )
    Text(
      "Check how many you bought and where they go. Dates are filled in; change any that are off.",
      modifier = Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      items(lines.size) { i ->
        val line = lines[i]
        val kind = state.locations.firstOrNull { it.id == line.locationId }?.kind
        val product = state.product(line.productId)
        Card(Modifier.fillMaxWidth()) {
          Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              ProductPicture(vm.images, product?.imageFile, product?.category ?: line.category, 40.dp)
              Text(line.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 12.dp))
            }
            SwitchRow("Add to stock", if (line.skip) "Just take it off the list" else null, !line.skip) { lines[i] = line.copy(skip = !it) }
            if (!line.skip) {
              CountStepper(line.count, { lines[i] = line.copy(count = it) })
              LocationPicker(state.locations, line.locationId, { lines[i] = line.copy(locationId = it) })
              ExpiryField(line.expiry, suggestedExpiry(line.category, kind, state.today, product), state.today) { lines[i] = line.copy(expiry = it) }
            }
          }
        }
      }
      item { Spacer(Modifier.padding(24.dp)) }
    }
  }
  if (state.loaded && lines.isEmpty()) androidx.compose.runtime.LaunchedEffect(Unit) { onBack() }
}
