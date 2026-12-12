@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package io.github.cstone1983.pantry.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.cstone1983.pantry.domain.Categories
import io.github.cstone1983.pantry.domain.Dates
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.cstone1983.pantry.domain.Level
import io.github.cstone1983.pantry.domain.ScanMode

/** Everything in stock, by item, filtered by place, category or a search. */
@Composable
fun StockScreen(vm: MainViewModel, state: UiState, openProduct: (String) -> Unit) {
  var query by rememberSaveable { mutableStateOf("") }
  var placeId by rememberSaveable { mutableStateOf<String?>(null) }
  var showEmpty by rememberSaveable { mutableStateOf(false) }
  var adding by remember { mutableStateOf(false) }
  val lead = vm.settings.leadDays
  val newItem by vm.newItem.collectAsStateWithLifecycle()
  val photo = rememberPhotoActions(vm.images, onPicked = { vm.startNoBarcode(it, ScanMode.ADD) }, onError = { vm.say(it) })

  val rows = state.stock
    .filter { showEmpty || it.total > 0 }
    .filter { r -> placeId == null || r.batches.any { it.batch.locationId == placeId } }
    .filter { r ->
      query.isBlank() || r.product.name.contains(query, true) || (r.product.brand?.contains(query, true) == true) ||
        Categories.get(r.product.category).label.contains(query, true)
    }
    .sortedWith(compareBy({ Categories.get(it.product.category).aisle }, { it.product.name.lowercase() }))

  Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
      OutlinedTextField(
        value = query, onValueChange = { query = it }, singleLine = true,
        placeholder = { Text("Search") },
        leadingIcon = { Icon(Icons.Filled.Search, null) },
        trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "Clear") } },
        shape = RoundedCornerShape(24.dp),
        colors = OutlinedTextFieldDefaults.colors(
          unfocusedContainerColor = pantryColors.card, focusedContainerColor = pantryColors.card,
          unfocusedBorderColor = pantryColors.line,
        ),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
      )
      Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        PillChip(selected = placeId == null, onClick = { placeId = null }, label = "All")
        state.locations.forEach { l ->
          PillChip(selected = placeId == l.id, onClick = { placeId = if (placeId == l.id) null else l.id }, label = l.name)
        }
        Spacer(Modifier.width(8.dp))
        Text("Show used up", style = MaterialTheme.typography.labelMedium)
        Switch(checked = showEmpty, onCheckedChange = { showEmpty = it })
      }
      if (state.loaded && rows.isEmpty()) {
        Text(
          if (state.products.isEmpty()) "Nothing here yet. Scan something on the Scan tab, or tap + to add by hand."
          else "Nothing matches.",
          modifier = Modifier.padding(24.dp),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      LazyColumn(Modifier.fillMaxSize()) {
        // Grouped by store section, each group one rounded card.
        rows.groupBy { it.product.category }.forEach { (cat, group) ->
          item(key = "cat-$cat") { GroupLabel(Categories.get(cat).label, group.size) }
          item(key = "card-$cat") {
            GroupCard {
              group.forEachIndexed { i, r ->
                if (i > 0) RowDivider()
                StockRowItem(vm, state, r, placeId, lead) { openProduct(r.product.id) }
              }
            }
          }
        }
        item { Spacer(Modifier.padding(48.dp)) }
      }
    }
    FloatingActionButton(
      onClick = { adding = true },
      shape = RoundedCornerShape(20.dp),
      containerColor = MaterialTheme.colorScheme.primary,
      contentColor = MaterialTheme.colorScheme.onPrimary,
      modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
    ) {
      Icon(Icons.Filled.Add, "Add by hand")
    }
  }

  if (adding) {
    AddItemDialog(
      state = state,
      onDismiss = { adding = false },
      onAddExisting = { pid, loc, n, e -> vm.addStock(pid, loc, n, e) },
      onAddNew = { name, cat, loc, n, e -> vm.addNew(name, cat, loc, n, e) },
      initialLocationId = placeId,
      onPhoto = { adding = false; photo.takePhoto() },
    )
  }
  newItem?.takeIf { it.noBarcode }?.let { NewItemDialog(vm, state, it, startPlaceId = placeId) }
}

