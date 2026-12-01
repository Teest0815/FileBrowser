package com.teest.filebrowser

import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.graphics.Matrix as AMatrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

private class PdfHolder(file: File) {
    val pfd: ParcelFileDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    val renderer = PdfRenderer(pfd)
    val mutex = Mutex()
    fun close() { runCatching { renderer.close() }; runCatching { pfd.close() } }
}

/** A sharp, high-resolution render of the part of the page that is currently visible. */
private class PdfTile(val bmp: Bitmap, val px0: Float, val py0: Float, val wPts: Float, val hPts: Float)

enum class PdfFit(val label: String) { Height("Höhe"), Page("Ganze Seite") }

private const val MAX_ZOOM = 24f

private fun clampOff(off: Float, displayed: Float, view: Float): Float =
    if (displayed <= view) 0f else off.coerceIn(-(displayed - view) / 2f, (displayed - view) / 2f)

/** Average colour along the page border – the viewer background blends into the document with it. */
private fun edgeColor(b: Bitmap): Color {
    var r = 0L; var g = 0L; var bl = 0L; var n = 0
    val w = b.width; val h = b.height
    fun add(x: Int, y: Int) {
        val p = b.getPixel(x.coerceIn(0, w - 1), y.coerceIn(0, h - 1))
        r += AColor.red(p); g += AColor.green(p); bl += AColor.blue(p); n++
    }
    val stepX = (w / 40).coerceAtLeast(1); val stepY = (h / 60).coerceAtLeast(1)
    var x = 0
    while (x < w) { add(x, 3); add(x, h - 4); x += stepX }
    var y = 0
    while (y < h) { add(3, y); add(w - 4, y); y += stepY }
    if (n == 0) return Color.White
    return Color(r / n / 255f, g / n / 255f, bl / n / 255f)
}

