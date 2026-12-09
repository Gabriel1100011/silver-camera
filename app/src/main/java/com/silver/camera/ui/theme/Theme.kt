package com.silver.camera.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val SilverDarkScheme = darkColorScheme(
    primary = SilverColors.GlassTextPrimary,
    onPrimary = SilverColors.Obsidian,
    background = SilverColors.Obsidian,
    onBackground = SilverColors.GlassTextPrimary,
    surface = SilverColors.Obsidian,
    onSurface = SilverColors.GlassTextPrimary,
)

@Composable
fun SilverCameraTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SilverDarkScheme,
        typography = SilverTypography,
        content = content,
    )
}
