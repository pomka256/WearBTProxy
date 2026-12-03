package com.wearbtproxy.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val GraphiteBg = Color(0xFF111113)
val GraphiteSurface = Color(0xFF19191D)
val GraphiteSurfaceHigh = Color(0xFF212127)
val GraphiteInset = Color(0xFF141417)
val GraphiteStroke = Color(0xFF2A2A30)
val TextPrimary = Color(0xFFF4F4F5)
val TextSecondary = Color(0xFFA1A1AA)
val AccentBlue = Color(0xFF38BDF8)
val StatusSuccess = Color(0xFF6EE7B7)
val StatusError = Color(0xFFFCA5A5)

private val WearBtProxyColorScheme = darkColorScheme(
    primary = AccentBlue,
    onPrimary = GraphiteBg,
    primaryContainer = AccentBlue.copy(alpha = 0.16f),
    onPrimaryContainer = TextPrimary,
    secondary = AccentBlue,
    onSecondary = GraphiteBg,
    background = GraphiteBg,
    onBackground = TextPrimary,
    surface = GraphiteSurface,
    onSurface = TextPrimary,
    surfaceVariant = GraphiteSurfaceHigh,
    onSurfaceVariant = TextSecondary,
    outline = GraphiteStroke
)

@Composable
fun WearBtProxyTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = WearBtProxyColorScheme,
        content = content
    )
}