@Composable
fun PdfViewer(state: AppState, file: File) {
    val ctx = LocalContext.current
    val holder = remember(file) { runCatching { PdfHolder(file) }.getOrNull() }
    DisposableEffect(holder) { onDispose { holder?.close() } }
    val pageCount = remember(holder) { runCatching { holder?.renderer?.pageCount ?: 0 }.getOrDefault(0) }

    var docBg by remember { mutableStateOf<Color?>(null) }
    val bg by animateColorAsState(docBg ?: MaterialTheme.colorScheme.background, tween(300), label = "pdfBg")
    val fg = if (bg.luminance() < 0.5f) Color.White else Color.Black
    var fit by remember { mutableStateOf(PdfFit.Height) }
    val pager = rememberPagerState { pageCount }

    Scaffold(
        containerColor = bg,
        topBar = {
            BackTopBar(file.name, { state.pop() }, containerColor = bg, contentColor = fg) {
                ViewerMenu(state, file) { close ->
                    DropdownMenuItem({ Text("Ansicht: " + (if (fit == PdfFit.Height) PdfFit.Page else PdfFit.Height).label) },
                        { fit = if (fit == PdfFit.Height) PdfFit.Page else PdfFit.Height; close() })
                }
            }
        },
    ) { pad ->
        if (holder == null || pageCount == 0) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("PDF konnte nicht geöffnet werden", color = fg)
                    Button({ openExternally(ctx, file) }, Modifier.padding(top = 12.dp)) { Text("Extern öffnen") }
                }
            }
        } else {
            Box(Modifier.padding(pad).fillMaxSize()) {
                VerticalPager(pager, Modifier.fillMaxSize(), key = { it }) { index ->
                    PdfZoomPage(holder, index, fit, isCurrent = pager.currentPage == index) { docBg = it }
                }
                if (pageCount > 1) {
                    Surface(
                        Modifier.align(Alignment.BottomCenter).padding(16.dp),
                        shape = RoundedCornerShape(50),
                        color = fg.copy(alpha = 0.14f),
                    ) {
                        Text("${pager.currentPage + 1} / $pageCount", color = fg,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfZoomPage(holder: PdfHolder, index: Int, fitMode: PdfFit, isCurrent: Boolean, onBg: (Color) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val size by produceState<IntSize?>(null, holder, index) {
            value = withContext(Dispatchers.IO) {
                holder.mutex.withLock {
                    runCatching { holder.renderer.openPage(index).use { IntSize(it.width, it.height) } }.getOrNull()
                }
            }
        }
        val sz = size
        if (sz == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
        else PdfPageContent(holder, index, sz.width.toFloat(), sz.height.toFloat(), w, h, fitMode, isCurrent, onBg)
    }
}

@Composable
private fun PdfPageContent(
    holder: PdfHolder, index: Int, pw: Float, ph: Float, w: Float, h: Float,
    fitMode: PdfFit, isCurrent: Boolean, onBg: (Color) -> Unit,
) {
    val scope = rememberCoroutineScope()
    // px per PDF point at zoom 1: "Höhe" fills the screen height, "Ganze Seite" shows the whole page
    val fit = when (fitMode) { PdfFit.Height -> h / ph; PdfFit.Page -> min(w / pw, h / ph) }

    var scale by remember(fitMode) { mutableFloatStateOf(1f) }
    var offX by remember(fitMode) { mutableFloatStateOf(0f) }
    var offY by remember(fitMode) { mutableFloatStateOf(0f) }
    var tile by remember(fitMode) { mutableStateOf<PdfTile?>(null) }

    // base render: exactly the displayed pixel size at zoom 1 -> crisp text and lines without resampling
    val base by produceState<Bitmap?>(null, index, fitMode, w, h) {
        val bw = (pw * fit).toInt().coerceIn(1, 4096)
        val bh = (ph * fit).toInt().coerceIn(1, 4096)
        val b = withContext(Dispatchers.IO) {
            holder.mutex.withLock {
                runCatching {
                    holder.renderer.openPage(index).use { p ->
                        val out = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                        out.eraseColor(AColor.WHITE)
                        p.render(out, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        out
                    }
                }.getOrNull()
            }
        }
        value = b
    }
    LaunchedEffect(base, isCurrent) {
        val b = base
        if (b != null && isCurrent) onBg(withContext(Dispatchers.Default) { edgeColor(b) })
    }

    fun applyTransform(zoom: Float, pan: Offset, centroid: Offset) {
        val old = scale
        val ns = (old * zoom).coerceIn(1f, MAX_ZOOM)
        val cx = if (centroid.isSpecified) centroid.x - w / 2f else 0f
        val cy = if (centroid.isSpecified) centroid.y - h / 2f else 0f
        val k = ns / old
        scale = ns
        offX = clampOff(cx - k * (cx - offX) + pan.x, pw * fit * ns, w)
        offY = clampOff(cy - k * (cy - offY) + pan.y, ph * fit * ns, h)
    }

    // re-render the visible area at the current zoom once the gesture settles
    LaunchedEffect(scale, offX, offY, fitMode, w, h) {
        if (scale <= 1.05f) { tile = null; return@LaunchedEffect }
        delay(120)
        val s = fit * scale
        val dispW = pw * s; val dispH = ph * s
        val left = w / 2f + offX - dispW / 2f
        val top = h / 2f + offY - dispH / 2f
        val mx = w * 0.2f; val my = h * 0.2f // a margin so small pans don't reveal the blurry base
        val ix0 = max(left, -mx); val iy0 = max(top, -my)
        val ix1 = min(left + dispW, w + mx); val iy1 = min(top + dispH, h + my)
        if (ix1 <= ix0 || iy1 <= iy0) return@LaunchedEffect
        val tw = ceil(ix1 - ix0).toInt().coerceAtLeast(1)
        val th = ceil(iy1 - iy0).toInt().coerceAtLeast(1)
        val px0 = (ix0 - left) / s; val py0 = (iy0 - top) / s
        val bmp = withContext(Dispatchers.IO) {
            holder.mutex.withLock {
                runCatching {
                    holder.renderer.openPage(index).use { p ->
                        val out = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
                        out.eraseColor(AColor.WHITE)
                        val m = AMatrix().apply { setScale(s, s); postTranslate(-px0 * s, -py0 * s) }
                        p.render(out, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        out
                    }
                }.getOrNull()
            }
        }
        if (bmp != null) tile = PdfTile(bmp, px0, py0, tw / s, th / s)
    }

    fun animateTo(targetScale: Float, focal: Offset) {
        val s0 = scale; val x0 = offX; val y0 = offY
        val k = targetScale / s0
        val cx = focal.x - w / 2f; val cy = focal.y - h / 2f
        val x1 = if (targetScale <= 1f) 0f else clampOff(cx - k * (cx - x0), pw * fit * targetScale, w)
        val y1 = if (targetScale <= 1f) 0f else clampOff(cy - k * (cy - y0), ph * fit * targetScale, h)
        scope.launch {
            Animatable(0f).animateTo(1f, tween(260)) {
                scale = lerp(s0, targetScale, value)
                offX = lerp(x0, x1, value)
                offY = lerp(y0, y1, value)
            }
        }
    }

    val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(w, h, pw, ph, fit) {
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var decided = false; var horizontal = false
                    var accX = 0f; var accY = 0f
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pressed = event.changes.count { it.pressed }
                        if (pressed >= 2) {
                            applyTransform(event.calculateZoom(), event.calculatePan(), event.calculateCentroid(useCurrent = true))
                            event.changes.forEach { it.consume() }
                            decided = true; horizontal = true
                        } else if (pressed == 1) {
                            val pan = event.calculatePan()
                            if (scale > 1.01f) {
                                // zoomed in: one finger moves the page
                                applyTransform(1f, pan, Offset.Unspecified)
                                event.changes.forEach { it.consume() }
                            } else if (!decided) {
                                accX += pan.x; accY += pan.y
                                if (hypot(accX, accY) > slop) {
                                    decided = true
                                    // at zoom 1 only a horizontal drag moves the page (if it is wider than the screen);
                                    // vertical drags are left to the pager to change the page
                                    horizontal = abs(accX) > abs(accY) && pw * fit > w + 1f
                                    if (horizontal) {
                                        applyTransform(1f, Offset(accX, accY), Offset.Unspecified)
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            } else if (horizontal) {
                                applyTransform(1f, pan, Offset.Unspecified)
                                event.changes.forEach { it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(w, h, pw, ph, fit) {
                detectTapGestures(onDoubleTap = { p -> animateTo(if (scale > 1.05f) 1f else 3f, p) })
            },
    ) {
        if (base == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
        Canvas(Modifier.fillMaxSize()) {
            val s = fit * scale
            val left = w / 2f + offX - pw * s / 2f
            val top = h / 2f + offY - ph * s / 2f
            drawIntoCanvas { c ->
                val nc = c.nativeCanvas
                base?.let { nc.drawBitmap(it, null, RectF(left, top, left + pw * s, top + ph * s), paint) }
                tile?.let { t ->
                    nc.drawBitmap(
                        t.bmp, null,
                        RectF(left + t.px0 * s, top + t.py0 * s, left + (t.px0 + t.wPts) * s, top + (t.py0 + t.hPts) * s),
                        paint,
                    )
                }
            }
        }
    }
}
