package io.github.cstone1983.pantry.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import io.github.cstone1983.pantry.R
import io.github.cstone1983.pantry.domain.ThemeChoice

/** Colours the Material scheme has no name for: date warnings, quiet fills and lines. */
@Immutable
data class PantryColors(
  val card: Color,
  val line: Color,
  val thumb: Color,
  val selected: Color,
  val warn: Color,
  val warnBg: Color,
  val bad: Color,
  val badBg: Color,
  /** The bright green on the camera: viewfinder corners and the chosen mode. */
  val scanAccent: Color,
  val onScanAccent: Color,
)

private val DarkExtra = PantryColors(
  card = Color(0xFF1E2320), line = Color(0xFF2B322D), thumb = Color(0xFF2A302B), selected = Color(0xFF25402F),
  warn = Color(0xFFF5BE63), warnBg = Color(0xFF3A2F17), bad = Color(0xFFFF8F85), badBg = Color(0xFF3D1E1C),
  scanAccent = Color(0xFF7FD6A0), onScanAccent = Color(0xFF10130F),
)

private val LightExtra = PantryColors(
  card = Color(0xFFFFFFFF), line = Color(0xFFE4DED2), thumb = Color(0xFFEFEAE0), selected = Color(0xFFD5EBDD),
  warn = Color(0xFF7F5400), warnBg = Color(0xFFFBEBC8), bad = Color(0xFFB3261E), badBg = Color(0xFFFADBD8),
  scanAccent = Color(0xFF2E6B4F), onScanAccent = Color(0xFFFFFFFF),
)

private val DarkScheme = darkColorScheme(
  primary = Color(0xFF8FD5AF), onPrimary = Color(0xFF0E2A1C),
  primaryContainer = Color(0xFF25402F), onPrimaryContainer = Color(0xFFE7ECE8),
  secondary = Color(0xFF8FD5AF), onSecondary = Color(0xFF0E2A1C),
  secondaryContainer = Color(0xFF25402F), onSecondaryContainer = Color(0xFFE7ECE8),
  tertiary = Color(0xFFF5BE63), onTertiary = Color(0xFF2A1F05),
  background = Color(0xFF121513), onBackground = Color(0xFFE7ECE8),
  surface = Color(0xFF121513), onSurface = Color(0xFFE7ECE8),
  surfaceVariant = Color(0xFF1E2320), onSurfaceVariant = Color(0xFFA2ABA4),
  surfaceContainerLowest = Color(0xFF0C0E0D), surfaceContainerLow = Color(0xFF1A1E1B),
  surfaceContainer = Color(0xFF1A1E1B), surfaceContainerHigh = Color(0xFF1E2320),
  surfaceContainerHighest = Color(0xFF2A302B),
  outline = Color(0xFF4A544C), outlineVariant = Color(0xFF2B322D),
  error = Color(0xFFFF8F85), onError = Color(0xFF3D1E1C),
  errorContainer = Color(0xFF3D1E1C), onErrorContainer = Color(0xFFFFDAD6),
)

private val LightScheme = lightColorScheme(
  primary = Color(0xFF2E6B4F), onPrimary = Color(0xFFFFFFFF),
  primaryContainer = Color(0xFFD5EBDD), onPrimaryContainer = Color(0xFF0E2A1C),
  secondary = Color(0xFF2E6B4F), onSecondary = Color(0xFFFFFFFF),
  secondaryContainer = Color(0xFFD5EBDD), onSecondaryContainer = Color(0xFF0E2A1C),
  tertiary = Color(0xFF7F5400), onTertiary = Color(0xFFFFFFFF),
  background = Color(0xFFFBF8F2), onBackground = Color(0xFF1C1F1C),
  surface = Color(0xFFFBF8F2), onSurface = Color(0xFF1C1F1C),
  surfaceVariant = Color(0xFFEFEAE0), onSurfaceVariant = Color(0xFF5A615B),
  surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFFFFFFF),
  surfaceContainer = Color(0xFFF6F2EA), surfaceContainerHigh = Color(0xFFFFFFFF),
  surfaceContainerHighest = Color(0xFFEFEAE0),
  outline = Color(0xFFBFB8AA), outlineVariant = Color(0xFFE4DED2),
  error = Color(0xFFB3261E), onError = Color(0xFFFFFFFF),
  errorContainer = Color(0xFFFADBD8), onErrorContainer = Color(0xFF410E0B),
)

