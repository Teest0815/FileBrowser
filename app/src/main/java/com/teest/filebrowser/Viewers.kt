package com.teest.filebrowser

import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import java.io.File
import java.util.zip.ZipFile

private fun pop(state: AppState) = state.pop()

// ───────────────────────── Images ─────────────────────────

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ImageViewer(state: AppState, files: List<File>, start: Int) {
    val ctx = LocalContext.current
    val pager = rememberPagerState(initialPage = start) { files.size }
    val current = files[pager.currentPage.coerceIn(0, files.lastIndex)]
    Scaffold(
        containerColor = Color.Black,
        topBar = {
            BackTopBar("${current.name}  (${pager.currentPage + 1}/${files.size})", { pop(state) }) {
                IconButton({ shareFile(ctx, current) }) { Icon(Icons.Filled.Share, "Teilen") }
            }
        },
    ) { pad ->
        HorizontalPager(pager, Modifier.padding(pad).fillMaxSize()) { page ->
            ZoomableImage(files[page])
        }
    }
}

@Composable
fun ZoomableImage(file: File) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offX by remember { mutableFloatStateOf(0f) }
    var offY by remember { mutableFloatStateOf(0f) }
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            detectTransformGestures { _, pan, zoom, _ ->
                scale = (scale * zoom).coerceIn(1f, 6f)
                if (scale > 1f) { offX += pan.x; offY += pan.y } else { offX = 0f; offY = 0f }
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            model = file, contentDescription = file.name, contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().graphicsLayer(
                scaleX = scale, scaleY = scale, translationX = offX, translationY = offY),
        )
    }
}

// ───────────────────────── Text ─────────────────────────

@Composable
fun TextViewer(state: AppState, file: File) {
    val ctx = LocalContext.current
    var size by remember { mutableFloatStateOf(13f) }
    val content by produceState<String?>(null, file) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                file.inputStream().use { it.readNBytes(2 * 1024 * 1024).toString(Charsets.UTF_8) } +
                    if (file.length() > 2 * 1024 * 1024) "\n\n… (Datei gekürzt, nur die ersten 2 MB werden angezeigt)" else ""
            }.getOrElse { "Datei konnte nicht gelesen werden." }
        }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            BackTopBar(file.name, { pop(state) }) {
                IconButton({ size = if (size >= 22f) 10f else size + 3f }) { Icon(Icons.Filled.TextFields, "Schriftgröße") }
                IconButton({ shareFile(ctx, file) }) { Icon(Icons.Filled.Share, "Teilen") }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            val c = content
            if (c == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
            else SelectionContainer {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(16.dp)) {
                    Text(c, fontFamily = FontFamily.Monospace, fontSize = size.sp, lineHeight = (size * 1.4f).sp)
                }
            }
        }
    }
}

// ───────────────────────── PDF ─────────────────────────

private class PdfHolder(file: File) {
    val pfd: ParcelFileDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    val renderer = PdfRenderer(pfd)
    val mutex = Mutex()
    fun close() { runCatching { renderer.close() }; runCatching { pfd.close() } }
}

