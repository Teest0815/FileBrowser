package com.teest.filebrowser

import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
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
private fun Modifier.backdropBlur(shape: Shape, b: GlassBackdrop? = LocalGlassBackdrop.current, fill: Color = Color.Unspecified): Modifier {
    if (b == null || Build.VERSION.SDK_INT < 31) return this
    DisposableEffect(b) { b.users++; onDispose { b.users-- } }
    val blur = rememberGraphicsLayer()
    blur.renderEffect = BlurEffect(30f, 30f, TileMode.Clamp)
    var pos by remember { mutableStateOf(Offset.Zero) }
    return this.onGloballyPositioned { pos = it.positionOnScreen() }.clip(shape).drawBehind {
        blur.record(size = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1))) {
            // the recorded content has no background of its own; without a fill the blurred copy is see-through and the sharp content shows below it
            if (fill != Color.Unspecified) drawRect(fill)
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
fun Modifier.glass(shape: Shape, glass: Color, solid: Color, blur: Boolean = false): Modifier {
    if (LocalSettings.current?.glass == false) return this.background(solid, shape)
    // blur = true needs a [LocalGlassBackdrop] (the content behind); without one, or before Android 12, it stays translucent
    return (if (blur) this.backdropBlur(shape) else this).background(glass, shape)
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

/**
 * Dropdown menu in the app's look: frosted glass or a plain surface; light/dark can follow the page ([LocalMenuLight]).
 * It positions itself: below the button, and if the fully unfolded menu would not fit there it starts higher up, so it never
 * moves when "Weitere Optionen" is opened or closed. Taller than the screen: it scrolls.
 */
@Composable
fun AppMenu(expanded: Boolean, onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    val scheme = when (LocalMenuLight.current) {
        null -> cs
        true -> cs.copy(surfaceContainer = Color(0xFFF4F4F6), onSurface = Color(0xFF1B1B1F), onSurfaceVariant = Color(0xFF44474E))
        false -> cs.copy(surfaceContainer = Color(0xFF2A2A2E), onSurface = Color(0xFFE6E6EA), onSurfaceVariant = Color(0xFFC4C6D0))
    }
    val shape = RoundedCornerShape(14.dp)
    // the popup stays composed while its own fade/scale-out plays
    var alive by remember { mutableStateOf(false) }
    val prog = remember { androidx.compose.animation.core.Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(expanded) {
        if (expanded) {
            alive = true
            repeat(3) { androidx.compose.runtime.withFrameNanos { } } // invisible for a few frames, so position and size are settled when it shows
            prog.animateTo(1f, tween(240))
        } else if (alive) { prog.animateTo(0f, tween(200)); alive = false }
    }
    if (!alive) return
    val dens = androidx.compose.ui.platform.LocalDensity.current
    val margin = with(dens) { 48.dp.roundToPx() }
    val screenH = androidx.compose.ui.platform.LocalContext.current.resources.displayMetrics.heightPixels
    val mm = remember { MenuMetrics() }
    val moreHKey = mm.moreH // a new positioner (and so a new placement) when the unfolded size becomes known
    val provider = remember(mm, margin, moreHKey) {
        object : androidx.compose.ui.window.PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: androidx.compose.ui.unit.IntRect, windowSize: IntSize,
                layoutDirection: androidx.compose.ui.unit.LayoutDirection, popupContentSize: IntSize,
            ): androidx.compose.ui.unit.IntOffset {
                // height of the fully unfolded menu, whether or not the extra items are shown right now
                val h = popupContentSize.height - mm.shownH + mm.moreH
                var y = anchorBounds.bottom
                if (y + h > windowSize.height - margin) y = windowSize.height - margin - h
                y = y.coerceAtLeast(margin)
                var x = anchorBounds.left
                if (x + popupContentSize.width > windowSize.width - margin / 3) x = anchorBounds.right - popupContentSize.width
                x = x.coerceIn(margin / 3, (windowSize.width - popupContentSize.width - margin / 3).coerceAtLeast(margin / 3))
                return androidx.compose.ui.unit.IntOffset(x, y)
            }
        }
    }
    androidx.compose.ui.window.Popup(
        popupPositionProvider = provider, onDismissRequest = onDismissRequest,
        properties = androidx.compose.ui.window.PopupProperties(focusable = true),
    ) {
        Box(Modifier.graphicsLayer {
            alpha = prog.value
            val sc = 0.9f + 0.1f * prog.value
            scaleX = sc; scaleY = sc
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.85f, 0f)
        }) {
            androidx.compose.runtime.CompositionLocalProvider(LocalMenuMetrics provides mm) {
                MaterialTheme(colorScheme = scheme) {
                    Column(
                        Modifier
                            .widthIn(min = 112.dp, max = 280.dp).width(androidx.compose.foundation.layout.IntrinsicSize.Max)
                            .heightIn(max = with(dens) { (screenH - 2 * margin).toDp() })
                            .glassMenu(shape, scheme.surfaceContainer)
                            .verticalScroll(androidx.compose.foundation.rememberScrollState())
                            .padding(vertical = 8.dp),
                    ) { content() }
                }
            }
        }
    }
}

/** Shared between a menu and its "Weitere Optionen" part, so the menu can be placed for its fully unfolded size. */
class MenuMetrics {
    var moreH by mutableIntStateOf(0) // full height of the folded-away items (measured for real, not in intrinsic passes)
    var shownH = 0                    // how much of it is visible right now (animated)
}
val LocalMenuMetrics = compositionLocalOf<MenuMetrics?> { null }

