@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.cstone1983.pantry.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.cstone1983.pantry.data.LocationEntity
import io.github.cstone1983.pantry.data.ProductEntity
import io.github.cstone1983.pantry.domain.Categories
import io.github.cstone1983.pantry.domain.Dates
import io.github.cstone1983.pantry.domain.ExpiryChoice
import io.github.cstone1983.pantry.domain.ExpiryRules
import io.github.cstone1983.pantry.domain.LocationKind
import io.github.cstone1983.pantry.domain.QuickPicks

/** A button that opens a menu of choices. */
@Composable
fun <T> Picker(
  label: String,
  options: List<T>,
  selected: T?,
  text: (T) -> String,
  onPick: (T) -> Unit,
  modifier: Modifier = Modifier,
) {
  var open by remember { mutableStateOf(false) }
  Column(modifier) {
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
      Text(selected?.let(text) ?: "Choose", modifier = Modifier.weight(1f))
      Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      options.forEach { o ->
        DropdownMenuItem(text = { Text(text(o)) }, onClick = { onPick(o); open = false })
      }
    }
  }
}

@Composable
fun CategoryPicker(selected: String, onPick: (String) -> Unit, modifier: Modifier = Modifier) =
  Picker("Category", Categories.all, Categories.get(selected), { it.label }, { onPick(it.id) }, modifier)

@Composable
fun LocationPicker(locations: List<LocationEntity>, selectedId: String?, onPick: (String) -> Unit, modifier: Modifier = Modifier) =
  Picker("Place", locations, locations.firstOrNull { it.id == selectedId }, { it.name }, { onPick(it.id) }, modifier)

@Composable
fun CountStepper(value: Int, onChange: (Int) -> Unit, min: Int = 1, label: String = "How many") {
  Column {
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = { onChange((value - 1).coerceAtLeast(min)) }) { Icon(Icons.Filled.Remove, "Fewer") }
      Text("$value", style = MaterialTheme.typography.titleMedium, modifier = Modifier.widthIn(min = 32.dp))
      IconButton(onClick = { onChange(value + 1) }) { Icon(Icons.Filled.Add, "More") }
    }
  }
}

/**
 * Expiry choice: the suggested date shown up front, with "pick a date" and "no date" one tap away.
 * [suggested] is what Suggested resolves to, shown so it can be checked at a glance.
 */
@Composable
fun ExpiryField(choice: ExpiryChoice, suggested: Long?, today: Long, onChange: (ExpiryChoice) -> Unit) {
  var picking by remember { mutableStateOf(false) }
  Column {
    Text("Expires", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      FilterChip(
        selected = choice is ExpiryChoice.Suggested,
        onClick = { onChange(ExpiryChoice.Suggested) },
        label = { Text(suggested?.let { "Usual: ${Dates.formatShort(it)}" } ?: "Usual: none") },
      )
      FilterChip(
        selected = choice is ExpiryChoice.On,
        onClick = { picking = true },
        label = { Text((choice as? ExpiryChoice.On)?.let { Dates.formatShort(it.epochDay) } ?: "Pick date") },
      )
      FilterChip(selected = choice is ExpiryChoice.None, onClick = { onChange(ExpiryChoice.None) }, label = { Text("None") })
    }
  }
  if (picking) {
    val initial = (choice as? ExpiryChoice.On)?.epochDay ?: suggested ?: today
    DateDialog(initial, onDismiss = { picking = false }) { onChange(ExpiryChoice.On(it)); picking = false }
  }
}

