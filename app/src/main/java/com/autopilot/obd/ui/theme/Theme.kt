package com.autopilot.obd.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autopilot.obd.vehicle.profiles.ThemeMode

/** One complete set of neutral and status colours. */
data class Palette(
    val dark: Boolean,
    val canvas: Color,
    val surface: Color,
    val surfaceAlt: Color,
    val border: Color,
    val borderStrong: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val brand: Color,
    val brandDark: Color,
    val brandSoft: Color,
    val green: Color,
    val amber: Color,
    val red: Color,
    val blue: Color,
    val purple: Color,
)

/** Calm light look: slate neutrals on a soft canvas, white cards, one confident blue. */
val LightPalette = Palette(
    dark = false,
    canvas = Color(0xFFF4F6FA), surface = Color(0xFFFFFFFF), surfaceAlt = Color(0xFFEFF2F7),
    border = Color(0xFFE2E7EF), borderStrong = Color(0xFFC9D1DD),
    textPrimary = Color(0xFF0B1220), textSecondary = Color(0xFF465569), textTertiary = Color(0xFF66758A),
    brand = Color(0xFF2456E6), brandDark = Color(0xFF1B3FB3), brandSoft = Color(0xFFE8EEFF),
    green = Color(0xFF138A4B), amber = Color(0xFFC26A00), red = Color(0xFFD42A2A), blue = Color(0xFF2563EB), purple = Color(0xFF6D4AE0),
)

/** Graphite dark: deep blue-grey surfaces, softened text, brighter status colours for contrast. */
val DarkPalette = Palette(
    dark = true,
    canvas = Color(0xFF0C0F16), surface = Color(0xFF151A24), surfaceAlt = Color(0xFF1C2230),
    border = Color(0xFF252C3B), borderStrong = Color(0xFF36405A),
    textPrimary = Color(0xFFEDF0F7), textSecondary = Color(0xFFAAB3C7), textTertiary = Color(0xFF7F8AA3),
    brand = Color(0xFF7C9CFF), brandDark = Color(0xFFA9BDFF), brandSoft = Color(0xFF1E2A52),
    green = Color(0xFF3DD68C), amber = Color(0xFFFFB547), red = Color(0xFFFF6B6B), blue = Color(0xFF6EA8FF), purple = Color(0xFFB59BFF),
)

/** True black for OLED screens: pure black canvas, near-black cards separated by hairlines. */
val BlackPalette = DarkPalette.copy(
    canvas = Color(0xFF000000), surface = Color(0xFF0D0D10), surfaceAlt = Color(0xFF16161B),
    border = Color(0xFF222228), borderStrong = Color(0xFF34343D),
    textPrimary = Color(0xFFF5F5F7), textSecondary = Color(0xFFA9A9B4), textTertiary = Color(0xFF7C7C88),
    brand = Color(0xFF6E8BFF), brandSoft = Color(0xFF161D3A),
)

/**
 * App colours. They follow the active theme: [AutoPilotTheme] swaps [palette], and because it is
 * snapshot state every composable that read a colour redraws. Status colours (green / amber / red)
 * carry meaning only, never decoration.
 */
object AutoPilotColors {
    var palette by mutableStateOf(LightPalette)
        internal set

    val isDark: Boolean get() = palette.dark

    val Canvas: Color get() = palette.canvas
    val Surface: Color get() = palette.surface
    val SurfaceAlt: Color get() = palette.surfaceAlt
    val Border: Color get() = palette.border
    val BorderStrong: Color get() = palette.borderStrong
    val Ink: Color get() = palette.textPrimary

    val TextPrimary: Color get() = palette.textPrimary
    val TextSecondary: Color get() = palette.textSecondary
    val TextTertiary: Color get() = palette.textTertiary

    val Brand: Color get() = palette.brand
    val BrandDark: Color get() = palette.brandDark
    val BrandSoft: Color get() = palette.brandSoft

    val Green: Color get() = palette.green
    val GreenSoft: Color get() = palette.green.copy(alpha = 0.12f)
    val Amber: Color get() = palette.amber
    val AmberSoft: Color get() = palette.amber.copy(alpha = 0.12f)
    val Red: Color get() = palette.red
    val RedSoft: Color get() = palette.red.copy(alpha = 0.12f)
    val Blue: Color get() = palette.blue
    val Purple: Color get() = palette.purple

    /** Kept as the accent alias used by older call sites. */
    val Teal: Color get() = Brand