/**
 * "Weitere Optionen" row that unfolds the less common items. They are always composed (so the menu keeps the width of its
 * widest item) but take height only as far as the animation has opened them; the menu frame grows and shrinks with it.
 * The menu keeps its position while this happens, because it is placed for its fully unfolded height.
 */
@Composable
fun MoreSection(content: @Composable () -> Unit) {
    val mm = LocalMenuMetrics.current
    var more by remember { mutableStateOf(false) }
    val a = remember { androidx.compose.animation.core.Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(more) {
        a.animateTo(if (more) 1f else 0f, tween(260, easing = androidx.compose.animation.core.FastOutSlowInEasing))
    }
    DropdownMenuItem(
        { Text(if (more) "Weniger" else "Weitere Optionen") }, { more = !more },
        trailingIcon = { Icon(if (more) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null) },
    )
    Box(
        Modifier
            .layout { m, c ->
                val p = m.measure(c)
                val h = (p.height * a.value).roundToInt()
                mm?.shownH = h
                layout(p.width, h) { p.place(0, 0) }
            }
            .clipToBounds()
            .graphicsLayer { alpha = a.value }
    ) { Column(Modifier.onSizeChanged { mm?.moreH = it.height }) { content() } }
}

/** The backdrop of a [GlassScaffold]: what its top bar (and glass elements inside it) blur. null outside of one. */
val LocalBarGlass = compositionLocalOf<GlassBackdrop?> { null }

/** How far a viewer's content may reach up under the top bar (the bar's height). */
val LocalBarInset = compositionLocalOf { 0.dp }

/** Lets scrolling content start [inset] higher than its box, i.e. run under the (translucent) top bar. */
fun Modifier.bleedTop(inset: androidx.compose.ui.unit.Dp): Modifier = this.layout { m, c ->
    val px = inset.roundToPx()
    val p = m.measure(c.copy(minHeight = (c.minHeight + px).coerceAtLeast(0), maxHeight = if (c.hasBoundedHeight) c.maxHeight + px else c.maxHeight))
    layout(p.width, (p.height - px).coerceAtLeast(0)) { p.place(0, -px) }
}

/** Content that reaches up under the glass top bar and is what the bar (and glass elements below it) blur. */
@Composable
fun Modifier.underBar(): Modifier {
    val m = this.bleedTop(LocalBarInset.current)
    val b = LocalBarGlass.current
    return if (b != null) m.glassSource(b) else m
}

/**
 * Top bar in glass: the blurred content behind it (Android 12+) under a thin tint, with the bottom edge turning more opaque,
 * like the rim of a menu. Plain tint without blur support; plain opaque with the glass setting off.
 */
@Composable
fun Modifier.glassBar(b: GlassBackdrop, base: Color): Modifier {
    val blurred = Build.VERSION.SDK_INT >= 31
    return this.backdropBlur(androidx.compose.ui.graphics.RectangleShape, b, base.copy(alpha = 1f)).drawBehind {
        drawRect(base.copy(alpha = if (blurred) 0.5f else 0.82f))
        val e = 22.dp.toPx().coerceAtMost(size.height / 2f)
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, base.copy(alpha = 0.95f)), startY = size.height - e, endY = size.height),
            topLeft = Offset(0f, size.height - e), size = Size(size.width, e))
        drawLine(Color.White.copy(alpha = 0.16f), Offset(0f, size.height - 0.5f), Offset(size.width, size.height - 0.5f), 1.dp.toPx())
    }
}

/**
 * [androidx.compose.material3.Scaffold] for the file viewers: the content is laid out below the top bar as usual, but the bar is
 * glass and content that uses [bleedTop] runs under it. The content gets the same padding values as with a normal Scaffold.
 */
@Composable
fun GlassScaffold(
    containerColor: Color,
    topBar: @Composable () -> Unit,
    bottomBar: @Composable () -> Unit = {},
    // screens with a WebView / video: recording them for the blur makes them flicker, so menus there are not blurred
    blurBehind: Boolean = true,
    content: @Composable (androidx.compose.foundation.layout.PaddingValues) -> Unit,
) {
    val backdrop = rememberGlassBackdrop()
    var barH by remember { mutableIntStateOf(0) }
    var ready by remember { mutableStateOf(false) } // content is laid out only once the bar's height is known (no resize flicker)
    val dens = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.runtime.CompositionLocalProvider(LocalGlassBackdrop provides (if (blurBehind) LocalGlassBackdrop.current else null)) {
    androidx.compose.material3.Scaffold(containerColor = containerColor, bottomBar = bottomBar) { pad ->
        val dir = androidx.compose.ui.platform.LocalLayoutDirection.current
        val top = if (barH > 0) with(dens) { barH.toDp() } else pad.calculateTopPadding()
        val inner = androidx.compose.foundation.layout.PaddingValues(
            start = pad.calculateStartPadding(dir), top = top, end = pad.calculateEndPadding(dir), bottom = pad.calculateBottomPadding(),
        )
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                androidx.compose.runtime.CompositionLocalProvider(LocalBarInset provides with(dens) { barH.toDp() }, LocalBarGlass provides backdrop, LocalThumbBg provides containerColor) {
                    if (ready) content(inner)
                }
            }
            Box(Modifier.align(androidx.compose.ui.Alignment.TopStart).onSizeChanged { barH = it.height; ready = true }) {
                androidx.compose.runtime.CompositionLocalProvider(LocalBarGlass provides backdrop) { topBar() }
            }
        }
    }
    }
}
