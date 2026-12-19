package io.github.cstone1983.pantry

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.cstone1983.pantry.domain.ThemeChoice
import io.github.cstone1983.pantry.ui.MainViewModel
import io.github.cstone1983.pantry.ui.PantryRoot
import io.github.cstone1983.pantry.ui.PantryTheme
import io.github.cstone1983.pantry.ui.Tab
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
  private val vm: MainViewModel by viewModels()
  private val startTab = mutableStateOf<Tab?>(null)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    startTab.value = tabFrom(intent)
    setContent {
      val look by vm.look.collectAsStateWithLifecycle()
      // Status and navigation bar icons follow the app's own light or dark choice.
      val dark = when (look.theme) {
        ThemeChoice.SYSTEM -> isSystemInDarkTheme()
        ThemeChoice.LIGHT -> false
        ThemeChoice.DARK -> true
      }
      // The phone's own setting was already applied at start; only redo the bars when the app's choice differs or changes.
      var barsSet by remember { mutableStateOf(false) }
      LaunchedEffect(look.theme, dark) {
        if (look.theme == ThemeChoice.SYSTEM && !barsSet) return@LaunchedEffect
        barsSet = true
        val bars = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
      }
      PantryTheme(look.theme, look.textSize.scale) { PantryRoot(vm, startTab.value) { startTab.value = null } }
    }
    // While the app is on screen, keep the live line to the household server open, so changes
    // from other phones arrive right away.
    lifecycleScope.launch {
      repeatOnLifecycle(Lifecycle.State.STARTED) {
        val sync = (application as? PantryApp)?.sync
        sync?.setForeground(true)
        try {
          awaitCancellation()
        } finally {
          sync?.setForeground(false)
        }
      }
    }
    // Sync each time the app opens, then now and then while the live line isn't open (an older
    // server, or no signal).
    lifecycleScope.launch {
      repeatOnLifecycle(Lifecycle.State.RESUMED) {
        val sync = (application as? PantryApp)?.sync
        sync?.requestSync(0)
        while (true) {
          delay(SYNC_EVERY_MS)
          if (sync?.status?.value?.live != true) sync?.requestSync(0)
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    startTab.value = tabFrom(intent)
  }

  private fun tabFrom(intent: Intent?): Tab? = when (intent?.getStringExtra(EXTRA_TAB)) {
    "soon" -> Tab.SOON
    "scan" -> Tab.SCAN
    "list" -> Tab.LIST
    "stock" -> Tab.STOCK
    else -> null
  }

  companion object {
    const val EXTRA_TAB = "tab"
    private const val SYNC_EVERY_MS = 60_000L
  }
}
