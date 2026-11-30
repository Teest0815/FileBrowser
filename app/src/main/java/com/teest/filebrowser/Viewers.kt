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
import java.io.File
import java.util.zip.ZipFile

private fun pop(state: AppState) { if (state.stack.isNotEmpty()) state.stack.removeAt(state.stack.lastIndex) }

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

@Composable
fun PdfViewer(state: AppState, file: File) {
    val ctx = LocalContext.current
    val holder = remember(file) { runCatching { PdfHolder(file) }.getOrNull() }
    DisposableEffect(holder) { onDispose { holder?.close() } }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceVariant,
        topBar = {
            BackTopBar(file.name, { pop(state) }) {
                IconButton({ shareFile(ctx, file) }) { Icon(Icons.Filled.Share, "Teilen") }
            }
        },
    ) { pad ->
        if (holder == null) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("PDF konnte nicht geöffnet werden")
                    Button({ openExternally(ctx, file) }, Modifier.padding(top = 12.dp)) { Text("Extern öffnen") }
                }
            }
        } else {
            LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(8.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                itemsIndexed(List(holder.renderer.pageCount) { it }) { _, index ->
                    PdfPage(holder, index)
                }
            }
        }
    }
}

@Composable
private fun PdfPage(holder: PdfHolder, index: Int) {
    val bmp by produceState<Bitmap?>(null, index) {
        value = withContext(Dispatchers.IO) {
            holder.mutex.withLock {
                runCatching {
                    holder.renderer.openPage(index).use { p ->
                        val scale = 2f
                        val b = Bitmap.createBitmap((p.width * scale).toInt(), (p.height * scale).toInt(), Bitmap.Config.ARGB_8888)
                        b.eraseColor(AColor.WHITE)
                        p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        b
                    }
                }.getOrNull()
            }
        }
    }
    val b = bmp
    if (b == null) {
        Box(Modifier.fillMaxWidth().size(300.dp).background(Color.White), contentAlignment = Alignment.Center) {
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
