package io.github.cstone1983.pantry.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.cstone1983.pantry.data.ProductEntity
import io.github.cstone1983.pantry.domain.Categories
import io.github.cstone1983.pantry.domain.ItemMatch
import io.github.cstone1983.pantry.domain.ItemSearch

/** The saved items, as the duplicate finder compares them. */
fun UiState.matchItems(): List<ItemMatch.Item> = products.map { ItemMatch.Item(it.id, it.name, it.brand) }

/** How many of an item are in stock right now. */
fun UiState.inStock(productId: String): Int = batches.filter { it.product.id == productId }.sumOf { it.batch.count }

/**
 * A searchable list of saved items, with the ones that look like [like] first under "Looks
 * similar". Used to say which item a new barcode belongs to, and which item to merge with.
 */
@Composable
fun ItemPicker(state: UiState, like: ItemMatch.Item?, excludeId: String?, onPick: (ProductEntity) -> Unit) {
  var query by remember { mutableStateOf("") }
  val muted = MaterialTheme.colorScheme.onSurfaceVariant
  val all = state.products.filter { it.id != excludeId }
  val similarIds = if (like == null) emptyList() else ItemMatch.matches(like, state.matchItems()).map { it.item.id }.filter { it != excludeId }
  val shown = all.filter { p ->
    ItemSearch.matches(query, ItemSearch.Fields(p.name, p.brand, p.size, Categories.get(p.category).label, p.notes, state.barcodes[p.id].orEmpty()))
  }
  val similar = similarIds.mapNotNull { id -> shown.firstOrNull { it.id == id } }
  val rest = shown.filter { it.id !in similarIds }.sortedBy { it.name.lowercase() }

  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    OutlinedTextField(
      value = query, onValueChange = { query = it }, singleLine = true,
      placeholder = { Text("Search name, brand or barcode") },
      leadingIcon = { Icon(Icons.Filled.Search, null) },
      trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "Clear") } },
      modifier = Modifier.fillMaxWidth(),
    )
    Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
      if (similar.isNotEmpty()) {
        Text("Looks similar", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
        similar.forEach { PickRow(state, it, onPick) }
        if (rest.isNotEmpty()) Text("All items", style = MaterialTheme.typography.labelMedium, color = muted, modifier = Modifier.padding(top = 8.dp))
      }
      rest.forEach { PickRow(state, it, onPick) }
      if (shown.isEmpty()) Text("Nothing matches.", color = muted, modifier = Modifier.padding(vertical = 8.dp))
    }
  }
}

@Composable
private fun PickRow(state: UiState, p: ProductEntity, onPick: (ProductEntity) -> Unit) {
  Column(Modifier.fillMaxWidth().clickable { onPick(p) }.padding(vertical = 8.dp)) {
    Text(p.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(
      listOfNotNull(p.brand, p.size, "${state.inStock(p.id)} in stock").joinToString(" · "),
      style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
  }
}

/** From an item's page: pick the item to merge into this one, then confirm. */
@Composable
fun MergePickDialog(vm: MainViewModel, state: UiState, product: ProductEntity, onDismiss: () -> Unit) {
  var other by remember { mutableStateOf<ProductEntity?>(null) }
  val picked = other
  if (picked != null) {
    MergeConfirmDialog(vm, state, product, picked, keepId = product.id, onDismiss = onDismiss)
    return
  }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Merge with which item?") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          "Its stock, barcodes and list lines join ${product.name}.",
          style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ItemPicker(state, ItemMatch.Item(product.id, product.name, product.brand), excludeId = product.id) { other = it }
      }
    },
    confirmButton = {},
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}

/**
 * Confirms making [a] and [b] one item, with a choice of which name to keep. With [keepId] the
 * item kept is that one (the page it was started from) whichever name is picked; without it the
 * item whose name is picked is kept, so its picture and settings win.
 */