@Composable
fun DateDialog(initialEpochDay: Long, onDismiss: () -> Unit, onPick: (Long) -> Unit) {
  val state = rememberDatePickerState(initialSelectedDateMillis = Dates.toPickerMillis(initialEpochDay))
  DatePickerDialog(
    onDismissRequest = onDismiss,
    confirmButton = {
      TextButton(onClick = { state.selectedDateMillis?.let { onPick(Dates.fromPickerMillis(it)) } ?: onDismiss() }) { Text("OK") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  ) { DatePicker(state = state) }
}

/** The date Suggested would give, for display. */
fun suggestedExpiry(category: String, kind: LocationKind?, today: Long, product: ProductEntity? = null): Long? =
  ExpiryRules.resolve(
    ExpiryChoice.Suggested, Categories.get(product?.category ?: category), kind ?: LocationKind.PANTRY, today,
    product?.shelfLifeDays, product?.neverExpires ?: false,
  )

/** Name box with type-ahead from known items and common no-barcode foods. */
@Composable
fun NameField(
  value: String,
  onChange: (String) -> Unit,
  products: List<ProductEntity>,
  onPickProduct: (ProductEntity) -> Unit,
  onPickQuick: (String, String) -> Unit,
  label: String = "Item",
) {
  Column {
    OutlinedTextField(
      value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
      keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
      modifier = Modifier.fillMaxWidth(),
    )
    val q = value.trim()
    if (q.length >= 2) {
      val known = products.filter { it.name.contains(q, true) && !it.name.equals(q, true) }.take(4)
      val quick = QuickPicks.items.filter { (n, _) ->
        n.contains(q, true) && !n.equals(q, true) && known.none { it.name.equals(n, true) }
      }.take(4 - known.size.coerceAtMost(4))
      known.forEach { p -> TextButton(onClick = { onPickProduct(p) }) { Text(p.name) } }
      quick.forEach { (n, c) -> TextButton(onClick = { onPickQuick(n, c) }) { Text(n) } }
    }
  }
}

/** Add something by hand: type-ahead from known items, or one of the common no-barcode foods. */
@Composable
fun AddItemDialog(
  state: UiState,
  onDismiss: () -> Unit,
  onAddExisting: (productId: String, locationId: String, count: Int, expiry: ExpiryChoice) -> Unit,
  onAddNew: (name: String, category: String, locationId: String, count: Int, expiry: ExpiryChoice) -> Unit,
  initialLocationId: String? = null,
  /** Something with no barcode and no name yet: take a photo and let Claude name it. */
  onPhoto: (() -> Unit)? = null,
) {
  var name by remember { mutableStateOf("") }
  var product by remember { mutableStateOf<ProductEntity?>(null) }
  var category by remember { mutableStateOf("other") }
  var categoryTouched by remember { mutableStateOf(false) }
  var locationId by remember { mutableStateOf(initialLocationId) }
  var locationTouched by remember { mutableStateOf(initialLocationId != null) }
  var count by remember { mutableStateOf(1) }
  var expiry by remember { mutableStateOf<ExpiryChoice>(ExpiryChoice.Suggested) }

  fun defaultPlace(cat: String, p: ProductEntity?): String? {
    p?.defaultLocationId?.let { id -> if (state.locations.any { it.id == id }) return id }
    val home = Categories.get(cat).home
    return (state.locations.firstOrNull { it.kind == home } ?: state.locations.firstOrNull())?.id
  }

  fun choose(cat: String, p: ProductEntity?) {
    category = cat
    if (!locationTouched) locationId = defaultPlace(cat, p)
  }

  val placeId = locationId ?: defaultPlace(category, product)
  val kind = state.locations.firstOrNull { it.id == placeId }?.kind

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Add to stock") },
    text = {
      Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (onPhoto != null) {
          OutlinedButton(onClick = onPhoto, modifier = Modifier.fillMaxWidth().testTag("addByPhoto")) {
            Icon(Icons.Filled.CameraAlt, null, Modifier.size(18.dp))
            Text("No barcode? Take a photo", Modifier.padding(start = 6.dp))
          }
        }
        NameField(
          value = name,
          onChange = {
            name = it
            val match = state.products.firstOrNull { p -> p.name.equals(it.trim(), true) }
            product = match
            when {
              match != null -> choose(match.category, match)
              !categoryTouched -> choose(QuickPicks.categoryFor(it) ?: "other", null)
            }
          },
          products = state.products,
          onPickProduct = { name = it.name; product = it; choose(it.category, it) },
          onPickQuick = { n, c -> name = n; product = null; choose(c, null) },
        )
        if (product == null) CategoryPicker(category, { categoryTouched = true; choose(it, null) })
        LocationPicker(state.locations, placeId, { locationId = it; locationTouched = true })
        CountStepper(count, { count = it })
        ExpiryField(expiry, suggestedExpiry(category, kind, state.today, product), state.today) { expiry = it }
      }
    },
    confirmButton = {
      TextButton(
        enabled = name.isNotBlank() && placeId != null,
        onClick = {
          val loc = placeId ?: return@TextButton
          val p = product
          if (p != null) onAddExisting(p.id, loc, count, expiry) else onAddNew(name.trim(), category, loc, count, expiry)
          onDismiss()
        },
      ) { Text("Add") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = { TextButton(onClick = { onConfirm(); onDismiss() }) { Text(confirm) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
  Text(
    text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
    modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
  )
}

// ---- The "Tidy" building blocks ----

/** A screen's big title, a line under it, and its buttons on the right. */
@Composable
fun ScreenHeader(title: String, subtitle: String?, modifier: Modifier = Modifier, actions: @Composable () -> Unit = {}) {
  Row(modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.headlineMedium)
      if (!subtitle.isNullOrBlank()) {
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
    actions()
  }
}

/** A small caps label over a group, with its count. */
@Composable
fun GroupLabel(text: String, count: Int? = null, modifier: Modifier = Modifier) {
  Row(modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 6.dp)) {
    Text(
      text.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.weight(1f),
    )
    if (count != null) Text("$count", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

/** A rounded card holding rows, with thin lines between them. */
@Composable
fun GroupCard(modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
  androidx.compose.material3.Surface(
    modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp),
    shape = MaterialTheme.shapes.large,
    color = pantryColors.card,
    border = androidx.compose.foundation.BorderStroke(1.dp, pantryColors.line),
  ) { Column(content = content) }
}

/** The thin line between rows in a [GroupCard]. */
@Composable
fun RowDivider() = androidx.compose.material3.HorizontalDivider(
  color = pantryColors.line, modifier = Modifier.padding(start = 72.dp),
)

/** A date or level as a small coloured pill: red when past, amber when soon. */
@Composable
fun DatePill(text: String, bad: Boolean) {
  val c = pantryColors
  Text(
    text,
    style = MaterialTheme.typography.labelMedium,
    color = if (bad) c.bad else c.warn,
    modifier = Modifier
      .padding(start = 6.dp)
      .background(if (bad) c.badBg else c.warnBg, RoundedCornerShape(10.dp))
      .padding(horizontal = 8.dp, vertical = 3.dp),
  )
}

/** A rounded choice chip, optionally with an icon. */
@Composable
fun PillChip(
  selected: Boolean,
  onClick: () -> Unit,
  label: String,
  icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
  modifier: Modifier = Modifier,
) {
  FilterChip(
    selected = selected,
    onClick = onClick,
    label = { Text(label) },
    leadingIcon = if (icon != null) {
      { Icon(icon, null, Modifier.padding(start = 2.dp)) }
    } else {
      null
    },
    shape = RoundedCornerShape(20.dp),
    modifier = modifier.height(40.dp),
    colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
      selectedContainerColor = pantryColors.scanAccent,
      selectedLabelColor = pantryColors.onScanAccent,
      selectedLeadingIconColor = pantryColors.onScanAccent,
    ),
    border = androidx.compose.material3.FilterChipDefaults.filterChipBorder(
      enabled = true, selected = selected, borderColor = pantryColors.line,
    ),
  )
}
