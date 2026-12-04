package net.homelab.library.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import net.homelab.library.R

val Forest = Color(0xFF2E4A3B)
val ForestLight = Color(0xFFE6EFE9)

private val colors = lightColorScheme(
    primary = Forest,
    onPrimary = Color.White,
    primaryContainer = ForestLight,
    onPrimaryContainer = Color(0xFF0F2318),
    secondary = Color(0xFF8A6A2E),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF4ECD8),
    onSecondaryContainer = Color(0xFF3B2F1E),
    background = Color.White,
    onBackground = Color(0xFF1A1A1A),
    surface = Color.White,
    onSurface = Color(0xFF1A1A1A),
    surfaceVariant = Color(0xFFF1F1EE),
    onSurfaceVariant = Color(0xFF3D3D3D),
    error = Color(0xFFB3261E),
)

// Everything a size or two bigger than Android's defaults, for easy reading.
private val type = Typography(
    headlineSmall = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Bold, lineHeight = 36.sp),
    titleLarge = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold, lineHeight = 32.sp),
    titleMedium = TextStyle(fontSize = 21.sp, fontWeight = FontWeight.SemiBold, lineHeight = 27.sp),
    titleSmall = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, lineHeight = 23.sp),
    bodyLarge = TextStyle(fontSize = 20.sp, lineHeight = 28.sp),
    bodyMedium = TextStyle(fontSize = 18.sp, lineHeight = 25.sp),
    bodySmall = TextStyle(fontSize = 16.sp, lineHeight = 22.sp),
    labelLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium),
)

val Atkinson = FontFamily(
    Font(R.font.atkinson_regular, FontWeight.Normal),
    Font(R.font.atkinson_bold, FontWeight.Bold),
    Font(R.font.atkinson_bold, FontWeight.SemiBold),
)

private fun Typography.withFont(family: FontFamily) = Typography(
    headlineSmall = headlineSmall.copy(fontFamily = family),
    titleLarge = titleLarge.copy(fontFamily = family),
    titleMedium = titleMedium.copy(fontFamily = family),
    titleSmall = titleSmall.copy(fontFamily = family),
    bodyLarge = bodyLarge.copy(fontFamily = family),
    bodyMedium = bodyMedium.copy(fontFamily = family),
    bodySmall = bodySmall.copy(fontFamily = family),
    labelLarge = labelLarge.copy(fontFamily = family),
    labelMedium = labelMedium.copy(fontFamily = family),
    labelSmall = labelSmall.copy(fontFamily = family),
)

/**
 * [uiScale] makes every piece of text in the app bigger (on top of the phone's own setting);
 * [appFont] = "atkinson" switches all app text to Atkinson Hyperlegible.
 */
@Composable
fun HomeLibraryTheme(uiScale: Float = 1f, appFont: String = "standard", content: @Composable () -> Unit) {
    val base = LocalDensity.current
    val typography = if (appFont == "atkinson") type.withFont(Atkinson) else type
    CompositionLocalProvider(LocalDensity provides Density(base.density, base.fontScale * uiScale)) {
        MaterialTheme(colorScheme = colors, typography = typography, content = content)
    }
}