@Composable
fun MergeConfirmDialog(
  vm: MainViewModel,
  state: UiState,
  a: ProductEntity,
  b: ProductEntity,
  keepId: String? = null,
  onDismiss: () -> Unit,
) {
  var nameFrom by remember(a.id, b.id) { mutableStateOf(a.id) }
  val chosen = if (nameFrom == a.id) a else b
  val keep = keepId?.let { id -> listOf(a, b).firstOrNull { it.id == id } } ?: chosen
  val other = if (keep.id == a.id) b else a
  val total = state.inStock(a.id) + state.inStock(b.id)
  val codes = state.barcodes[a.id].orEmpty().size + state.barcodes[b.id].orEmpty().size
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Merge these two items?") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Keep which name?", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        listOf(a, b).forEach { p ->
          Row(
            Modifier.fillMaxWidth().selectable(selected = nameFrom == p.id, onClick = { nameFrom = p.id }).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            RadioButton(selected = nameFrom == p.id, onClick = { nameFrom = p.id })
            Column(Modifier.padding(start = 4.dp)) {
              Text(p.name)
              Text(
                listOfNotNull(p.brand, "${state.inStock(p.id)} in stock").joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
        Text(
          "You'll have one item with $total in stock" + (if (codes > 0) " and ${plural(codes, "barcode")}" else "") +
            ". Each pile keeps its own place and dates. You can undo it right after.",
          style = MaterialTheme.typography.bodySmall,
        )
      }
    },
    confirmButton = {
      Button(onClick = {
        vm.mergeItems(keep.id, other.id, chosen.name)
        onDismiss()
      }) { Text("Merge") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}

private fun plural(n: Int, word: String) = if (n == 1) "1 $word" else "$n ${word}s"

/** Items that look like the same thing, to merge or mark as different. */
@Composable
fun DuplicatesScreen(vm: MainViewModel, state: UiState, openProduct: (String) -> Unit, onBack: () -> Unit) {
  val notSame by vm.notSame.collectAsStateWithLifecycle()
  val pairs = remember(state.products, notSame) { ItemMatch.likelyPairs(state.matchItems(), notSame) }
  var merging by remember { mutableStateOf<ItemMatch.Pair?>(null) }
  val muted = MaterialTheme.colorScheme.onSurfaceVariant

  Column(Modifier.fillMaxSize()) {
    OverlayBar("Possible duplicates", onBack)
    LazyColumn(Modifier.fillMaxSize()) {
      item {
        Text(
          "Items with nearly the same name and brand. Merge two into one, or mark them as different so they stop showing here.",
          style = MaterialTheme.typography.bodySmall, color = muted,
          modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
      }
      if (state.loaded && pairs.isEmpty()) {
        item { Text("No likely duplicates.", color = muted, modifier = Modifier.padding(24.dp)) }
      }
      items(pairs, key = { it.key }) { pair ->
        val a = state.product(pair.a.id)
        val b = state.product(pair.b.id)
        if (a != null && b != null) {
          GroupCard(Modifier.padding(vertical = 6.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
              listOf(a, b).forEach { p ->
                Column(Modifier.fillMaxWidth().clickable { openProduct(p.id) }) {
                  Text(p.name, style = MaterialTheme.typography.titleMedium)
                  Text(
                    listOfNotNull(p.brand, p.size, "${state.inStock(p.id)} in stock").joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = muted,
                  )
                }
              }
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { merging = pair }) { Text("Merge") }
                OutlinedButton(onClick = { vm.markNotSame(a.id, b.id) }) { Text("Not the same") }
              }
            }
          }
        }
      }
      item { Spacer(Modifier.height(32.dp)) }
    }
  }

  merging?.let { pair ->
    val a = state.product(pair.a.id)
    val b = state.product(pair.b.id)
    if (a != null && b != null) MergeConfirmDialog(vm, state, a, b, onDismiss = { merging = null })
  }
}
