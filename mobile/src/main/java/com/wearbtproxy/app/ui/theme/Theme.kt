package com.wearbtproxy.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Graphite/ink neutral ramp with hairline depth and one restrained instrument accent
val ConsoleBg = Color(0xFF0E1013)
val ConsoleSurface = Color(0xFF15181D)
val ConsoleSurfaceRaised = Color(0xFF1E2229)
val ConsoleInset = Color(0xFF101318)
val ConsoleHairline = Color(0x14EEF0F5) // primary text at ~8% opacity

val TextPrimary = Color(0xFFECEEF2)
val TextSecondary = Color(0xFF9EA4B0)
val TextMuted = Color(0xFF7B8291)

val ActionPrimaryBg = Color(0xFFECEEF2)
val ActionPrimaryFg = Color(0xFF0E1013)

val AccentSignal = Color(0xFF52A5E0)
val StatusPositive = Color(0xFF4CC38A)
val StatusNegative = Color(0xFFE5484D)
val StatusCaution = Color(0xFFE0A458)

private val WearBtProxyColorScheme = darkColorScheme(
    primary = AccentSignal,
    onPrimary = ConsoleBg,
    primaryContainer = AccentSignal.copy(alpha = 0.14f),
    onPrimaryContainer = TextPrimary,
    secondary = ActionPrimaryBg,
    onSecondary = ActionPrimaryFg,
    background = ConsoleBg,
    onBackground = TextPrimary,
    surface = ConsoleSurface,
    onSurface = TextPrimary,
    surfaceVariant = ConsoleSurfaceRaised,
    onSurfaceVariant = TextSecondary,
    outline = ConsoleHairline,
    error = StatusNegative,
    onError = ConsoleBg
)

@Composable
fun WearBtProxyTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = WearBtProxyColorScheme,
        content = content
    )
}
