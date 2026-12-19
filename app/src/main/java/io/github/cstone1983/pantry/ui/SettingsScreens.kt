@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package io.github.cstone1983.pantry.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.LaunchedEffect
import io.github.cstone1983.pantry.domain.Categories
import io.github.cstone1983.pantry.domain.Household
import io.github.cstone1983.pantry.domain.ItemMatch
import io.github.cstone1983.pantry.domain.ItemSearch
import io.github.cstone1983.pantry.domain.TextSize
import io.github.cstone1983.pantry.domain.ThemeChoice
import io.github.cstone1983.pantry.sync.ServerAddress
import io.github.cstone1983.pantry.work.ExpiryWorker
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings, in one place: the household server (sign in and out) first, then the house itself
 * (every item, the places, history), the look, reminders, backup and pictures.
 */
@Composable
fun SettingsScreen(vm: MainViewModel, state: UiState, open: (Overlay) -> Unit, onBack: () -> Unit) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val s = vm.settings
  val look by vm.look.collectAsStateWithLifecycle()
  var remindersOn by remember { mutableStateOf(s.remindersOn) }
  var lead by remember { mutableStateOf(s.leadDays) }
  var hour by remember { mutableStateOf(s.reminderHour) }
  var startTab by remember { mutableStateOf(Tab.entries.firstOrNull { it.name == s.startTab } ?: Tab.STOCK) }
  var confirmRestore by remember { mutableStateOf<Uri?>(null) }
  val bulkPictures by vm.bulkPictures.collectAsStateWithLifecycle()
  val muted = MaterialTheme.colorScheme.onSurfaceVariant
  val signedIn = vm.syncStatus.collectAsStateWithLifecycle().value.signedIn

  val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
    if (uri != null) scope.launch {
      val ok = writeText(context, uri, vm.exportBackup())
      vm.say(if (ok) "Backup saved" else "Couldn't save the backup")
    }
  }
  val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
    if (uri != null) scope.launch {
      val ok = writeText(context, uri, vm.exportCsv())
      vm.say(if (ok) "Spreadsheet saved" else "Couldn't save the file")
    }
  }
  val pickBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> confirmRestore = uri }

  Column(Modifier.fillMaxSize()) {
    OverlayBar("Settings", onBack)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
      GroupLabel("Account", modifier = Modifier.padding(top = 4.dp))
      GroupCard {
        CardBody { HouseholdServerSection(vm) }
        RowDivider()
        NavRow(
          Icons.Filled.Group, "Family group",
          if (signedIn) "Who shares and manages this house's stock" else "Sign in first, then add your family",
        ) { open(Overlay.Family) }
      }

      GroupLabel("Your house")
      GroupCard {
        val items = state.products.size
        val inStock = state.stock.count { it.total > 0 }
        NavRow(Icons.Filled.Inventory2, "All items", "$items saved · $inStock in stock · search by name, brand or barcode") {
          open(Overlay.Items)
        }
        RowDivider()
        val notSame by vm.notSame.collectAsStateWithLifecycle()
        val pairs = remember(state.products, notSame) { ItemMatch.likelyPairs(state.matchItems(), notSame).size }
        NavRow(
          Icons.Filled.ContentCopy, "Possible duplicates",
          if (pairs == 0) "None found · items that look like the same thing show here" else "$pairs ${if (pairs == 1) "pair looks" else "pairs look"} alike · merge them or mark them different",
        ) { open(Overlay.Duplicates) }
        RowDivider()
        NavRow(Icons.Filled.Place, "Places", state.locations.joinToString(", ") { it.name }.ifEmpty { "None yet" }) {
          open(Overlay.Places)
        }
        RowDivider()
        NavRow(Icons.Filled.History, "Activity history", "What was added, used and moved, with Undo") { open(Overlay.History) }
      }

      GroupLabel("Look")
      GroupCard {
        CardBody {
          ChoiceChips("Light or dark", ThemeChoice.entries, look.theme, { it.label }) { vm.setTheme(it) }
          ChoiceChips("Text size", TextSize.entries, look.textSize, { it.label }) { vm.setTextSize(it) }
          ChoiceChips("Open the app on", Tab.entries, startTab, { it.title }) { startTab = it; s.startTab = it.name }
        }
      }

      GroupLabel("Reminders")
      GroupCard {
        CardBody {
          SwitchRow("Daily use-soon note", "One note a day listing what to use soon, only when there is something", remindersOn) {
            remindersOn = it; s.remindersOn = it
          }
          CountStepper(lead, { lead = it; s.leadDays = it }, min = 0, label = "Days ahead that count as soon")
          Picker("Time of day", (6..21).toList(), hour, { h -> "%d:00".format(h) }, {
            hour = it; s.reminderHour = it
            runCatching { ExpiryWorker.schedule(context, s, replace = true) }
          }, Modifier.fillMaxWidth())
        }
      }

      GroupLabel("Backup")
      GroupCard {
        CardBody {
          Text("Save a backup now and then, and before moving to a new phone.", style = MaterialTheme.typography.bodySmall, color = muted)
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { saveBackup.launch("pantry-backup-${LocalDate.now()}.json") }) { Text("Save backup") }
            OutlinedButton(onClick = { pickBackup.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }) { Text("Restore") }
          }
          OutlinedButton(onClick = { saveCsv.launch("pantry-stock-${LocalDate.now()}.csv") }) { Text("Export stock as a spreadsheet") }
        }
      }

      GroupLabel("Pictures")
      GroupCard {
        CardBody {
          Text(
            "New scans get a photo when one is found. This fetches photos for items scanned before, and again " +
              "after restoring a backup. Your own photos stay on this phone, and on the household server when you use it.",
            style = MaterialTheme.typography.bodySmall, color = muted,
          )
          OutlinedButton(enabled = bulkPictures == null, onClick = { vm.fetchMissingPictures() }) {
            Text(bulkPictures ?: "Get missing pictures")
          }
        }
      }

      GroupLabel("About")
      Text(
        "Product names, categories and photos come from Open Food Facts (openfoodfacts.org), made by its " +
          "contributors. The data is shared under the Open Database License and the photos under " +
          "Creative Commons Attribution-ShareAlike (CC BY-SA). Items it doesn't know may be named from UPCitemdb, " +
          "or, through the household server, from Kroger's product catalog. " +
          "The Figtree font is by Erik Kennedy, under the SIL Open Font License.",
        style = MaterialTheme.typography.bodySmall, color = muted,
        modifier = Modifier.padding(horizontal = 24.dp),
      )
      Spacer(Modifier.height(32.dp))
    }
  }

  confirmRestore?.let { uri ->
    ConfirmDialog(
      "Restore this backup?", "Everything in the app now is replaced by what's in the backup.", "Restore",
      onDismiss = { confirmRestore = null },
    ) {
      scope.launch {
        val text = withContext(Dispatchers.IO) {
          runCatching { context.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() } }.getOrNull()
        }
        if (text == null) vm.say("Couldn't read that file") else vm.importBackup(text)
      }
    }
  }
}

