package com.fileaz.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val BgDark = Color(0xFF0D0F14)
val SurfaceDark = Color(0xFF171A23)
val SliceDark = Color(0xFF1E2330)
val SliceBorder = Color(0xFF2D3446)
val HubDark = Color(0xFF12151E)
val AccentRed = Color(0xFFE53935)
val AccentBlue = Color(0xFF3B82F6)
val AccentPurple = Color(0xFF7C4DFF)
val AccentGreen = Color(0xFF22C55E)
val TextPrimary = Color(0xFFF8FAFC)
val TextSecondary = Color(0xFF94A3B8)

private val FileAzColorScheme = darkColorScheme(
    primary = AccentBlue,
    secondary = AccentGreen,
    tertiary = AccentRed,
    background = BgDark,
    surface = SurfaceDark,
    onPrimary = Color.White,
    onBackground = TextPrimary,
    onSurface = TextPrimary
)

@Composable
fun FileAzTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = FileAzColorScheme,
        content = content
    )
}
