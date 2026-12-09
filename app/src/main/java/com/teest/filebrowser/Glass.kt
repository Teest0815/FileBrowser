package com.teest.filebrowser

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape

/** The content that glass surfaces blur: a copy of it is recorded into [layer], [origin] is its position in the window. */
class GlassBackdrop(val layer: GraphicsLayer) { var origin by mutableStateOf(Offset.Zero) }

val LocalGlassBackdrop = compositionLocalOf<GlassBackdrop?> { null }

@Composable
fun rememberGlassBackdrop(): GlassBackdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { GlassBackdrop(layer) }
}

/** Marks the content that shows through (and gets blurred by) glass surfaces drawn on top of it. */
fun Modifier.glassSource(b: GlassBackdrop): Modifier = this
    .onGloballyPositioned { b.origin = it.positionInRoot() }
    .drawWithContent {
        b.layer.record { this@drawWithContent.drawContent() }
        drawLayer(b.layer)
    }

/**
 * Frosted glass: the backdrop is blurred (Android 12+, when a [GlassBackdrop] is provided), then tinted with [glass],
 * a light top gradient and a thin bright edge. Without blur support it is just the translucent tint. Off = plain [solid].
 */
@Composable
fun Modifier.glass(shape: Shape, glass: Color, solid: Color): Modifier {
    if (LocalSettings.current?.glass == false) return this.background(solid, shape)
    var m: Modifier = this
    val b = LocalGlassBackdrop.current
    if (b != null && Build.VERSION.SDK_INT >= 31) {
        val blur = rememberGraphicsLayer()
        blur.renderEffect = BlurEffect(30f, 30f, TileMode.Clamp)
        var pos by remember { mutableStateOf(Offset.Zero) }
        m = m.onGloballyPositioned { pos = it.positionInRoot() }.clip(shape).drawBehind {
            blur.record(size = IntSize(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1))) {
                translate(b.origin.x - pos.x, b.origin.y - pos.y) { drawLayer(b.layer) }
            }
            drawLayer(blur)
        }
    }
    return m.background(glass, shape)
        .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f), Color.Transparent)), shape)
        .border(0.6.dp, Color.White.copy(alpha = 0.24f), shape)
}

/** Blurs whatever is behind the popup window this is composed in (Android 12+, if the device allows window blur). */
@Composable
private fun BlurBehindWindow(radius: Int = 36) {
    val view = LocalView.current
    SideEffect {
        if (Build.VERSION.SDK_INT >= 31) {
            val root = view.rootView
            val lp = root.layoutParams as? WindowManager.LayoutParams ?: return@SideEffect
            if (lp.blurBehindRadius != radius) {
                lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                lp.blurBehindRadius = radius
                runCatching { (view.context.getSystemService(android.content.Context.WINDOW_SERVICE) as WindowManager).updateViewLayout(root, lp) }
            }
        }
    }
}

/** Dropdown menu in the app's look: frosted glass (blurred window behind, translucent fill, light edge) or a plain surface. */
@Composable
fun AppMenu(expanded: Boolean, onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val glass = LocalSettings.current?.glass != false
    val base = MaterialTheme.colorScheme.surfaceContainer
    DropdownMenu(
        expanded, onDismissRequest,
        shape = RoundedCornerShape(12.dp),
        containerColor = if (glass) base.copy(alpha = 0.72f) else base,
        border = if (glass) androidx.compose.foundation.BorderStroke(0.6.dp, Color.White.copy(alpha = 0.24f)) else null,
    ) {
        if (glass) BlurBehindWindow()
        content()
    }
}
