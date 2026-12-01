package com.delamain.ops.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val ObsidianBg = Color(0xFF040911)
val ObsidianSurface = Color(0xFF0A1424)
val ObsidianCard = Color(0xFF0F1D32)
val DelamainCyan = Color(0xFF00E5FF)
val DelamainCyanSoft = Color(0xFF40C4FF)
val DelamainAmber = Color(0xFFFFB300)
val DelamainAlertRed = Color(0xFFFF4D6D)
val DelamainEmerald = Color(0xFF00E676)
val DelamainTextPrimary = Color(0xFFE6F4FF)
val DelamainTextMuted = Color(0xFF7FA3C2)

private val DelamainDarkColors = darkColorScheme(
    primary = DelamainCyan,
    onPrimary = ObsidianBg,
    secondary = DelamainCyanSoft,
    onSecondary = ObsidianBg,
    tertiary = DelamainAmber,
    background = ObsidianBg,
    onBackground = DelamainTextPrimary,
    surface = ObsidianSurface,
    onSurface = DelamainTextPrimary,
    surfaceVariant = ObsidianCard,
    onSurfaceVariant = DelamainTextMuted,
    error = DelamainAlertRed
)

@Composable
fun DelamainTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DelamainDarkColors,
        content = content
    )
}
