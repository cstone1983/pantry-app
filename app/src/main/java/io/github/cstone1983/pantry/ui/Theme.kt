package io.github.cstone1983.pantry.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val Green = Color(0xFF2E6B4F)
private val Honey = Color(0xFFF2C14E)

@Composable
fun PantryTheme(content: @Composable () -> Unit) {
  val dark = isSystemInDarkTheme()
  val context = LocalContext.current
  val colors = when {
    Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    dark -> darkColorScheme(primary = Color(0xFF8FD5AF), secondary = Honey)
    else -> lightColorScheme(primary = Green, secondary = Color(0xFF7A5C00), background = Color(0xFFFBF7F0))
  }
  MaterialTheme(colorScheme = colors, content = content)
}

/** Colour for an expiry date: red when past, amber when soon. */
@Composable
fun expiryColor(expiresOn: Long?, today: Long, leadDays: Int): Color = when {
  expiresOn == null -> MaterialTheme.colorScheme.onSurfaceVariant
  expiresOn < today -> MaterialTheme.colorScheme.error
  expiresOn <= today + leadDays -> Color(0xFFB26A00)
  else -> MaterialTheme.colorScheme.onSurfaceVariant
}
