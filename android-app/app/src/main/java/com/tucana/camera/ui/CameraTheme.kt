package com.tucana.camera.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object TucanaColors {
    val Bg = Color(0xFF0B0D10)
    val Surface = Color(0xFF14181F)
    val SurfaceElevated = Color(0xFF1B212B)
    val Brass = Color(0xFFE5A032)
    val TextPrimary = Color(0xFFF3F5F8)
    val TextSecondary = Color(0xFF9AA3B2)
    val Danger = Color(0xFFDC2626)
    val Ok = Color(0xFF16A34A)
}

private val DarkPalette = darkColorScheme(
    primary = TucanaColors.Brass,
    background = TucanaColors.Bg,
    surface = TucanaColors.Surface,
    onPrimary = Color(0xFF0B0D10),
    onBackground = TucanaColors.TextPrimary,
    onSurface = TucanaColors.TextPrimary
)

@Composable
fun TucanaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkPalette,
        content = content
    )
}
