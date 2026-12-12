package io.github.cstone1983.pantry

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.cstone1983.pantry.ui.MainViewModel
import io.github.cstone1983.pantry.ui.PantryRoot
import io.github.cstone1983.pantry.ui.PantryTheme
import io.github.cstone1983.pantry.ui.Tab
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
      PantryTheme { PantryRoot(vm, startTab.value) { startTab.value = null } }
    }
    // While the app is open, pick up the household's changes now and then (only when signed in).
    lifecycleScope.launch {
      repeatOnLifecycle(Lifecycle.State.RESUMED) {
        while (true) {
          (application as? PantryApp)?.sync?.requestSync(0)
          delay(SYNC_EVERY_MS)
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
