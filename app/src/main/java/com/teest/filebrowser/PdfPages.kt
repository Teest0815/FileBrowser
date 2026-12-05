package com.teest.filebrowser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tom_roush.pdfbox.pdmodel.PDDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private class PgItem(val id: Int, val src: Int, val page: Int) {
    var rot by mutableIntStateOf(0)
}

/** Small page previews of one PDF file. */
private class ThumbSource(file: File) {
    private val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(pfd)
    private val mutex = Mutex()
    val pageCount get() = renderer.pageCount

    suspend fun thumb(page: Int): Bitmap? = mutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                renderer.openPage(page).use { p ->
                    val w = 260; val h = (w * p.height / p.width.toFloat()).toInt().coerceIn(40, 520)
                    val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    b.eraseColor(AColor.WHITE)
                    p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    b
                }
            }.getOrNull()
        }
    }

    fun close() { runCatching { renderer.close() }; runCatching { pfd.close() } }
}

private suspend fun buildPdf(ctx: Context, sources: List<File>, list: List<PgItem>, out: File): Boolean = withContext(Dispatchers.IO) {
    try {
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(ctx.applicationContext)
        val docs = HashMap<Int, PDDocument>()
        val dst = PDDocument()
        try {
            for (it in list) {
                val d = docs.getOrPut(it.src) { PDDocument.load(sources[it.src]) }
                val p = dst.importPage(d.getPage(it.page))
                p.rotation = (((p.rotation + it.rot) % 360) + 360) % 360
            }
            dst.save(out)
            true
        } finally {
            runCatching { dst.close() }
            docs.values.forEach { runCatching { it.close() } }
        }
    } catch (_: Throwable) { false }
}

