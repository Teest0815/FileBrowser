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
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.setValue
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

private class ZipItem(val name: String, val path: String, val isDir: Boolean, val size: Long)

/** Extracts one entry into the cache (zip-slip safe) and returns the file. */
private fun extractEntry(ctx: android.content.Context, zip: File, entryPath: String): File? {
    val dir = File(ctx.cacheDir, "zip/${zip.name.hashCode()}_${zip.length()}").also { it.mkdirs() }
    val out = File(dir, entryPath)
    if (!out.canonicalPath.startsWith(dir.canonicalPath + File.separator)) return null
    if (out.exists() && out.length() > 0) return out
    out.parentFile?.mkdirs()
    ZipFile(zip).use { z ->
        val e = z.getEntry(entryPath) ?: return null
        z.getInputStream(e).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
    }
    return out
}

@Composable
fun ZipViewer(state: AppState, recents: RecentStore, file: File) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var prefix by remember { mutableStateOf("") } // current folder inside the archive, "" or "a/b/"
    var busy by remember { mutableStateOf(false) }
    val entries by produceState<List<Pair<String, Long>>?>(null, file) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                ZipFile(file).use { z -> z.entries().asSequence().map { it.name to it.size }.toList() }
            }.getOrNull() ?: emptyList()
        }
    }
    val items = remember(entries, prefix) {
        val folders = LinkedHashSet<String>()
        val files = ArrayList<ZipItem>()
        for ((n, sz) in entries.orEmpty()) {
            if (!n.startsWith(prefix) || n == prefix) continue
            val rest = n.substring(prefix.length)
            val slash = rest.indexOf('/')
            if (slash >= 0) folders.add(rest.substring(0, slash)) else files.add(ZipItem(rest, n, false, sz))
        }
        folders.sorted().map { ZipItem(it, prefix + it + "/", true, 0) } + files.sortedBy { it.name.lowercase() }
    }
    fun up() { prefix = prefix.trimEnd('/').substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" } }

    BackHandler(enabled = prefix.isNotEmpty()) { up() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { BackTopBar(if (prefix.isEmpty()) file.name else prefix.trimEnd('/').substringAfterLast('/'),
            { if (prefix.isNotEmpty()) up() else state.pop() }) },
        bottomBar = {
            Button(
                {
                    val target = uniqueFile(file.parentFile ?: storageRoot, file.nameWithoutExtension)
                    val ok = runCatching { file.inputStream().use { extractZip(it, target) } }.isSuccess
                    toast(ctx, if (ok) "Entpackt nach ${target.name}" else "Entpacken fehlgeschlagen")
                    state.refresh()
                },
                Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
            ) { Text("Alles hier entpacken") }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            if (entries == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
            else if (items.isEmpty()) Text("Leer", Modifier.align(Alignment.Center),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            else LazyColumn(Modifier.fillMaxSize()) {
                items(items, key = { it.path }) { item ->
                    Row(
                        Modifier.animateItem().fillMaxWidth().clickable(enabled = !busy) {
                            if (item.isDir) prefix = item.path
                            else {
                                busy = true
                                scope.launch {
                                    val out = withContext(Dispatchers.IO) { runCatching { extractEntry(ctx, file, item.path) }.getOrNull() }
                                    busy = false
                                    if (out == null) toast(ctx, "Datei konnte nicht gelesen werden")
                                    else openFile(ctx, state, recents, out, listOf(out), addRecent = false)
                                }
                            }
                        }.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        // a not-yet-extracted entry only needs its name for the icon
                        FileIcon(if (item.isDir) File("/") else File(item.name))
                        Column(Modifier.weight(1f)) {
                            Text(item.name, maxLines = 1, style = MaterialTheme.typography.bodyLarge)
                            Text(if (item.isDir) "Ordner" else formatSize(item.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
        }
    }
}
