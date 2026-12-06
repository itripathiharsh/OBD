package com.autopilot.obd.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autopilot.obd.vehicle.profiles.ThemeMode

/**
 * Design system: a calm, light, enterprise look.
 *
 * Cool slate neutrals on a soft canvas, white cards with hairline borders, and one confident blue.
 * Status colours (green / amber / red) are reserved for meaning, never decoration. Numbers use
 * tabular figures so digits do not jitter while live values update.
 */
object AutoPilotColors {
    // Neutrals
    val Canvas = Color(0xFFF5F7FB)
    val Surface = Color(0xFFFFFFFF)
    val SurfaceAlt = Color(0xFFF1F4F9)
    val Border = Color(0xFFE3E8F0)
    val BorderStrong = Color(0xFFCBD3DF)
    val Ink = Color(0xFF0F172A)

    val TextPrimary = Color(0xFF0F172A)
    val TextSecondary = Color(0xFF475569)
    val TextTertiary = Color(0xFF64748B)

    // Brand
    val Brand = Color(0xFF2456E6)
    val BrandDark = Color(0xFF1B3FB3)
    val BrandSoft = Color(0xFFE8EEFF)

    // Status
    val Green = Color(0xFF138A4B)
    val GreenSoft = Color(0xFFE6F6EE)
    val Amber = Color(0xFFC26A00)
    val AmberSoft = Color(0xFFFEF1DC)
    val Red = Color(0xFFD42A2A)
    val RedSoft = Color(0xFFFDEAEA)
    val Blue = Color(0xFF2563EB)
    val Purple = Color(0xFF6D4AE0)

    /** Kept as the accent alias used by older call sites. */
    val Teal = Brand

    // Dark scheme neutrals
    val DarkCanvas = Color(0xFF0B1020)
    val DarkSurface = Color(0xFF131A2E)
    val DarkSurfaceAlt = Color(0xFF1A2340)
    val DarkBorder = Color(0xFF263052)
    val DarkText = Color(0xFFE8ECF8)
    val DarkTextSecondary = Color(0xFF9AA6C6)
    val DarkBrand = Color(0xFF7C9CFF)
}

private val LightScheme = lightColorScheme(
    primary = AutoPilotColors.Brand,
    onPrimary = Color.White,
    primaryContainer = AutoPilotColors.BrandSoft,
    onPrimaryContainer = AutoPilotColors.BrandDark,
    secondary = AutoPilotColors.TextSecondary,
    onSecondary = Color.White,
    secondaryContainer = AutoPilotColors.SurfaceAlt,
    onSecondaryContainer = AutoPilotColors.TextPrimary,
    background = AutoPilotColors.Canvas,
    onBackground = AutoPilotColors.TextPrimary,
    surface = AutoPilotColors.Surface,
    onSurface = AutoPilotColors.TextPrimary,
    surfaceVariant = AutoPilotColors.SurfaceAlt,
    onSurfaceVariant = AutoPilotColors.TextSecondary,
    surfaceContainer = AutoPilotColors.Surface,
    surfaceContainerHigh = AutoPilotColors.Surface,
    outline = AutoPilotColors.Border,
    outlineVariant = AutoPilotColors.Border,
    error = AutoPilotColors.Red,
    onError = Color.White,
)

private val DarkScheme = darkColorScheme(
    primary = AutoPilotColors.DarkBrand,
    onPrimary = Color(0xFF0B1020),
    primaryContainer = Color(0xFF22306A),
    onPrimaryContainer = Color(0xFFDDE5FF),
    secondary = AutoPilotColors.DarkTextSecondary,
    background = AutoPilotColors.DarkCanvas,
    onBackground = AutoPilotColors.DarkText,
    surface = AutoPilotColors.DarkSurface,
    onSurface = AutoPilotColors.DarkText,
    surfaceVariant = AutoPilotColors.DarkSurfaceAlt,
    onSurfaceVariant = AutoPilotColors.DarkTextSecondary,
    surfaceContainer = AutoPilotColors.DarkSurface,
    surfaceContainerHigh = AutoPilotColors.DarkSurfaceAlt,
    outline = AutoPilotColors.DarkBorder,
    outlineVariant = AutoPilotColors.DarkBorder,
    error = Color(0xFFFF7A7A),
    onError = Color(0xFF2A0003),
)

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
    val dark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (dark) DarkScheme else LightScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content,
    )
}