/** Merge, split, reorder, rotate and delete pages of a PDF. */
@Composable
fun PdfPagesScreen(state: AppState, file: File) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val sources = remember { mutableStateListOf(file) }
    val thumbs = remember { HashMap<Int, ThumbSource>() }
    val items = remember { mutableStateListOf<PgItem>() }
    val selected = remember { mutableStateListOf<Int>() }
    var nextId by remember { mutableIntStateOf(1) }
    var dirty by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var askLeave by remember { mutableStateOf(false) }
    var askOverwrite by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    fun load(f: File, srcIdx: Int): Boolean = runCatching {
        val t = ThumbSource(f); thumbs[srcIdx] = t
        for (p in 0 until t.pageCount) items.add(PgItem(nextId++, srcIdx, p))
        true
    }.getOrDefault(false)

    LaunchedEffect(Unit) { if (!load(file, 0)) failed = true }
    DisposableEffect(Unit) { onDispose { thumbs.values.forEach { it.close() } } }

    fun leave() { if (dirty) askLeave = true else state.pop() }
    BackHandler { if (picking) picking = false else leave() }

    if (picking) {
        SharePicker(state, { files ->
            picking = false
            val pdfs = files.filter { it.isFile && it.extension.equals("pdf", true) }
            var ok = true
            for (f in pdfs) { val idx = sources.size; sources.add(f); if (!load(f, idx)) { sources.removeAt(idx); ok = false } else dirty = true }
            if (!ok) toast(ctx, "Manche PDFs konnten nicht gelesen werden")
            if (pdfs.isEmpty()) toast(ctx, "Keine PDF gewählt")
        }, { picking = false })
        return
    }

    val outDir = file.parentFile?.takeIf { it.canWrite() } ?: ctx.getExternalFilesDir(null) ?: ctx.filesDir
    fun saveCopy(list: List<PgItem>, name: String, then: (File) -> Unit = {}) {
        if (list.isEmpty()) { toast(ctx, "Keine Seiten"); return }
        scope.launch {
            busy = true
            val t = uniqueFile(outDir, name)
            val ok = buildPdf(ctx, sources.toList(), list, t)
            busy = false
            if (ok) { toast(ctx, "Gespeichert: ${t.name}"); state.refresh(); then(t) } else toast(ctx, "Speichern nicht möglich")
        }
    }
    fun moveSel(dir: Int) {
        val idx = items.indices.filter { items[it].id in selected }
        if (dir < 0) { for (i in idx) if (i > 0 && items[i - 1].id !in selected) { val a = items[i]; items[i] = items[i - 1]; items[i - 1] = a } }
        else { for (i in idx.reversed()) if (i < items.size - 1 && items[i + 1].id !in selected) { val a = items[i]; items[i] = items[i + 1]; items[i + 1] = a } }
        dirty = true
    }
    val base = file.nameWithoutExtension

    if (askLeave) AlertDialog(
        onDismissRequest = { askLeave = false }, title = { Text("Änderungen verwerfen?") },
        text = { Text("Du hast Änderungen, die noch nicht gespeichert sind.") },
        confirmButton = { TextButton({ askLeave = false; state.pop() }) { Text("Verwerfen") } },
        dismissButton = { TextButton({ askLeave = false }) { Text("Weiter bearbeiten") } },
    )
    if (askOverwrite) AlertDialog(
        onDismissRequest = { askOverwrite = false }, title = { Text("Original ersetzen?") },
        text = { Text("${file.name} wird durch die neue Seitenfolge ersetzt.") },
        confirmButton = {
            TextButton({
                askOverwrite = false
                scope.launch {
                    busy = true
                    val tmp = File(file.parentFile ?: outDir, ".${file.name}.tmp")
                    val ok = buildPdf(ctx, sources.toList(), items.toList(), tmp) && runCatching { tmp.copyTo(file, overwrite = true); tmp.delete(); true }.getOrDefault(false)
                    busy = false
                    if (ok) { toast(ctx, "Original ersetzt"); state.refresh(); dirty = false; state.pop() } else { runCatching { tmp.delete() }; toast(ctx, "Ersetzen nicht möglich") }
                }
            }) { Text("Ersetzen") }
        },
        dismissButton = { TextButton({ askOverwrite = false }) { Text("Abbrechen") } },
    )

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            BackTopBar(if (selected.isEmpty()) "Seiten – ${file.name}" else "${selected.size} ausgewählt", { leave() }) {
                Box {
                    IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "Menü") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("PDF anhängen …") }, { menu = false; picking = true })
                        DropdownMenuItem({ Text(if (selected.size == items.size) "Auswahl aufheben" else "Alle auswählen") }, {
                            menu = false
                            if (selected.size == items.size) selected.clear() else { selected.clear(); selected.addAll(items.map { it.id }) }
                        })
                        if (selected.isNotEmpty()) DropdownMenuItem({ Text("Auswahl als neue PDF speichern") }, {
                            menu = false
                            saveCopy(items.filter { it.id in selected }, "${base}_Auszug.pdf")
                        })
                        DropdownMenuItem({ Text("Jede Seite einzeln speichern") }, {
                            menu = false
                            scope.launch {
                                busy = true
                                var okAll = true
                                items.toList().forEachIndexed { i, it ->
                                    val t = uniqueFile(outDir, "${base}_Seite_${i + 1}.pdf")
                                    if (!buildPdf(ctx, sources.toList(), listOf(it), t)) okAll = false
                                }
                                busy = false
                                toast(ctx, if (okAll) "${items.size} Dateien gespeichert" else "Nicht alle Seiten konnten gespeichert werden")
                                state.refresh()
                            }
                        })
                        DropdownMenuItem({ Text("Als Kopie speichern") }, { menu = false; saveCopy(items.toList(), "${base}_neu.pdf") { dirty = false } })
                        DropdownMenuItem({ Text("Original ersetzen …") }, { menu = false; askOverwrite = true })
                    }
                }
            }
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    if (selected.isEmpty()) {
                        Text("Seiten antippen, um sie auszuwählen", Modifier.padding(vertical = 14.dp), style = MaterialTheme.typography.bodyMedium)
                        TextButton({ selected.addAll(items.map { it.id }) }) { Text("Alle") }
                    } else {
                        IconButton({ items.filter { it.id in selected }.forEach { it.rot = (it.rot + 270) % 360 }; dirty = true }) { Icon(Icons.Filled.RotateLeft, "Links drehen") }
                        IconButton({ items.filter { it.id in selected }.forEach { it.rot = (it.rot + 90) % 360 }; dirty = true }) { Icon(Icons.Filled.RotateRight, "Rechts drehen") }
                        IconButton({ moveSel(-1) }) { Icon(Icons.Filled.ChevronLeft, "Nach vorn") }
                        IconButton({ moveSel(1) }) { Icon(Icons.Filled.ChevronRight, "Nach hinten") }
                        IconButton({
                            val ids = selected.toSet()
                            if (ids.size >= items.size) toast(ctx, "Mindestens eine Seite muss bleiben")
                            else { items.removeAll { it.id in ids }; selected.clear(); dirty = true }
                        }) { Icon(Icons.Filled.Delete, "Löschen") }
                        IconButton({ selected.clear() }) { Icon(Icons.Filled.Close, "Auswahl aufheben") }
                    }
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            if (failed) Text("PDF konnte nicht gelesen werden", Modifier.align(Alignment.Center))
            LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize(), contentPadding = PaddingValues(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(items.size, key = { items[it].id }) { n ->
                    val it = items[n]
                    val sel = it.id in selected
                    val bmp by produceState<Bitmap?>(null, it.src, it.page) { value = thumbs[it.src]?.thumb(it.page) }
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(0.8f).clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .border(if (sel) 3.dp else 0.dp, if (sel) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(14.dp))
                            .clickable { if (sel) selected.remove(it.id) else selected.add(it.id) },
                    ) {
                        bmp?.let { b ->
                            Image(b.asImageBitmap(), null, Modifier.fillMaxSize().padding(6.dp).graphicsLayer(rotationZ = it.rot.toFloat()), contentScale = ContentScale.Fit)
                        } ?: AppCircularProgress(Modifier.align(Alignment.Center).size(24.dp))
                        Text("${n + 1}", Modifier.align(Alignment.BottomStart).padding(8.dp)
                            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(8.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
                            color = Color.White, style = MaterialTheme.typography.labelMedium)
                        if (sources.size > 1 && it.src > 0) Text("+", Modifier.align(Alignment.BottomEnd).padding(8.dp), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
                        if (sel) Icon(Icons.Filled.CheckCircle, null, Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp)
                            .background(Color.White, CircleShape), tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            if (busy) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)).clickable(enabled = false) {}, contentAlignment = Alignment.Center) { AppCircularProgress() }
        }
    }
}
