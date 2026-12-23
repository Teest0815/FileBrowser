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
    AlertDialog(
        onDismissRequest = onClose,
        title = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(tab == 0, { tab = 0 }, { Text("Lesezeichen") })
                FilterChip(tab == 1, { tab = 1 }, { Text("Inhalt") })
                FilterChip(tab == 2, { tab = 2 }, { Text("Seiten") })
            }
        },
        text = {
            Column(Modifier.fillMaxWidth().height(380.dp)) {
                if (tab == 0) {
                    if (bookmarks.isEmpty()) Text("Noch keine Lesezeichen. Im Menü „Lesezeichen setzen“ wählen, um die aktuelle Seite zu merken.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else LazyColumn {
                        items(bookmarks.sorted()) { p ->
                            Row(Modifier.fillMaxWidth().clickable { onGo(p) }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Bookmark, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                                Text("Seite ${p + 1}", Modifier.padding(start = 12.dp))
                            }
                        }
                    }
                } else if (tab == 2) {
                    PdfThumbGrid(file, bookmarks, current, onGo)
                } else {
                    val t = toc
                    when {
                        t == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { AppCircularProgress() }
                        t.isEmpty() -> Text("Dieses PDF enthält kein Inhaltsverzeichnis.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else -> LazyColumn {
                            items(t) { e ->
                                Row(Modifier.fillMaxWidth().clickable { onGo(e.page) }.padding(start = (e.level * 16).dp, top = 10.dp, bottom = 10.dp)) {
                                    Text(e.title.ifBlank { "–" }, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        style = if (e.level == 0) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium)
                                    Text("${e.page + 1}", Modifier.padding(start = 12.dp, end = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Schließen") } },
    )
}


/** Own renderer for the thumbnails, so the viewer's renderer is not blocked. */
private class PdfThumbSource(file: File) {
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
private fun PdfThumbGrid(file: File, bookmarks: Set<Int>, current: Int, onGo: (Int) -> Unit) {
    val src = remember(file) { PdfThumbSource(file) }
    DisposableEffect(src) { onDispose { src.close() } }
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
