package com.teest.filebrowser

import androidx.compose.foundation.layout.height
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.background
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor

/** Remembers per PDF where you stopped reading and which pages you bookmarked. */
object PdfMemory {
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("pdfmem", Context.MODE_PRIVATE)
    private fun key(f: File) = f.absolutePath

    fun lastPage(ctx: Context, f: File): Int = prefs(ctx).getInt("p:" + key(f), 0)
    fun setLastPage(ctx: Context, f: File, page: Int) { prefs(ctx).edit().putInt("p:" + key(f), page).apply() }

    fun bookmarks(ctx: Context, f: File): Set<Int> =
        (prefs(ctx).getString("b:" + key(f), "") ?: "").split(',').mapNotNull { it.toIntOrNull() }.toSet()

    fun toggleBookmark(ctx: Context, f: File, page: Int): Set<Int> {
        val now = bookmarks(ctx, f).let { if (page in it) it - page else it + page }
        prefs(ctx).edit().putString("b:" + key(f), now.sorted().joinToString(",")).apply()
        return now
    }
}

class TocItem(val title: String, val page: Int, val level: Int)

/** The outline ("Inhaltsverzeichnis") stored in the PDF, flattened with its depth. */
fun loadOutline(ctx: Context, file: File): List<TocItem> = runCatching {
    com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(ctx.applicationContext)
    com.tom_roush.pdfbox.pdmodel.PDDocument.load(file).use { doc ->
        val out = ArrayList<TocItem>()
        val root = doc.documentCatalog.documentOutline ?: return@use out
        fun visit(parent: com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode, level: Int) {
            var c = parent.firstChild
            while (c != null && out.size < 2000) {
                val page = runCatching { doc.pages.indexOf(c!!.findDestinationPage(doc)) }.getOrDefault(-1)
                if (page >= 0) out.add(TocItem(c.title ?: "", page, level))
                visit(c, level + 1)
                c = c.nextSibling
            }
        }
        visit(root, 0)
        out
    }
}.getOrDefault(emptyList())

/** Bookmarks and table of contents of a PDF in one dialog; tapping an entry jumps to its page. */
@Composable
fun PdfIndexDialog(ctx: Context, file: File, bookmarks: Set<Int>, current: Int, onGo: (Int) -> Unit, onClose: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    val toc by produceState<List<TocItem>?>(null, file) { value = withContext(Dispatchers.IO) { loadOutline(ctx, file) } }
    val src = remember(file) { PdfThumbSource(file) }
    DisposableEffect(src) { onDispose { src.close() } }
    val cs = MaterialTheme.colorScheme
    androidx.compose.ui.window.Dialog(onClose, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        androidx.compose.material3.Surface(
            Modifier.fillMaxWidth(0.92f).widthIn(max = 440.dp).height(560.dp),
            shape = RoundedCornerShape(28.dp), color = cs.surface, tonalElevation = 6.dp,
        ) {
            Column(Modifier.fillMaxSize().padding(top = 16.dp)) {
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Navigation", style = MaterialTheme.typography.titleLarge)
                        Text("Seite ${current + 1}" + if (src.count > 0) " von ${src.count}" else "",
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                    androidx.compose.material3.IconButton(onClose) { Icon(Icons.Filled.Close, "Schließen") }
                }
                // segmented tabs, all the same width
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).clip(RoundedCornerShape(50)).background(cs.surfaceVariant.copy(alpha = 0.6f)).padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(Triple(0, "Lesezeichen", Icons.Filled.Bookmark), Triple(1, "Inhalt", Icons.Filled.MenuBook), Triple(2, "Seiten", Icons.Filled.GridView)).forEach { (i, label, icon) ->
                        val on = tab == i
                        val bg by androidx.compose.animation.animateColorAsState(if (on) cs.primaryContainer else Color.Transparent, label = "tabBg")
                        val fg = if (on) cs.onPrimaryContainer else cs.onSurfaceVariant
                        Row(Modifier.weight(1f).clip(RoundedCornerShape(50)).background(bg).clickable { tab = i }.padding(vertical = 9.dp),
                            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                            Icon(icon, null, Modifier.size(16.dp), tint = fg)
                            Text(label, Modifier.padding(start = 5.dp), style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 1)
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
                    when (tab) {
                        0 -> if (bookmarks.isEmpty()) IndexEmpty(Icons.Filled.Bookmark, "Noch keine Lesezeichen",
                                "Im Menü „Lesezeichen setzen“ wählen, um die aktuelle Seite zu merken.")
                            else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 16.dp)) {
                                items(bookmarks.sorted()) { p ->
                                    val bmp by produceState<Bitmap?>(null, p) { value = withContext(Dispatchers.IO) { src.get(p) } }
                                    val here = p == current
                                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                                        .background(if (here) cs.primaryContainer.copy(alpha = 0.55f) else cs.surfaceVariant.copy(alpha = 0.4f))
                                        .clickable { onGo(p) }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.size(width = 44.dp, height = 60.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFFEDEDED)), contentAlignment = Alignment.Center) {
                                            bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter) }
                                        }
                                        Column(Modifier.weight(1f).padding(start = 14.dp)) {
                                            Text("Seite ${p + 1}", style = MaterialTheme.typography.titleMedium)
                                            Text(if (here) "Du bist hier" else "Lesezeichen", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                                        }
                                        Icon(Icons.Filled.Bookmark, null, Modifier.size(22.dp), tint = cs.primary)
                                    }
                                }
                            }
                        1 -> {
                            val t = toc
                            when {
                                t == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { AppCircularProgress() }
                                t.isEmpty() -> IndexEmpty(Icons.Filled.MenuBook, "Kein Inhaltsverzeichnis", "Dieses PDF enthält keine Kapitelstruktur.")
                                else -> {
                                    val cur = t.indexOfLast { it.page <= current }
                                    LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 16.dp)) {
                                        itemsIndexed(t) { idx, e ->
                                            val here = idx == cur
                                            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(12.dp))
                                                .background(if (here) cs.primaryContainer.copy(alpha = 0.55f) else Color.Transparent)
                                                .clickable { onGo(e.page) }
                                                .padding(start = (10 + e.level * 18).dp, end = 10.dp, top = 11.dp, bottom = 11.dp),
                                                verticalAlignment = Alignment.CenterVertically) {
                                                Text(e.title.ifBlank { "–" }, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                                                    style = if (e.level == 0) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
                                                    color = if (e.level == 0 || here) cs.onSurface else cs.onSurfaceVariant)
                                                Text("${e.page + 1}", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.labelLarge,
                                                    color = if (here) cs.primary else cs.onSurfaceVariant)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        else -> PdfThumbGrid(src, bookmarks, current, onGo)
                    }
                }
            }
        }
    }
}

