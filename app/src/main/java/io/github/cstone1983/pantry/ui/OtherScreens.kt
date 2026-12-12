@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.cstone1983.pantry.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.cstone1983.pantry.data.LocationEntity
import io.github.cstone1983.pantry.domain.LocationKind
import io.github.cstone1983.pantry.sync.ServerAddress
import io.github.cstone1983.pantry.work.ExpiryWorker
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun OverlayBar(title: String, onBack: () -> Unit) {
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

/** The places food is kept. The kind (pantry, fridge, freezer) drives the date rules. */
@Composable
fun PlacesScreen(vm: MainViewModel, state: UiState, onBack: () -> Unit) {
  var editing by remember { mutableStateOf<LocationEntity?>(null) }
  Column(Modifier.fillMaxSize()) {
    OverlayBar("Places", onBack)
    LazyColumn(Modifier.weight(1f)) {
      items(state.locations, key = { it.id }) { l ->
        val n = state.batches.filter { it.batch.locationId == l.id }.sumOf { it.batch.count }
        ListItem(
          modifier = Modifier.padding(0.dp),
          headlineContent = { Text(l.name) },
          supportingContent = { Text("${kindLabel(l.kind)} · $n in stock") },
          trailingContent = {
            Row {
              TextButton(onClick = { editing = l }) { Text("Edit") }
              IconButton(onClick = { vm.deleteLocation(l.id) }) { Icon(Icons.Filled.Delete, "Remove") }
            }
          },
        )
        HorizontalDivider()
      }
    }
    Button(
      onClick = { editing = LocationEntity(name = "", kind = LocationKind.PANTRY, sortOrder = (state.locations.maxOfOrNull { it.sortOrder } ?: 0) + 1) },
      modifier = Modifier.padding(16.dp),
    ) {
      Icon(Icons.Filled.Add, null)
      Text("Add a place", modifier = Modifier.padding(start = 8.dp))
    }
  }
  editing?.let { l -> EditPlaceDialog(l, onDismiss = { editing = null }) { vm.saveLocation(it) } }
}

fun kindLabel(k: LocationKind) = when (k) {
  LocationKind.PANTRY -> "Shelf or cupboard"
  LocationKind.FRIDGE -> "Fridge"
  LocationKind.FREEZER -> "Freezer"
  LocationKind.OTHER -> "Other"
}

@Composable
private fun EditPlaceDialog(place: LocationEntity, onDismiss: () -> Unit, onSave: (LocationEntity) -> Unit) {
  var name by remember { mutableStateOf(place.name) }
  var kind by remember { mutableStateOf(place.kind) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(if (place.name.isEmpty()) "New place" else "Edit place") },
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

/** Reminder settings, and backups: the data lives only on this phone for now. */
@Composable
fun SettingsScreen(vm: MainViewModel, onBack: () -> Unit) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val s = vm.settings
  var remindersOn by remember { mutableStateOf(s.remindersOn) }
  var lead by remember { mutableStateOf(s.leadDays) }
  var hour by remember { mutableStateOf(s.reminderHour) }
  var confirmRestore by remember { mutableStateOf<Uri?>(null) }
  val bulkPictures by vm.bulkPictures.collectAsStateWithLifecycle()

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
    OverlayBar("Settings and backup", onBack)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Text("Reminders", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
      SwitchRow("Daily use-soon note", "One note a day listing what to use soon, only when there is something", remindersOn) {
        remindersOn = it; s.remindersOn = it
      }
      CountStepper(lead, { lead = it; s.leadDays = it }, min = 0, label = "Days ahead that count as soon")
      Picker("Time of day", (6..21).toList(), hour, { h -> "%d:00".format(h) }, {
        hour = it; s.reminderHour = it
        runCatching { ExpiryWorker.schedule(context, s, replace = true) }
      }, Modifier.fillMaxWidth())

      HouseholdServerSection(vm)

      Text("Backup", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
      Text(
        "Save a backup now and then, and before moving to a new phone.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = { saveBackup.launch("pantry-backup-${LocalDate.now()}.json") }) { Text("Save backup") }
        OutlinedButton(onClick = { pickBackup.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }) { Text("Restore") }
      }
      OutlinedButton(onClick = { saveCsv.launch("pantry-stock-${LocalDate.now()}.csv") }) { Text("Export stock as a spreadsheet") }

      Text("Pictures", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
      Text(
        "New scans get a photo when one is found. This fetches photos for items scanned before, and again " +
          "after restoring a backup. Your own photos stay on this phone, and on the household server when you use it.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      OutlinedButton(enabled = bulkPictures == null, onClick = { vm.fetchMissingPictures() }) {
        Text(bulkPictures ?: "Get missing pictures")
      }

      Text("About", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
      Text(
        "Product names, categories and photos come from Open Food Facts (openfoodfacts.org), made by its " +
          "contributors. The data is shared under the Open Database License and the photos under " +
          "Creative Commons Attribution-ShareAlike (CC BY-SA). Items it doesn't know may be named from UPCitemdb, " +
          "or, through the household server, from Kroger's product catalog. " +
          "The Figtree font is by Erik Kennedy, under the SIL Open Font License.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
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

private suspend fun writeText(context: Context, uri: Uri, text: String): Boolean = withContext(Dispatchers.IO) {
  runCatching {
    context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } != null
  }.getOrDefault(false)
}

private enum class JoinStep { MOVE, SWITCH_WITH_BACKUP, SWITCH }

/** Sign-in to the household server, and moving to or joining the shared pantry. */
@Composable
private fun HouseholdServerSection(vm: MainViewModel) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val s = vm.settings
  val sync by vm.syncStatus.collectAsStateWithLifecycle()
  var address by remember { mutableStateOf(s.serverUrl) }
  var step by remember { mutableStateOf<JoinStep?>(null) }
  val signIn = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r -> vm.finishSignIn(r.data) }
  val backupThenSwitch = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
    if (uri != null) scope.launch {
      if (writeText(context, uri, vm.exportBackup())) vm.useHouseholdPantry() else vm.say("Couldn't save the backup, so nothing changed")
    }
  }
  val muted = MaterialTheme.colorScheme.onSurfaceVariant
  val clock = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }

  Text("Household server", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
  if (!sync.signedIn) {
    Text(
      "Sign in to share one pantry between phones and to look up barcodes through your own server.",
      style = MaterialTheme.typography.bodySmall, color = muted,
    )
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

  Text("Signed in" + (sync.user?.let { " as $it" } ?: "") + " to ${s.serverUrl.removePrefix("https://")}")
  if (!sync.joined) {
    Text(
      "This phone's pantry isn't shared yet. Lookups already go through the server.",
      style = MaterialTheme.typography.bodySmall, color = muted,
    )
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
  TextButton(onClick = { vm.signOut() }) { Text("Sign out") }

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
