package com.teest.filebrowser

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.graphics.graphicsLayer
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.geometry.Size
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore

/** The content that glass surfaces blur: a copy of it is recorded into [layer] (only while a glass surface is shown). */
class GlassBackdrop(val layer: GraphicsLayer) {
    var origin by mutableStateOf(Offset.Zero)
    var users by mutableIntStateOf(0)
}

val LocalGlassBackdrop = compositionLocalOf<GlassBackdrop?> { null }

/** null = menus follow the app theme; true/false = menus are light/dark (the PDF viewer follows the page colour). */
val LocalMenuLight = compositionLocalOf<Boolean?> { null }

@Composable
fun rememberGlassBackdrop(): GlassBackdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { GlassBackdrop(layer) }
}

/** Marks the content that shows through (and gets blurred by) glass surfaces drawn on top of it. */
fun Modifier.glassSource(b: GlassBackdrop): Modifier = this
    .onGloballyPositioned { b.origin = it.positionOnScreen() }
    .drawWithContent {
        if (b.users > 0) {
            b.layer.record { this@drawWithContent.drawContent() }
            drawLayer(b.layer)
        } else drawContent()
    }

/** Draws a blurred copy of the backdrop inside this element (Android 12+ and a backdrop provided; otherwise nothing). */
@Composable
private fun Modifier.backdropBlur(shape: Shape): Modifier {
    val b = LocalGlassBackdrop.current
    if (b == null || Build.VERSION.SDK_INT < 31) return this
    DisposableEffect(b) { b.users++; onDispose { b.users-- } }
    val blur = rememberGraphicsLayer()
    blur.renderEffect = BlurEffect(30f, 30f, TileMode.Clamp)
    var pos by remember { mutableStateOf(Offset.Zero) }
    return this.onGloballyPositioned { pos = it.positionOnScreen() }.clip(shape).drawBehind {
        blur.record(size = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1))) {
            translate(b.origin.x - pos.x, b.origin.y - pos.y) { drawLayer(b.layer) }
        }
        drawLayer(blur)
    }
}

/**
 * Frosted glass for small always-visible surfaces: translucent tint, a light top gradient and a thin bright edge.
 * Setting off = plain [solid]. (Menus additionally blur what is behind them, see [AppMenu].)
 */
@Composable
fun Modifier.glass(shape: Shape, glass: Color, solid: Color): Modifier {
    if (LocalSettings.current?.glass == false) return this.background(solid, shape)
    // no backdrop blur here on purpose: recording the page behind every frame makes zooming and scrolling lag
    return this.background(glass, shape)
        .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f), Color.Transparent)), shape)
        .border(0.6.dp, Color.White.copy(alpha = 0.24f), shape)
}

/** Menu glass: blurred only inside the menu, fill thin in the middle and more opaque towards the edges (fades inward). */
@Composable
private fun Modifier.glassMenu(shape: Shape, base: Color): Modifier {
    if (LocalSettings.current?.glass == false) return this.background(base, shape)
    val blurred = LocalGlassBackdrop.current != null && Build.VERSION.SDK_INT >= 31
    return this.backdropBlur(shape).clip(shape).drawBehind {
        drawRect(base.copy(alpha = if (blurred) 0.5f else 0.8f))
        val e = 28.dp.toPx().coerceAtMost(minOf(size.width, size.height) / 2f)
        val c = base.copy(alpha = 0.95f)
        drawRect(Brush.verticalGradient(listOf(c, Color.Transparent), startY = 0f, endY = e), size = Size(size.width, e))
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, c), startY = size.height - e, endY = size.height),
            topLeft = Offset(0f, size.height - e), size = Size(size.width, e))
        drawRect(Brush.horizontalGradient(listOf(c, Color.Transparent), startX = 0f, endX = e), size = Size(e, size.height))
        drawRect(Brush.horizontalGradient(listOf(Color.Transparent, c), startX = size.width - e, endX = size.width),
            topLeft = Offset(size.width - e, 0f), size = Size(e, size.height))
    }.border(0.6.dp, Color.White.copy(alpha = 0.22f), shape)
}

/** Dropdown menu in the app's look: frosted glass or a plain surface; light/dark can follow the page ([LocalMenuLight]). */
@Composable
fun AppMenu(expanded: Boolean, onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    val scheme = when (LocalMenuLight.current) {
        null -> cs
        true -> cs.copy(surfaceContainer = Color(0xFFF4F4F6), onSurface = Color(0xFF1B1B1F), onSurfaceVariant = Color(0xFF44474E))
        false -> cs.copy(surfaceContainer = Color(0xFF2A2A2E), onSurface = Color(0xFFE6E6EA), onSurfaceVariant = Color(0xFFC4C6D0))
    }
    val shape = RoundedCornerShape(14.dp)
    // the popup stays composed while its own fade/scale-out plays; the menu keeps its top edge and scrolls instead of sliding up
    var alive by remember { mutableStateOf(false) }
    val prog = remember { androidx.compose.animation.core.Animatable(0f) }
    var topY by remember { mutableStateOf<Float?>(null) }
    androidx.compose.runtime.LaunchedEffect(expanded) {
        if (expanded) { topY = null; alive = true; prog.animateTo(1f, tween(240)) }
        else if (alive) { prog.animateTo(0f, tween(200)); alive = false }
    }
    val dens = androidx.compose.ui.platform.LocalDensity.current
    val screenH = androidx.compose.ui.platform.LocalContext.current.resources.displayMetrics.heightPixels
    var mod: Modifier = Modifier.graphicsLayer {
        alpha = prog.value
        val s = 0.9f + 0.1f * prog.value
        scaleX = s; scaleY = s
        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.85f, 0f)
    }
    topY?.let { y -> mod = mod.heightIn(max = with(dens) { (screenH - y - 16.dp.toPx()).coerceAtLeast(160.dp.toPx()).toDp() }) }
    mod = mod.onGloballyPositioned { if (topY == null) topY = it.positionOnScreen().y }.glassMenu(shape, scheme.surfaceContainer)
    DropdownMenu(
        alive, onDismissRequest,
        modifier = mod,
        shape = shape, containerColor = Color.Transparent, tonalElevation = 0.dp, shadowElevation = 0.dp, border = null,
    ) {
        MaterialTheme(colorScheme = scheme) { Column { content() } }
    }
}

/** "Weitere Optionen" row that unfolds the less common items; they fade in without resizing the menu window frame by frame. */
@Composable
fun MoreSection(content: @Composable () -> Unit) {
    var more by remember { mutableStateOf(false) }
    DropdownMenuItem(
        { Text(if (more) "Weniger" else "Weitere Optionen") }, { more = !more },
        trailingIcon = { Icon(if (more) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null) },
    )
    AnimatedVisibility(
        more,
        enter = fadeIn(tween(240)) + slideInVertically(tween(240)) { -it / 5 },
        exit = fadeOut(tween(170)) + androidx.compose.animation.slideOutVertically(tween(170)) { -it / 5 },
    ) { Column { content() } }
}