@Composable
private fun StockRowItem(vm: MainViewModel, state: UiState, r: StockRow, placeId: String?, lead: Int, onOpen: () -> Unit) {
  var menu by remember { mutableStateOf(false) }
  val batches = if (placeId == null) r.batches else r.batches.filter { it.batch.locationId == placeId }
  val count = batches.sumOf { it.batch.count }
  val next = batches.mapNotNull { it.batch.expiresOn }.minOrNull()
  val places = batches.mapNotNull { it.location?.name }.distinct().joinToString(", ")
  val opened = batches.firstOrNull { it.batch.openedOn != null }
  Box {
    Row(
      Modifier.fillMaxWidth().combinedClickable(onClick = onOpen, onLongClick = { menu = true }).padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      ProductPicture(vm.images, r.product.imageFile, r.product.category, 48.dp)
      Column(Modifier.weight(1f).padding(start = 12.dp)) {
        Text(r.product.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val bits = buildList {
          if (places.isNotEmpty()) add(places)
          opened?.let { add("1 open" + if (it.batch.level != Level.FULL) " (${it.batch.level.name.lowercase()})" else "") }
          if (r.product.minQty > 0) add("Keep ${r.product.minQty}")
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          if (bits.isNotEmpty()) {
            Text(
              bits.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
            )
          }
          when {
            next != null && next < state.today -> DatePill(Dates.short(next, state.today), bad = true)
            next != null && next <= state.today + lead -> DatePill(Dates.short(next, state.today), bad = false)
            count == 0 -> DatePill("None left", bad = true)
            r.product.minQty > 0 && count < r.product.minQty -> DatePill("Low", bad = false)
          }
        }
      }
      if (count > 0) {
        IconButton(onClick = { vm.use(r.product.id, batchId = null) }) {
          Icon(Icons.Filled.Remove, "Use 1", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
      Text(
        "$count", style = MaterialTheme.typography.headlineSmall,
        modifier = Modifier.widthIn(min = 36.dp).padding(end = 8.dp), textAlign = TextAlign.End,
      )
    }
    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
      DropdownMenuItem(text = { Text("Add 1") }, onClick = { menu = false; vm.addStock(r.product.id, placeId ?: batches.firstOrNull()?.batch?.locationId) })
      if (count > 0) {
        DropdownMenuItem(text = { Text("Use 1") }, onClick = { menu = false; vm.use(r.product.id) })
        DropdownMenuItem(text = { Text("Opened 1") }, onClick = { menu = false; vm.open(r.product.id) })
        DropdownMenuItem(text = { Text("Threw 1 out") }, onClick = { menu = false; vm.toss(r.product.id) })
      }
      DropdownMenuItem(text = { Text("Add to list") }, onClick = { menu = false; vm.addProductToList(r.product.id) })
    }
  }
}

/** What to use first: past date, then soonest, in one list. */
@Composable
fun SoonScreen(vm: MainViewModel, state: UiState, openProduct: (String) -> Unit) {
  val lead = vm.settings.leadDays
  var days by rememberSaveable { mutableStateOf(maxOf(lead, 7)) }
  val dated = state.batches.filter { it.batch.expiresOn != null }.sortedBy { it.batch.expiresOn }
  val expired = dated.filter { it.batch.expiresOn!! < state.today }
  val soon = dated.filter { it.batch.expiresOn!! in state.today..(state.today + days) }

  LazyColumn(Modifier.fillMaxSize()) {
    item {
      Row(
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        listOf(3, 7, 14, 30).forEach { d -> PillChip(selected = days == d, onClick = { days = d }, label = "$d days") }
      }
    }
    if (expired.isEmpty() && soon.isEmpty()) {
      item {
        Text(
          "Nothing expires in the next $days days.", modifier = Modifier.padding(24.dp),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    val groups = listOf(
      "Past date" to expired,
      "Next 3 days" to soon.filter { it.batch.expiresOn!! <= state.today + 3 },
      "This week" to soon.filter { it.batch.expiresOn!! in (state.today + 4)..(state.today + 7) },
      "Later" to soon.filter { it.batch.expiresOn!! > state.today + 7 },
    )
    groups.filter { it.second.isNotEmpty() }.forEach { (label, rows) ->
      item(key = "g-$label") { GroupLabel(label, rows.size) }
      item(key = "c-$label") {
        GroupCard {
          rows.forEachIndexed { i, row ->
            if (i > 0) RowDivider()
            SoonRow(vm, state, row, lead, openProduct, expired = label == "Past date")
          }
        }
      }
    }
    item { Spacer(Modifier.padding(24.dp)) }
  }
}

@Composable
private fun SoonRow(vm: MainViewModel, state: UiState, row: BatchRow, lead: Int, openProduct: (String) -> Unit, expired: Boolean) {
  val b = row.batch
  var menu by remember { mutableStateOf(false) }
  Box {
    Row(
      Modifier.fillMaxWidth().combinedClickable(onClick = { openProduct(row.product.id) }, onLongClick = { menu = true })
        .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      ProductPicture(vm.images, row.product.imageFile, row.product.category, 44.dp)
      Column(Modifier.weight(1f).padding(start = 12.dp)) {
        Text(
          "${row.product.name}${if (b.count > 1) " ×${b.count}" else ""}", style = MaterialTheme.typography.titleMedium,
          maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            listOfNotNull(row.location?.name, if (b.openedOn != null) "open" else null).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
          )
          DatePill(Dates.short(b.expiresOn!!, state.today), bad = expired)
        }
      }
      TextButton(onClick = { vm.use(row.product.id, b.id) }) { Text("Used") }
      TextButton(onClick = { vm.toss(row.product.id, b.id) }) { Text(if (expired) "Toss" else "Tossed") }
    }
    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
      state.locations.filter { it.id != b.locationId }.forEach { l ->
        DropdownMenuItem(text = { Text("Move to ${l.name}") }, onClick = { menu = false; vm.move(b.id, l.id) })
      }
    }
  }
}