val LocalPantryColors = staticCompositionLocalOf { DarkExtra }

/** The extra colours of the current theme. */
val pantryColors: PantryColors
  @Composable get() = LocalPantryColors.current

@OptIn(ExperimentalTextApi::class)
private fun figtree(weight: Int) = Font(
  R.font.figtree, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

/** Figtree, a friendly rounded sans (SIL Open Font License; see licenses/Figtree-OFL.txt). */
val Figtree = FontFamily(figtree(400), figtree(500), figtree(600), figtree(700), figtree(800))

private fun Typography.withFont(): Typography {
  fun TextStyle.f() = copy(fontFamily = Figtree)
  return Typography(
    displayLarge = displayLarge.f(), displayMedium = displayMedium.f(), displaySmall = displaySmall.f(),
    headlineLarge = headlineLarge.f().copy(fontWeight = FontWeight.Bold),
    headlineMedium = headlineMedium.f().copy(fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 34.sp),
    headlineSmall = headlineSmall.f().copy(fontWeight = FontWeight.Bold),
    titleLarge = titleLarge.f().copy(fontWeight = FontWeight.SemiBold),
    titleMedium = titleMedium.f().copy(fontWeight = FontWeight.SemiBold),
    titleSmall = titleSmall.f().copy(fontWeight = FontWeight.SemiBold),
    bodyLarge = bodyLarge.f(), bodyMedium = bodyMedium.f(), bodySmall = bodySmall.f(),
    labelLarge = labelLarge.f().copy(fontWeight = FontWeight.SemiBold),
    labelMedium = labelMedium.f().copy(fontWeight = FontWeight.SemiBold),
    labelSmall = labelSmall.f().copy(fontWeight = FontWeight.SemiBold),
  )
}

private val TidyType = Typography().withFont()

private val TidyShapes = Shapes(
  extraSmall = RoundedCornerShape(8.dp),
  small = RoundedCornerShape(12.dp),
  medium = RoundedCornerShape(16.dp),
  large = RoundedCornerShape(20.dp),
  extraLarge = RoundedCornerShape(28.dp),
)

/**
 * The "Tidy" look: a fixed pantry green on a warm off-white (or a deep green-black in dark mode),
 * rounded cards and Figtree. Wallpaper colours aren't used, so the app looks the same on every phone.
 */
@Composable
fun PantryTheme(theme: ThemeChoice = ThemeChoice.SYSTEM, textScale: Float = 1f, content: @Composable () -> Unit) {
  val dark = when (theme) {
    ThemeChoice.SYSTEM -> isSystemInDarkTheme()
    ThemeChoice.LIGHT -> false
    ThemeChoice.DARK -> true
  }
  val density = LocalDensity.current
  // Only swap the density when the text size was changed, so the standard size leaves the phone's own as it is.
  val scaled = if (textScale == 1f) density else remember(density, textScale) { Density(density.density, density.fontScale * textScale) }
  CompositionLocalProvider(
    LocalPantryColors provides if (dark) DarkExtra else LightExtra,
    LocalDensity provides scaled,
  ) {
    MaterialTheme(
      colorScheme = if (dark) DarkScheme else LightScheme,
      typography = TidyType,
      shapes = TidyShapes,
      content = content,
    )
  }
}

/** Colour for an expiry date: red when past, amber when soon. */
@Composable
fun expiryColor(expiresOn: Long?, today: Long, leadDays: Int): Color = when {
  expiresOn == null -> MaterialTheme.colorScheme.onSurfaceVariant
  expiresOn < today -> pantryColors.bad
  expiresOn <= today + leadDays -> pantryColors.warn
  else -> MaterialTheme.colorScheme.onSurfaceVariant
}
