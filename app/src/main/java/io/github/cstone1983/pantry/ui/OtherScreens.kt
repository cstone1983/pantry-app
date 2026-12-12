@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.cstone1983.pantry.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.cstone1983.pantry.data.LocationEntity
import io.github.cstone1983.pantry.domain.LocationKind
import java.text.DateFormat
import java.util.Date

@Composable
fun OverlayBar(title: String, onBack: () -> Unit) {
  TopAppBar(
    title = { Text(title) },
    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
  )
}

/** Who did what and when, newest first, with Undo on the latest action. */
@Composable
fun HistoryScreen(vm: MainViewModel, state: UiState, onBack: () -> Unit) {
  val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
  val latestUndoable = state.events.firstOrNull { it.undo != null && !it.undone }?.id
  Column(Modifier.fillMaxSize()) {
    OverlayBar("Activity history", onBack)
    if (state.events.isEmpty()) Text("Nothing yet.", modifier = Modifier.padding(24.dp))
    LazyColumn(Modifier.fillMaxSize()) {
      items(state.events, key = { it.id }) { e ->
        ListItem(
          headlineContent = { Text(e.summary + if (e.undone) " (undone)" else "") },
          supportingContent = { Text(fmt.format(Date(e.at))) },
          trailingContent = {
            if (e.id == latestUndoable) TextButton(onClick = { vm.undo(e.id) }) { Text("Undo") }
          },
        )
        HorizontalDivider()
      }
    }
  }
}

/** Common places to add in one tap; ones already there aren't offered. */
private val SUGGESTED_PLACES = listOf(
  "Spice drawer" to LocationKind.PANTRY,
  "Chest freezer" to LocationKind.FREEZER,
  "Garage fridge" to LocationKind.FRIDGE,
  "Basement shelves" to LocationKind.PANTRY,
  "Bathroom cabinet" to LocationKind.OTHER,
)

/**
 * The places things are kept, in the order they show everywhere (Stock filters, pickers, Scan).
 * The kind (shelf, fridge, freezer) drives the date rules.
 */
@Composable
fun PlacesScreen(vm: MainViewModel, state: UiState, onBack: () -> Unit) {
  var editing by remember { mutableStateOf<LocationEntity?>(null) }
  var removing by remember { mutableStateOf<LocationEntity?>(null) }
  val nextOrder = (state.locations.maxOfOrNull { it.sortOrder } ?: 0) + 1
  val suggestions = SUGGESTED_PLACES.filter { (name, _) -> state.locations.none { it.name.equals(name, true) } }
  Column(Modifier.fillMaxSize()) {
    OverlayBar("Places", onBack)
    LazyColumn(Modifier.weight(1f)) {
      item {
        GroupCard(Modifier.padding(top = 8.dp)) {
          state.locations.forEachIndexed { i, l ->
            if (i > 0) RowDivider()
            val n = state.batches.filter { it.batch.locationId == l.id }.sumOf { it.batch.count }
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
              Column(Modifier.weight(1f)) {
                Text(l.name, style = MaterialTheme.typography.titleMedium)
                Text("${kindLabel(l.kind)} · $n in stock", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
              IconButton(enabled = i > 0, onClick = { vm.movePlace(l.id, up = true) }) { Icon(Icons.Filled.KeyboardArrowUp, "Move ${l.name} up") }
              IconButton(enabled = i < state.locations.lastIndex, onClick = { vm.movePlace(l.id, up = false) }) {
                Icon(Icons.Filled.KeyboardArrowDown, "Move ${l.name} down")
              }
              IconButton(onClick = { editing = l }) { Icon(Icons.Filled.Edit, "Rename ${l.name}") }
              IconButton(onClick = { removing = l }) { Icon(Icons.Filled.Delete, "Remove ${l.name}") }
            }
          }
        }
      }
      if (suggestions.isNotEmpty()) {
        item { GroupLabel("Quick add") }
        item {
          Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            suggestions.forEach { (name, kind) ->
              PillChip(selected = false, onClick = { editing = LocationEntity(name = name, kind = kind, sortOrder = nextOrder) }, label = name, icon = Icons.Filled.Add)
            }
          }
        }
      }
    }
    Button(
      onClick = { editing = LocationEntity(name = "", kind = LocationKind.PANTRY, sortOrder = nextOrder) },
      modifier = Modifier.padding(16.dp),
    ) {
      Icon(Icons.Filled.Add, null)
      Text("Add a place", modifier = Modifier.padding(start = 8.dp))
    }
  }
  editing?.let { l -> EditPlaceDialog(l, isNew = state.locations.none { it.id == l.id }, onDismiss = { editing = null }) { vm.saveLocation(it) } }
  removing?.let { l ->
    ConfirmDialog("Remove ${l.name}?", "Only an empty place can be removed. Items that usually go here go to their usual kind of place instead.", "Remove", onDismiss = { removing = null }) {
      vm.deleteLocation(l.id)
    }
  }
}

fun kindLabel(k: LocationKind) = when (k) {
  LocationKind.PANTRY -> "Shelf or cupboard"
  LocationKind.FRIDGE -> "Fridge"
  LocationKind.FREEZER -> "Freezer"
  LocationKind.OTHER -> "Other"
}

@Composable
private fun EditPlaceDialog(place: LocationEntity, isNew: Boolean, onDismiss: () -> Unit, onSave: (LocationEntity) -> Unit) {
  var name by remember { mutableStateOf(place.name) }
  var kind by remember { mutableStateOf(place.kind) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(if (isNew) "New place" else "Edit place") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(name, { name = it }, label = { Text("Name, like Chest freezer") }, singleLine = true)
        Picker("Kind", LocationKind.entries, kind, ::kindLabel, { kind = it })
      }
    },
    confirmButton = {
      TextButton(enabled = name.isNotBlank(), onClick = { onSave(place.copy(name = name, kind = kind)); onDismiss() }) { Text("Save") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}