@Composable
private fun IndexEmpty(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, text: String) {
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
        Text(title, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
        Text(text, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** Own renderer for the thumbnails, so the viewer's renderer is not blocked. */
class PdfThumbSource(file: File) {
    private val pfd: ParcelFileDescriptor? = runCatching { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }.getOrNull()
    private val r: PdfRenderer? = pfd?.let { runCatching { PdfRenderer(it) }.getOrNull() }
    val count: Int = r?.pageCount ?: 0
    private val cache = object : android.util.LruCache<Int, Bitmap>(80) {}

    @Synchronized fun get(i: Int): Bitmap? {
        cache.get(i)?.let { return it }
        val rr = r ?: return null
        return runCatching {
            rr.openPage(i).use { p ->
                val w = 240
                val h = (w * p.height / p.width.toFloat()).toInt().coerceAtLeast(1)
                val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                b.eraseColor(android.graphics.Color.WHITE)
                p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                b
            }
        }.getOrNull()?.also { cache.put(i, it) }
    }

    @Synchronized fun close() { runCatching { r?.close() }; runCatching { pfd?.close() }; cache.evictAll() }
}

@Composable
private fun PdfThumbGrid(src: PdfThumbSource, bookmarks: Set<Int>, current: Int, onGo: (Int) -> Unit) {
    val grid = rememberLazyGridState()
    LaunchedEffect(src) { if (src.count > 0) grid.scrollToItem((current / 3 * 3 - 3).coerceAtLeast(0)) }
    if (src.count == 0) {
        Text("Vorschau nicht möglich.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize(), state = grid,
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(src.count) { i ->
            val bmp by produceState<Bitmap?>(null, i) { value = withContext(Dispatchers.IO) { src.get(i) } }
            val shape = RoundedCornerShape(6.dp)
            val sel = i == current
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().aspectRatio(0.72f).clip(shape).background(Color(0xFFEDEDED))
                    .border(BorderStroke(if (sel) 3.dp else 1.dp, if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant), shape)
                    .clickable { onGo(i) }, contentAlignment = Alignment.Center) {
                    bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                    if (i in bookmarks) Icon(Icons.Filled.Bookmark, null, Modifier.align(Alignment.TopEnd).size(20.dp).padding(2.dp), tint = MaterialTheme.colorScheme.primary)
                }
                Text("${i + 1}", style = MaterialTheme.typography.labelMedium, color = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp, bottom = 4.dp))
            }
        }
    }
}
