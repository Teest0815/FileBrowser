package com.teest.filebrowser

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF2F6FED),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE6FF),
    onPrimaryContainer = Color(0xFF0B2A6B),
    background = Color(0xFFF4F6FA),
    surface = Color.White,
    surfaceVariant = Color(0xFFE9EDF5),
    onSurfaceVariant = Color(0xFF5A6272),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8FB0FF),
    onPrimary = Color(0xFF0B2A6B),
    primaryContainer = Color(0xFF1D3F8F),
    onPrimaryContainer = Color(0xFFDCE6FF),
    background = Color(0xFF111418),
    surface = Color(0xFF1A1E24),
    surfaceVariant = Color(0xFF262B33),
    onSurfaceVariant = Color(0xFFB0B7C3),
)

@Composable
fun FileBrowserTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content,
    )
}
