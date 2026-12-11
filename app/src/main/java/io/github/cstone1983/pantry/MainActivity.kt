package io.github.cstone1983.pantry

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.mutableStateOf
import io.github.cstone1983.pantry.ui.MainViewModel
import io.github.cstone1983.pantry.ui.PantryRoot
import io.github.cstone1983.pantry.ui.PantryTheme
import io.github.cstone1983.pantry.ui.Tab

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
  }
}