/** Average colour along the page border – used so the viewer background blends with the document. */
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
    val scope = rememberCoroutineScope()
    val holder = remember(file) { runCatching { PdfHolder(file) }.getOrNull() }
    DisposableEffect(holder) { onDispose { holder?.close() } }

    var docBg by remember { mutableStateOf<Color?>(null) }
    val bg by animateColorAsState(docBg ?: MaterialTheme.colorScheme.background, tween(300), label = "pdfBg")
    val fg = if (bg.luminance() < 0.5f) Color.White else Color.Black

    // aspect ratio of page 1 – placeholder height for pages that are not rendered yet
    val firstRatio by produceState(0.7f, holder) {
        value = holder?.let { h ->
            withContext(Dispatchers.IO) {
                h.mutex.withLock {
                    runCatching { h.renderer.openPage(0).use { it.width.toFloat() / it.height } }.getOrDefault(0.7f)
                }
            }
        } ?: 0.7f
    }

    var zoom by remember { mutableFloatStateOf(1f) }
    val hScroll = rememberScrollState()

    Scaffold(
        containerColor = bg,
        topBar = {
            BackTopBar(file.name, { pop(state) }, containerColor = bg, contentColor = fg) {
                IconButton({ shareFile(ctx, file) }) { Icon(Icons.Filled.Share, "Teilen") }
            }
        },
    ) { pad ->
        if (holder == null) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("PDF konnte nicht geöffnet werden", color = fg)
                    Button({ openExternally(ctx, file) }, Modifier.padding(top = 12.dp)) { Text("Extern öffnen") }
                }
            }
        } else {
            BoxWithConstraints(
                Modifier.padding(pad).fillMaxSize()
                    // pinch to zoom: observed before the list sees it, only consumes two-finger gestures
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.changes.count { it.pressed } >= 2) {
                                    val zc = event.calculateZoom()
                                    val c = event.calculateCentroid(useCurrent = true)
                                    val old = zoom
                                    val nz = (old * zc).coerceIn(1f, 5f)
                                    if (zc != 1f && nz != old && c.isSpecified) {
                                        val target = (hScroll.value + c.x) * (nz / old) - c.x
                                        zoom = nz
                                        scope.launch {
                                            withFrameNanos { }
                                            hScroll.scrollTo(target.roundToInt().coerceAtLeast(0))
                                        }
                                    }
                                    event.changes.forEach { it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = {
                            if (zoom > 1.2f) { zoom = 1f; scope.launch { hScroll.scrollTo(0) } } else zoom = 2.5f
                        })
                    },
            ) {
                val viewW = maxWidth
                val renderW = (with(LocalDensity.current) { viewW.roundToPx() } * 1.75f).toInt().coerceIn(600, 2200)
                Box(Modifier.fillMaxSize().horizontalScroll(hScroll)) {
                    // the column is as wide as the screen times the zoom factor -> pages always fit the width
                    LazyColumn(Modifier.width(viewW * zoom).fillMaxHeight()) {
                        itemsIndexed(List(holder.renderer.pageCount) { it }) { _, index ->
                            Column {
                                PdfPage(holder, index, renderW, firstRatio) { if (index == 0) docBg = it }
                                HorizontalDivider(color = fg.copy(alpha = 0.08f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfPage(holder: PdfHolder, index: Int, renderW: Int, placeholderRatio: Float, onFirstPage: (Color) -> Unit) {
    val bmp by produceState<Bitmap?>(null, index, renderW) {
        val b = withContext(Dispatchers.IO) {
            holder.mutex.withLock {
                runCatching {
                    holder.renderer.openPage(index).use { p ->
                        val s = renderW.toFloat() / p.width
                        val out = Bitmap.createBitmap(renderW, (p.height * s).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                        out.eraseColor(AColor.WHITE)
                        p.render(out, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        out
                    }
                }.getOrNull()
            }
        }
        value = b
        if (index == 0 && b != null) onFirstPage(withContext(Dispatchers.Default) { edgeColor(b) })
    }
    val b = bmp
    if (b == null) {
        Box(Modifier.fillMaxWidth().aspectRatio(placeholderRatio), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
    } else {
        Image(b.asImageBitmap(), "Seite ${index + 1}", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
    }
}

// ───────────────────────── Audio / Video ─────────────────────────

@Composable
fun MediaViewer(state: AppState, file: File) {
    val ctx = LocalContext.current
    val player = remember(file) {
        ExoPlayer.Builder(ctx).build().apply {
            setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file)))
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    Scaffold(
        containerColor = Color.Black,
        topBar = {
            BackTopBar(file.name, { pop(state) }) {
                IconButton({ shareFile(ctx, file) }) { Icon(Icons.Filled.Share, "Teilen") }
            }
        },
    ) { pad ->
        AndroidView(
            factory = { c -> PlayerView(c).apply { this.player = player; useController = true; controllerShowTimeoutMs = 0 } },
            modifier = Modifier.padding(pad).fillMaxSize(),
        )
    }
}

// ───────────────────────── ZIP ─────────────────────────

@Composable
fun ZipViewer(state: AppState, file: File) {
    val ctx = LocalContext.current
    val entries by produceState<List<Pair<String, Long>>?>(null, file) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                ZipFile(file).use { z -> z.entries().asSequence().map { it.name to it.size }.toList() }
            }.getOrNull() ?: emptyList()
        }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { BackTopBar(file.name, { pop(state) }) },
        bottomBar = {
            Button(
                {
                    val target = uniqueFile(file.parentFile ?: storageRoot, file.nameWithoutExtension)
                    val ok = runCatching { file.inputStream().use { extractZip(it, target) } }.isSuccess
                    toast(ctx, if (ok) "Entpackt nach ${target.name}" else "Entpacken fehlgeschlagen")
                    state.refresh()
                },
                Modifier.fillMaxWidth().padding(16.dp),
            ) { Text("Hier entpacken") }
        },
    ) { pad ->
        val list = entries
        Box(Modifier.padding(pad).fillMaxSize()) {
            if (list == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
            else LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(list) { _, (name, size) ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text(name, Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.bodyMedium)
                        if (!name.endsWith("/")) Text(formatSize(size), color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