/** Padding inside a settings card, with room between its rows. */
@Composable
private fun CardBody(content: @Composable () -> Unit) {
  Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
}

/** A row that opens another screen: icon, title, a line under it, and an arrow. */
@Composable
private fun NavRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
  Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 12.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(Modifier.size(44.dp).background(pantryColors.thumb, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
      Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
    }
    Column(Modifier.weight(1f).padding(start = 16.dp)) {
      Text(title, style = MaterialTheme.typography.titleMedium)
      Text(
        subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2, overflow = TextOverflow.Ellipsis,
      )
    }
    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

/** A label over a row of pill choices; they wrap on a narrow screen. */
@Composable
private fun <T> ChoiceChips(label: String, options: List<T>, selected: T, text: (T) -> String, onPick: (T) -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      options.forEach { o -> PillChip(selected = o == selected, onClick = { onPick(o) }, label = text(o)) }
    }
  }
}

private suspend fun writeText(context: Context, uri: Uri, text: String): Boolean = withContext(Dispatchers.IO) {
  runCatching {
    context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } != null
  }.getOrDefault(false)
}

private enum class JoinStep { MOVE, SWITCH_WITH_BACKUP, SWITCH }

/** Whether this phone is signed in to the household server, and signing in, out, and sharing. */
@Composable
private fun HouseholdServerSection(vm: MainViewModel) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val s = vm.settings
  val sync by vm.syncStatus.collectAsStateWithLifecycle()
  var address by remember { mutableStateOf(s.serverUrl) }
  var step by remember { mutableStateOf<JoinStep?>(null) }
  var confirmSignOut by remember { mutableStateOf(false) }
  val signIn = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r -> vm.finishSignIn(r.data) }
  val backupThenSwitch = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
    if (uri != null) scope.launch {
      if (writeText(context, uri, vm.exportBackup())) vm.useHouseholdPantry() else vm.say("Couldn't save the backup, so nothing changed")
    }
  }
  val muted = MaterialTheme.colorScheme.onSurfaceVariant
  val clock = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
  val host = s.serverUrl.removePrefix("https://")

  StatusLine(
    ok = sync.signedIn,
    title = if (sync.signedIn) "Signed in" + (sync.user?.let { " as $it" } ?: "") else "Not signed in",
    detail = if (sync.signedIn) host else "Kroger and Claude lookups and sharing need the household server",
  )

  if (!sync.signedIn) {
    OutlinedTextField(address, { address = it }, label = { Text("Server address") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Button(onClick = {
      val clean = ServerAddress.clean(address)
      if (clean == null) {
        vm.say("Use an https address, like https://pantry.example.com")
      } else {
        s.serverUrl = clean
        address = clean
        scope.launch { vm.signInIntent()?.let { signIn.launch(it) } }
      }
    }) { Text("Sign in") }
    return
  }

  if (!sync.joined) {
    Text("This phone's pantry isn't shared yet. Lookups already go through the server.", style = MaterialTheme.typography.bodySmall, color = muted)
    Button(enabled = !sync.running, onClick = {
      scope.launch {
        step = when (vm.serverHasPantry()) {
          null -> null.also { vm.say("Couldn't reach the household server") }
          false -> JoinStep.MOVE
          true -> if (vm.phoneHasItems()) JoinStep.SWITCH_WITH_BACKUP else JoinStep.SWITCH
        }
      }
    }) { Text(if (sync.running) "Working…" else "Share this pantry") }
  } else {
    val line = when {
      sync.running -> "Syncing…"
      sync.problem != null -> sync.problem!!
      sync.lastSyncedAt != null -> "Shared with the household. Last synced at ${clock.format(Date(sync.lastSyncedAt!!))}."
      else -> "Shared with the household."
    }
    Text(line, style = MaterialTheme.typography.bodySmall, color = if (sync.problem != null && !sync.running) MaterialTheme.colorScheme.error else muted)
    OutlinedButton(enabled = !sync.running, onClick = { vm.syncNow() }) { Text("Sync now") }
  }
  TextButton(onClick = { confirmSignOut = true }) { Text("Sign out") }

  if (confirmSignOut) {
    ConfirmDialog(
      "Sign out of the household server?",
      "Everything stays on this phone. Lookups through Kroger and Claude stop until you sign in again.",
      "Sign out", onDismiss = { confirmSignOut = false },
    ) { vm.signOut() }
  }

  when (step) {
    JoinStep.MOVE -> ConfirmDialog(
      "Move your pantry to the server?",
      "Everything on this phone goes to the household server, and from then on changes are shared. It all stays on this phone too.",
      "Move it", onDismiss = { step = null },
    ) { vm.moveToServer() }
    JoinStep.SWITCH_WITH_BACKUP -> ConfirmDialog(
      "Use the household pantry?",
      "The server already has a pantry, and it replaces what's on this phone. You'll save a backup of this phone first.",
      "Save backup", onDismiss = { step = null },
    ) { backupThenSwitch.launch("pantry-backup-${LocalDate.now()}.json") }
    JoinStep.SWITCH -> ConfirmDialog(
      "Use the household pantry?",
      "The server already has a pantry. This phone will use it from now on.",
      "Use it", onDismiss = { step = null },
    ) { vm.useHouseholdPantry() }
    null -> {}
  }
}

/** A coloured dot with a bold line and a quiet one: green when all is well, amber when not. */
@Composable
private fun StatusLine(ok: Boolean, title: String, detail: String) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(12.dp).background(if (ok) MaterialTheme.colorScheme.primary else pantryColors.warn, CircleShape))
    Column(Modifier.padding(start = 12.dp)) {
      Text(title, style = MaterialTheme.typography.titleMedium)
      Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

private enum class ItemFilter(val label: String) { ALL("All"), IN_STOCK("In stock"), NONE_LEFT("None left") }

/**
 * Every item the app knows, in stock or not, A to Z. Search by name, brand, size, category,
 * notes or barcode digits; tap one to see and change it.
 */
@Composable
fun ItemsScreen(vm: MainViewModel, state: UiState, openProduct: (String) -> Unit, onBack: () -> Unit) {
  var query by rememberSaveable { mutableStateOf("") }
  var filter by rememberSaveable { mutableStateOf(ItemFilter.ALL) }

  val rows = state.stock
    .filter {
      when (filter) {
        ItemFilter.ALL -> true
        ItemFilter.IN_STOCK -> it.total > 0
        ItemFilter.NONE_LEFT -> it.total == 0
      }
    }
    .filter { r ->
      val p = r.product
      ItemSearch.matches(
        query,
        ItemSearch.Fields(p.name, p.brand, p.size, Categories.get(p.category).label, p.notes, state.barcodes[p.id].orEmpty()),
      )
    }
    .sortedBy { it.product.name.lowercase() }

  Column(Modifier.fillMaxSize()) {
    OverlayBar("All items", onBack)
    OutlinedTextField(
      value = query, onValueChange = { query = it }, singleLine = true,
      placeholder = { Text("Name, brand or barcode") },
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
    ) {
      ItemFilter.entries.forEach { f -> PillChip(selected = filter == f, onClick = { filter = f }, label = f.label) }
    }
    if (state.loaded && rows.isEmpty()) {
      Text(
        if (state.products.isEmpty()) "No items yet. Scan something, or add one by hand on the Stock tab." else "Nothing matches.",
        modifier = Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    LazyColumn(Modifier.fillMaxSize()) {
      rows.groupBy { it.product.name.firstOrNull()?.uppercaseChar()?.takeIf { c -> c.isLetter() } ?: '#' }.forEach { (letter, group) ->
        item(key = "letter-$letter") { GroupLabel(letter.toString(), group.size) }
        item(key = "card-$letter") {
          GroupCard {
            group.forEachIndexed { i, r ->
              if (i > 0) RowDivider()
              ItemRow(vm, r, ItemSearch.barcodeMatch(query, state.barcodes[r.product.id].orEmpty())) { openProduct(r.product.id) }
            }
          }
        }
      }
      item { Spacer(Modifier.height(32.dp)) }
    }
  }
}

@Composable
private fun ItemRow(vm: MainViewModel, r: StockRow, matchedCode: String?, onOpen: () -> Unit) {
  val p = r.product
  val muted = MaterialTheme.colorScheme.onSurfaceVariant
  Row(
    Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    ProductPicture(vm.images, p.imageFile, p.category, 44.dp)
    Column(Modifier.weight(1f).padding(start = 12.dp)) {
      Text(p.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
      val bits = listOfNotNull(p.brand, p.size, Categories.get(p.category).label)
      Text(bits.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
      if (matchedCode != null) Text("Barcode $matchedCode", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
    }
    Text(
      "${r.total}", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.End,
      color = if (r.total > 0) MaterialTheme.colorScheme.onSurface else muted,
      modifier = Modifier.widthIn(min = 32.dp),
    )
  }
}

/**
 * The family group: everyone here signs in with their own account and sees and changes the same
 * house stock. Only an owner adds or removes people; owners are set on the server.
 */
@Composable
fun FamilyScreen(vm: MainViewModel, onBack: () -> Unit) {
  val sync by vm.syncStatus.collectAsStateWithLifecycle()
  val family by vm.family.collectAsStateWithLifecycle()
  var adding by remember { mutableStateOf(false) }
  var removing by remember { mutableStateOf<Household.Member?>(null) }
  val muted = MaterialTheme.colorScheme.onSurfaceVariant
  LaunchedEffect(sync.signedIn) { if (sync.signedIn) vm.loadFamily() }
  val h = family.household

  Column(Modifier.fillMaxSize()) {
    OverlayBar("Family group", onBack)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
      Text(
        "Everyone here signs in with their own account and sees and changes the same house stock, list and places.",
        style = MaterialTheme.typography.bodyMedium, color = muted,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
      )
      when {
        !sync.signedIn -> Text(
          "Sign in to the household server in Settings first.",
          modifier = Modifier.padding(24.dp), color = muted,
        )
        h == null && family.problem != null -> Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(family.problem!!, color = MaterialTheme.colorScheme.error)
          OutlinedButton(onClick = { vm.loadFamily() }) { Text("Try again") }
        }
        h == null -> Text("Loading…", modifier = Modifier.padding(24.dp), color = muted)
        else -> {
          GroupLabel("People", h.owners.size + h.members.size)
          GroupCard {
            h.owners.forEachIndexed { i, o ->
              if (i > 0) RowDivider()
              PersonRow(o, if (o == h.you) "Owner · you" else "Owner", onRemove = null)
            }
            h.members.forEach { m ->
              RowDivider()
              val label = listOfNotNull(m.username.takeIf { m.name.isNotBlank() }, "you".takeIf { m.username.equals(h.you, true) })
              PersonRow(
                m.name.ifBlank { m.username },
                (listOf("Family") + label).joinToString(" · "),
                onRemove = if (h.youAreOwner) ({ removing = m }) else null,
              )
            }
          }
          family.problem?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) }
          if (h.youAreOwner) {
            Button(enabled = !family.busy, onClick = { adding = true }, modifier = Modifier.padding(16.dp)) {
              Icon(Icons.Filled.PersonAdd, null)
              Text("Add someone", modifier = Modifier.padding(start = 8.dp))
            }
            Text(
              "Each person needs their own account on your sign-in server (Authentik), with access to the Pantry app. " +
                "Pick them from your Authentik people here, then they sign in from Settings on their phone.",
              style = MaterialTheme.typography.bodySmall, color = muted,
              modifier = Modifier.padding(horizontal = 24.dp),
            )
          } else {
            Text("Only the owner can add or remove people.", style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.padding(24.dp))
          }
        }
      }
      Spacer(Modifier.height(32.dp))
    }
  }

  if (adding) {
    val people by vm.people.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.loadPeople() }
    AddPersonDialog(people, onRetry = { vm.loadPeople() }, onDismiss = { adding = false }) { user, name -> vm.addFamilyMember(user, name) }
  }
  removing?.let { m ->
    ConfirmDialog(
      "Take ${m.name.ifBlank { m.username }} out of the family group?",
      "They can't sign in to the house pantry after this. Nothing they added is removed.",
      "Remove", onDismiss = { removing = null },
    ) { vm.removeFamilyMember(m.username) }
  }
}

@Composable
private fun PersonRow(title: String, subtitle: String, onRemove: (() -> Unit)?) {
  Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(44.dp).background(pantryColors.selected, CircleShape), contentAlignment = Alignment.Center) {
      Text(title.take(1).uppercase(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    }
    Column(Modifier.weight(1f).padding(start = 16.dp)) {
      Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (onRemove != null) IconButton(onClick = onRemove) { Icon(Icons.Filled.Delete, "Remove $title") }
  }
}

/**
 * Adding someone: pick from the people already on the sign-in server (Authentik), with a search
 * box; or type a sign-in name when the list can't be read or they aren't there yet.
 */
@Composable
private fun AddPersonDialog(
  people: PeopleState,
  onRetry: () -> Unit,
  onDismiss: () -> Unit,
  onAdd: (String, String) -> Unit,
) {
  var typing by remember { mutableStateOf(false) }
  var query by remember { mutableStateOf("") }
  var picked by remember { mutableStateOf<Household.Person?>(null) }
  var user by remember { mutableStateOf("") }
  var name by remember { mutableStateOf("") }
  val muted = MaterialTheme.colorScheme.onSurfaceVariant
  val typedOk = Household.validUsername(user)
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Add someone") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (typing) {
          OutlinedTextField(
            user, { user = it.trim() }, label = { Text("Sign-in name") }, singleLine = true,
            supportingText = { Text("Their username on your sign-in server") },
            isError = user.isNotEmpty() && !typedOk,
          )
          OutlinedTextField(name, { name = it }, label = { Text("Name to show (optional)") }, singleLine = true)
          TextButton(onClick = { typing = false }) { Text("Pick from your Authentik people") }
        } else {
          val list = people.people
          when {
            list == null && people.problem != null -> {
              Text(people.problem, color = MaterialTheme.colorScheme.error)
              TextButton(onClick = onRetry) { Text("Try again") }
            }
            list == null -> Text("Getting your Authentik people…", color = muted)
            list.none { it.pickable } -> Text("Everyone on your sign-in server is already in the family group.", color = muted)
            else -> {
              OutlinedTextField(
                query, { query = it }, label = { Text("Search people") }, singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                modifier = Modifier.fillMaxWidth(),
              )
              val shown = Household.filterPeople(list, query)
              if (shown.isEmpty()) Text("Nobody matches \"${query.trim()}\".", color = muted)
              LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                items(shown, key = { it.username }) { p ->
                  PickPersonRow(p, selected = picked?.username == p.username) { picked = p }
                }
              }
            }
          }
          TextButton(onClick = { typing = true; picked = null }) { Text("Type a sign-in name instead") }
        }
      }
    },
    confirmButton = {
      val choice = picked
      TextButton(
        enabled = if (typing) typedOk else choice != null,
        onClick = {
          if (typing) onAdd(user, name) else if (choice != null) onAdd(choice.username, choice.name)
          onDismiss()
        },
      ) { Text(if (!typing && choice != null) "Add ${choice.shown}" else "Add") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}

@Composable
private fun PickPersonRow(p: Household.Person, selected: Boolean, onPick: () -> Unit) {
  val muted = MaterialTheme.colorScheme.onSurfaceVariant
  val status = when {
    p.owner -> "Owner"
    p.member -> "Already in the group"
    p.you -> "You"
    p.elsewhere -> "In another family group"
    else -> null
  }
  Row(
    Modifier
      .fillMaxWidth()
      .background(if (selected) pantryColors.selected else Color.Transparent, RoundedCornerShape(8.dp))
      .then(if (p.pickable) Modifier.clickable(onClickLabel = "Pick ${p.shown}", onClick = onPick) else Modifier)
      .padding(horizontal = 8.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f)) {
      Text(
        p.shown, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
        color = if (p.pickable) MaterialTheme.colorScheme.onSurface else muted,
      )
      val sub = listOfNotNull(p.username.takeIf { p.name.isNotBlank() }, status).joinToString(" · ")
      if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (selected) Icon(Icons.Filled.Check, "Picked", tint = MaterialTheme.colorScheme.primary)
  }
}
