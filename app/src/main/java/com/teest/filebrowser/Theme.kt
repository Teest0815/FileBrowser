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
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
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
    Red("Rot", Color(0xFFD71921)),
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
        secondaryContainer = lerp(accent, Color.Black, 0.5f), onSecondaryContainer = lerp(accent, Color.White, 0.85f),
        surfaceContainerLowest = Color(0xFF0D1014), surfaceContainerLow = Color(0xFF171B21), surfaceContainer = Color(0xFF1C2127),
        surfaceContainerHigh = Color(0xFF232830), surfaceContainerHighest = Color(0xFF2A2F38),
    ) else lightColorScheme(
        primary = accent,
        onPrimary = Color.White,
        primaryContainer = lerp(accent, Color.White, 0.82f),
        onPrimaryContainer = lerp(accent, Color.Black, 0.6f),
        background = Color(0xFFF4F6FA),
        surface = Color.White,
        surfaceVariant = Color(0xFFE9EDF5),
        onSurfaceVariant = Color(0xFF5A6272),
        secondaryContainer = lerp(accent, Color.White, 0.82f), onSecondaryContainer = lerp(accent, Color.Black, 0.6f),
        surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF8FAFD), surfaceContainer = Color(0xFFF0F3F9),
        surfaceContainerHigh = Color(0xFFE9EDF5), surfaceContainerHighest = Color(0xFFE2E7F0),
    )

private val NothingRed = Color(0xFFD71921)

/** White (black in dark mode) with one freely chosen accent colour, red by default. */
private fun nothing(dark: Boolean, accent: Color): ColorScheme {
    val on = if (accent.luminance() > 0.55f) Color.Black else Color.White
    return if (dark) darkColorScheme(
        primary = accent, onPrimary = on,
        primaryContainer = accent, onPrimaryContainer = on,
        secondary = Color.White, onSecondary = Color.Black,
        secondaryContainer = accent, onSecondaryContainer = on,
        tertiary = accent,
        background = Color.Black, onBackground = Color.White,
        surface = Color.Black, onSurface = Color.White,
        surfaceVariant = Color(0xFF161616), onSurfaceVariant = Color(0xFFBDBDBD),
        surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF080808), surfaceContainer = Color(0xFF0E0E0E),
        surfaceContainerHigh = Color(0xFF161616), surfaceContainerHighest = Color(0xFF1E1E1E),
        outline = Color(0xFF6A6A6A), outlineVariant = Color(0xFF2E2E2E),
    ) else lightColorScheme(
        primary = accent, onPrimary = on,
        primaryContainer = accent, onPrimaryContainer = on,
        secondary = Color.Black, onSecondary = Color.White,
        secondaryContainer = accent, onSecondaryContainer = on,
        tertiary = accent,
        background = Color.White, onBackground = Color.Black,
        surface = Color.White, onSurface = Color.Black,
        surfaceVariant = Color(0xFFF1F1F1), onSurfaceVariant = Color(0xFF555555),
        surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFAFAFA), surfaceContainer = Color(0xFFF6F6F6),
        surfaceContainerHigh = Color(0xFFEFEFEF), surfaceContainerHighest = Color(0xFFE8E8E8),
        outline = Color(0xFF8A8A8A), outlineVariant = Color(0xFFD6D6D6),
    )
}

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
fun FileBrowserTheme(dark: Boolean, style: ThemeStyle, accent: Color?, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val scheme = when {
        style == ThemeStyle.Nothing -> nothing(dark, accent ?: Accent.Red.color)
        accent == null && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        else -> standard(dark, accent ?: Accent.Blue.color)
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalNothing provides (style == ThemeStyle.Nothing)) {
    MaterialTheme(
        colorScheme = scheme,
        shapes = if (style == ThemeStyle.Nothing) NothingShapes else MaterialTheme.shapes,
        typography = if (style == ThemeStyle.Nothing) nothingTypography(MaterialTheme.typography) else MaterialTheme.typography,
        content = content,
    )
    }
}

val LocalNothing = androidx.compose.runtime.staticCompositionLocalOf { false }

/** File-type colours are replaced by neutral icons (folders red) in the Nothing style. */
@Composable
fun typeColor(c: Color, folder: Boolean = false): Color =
    if (LocalNothing.current) (if (folder) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) else c

private const val DOT_GAP = 3f

/** Progress bar: normal Material bar, or a row of dots in the Nothing style. */
@Composable
fun AppLinearProgress(
    modifier: Modifier = Modifier,
    progress: (() -> Float)? = null,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
) {
    if (!LocalNothing.current) {
        if (progress != null) androidx.compose.material3.LinearProgressIndicator(progress, modifier, color, trackColor)
        else androidx.compose.material3.LinearProgressIndicator(modifier, color, trackColor)
        return
    }
    val phase = if (progress == null) {
        val inf = androidx.compose.animation.core.rememberInfiniteTransition(label = "dots")
        inf.animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(1400, easing = androidx.compose.animation.core.LinearEasing)), label = "dotsPhase").value
    } else 0f
    androidx.compose.foundation.Canvas(modifier.then(Modifier.androidx_h())) {
        val d = size.height.coerceAtMost(6.dp.toPx()).coerceAtLeast(2f)
        val step = d + DOT_GAP.dp.toPx()
        val n = (size.width / step).toInt().coerceAtLeast(1)
        val cy = size.height / 2f
        for (i in 0 until n) {
            val lit = if (progress != null) i < (progress() * n).toInt()
            else {
                val head = phase * (n + 6) - 3
                i >= head - 3 && i <= head
            }
            drawCircle(if (lit) color else trackColor, d / 2f, androidx.compose.ui.geometry.Offset(i * step + d / 2f, cy))
        }
    }
}

private fun Modifier.androidx_h(): Modifier = this.height(8.dp)

/** Spinner: Material circle, or a ring of dots in the Nothing style. */
@Composable
fun AppCircularProgress(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    if (!LocalNothing.current) { androidx.compose.material3.CircularProgressIndicator(modifier, color); return }
    val inf = androidx.compose.animation.core.rememberInfiniteTransition(label = "ring")
    val phase by inf.animateFloat(0f, 12f, androidx.compose.animation.core.infiniteRepeatable(
        androidx.compose.animation.core.tween(1200, easing = androidx.compose.animation.core.LinearEasing)), label = "ringPhase")
    androidx.compose.foundation.Canvas(modifier.then(Modifier.size(40.dp))) {
        val r = size.minDimension / 2f - 4.dp.toPx()
        for (i in 0 until 12) {
            val ang = Math.toRadians(i * 30.0 - 90.0)
            val dist = ((phase.toInt() - i) % 12 + 12) % 12 // 0 = head
            val a = if (dist < 6) 1f - dist / 6f else 0.12f
            drawCircle(color.copy(alpha = a.coerceAtLeast(0.12f)), 2.6.dp.toPx(),
                androidx.compose.ui.geometry.Offset(center.x + (r * Math.cos(ang)).toFloat(), center.y + (r * Math.sin(ang)).toFloat()))
        }
    }
}
