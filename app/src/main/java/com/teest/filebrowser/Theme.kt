package com.teest.filebrowser

import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape

enum class ThemeStyle(val label: String) { Standard("Standard"), Nothing("Nothing") }

enum class Accent(val label: String, val color: Color) {
    Blue("Blau", Color(0xFF2F6FED)),
    Teal("Türkis", Color(0xFF00897B)),
    Green("Grün", Color(0xFF2E9D4B)),
    Yellow("Gelb", Color(0xFFE0A100)),
    Orange("Orange", Color(0xFFF2711C)),
    Red("Rot", Color(0xFFD7263D)),
    Pink("Pink", Color(0xFFD6338A)),
    Purple("Violett", Color(0xFF7E57C2)),
}

private fun standard(dark: Boolean, accent: Color): ColorScheme =
    if (dark) darkColorScheme(
        primary = lerp(accent, Color.White, 0.45f),
        onPrimary = lerp(accent, Color.Black, 0.75f),
        primaryContainer = lerp(accent, Color.Black, 0.5f),
        onPrimaryContainer = lerp(accent, Color.White, 0.85f),
        background = Color(0xFF111418),
        surface = Color(0xFF1A1E24),
        surfaceVariant = Color(0xFF262B33),
        onSurfaceVariant = Color(0xFFB0B7C3),
    ) else lightColorScheme(
        primary = accent,
        onPrimary = Color.White,
        primaryContainer = lerp(accent, Color.White, 0.82f),
        onPrimaryContainer = lerp(accent, Color.Black, 0.6f),
        background = Color(0xFFF4F6FA),
        surface = Color.White,
        surfaceVariant = Color(0xFFE9EDF5),
        onSurfaceVariant = Color(0xFF5A6272),
    )

private val NothingRed = Color(0xFFD71921)

/** Monochrome black/white with a single red accent. */
private fun nothing(dark: Boolean): ColorScheme =
    if (dark) darkColorScheme(
        primary = Color(0xFFFF3B3B), onPrimary = Color.White,
        primaryContainer = Color(0xFF2A2A2A), onPrimaryContainer = Color.White,
        secondary = Color.White, onSecondary = Color.Black,
        secondaryContainer = Color(0xFF2A2A2A), onSecondaryContainer = Color.White,
        tertiary = Color(0xFFFF3B3B),
        background = Color.Black, onBackground = Color.White,
        surface = Color(0xFF0B0B0B), onSurface = Color.White,
        surfaceVariant = Color(0xFF1A1A1A), onSurfaceVariant = Color(0xFF9B9B9B),
        surfaceContainer = Color(0xFF111111), surfaceContainerHigh = Color(0xFF181818),
        outline = Color(0xFF555555), outlineVariant = Color(0xFF2E2E2E),
    ) else lightColorScheme(
        primary = NothingRed, onPrimary = Color.White,
        primaryContainer = Color(0xFFE4E4E4), onPrimaryContainer = Color.Black,
        secondary = Color.Black, onSecondary = Color.White,
        secondaryContainer = Color(0xFFE4E4E4), onSecondaryContainer = Color.Black,
        tertiary = NothingRed,
        background = Color(0xFFF5F5F5), onBackground = Color.Black,
        surface = Color.White, onSurface = Color.Black,
        surfaceVariant = Color(0xFFEAEAEA), onSurfaceVariant = Color(0xFF6B6B6B),
        surfaceContainer = Color(0xFFEFEFEF), surfaceContainerHigh = Color(0xFFE8E8E8),
        outline = Color(0xFF8A8A8A), outlineVariant = Color(0xFFD0D0D0),
    )

private val NothingShapes = Shapes(
    extraSmall = RoundedCornerShape(2.dp), small = RoundedCornerShape(4.dp), medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(12.dp), extraLarge = RoundedCornerShape(16.dp),
)

/** Dot-matrix flavour: headings in a monospaced face, wide letter spacing. */
private fun nothingTypography(base: Typography): Typography {
    fun mono(s: TextStyle, w: FontWeight = FontWeight.Normal) =
        s.copy(fontFamily = FontFamily.Monospace, fontWeight = w, letterSpacing = 0.5.sp)
    return base.copy(
        displayLarge = mono(base.displayLarge), displayMedium = mono(base.displayMedium), displaySmall = mono(base.displaySmall),
        headlineLarge = mono(base.headlineLarge), headlineMedium = mono(base.headlineMedium), headlineSmall = mono(base.headlineSmall),
        titleLarge = mono(base.titleLarge), titleMedium = mono(base.titleMedium, FontWeight.Medium), titleSmall = mono(base.titleSmall),
        labelLarge = mono(base.labelLarge), labelMedium = mono(base.labelMedium), labelSmall = mono(base.labelSmall),
    )
}

@Composable
fun FileBrowserTheme(dark: Boolean, style: ThemeStyle, accent: Accent?, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val scheme = when {
        style == ThemeStyle.Nothing -> nothing(dark)
        accent == null && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        else -> standard(dark, (accent ?: Accent.Blue).color)
    }
    MaterialTheme(
        colorScheme = scheme,
        shapes = if (style == ThemeStyle.Nothing) NothingShapes else MaterialTheme.shapes,
        typography = if (style == ThemeStyle.Nothing) nothingTypography(MaterialTheme.typography) else MaterialTheme.typography,
        content = content,
    )
}