    // Fixed dark neutrals for surfaces that are always dark (e.g. the HUD), whatever the theme.
    val DarkCanvas = DarkPalette.canvas
    val DarkSurface = DarkPalette.surface
    val DarkSurfaceAlt = DarkPalette.surfaceAlt
    val DarkBorder = DarkPalette.border
    val DarkText = DarkPalette.textPrimary
    val DarkTextSecondary = DarkPalette.textSecondary
    val DarkBrand = DarkPalette.brand
}

private fun schemeOf(p: Palette): ColorScheme = if (p.dark) {
    darkColorScheme(
        primary = p.brand, onPrimary = Color(0xFF050814),
        primaryContainer = p.brandSoft, onPrimaryContainer = p.brandDark,
        secondary = p.textSecondary, onSecondary = p.canvas,
        secondaryContainer = p.surfaceAlt, onSecondaryContainer = p.textPrimary,
        background = p.canvas, onBackground = p.textPrimary,
        surface = p.surface, onSurface = p.textPrimary,
        surfaceVariant = p.surfaceAlt, onSurfaceVariant = p.textSecondary,
        surfaceContainerLowest = p.canvas, surfaceContainerLow = p.surface,
        surfaceContainer = p.surface, surfaceContainerHigh = p.surfaceAlt, surfaceContainerHighest = p.surfaceAlt,
        outline = p.border, outlineVariant = p.border,
        error = p.red, onError = Color(0xFF2A0003),
    )
} else {
    lightColorScheme(
        primary = p.brand, onPrimary = Color.White,
        primaryContainer = p.brandSoft, onPrimaryContainer = p.brandDark,
        secondary = p.textSecondary, onSecondary = Color.White,
        secondaryContainer = p.surfaceAlt, onSecondaryContainer = p.textPrimary,
        background = p.canvas, onBackground = p.textPrimary,
        surface = p.surface, onSurface = p.textPrimary,
        surfaceVariant = p.surfaceAlt, onSurfaceVariant = p.textSecondary,
        surfaceContainer = p.surface, surfaceContainerHigh = p.surface,
        outline = p.border, outlineVariant = p.border,
        error = p.red, onError = Color.White,
    )
}

/** Resolves a theme setting to the palette it shows. */
@Composable
fun paletteFor(mode: ThemeMode): Palette = when (mode) {
    ThemeMode.LIGHT -> LightPalette
    ThemeMode.DARK -> DarkPalette
    ThemeMode.BLACK -> BlackPalette
    ThemeMode.SYSTEM -> if (isSystemInDarkTheme()) DarkPalette else LightPalette
}

private const val TABULAR = "tnum"

private val AppTypography = Typography(
    displayLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 48.sp, letterSpacing = (-1.2).sp, fontFeatureSettings = TABULAR),
    displayMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 36.sp, letterSpacing = (-0.8).sp, fontFeatureSettings = TABULAR),
    displaySmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 28.sp, letterSpacing = (-0.5).sp, fontFeatureSettings = TABULAR),
    headlineLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 30.sp, letterSpacing = (-0.6).sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 26.sp, letterSpacing = (-0.5).sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 21.sp, letterSpacing = (-0.3).sp),
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 18.sp, letterSpacing = (-0.2).sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, letterSpacing = (-0.1).sp),
    titleSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 13.sp),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.5.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, letterSpacing = 0.2.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 11.sp, letterSpacing = 0.3.sp),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private val dataStyle = TextStyle(
    fontFamily = FontFamily.Default,
    fontWeight = FontWeight.SemiBold,
    letterSpacing = (-0.3).sp,
    fontFeatureSettings = TABULAR,
)

/** Styles for instrument numbers. */
val DataDisplay = dataStyle.copy(fontSize = 34.sp, letterSpacing = (-0.8).sp)
val DataMedium = dataStyle.copy(fontSize = 22.sp)
val DataSmall = dataStyle.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium)


@Composable
fun AutoPilotTheme(themeMode: ThemeMode = ThemeMode.LIGHT, content: @Composable () -> Unit) {
    val palette = paletteFor(themeMode)
    // Set synchronously so this very composition already reads the right colours.
    if (AutoPilotColors.palette != palette) AutoPilotColors.palette = palette
    SideEffect { AutoPilotColors.palette = palette }
    MaterialTheme(
        colorScheme = schemeOf(palette),
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
