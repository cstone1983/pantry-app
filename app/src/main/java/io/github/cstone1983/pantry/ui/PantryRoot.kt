@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.cstone1983.pantry.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.HourglassBottom
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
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
  data object Items : Overlay
  data object Family : Overlay
  data object Duplicates : Overlay
}

@Composable
fun PantryRoot(vm: MainViewModel, startTab: Tab?, onStartTabUsed: () -> Unit) {
  val state by vm.state.collectAsStateWithLifecycle()
  var tab by rememberSaveable { mutableStateOf(Tab.entries.firstOrNull { it.name == vm.settings.startTab } ?: Tab.STOCK) }
  // Screens over the tabs, newest last: Back closes one at a time (Settings, then All items, then an item).
  var overlays by remember { mutableStateOf(listOf<Overlay>()) }
  val open: (Overlay) -> Unit = { overlays = overlays + it }
  val close: () -> Unit = { overlays = overlays.dropLast(1) }
  val snackbar = remember { SnackbarHostState() }

  LaunchedEffect(startTab) {
    if (startTab != null) {
      tab = startTab
      overlays = emptyList()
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

  BackHandler(enabled = overlays.isNotEmpty()) { close() }
  BackHandler(enabled = overlays.isEmpty() && tab != Tab.STOCK) { tab = Tab.STOCK }

  // The open Fold (and tablets): tabs move to a rail down the side, and screens can sit side by side.
  val wide = LocalConfiguration.current.screenWidthDp >= WIDE_DP
  val badge: (Tab) -> Int = { t ->
    when (t) {
      Tab.SOON -> state.batches.count { (it.batch.expiresOn ?: Long.MAX_VALUE) <= state.today + vm.settings.leadDays }
      Tab.LIST -> state.list.count { !it.checked }
      else -> 0
    }
  }

  val current = overlays.lastOrNull()
  Row(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
    if (wide && current == null) {
      NavigationRail(
        containerColor = MaterialTheme.colorScheme.background,
        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)),
      ) {
        Spacer(Modifier.height(12.dp))
        Tab.entries.forEach { t ->
          NavigationRailItem(
            selected = tab == t,
            onClick = { tab = t },
            label = { Text(t.title) },
            icon = { TabIcon(t, badge(t)) },
            colors = NavigationRailItemDefaults.colors(indicatorColor = pantryColors.selected),
          )
        }
      }
    }
    Scaffold(
      modifier = Modifier.weight(1f),
      snackbarHost = { SnackbarHost(snackbar) },
      bottomBar = {
        if (current == null && !wide) {
          NavigationBar(containerColor = pantryColors.card, tonalElevation = 0.dp) {
            Tab.entries.forEach { t ->
              NavigationBarItem(
                selected = tab == t,
                onClick = { tab = t },
                label = { Text(t.title) },
                icon = { TabIcon(t, badge(t)) },
                colors = NavigationBarItemDefaults.colors(indicatorColor = pantryColors.selected),
              )
            }
          }
        }
      },
    ) { padding ->
      Column(Modifier.fillMaxSize().padding(padding)) {
        if (current == null) MainHeader(tab, state, vm, open)
        Box(Modifier.fillMaxSize()) {
          when (current) {
            is Overlay.Product -> ProductScreen(vm, state, current.id, close)
            Overlay.PutAway -> PutAwayScreen(vm, state, close)
            Overlay.History -> HistoryScreen(vm, state, close)
            Overlay.Places -> PlacesScreen(vm, state, close)
            Overlay.Settings -> SettingsScreen(vm, state, open, close)
            Overlay.Items -> ItemsScreen(vm, state, { open(Overlay.Product(it)) }, close)
            Overlay.Family -> FamilyScreen(vm, close)
            Overlay.Duplicates -> DuplicatesScreen(vm, state, { open(Overlay.Product(it)) }, close)
            null -> when (tab) {
              Tab.STOCK -> StockScreen(vm, state) { open(Overlay.Product(it)) }
              Tab.SOON -> SoonScreen(vm, state) { open(Overlay.Product(it)) }
              Tab.LIST -> ListScreen(vm, state, onPutAway = { open(Overlay.PutAway) })
              Tab.SCAN -> ScanScreen(vm, state)
            }
          }
        }
      }
    }
  }
}

/** Screens at least this wide get the side rail and two-pane layouts. */
const val WIDE_DP = 600

@Composable
private fun TabIcon(t: Tab, badge: Int) {
  if (badge > 0) {
    BadgedBox(badge = { Badge(containerColor = pantryColors.bad, contentColor = MaterialTheme.colorScheme.background) { Text("$badge") } }) {
      Icon(t.icon, null)
    }
  } else {
    Icon(t.icon, null)
  }
}

/** Each tab's big title, with a line saying where things stand, and the menu. */
@Composable
private fun MainHeader(tab: Tab, state: UiState, vm: MainViewModel, open: (Overlay) -> Unit) {
  val lead = vm.settings.leadDays
  fun plural(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"
  val subtitle = when (tab) {
    Tab.STOCK -> {
      val items = state.stock.count { it.total > 0 }
      val soon = state.batches.count { (it.batch.expiresOn ?: Long.MAX_VALUE) <= state.today + lead }
      if (!state.loaded) null else plural(items, "item") + if (soon > 0) " · $soon to use soon" else ""
    }
    Tab.SOON -> {
      val past = state.batches.count { (it.batch.expiresOn ?: Long.MAX_VALUE) < state.today }
      if (past > 0) "$past past the date" else "Nothing past its date"
    }
    Tab.LIST -> {
      val toGet = state.list.count { !it.checked }
      val cart = state.list.count { it.checked }
      "$toGet to get" + if (cart > 0) " · $cart in the cart" else ""
    }
    Tab.SCAN -> "Point at a barcode"
  }
  ScreenHeader(if (tab == Tab.LIST) "Shopping list" else tab.title, subtitle) {
    IconButton(onClick = { open(Overlay.Settings) }) { Icon(Icons.Filled.Settings, "Settings") }
    MoreMenu(open)
  }
}

@Composable
private fun MoreMenu(open: (Overlay) -> Unit) {
  var menu by remember { mutableStateOf(false) }
  Box {
    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
      DropdownMenuItem(text = { Text("All items") }, onClick = { menu = false; open(Overlay.Items) })
      DropdownMenuItem(text = { Text("Places") }, onClick = { menu = false; open(Overlay.Places) })
      DropdownMenuItem(text = { Text("Activity history") }, onClick = { menu = false; open(Overlay.History) })
      DropdownMenuItem(text = { Text("Settings") }, onClick = { menu = false; open(Overlay.Settings) })
    }
  }
}
