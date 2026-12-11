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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.cstone1983.pantry.domain.Categories
import io.github.cstone1983.pantry.domain.Dates

/** Everything in stock, by item, filtered by place, category or a search. */
@Composable
fun StockScreen(vm: MainViewModel, state: UiState, openProduct: (String) -> Unit) {
  var query by rememberSaveable { mutableStateOf("") }
  var placeId by rememberSaveable { mutableStateOf<String?>(null) }
  var showEmpty by rememberSaveable { mutableStateOf(false) }
  var adding by remember { mutableStateOf(false) }
  val lead = vm.settings.leadDays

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
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
      )
      Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        FilterChip(selected = placeId == null, onClick = { placeId = null }, label = { Text("All") })
        state.locations.forEach { l ->
          FilterChip(selected = placeId == l.id, onClick = { placeId = if (placeId == l.id) null else l.id }, label = { Text(l.name) })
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
        var lastCat: String? = null
        rows.forEach { r ->
          val cat = r.product.category
          if (cat != lastCat) {
            lastCat = cat
            item(key = "cat-$cat") { SectionTitle(Categories.get(cat).label) }
          }
          item(key = r.product.id) { StockRowItem(vm, state, r, placeId, lead) { openProduct(r.product.id) } }
        }
        item { Spacer(Modifier.padding(40.dp)) }
      }
    }
    FloatingActionButton(onClick = { adding = true }, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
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
    )
  }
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
    ListItem(
      modifier = Modifier.combinedClickable(onClick = onOpen, onLongClick = { menu = true }),
      leadingContent = { ProductPicture(vm.images, r.product.imageFile, r.product.category, 52.dp) },
      headlineContent = { Text(r.product.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
      supportingContent = {
        Column {
          val bits = buildList {
            if (places.isNotEmpty()) add(places)
            opened?.let { add("1 open (${it.batch.level.name.lowercase()})") }
            if (r.product.minQty > 0) add("keep ${r.product.minQty}")
          }
          if (bits.isNotEmpty()) Text(bits.joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis)
          if (next != null) Text(Dates.relative(next, state.today), color = expiryColor(next, state.today, lead))
        }
      },
      trailingContent = {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text("$count", style = MaterialTheme.typography.titleLarge)
          if (count > 0) TextButton(onClick = { vm.use(r.product.id, batchId = null) }) { Text("Use 1") }
        }
      },
    )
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
  HorizontalDivider()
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
        Modifier.padding(horizontal = 12.dp, vertical = 4.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        listOf(3, 7, 14, 30).forEach { d -> FilterChip(selected = days == d, onClick = { days = d }, label = { Text("$d days") }) }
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
    if (expired.isNotEmpty()) {
      item { SectionTitle("Past date (${expired.size})") }
      items(expired, key = { "x" + it.batch.id }) { SoonRow(vm, state, it, lead, openProduct, expired = true) }
    }
    if (soon.isNotEmpty()) {
      item { SectionTitle("Use soon (${soon.size})") }
      items(soon, key = { "s" + it.batch.id }) { SoonRow(vm, state, it, lead, openProduct, expired = false) }
    }
  }
}

@Composable
private fun SoonRow(vm: MainViewModel, state: UiState, row: BatchRow, lead: Int, openProduct: (String) -> Unit, expired: Boolean) {
  val b = row.batch
  var menu by remember { mutableStateOf(false) }
  Box {
  ListItem(
    modifier = Modifier.combinedClickable(onClick = { openProduct(row.product.id) }, onLongClick = { menu = true }),
    leadingContent = { ProductPicture(vm.images, row.product.imageFile, row.product.category, 44.dp) },
    headlineContent = { Text("${row.product.name}${if (b.count > 1) " ×${b.count}" else ""}") },
    supportingContent = {
      Column {
        Text(
          listOfNotNull(row.location?.name, if (b.openedOn != null) "open" else null).joinToString(" · "),
          maxLines = 1,
        )
        Text(Dates.relative(b.expiresOn!!, state.today), color = expiryColor(b.expiresOn, state.today, lead))
      }
    },
    trailingContent = {
      Row {
        TextButton(onClick = { vm.use(row.product.id, b.id) }) { Text("Used") }
        TextButton(onClick = { vm.toss(row.product.id, b.id) }) { Text(if (expired) "Toss" else "Tossed") }
      }
    },
  )
    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
      state.locations.filter { it.id != b.locationId }.forEach { l ->
        DropdownMenuItem(text = { Text("Move to ${l.name}") }, onClick = { menu = false; vm.move(b.id, l.id) })
      }
    }
  }
  HorizontalDivider()
}
