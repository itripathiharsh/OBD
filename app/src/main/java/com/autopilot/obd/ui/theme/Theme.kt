package com.autopilot.obd.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.autopilot.obd.vehicle.profiles.ThemeMode

/**
 * Design system: dark charcoal instrumentation with a single teal accent.
 *
 * The palette is deliberately low-chroma so that warning colours (amber MIL, red overheat) carry real
 * meaning. Numbers use a tabular monospace face so digits do not jitter during live updates.
 */
object AutoPilotColors {
    val Charcoal = Color(0xFF0E1114)
    val CharcoalElevated = Color(0xFF151A1F)
    val Surface = Color(0xFF1A2026)
    val SurfaceHigh = Color(0xFF212931)
    val Border = Color(0xFF2C363F)
    val BorderStrong = Color(0xFF3A4650)

    val Teal = Color(0xFF35E0C0)
    val TealDim = Color(0xFF1E8E7C)
    val Ice = Color(0xFF9FB4C0)
    val TextPrimary = Color(0xFFE8F1F4)
    val TextSecondary = Color(0xFF8FA3AF)
    val TextTertiary = Color(0xFF5F717C)

    val Amber = Color(0xFFFFB74D)
    val Red = Color(0xFFFF5A5F)
    val Green = Color(0xFF57D68D)
    val Blue = Color(0xFF66B2FF)
    val Purple = Color(0xFFB58CFF)

    val LightBackground = Color(0xFFF3F5F6)
    val LightSurface = Color(0xFFFFFFFF)
    val LightBorder = Color(0xFFDCE2E6)
    val LightTextPrimary = Color(0xFF101619)
    val LightTextSecondary = Color(0xFF4C5B64)
    val LightTeal = Color(0xFF00786C)
}

private val DarkScheme = darkColorScheme(
    primary = AutoPilotColors.Teal,
    onPrimary = Color(0xFF00201B),
    primaryContainer = AutoPilotColors.TealDim,
    onPrimaryContainer = Color(0xFFDFFFF8),
    secondary = AutoPilotColors.Ice,
    onSecondary = Color(0xFF0B1519),
    background = AutoPilotColors.Charcoal,
    onBackground = AutoPilotColors.TextPrimary,
    surface = AutoPilotColors.Surface,
    onSurface = AutoPilotColors.TextPrimary,
    surfaceVariant = AutoPilotColors.SurfaceHigh,
    onSurfaceVariant = AutoPilotColors.TextSecondary,
    outline = AutoPilotColors.Border,
    outlineVariant = AutoPilotColors.Border,
    error = AutoPilotColors.Red,
    onError = Color(0xFF2A0003),
)

private val LightScheme = lightColorScheme(
    primary = AutoPilotColors.LightTeal,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCFF5EE),
    onPrimaryContainer = Color(0xFF00201B),
    secondary = Color(0xFF40525C),
    background = AutoPilotColors.LightBackground,
    onBackground = AutoPilotColors.LightTextPrimary,
    surface = AutoPilotColors.LightSurface,
    onSurface = AutoPilotColors.LightTextPrimary,
    surfaceVariant = Color(0xFFE9EEF1),
    onSurfaceVariant = AutoPilotColors.LightTextSecondary,
    outline = AutoPilotColors.LightBorder,
    error = Color(0xFFB3261E),
)

private val dataStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Medium,
    letterSpacing = 0.sp,
)

private val AppTypography = Typography(
    displayLarge = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Light, fontSize = 48.sp, letterSpacing = (-1).sp),
    displayMedium = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Light, fontSize = 36.sp),
    displaySmall = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Normal, fontSize = 28.sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 24.sp, letterSpacing = (-0.3).sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 20.sp, letterSpacing = (-0.2).sp),
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 18.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 15.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 13.sp, letterSpacing = 0.4.sp),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 13.5.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 13.sp, letterSpacing = 0.3.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 11.sp, letterSpacing = 0.6.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 10.sp, letterSpacing = 0.9.sp),
)

/** Style for big instrument numbers. */
val DataDisplay = dataStyle.copy(fontSize = 34.sp, fontWeight = FontWeight.Light)
val DataMedium = dataStyle.copy(fontSize = 20.sp)
val DataSmall = dataStyle.copy(fontSize = 13.sp)

@Composable
fun AutoPilotTheme(themeMode: ThemeMode = ThemeMode.DARK, content: @Composable () -> Unit) {
    val dark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (dark) DarkScheme else LightScheme,
        typography = AppTypography,
        content = content,
    )
}
