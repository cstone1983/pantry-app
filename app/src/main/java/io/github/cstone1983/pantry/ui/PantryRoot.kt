@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.cstone1983.pantry.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.HourglassBottom
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle

enum class Tab(val title: String, val icon: ImageVector) {
  STOCK("Stock", Icons.Filled.Inventory2),
  SOON("Use first", Icons.Filled.HourglassBottom),
  LIST("List", Icons.Filled.ShoppingCart),
  SCAN("Scan", Icons.Filled.QrCodeScanner),
}

/** Screens that cover the tabs until Back. */
sealed interface Overlay {
  data class Product(val id: String) : Overlay
  data object PutAway : Overlay
  data object History : Overlay
  data object Places : Overlay
  data object Settings : Overlay
}

@Composable
fun PantryRoot(vm: MainViewModel, startTab: Tab?, onStartTabUsed: () -> Unit) {
  val state by vm.state.collectAsStateWithLifecycle()
  var tab by rememberSaveable { mutableStateOf(Tab.STOCK) }
  var overlay by remember { mutableStateOf<Overlay?>(null) }
  val snackbar = remember { SnackbarHostState() }

  LaunchedEffect(startTab) {
    if (startTab != null) {
      tab = startTab
      overlay = null
      onStartTabUsed()
    }
  }

  // Ask once for notifications, for the daily "use soon" note.
  val notifyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
  LaunchedEffect(Unit) {
    if (Build.VERSION.SDK_INT >= 33 && !vm.settings.askedNotifications) {
      vm.settings.askedNotifications = true
      notifyLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
  }

  LaunchedEffect(Unit) {
    vm.messages.collect { m ->
      snackbar.currentSnackbarData?.dismiss()
      val action = when {
        m.addToListProductId != null -> "Add to list"
        m.undoEventId != null -> "Undo"
        else -> null
      }
      val r = snackbar.showSnackbar(m.text, actionLabel = action, withDismissAction = action == null, duration = SnackbarDuration.Short)
      if (r == SnackbarResult.ActionPerformed) {
        when {
          m.addToListProductId != null -> vm.addProductToList(m.addToListProductId)
          m.undoEventId != null -> vm.undo(m.undoEventId)
        }
      }
    }
  }

  BackHandler(enabled = overlay != null) { overlay = null }
  BackHandler(enabled = overlay == null && tab != Tab.STOCK) { tab = Tab.STOCK }

  val current = overlay
  Scaffold(
    snackbarHost = { SnackbarHost(snackbar) },
    topBar = { if (current == null) MainTopBar(tab) { overlay = it } },
    bottomBar = {
      if (current == null) {
        NavigationBar {
          Tab.entries.forEach { t ->
            NavigationBarItem(
              selected = tab == t,
              onClick = { tab = t },
              label = { Text(t.title) },
              icon = {
                val badge = when (t) {
                  Tab.SOON -> state.batches.count { (it.batch.expiresOn ?: Long.MAX_VALUE) <= state.today + vm.settings.leadDays }
                  Tab.LIST -> state.list.count { !it.checked }
                  else -> 0
                }
                if (badge > 0) BadgedBox(badge = { Badge { Text("$badge") } }) { Icon(t.icon, null) } else Icon(t.icon, null)
              },
            )
          }
        }
      }
    },
  ) { padding ->
    Box(Modifier.fillMaxSize().padding(padding)) {
      when (current) {
        is Overlay.Product -> ProductScreen(vm, state, current.id) { overlay = null }
        Overlay.PutAway -> PutAwayScreen(vm, state) { overlay = null }
        Overlay.History -> HistoryScreen(vm, state) { overlay = null }
        Overlay.Places -> PlacesScreen(vm, state) { overlay = null }
        Overlay.Settings -> SettingsScreen(vm) { overlay = null }
        null -> when (tab) {
          Tab.STOCK -> StockScreen(vm, state) { overlay = Overlay.Product(it) }
          Tab.SOON -> SoonScreen(vm, state) { overlay = Overlay.Product(it) }
          Tab.LIST -> ListScreen(vm, state, onPutAway = { overlay = Overlay.PutAway })
          Tab.SCAN -> ScanScreen(vm, state)
        }
      }
    }
  }
}

@Composable
private fun MainTopBar(tab: Tab, open: (Overlay) -> Unit) {
  var menu by remember { mutableStateOf(false) }
  TopAppBar(
    title = { Text(if (tab == Tab.STOCK) "Pantry" else tab.title) },
    actions = {
      IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
      DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
        DropdownMenuItem(text = { Text("Activity history") }, onClick = { menu = false; open(Overlay.History) })
        DropdownMenuItem(text = { Text("Places") }, onClick = { menu = false; open(Overlay.Places) })
        DropdownMenuItem(text = { Text("Settings and backup") }, onClick = { menu = false; open(Overlay.Settings) })
      }
    },
  )
}
