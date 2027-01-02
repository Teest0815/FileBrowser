package com.teest.filebrowser

import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableIntStateOf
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

/** The page the quick window was showing, handed to the viewer so the page does not vanish while the viewer renders its own. */
object PdfHandoff {
    @Volatile private var key: String? = null
    @Volatile private var page = -1
    @Volatile private var bmp: Bitmap? = null
    fun put(path: String, index: Int, b: Bitmap) { key = path; page = index; bmp = b }
    fun peek(path: String, index: Int): Bitmap? = if (key == path && page == index) bmp else null
    fun clear() { key = null; page = -1; bmp = null }
}
private val LocalPdfHandoffCapture = androidx.compose.runtime.compositionLocalOf { false }

private class PdfHolder(private val appCtx: android.content.Context, private val file: File) {
    val filePath: String get() = file.path
    val pfd: ParcelFileDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    val renderer = PdfRenderer(pfd)
    val mutex = Mutex()

    // PDFBox is used for text search and for pages with annotations (the system renderer draws those wrongly)
    private var boxTried = false
    private var boxDoc: com.tom_roush.pdfbox.pdmodel.PDDocument? = null
    private var boxRend: com.tom_roush.pdfbox.rendering.PDFRenderer? = null
    private val annotCache = HashMap<Int, Boolean>()
    private val textCache = HashMap<Int, PageText>()

    @Synchronized fun box(): com.tom_roush.pdfbox.pdmodel.PDDocument? {
        if (!boxTried) {
            boxTried = true
            boxDoc = if (file.length() > 80L * 1024 * 1024) null else try {
                PdfFonts.init(appCtx)
                com.tom_roush.pdfbox.pdmodel.PDDocument.load(file)
            } catch (_: Throwable) { null }
        }
        return boxDoc
    }

    fun hasAnnots(i: Int): Boolean = annotCache.getOrPut(i) {
        try {
            box()?.getPage(i)?.annotations?.any { it.subtype != "Link" && it.subtype != "Popup" && it.subtype != "Widget" } ?: false
        } catch (_: Throwable) { false }
    }

    fun renderAnnotated(i: Int, scale: Float): Bitmap? = try {
        val d = box()
        if (d == null) null else {
            val r = boxRend ?: com.tom_roush.pdfbox.rendering.PDFRenderer(d).also { boxRend = it }
            val bmp = r.renderImage(i, scale)
            // free-text notes without an appearance stream are skipped by PDFBox – draw their text ourselves
            runCatching { drawFreeText(d.getPage(i), bmp) }
            bmp
        }
    } catch (_: Throwable) { null }

    private fun drawFreeText(page: com.tom_roush.pdfbox.pdmodel.PDPage, bmp: Bitmap) {
        if (page.rotation % 360 != 0) return
        val cb = page.cropBox
        if (cb.width <= 0f) return
        val sc = bmp.width / cb.width
        val canvas = android.graphics.Canvas(bmp)
        for (a in page.annotations) {
            if (a.subtype != "FreeText") continue
            val text = a.contents?.takeIf { it.isNotBlank() } ?: continue
            if (a.normalAppearanceStream != null) continue
            val rect = a.rectangle ?: continue
            val da = a.cosObject.getString(com.tom_roush.pdfbox.cos.COSName.getPDFName("DA")) ?: ""
            val size = Regex("([0-9.]+)\\s+Tf").find(da)?.groupValues?.get(1)?.toFloatOrNull()?.takeIf { it > 0f } ?: 12f
            val rgb = Regex("([0-9.]+)\\s+([0-9.]+)\\s+([0-9.]+)\\s+rg").find(da)?.groupValues?.drop(1)?.mapNotNull { it.toFloatOrNull() }
            val g = Regex("([0-9.]+)\\s+g\\b").find(da)?.groupValues?.get(1)?.toFloatOrNull()
            val col = when {
                rgb != null && rgb.size == 3 -> AColor.rgb((rgb[0] * 255).toInt(), (rgb[1] * 255).toInt(), (rgb[2] * 255).toInt())
                g != null -> AColor.rgb((g * 255).toInt(), (g * 255).toInt(), (g * 255).toInt())
                else -> AColor.BLACK
            }
            val tp = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = col; textSize = size * sc }
            val w = ((rect.width) * sc).toInt().coerceAtLeast(10)
            val lay = android.text.StaticLayout.Builder.obtain(text, 0, text.length, tp, w).build()
            canvas.save()
            canvas.translate((rect.lowerLeftX - cb.lowerLeftX) * sc, (cb.upperRightY - rect.upperRightY) * sc)
            lay.draw(canvas)
            canvas.restore()
        }
    }

    /** Text of one page with a normalized rectangle for every character. */
    fun pageText(i: Int): PageText? = textCache[i] ?: try {
        if (PdfFonts.installed(appCtx)) PdfFonts.init(appCtx)   // the plugin may have been installed while this PDF is open
        val d = box() ?: return null
        val pg = d.getPage(i)
        val cb = pg.cropBox
        var w = cb.width; var h = cb.height
        if (pg.rotation % 180 != 0) { val t = w; w = h; h = t }
        val st = object : com.tom_roush.pdfbox.text.PDFTextStripper() {
            val sb = StringBuilder()
            val rects = ArrayList<FloatArray?>()
            override fun writeString(text: String, textPositions: MutableList<com.tom_roush.pdfbox.text.TextPosition>) {
                if (sb.isNotEmpty()) { sb.append(' '); rects.add(null) }
                for (k in text.indices) {
                    sb.append(text[k])
                    val tp = textPositions.getOrNull(minOf(k, textPositions.size - 1))
                    rects.add(if (tp == null || w <= 0f || h <= 0f) null else {
                        val x = tp.xDirAdj; val y = tp.yDirAdj; val hh = tp.heightDir
                        floatArrayOf(x / w, (y - hh * 1.15f) / h, (x + tp.widthDirAdj) / w, (y + hh * 0.3f) / h)
                    })
                }
            }
        }
        st.sortByPosition = true
        st.startPage = i + 1; st.endPage = i + 1
        st.getText(d)
        PageText(st.sb.toString(), st.rects).also { textCache[i] = it }
    } catch (e: Throwable) {
        PdfFonts.note(e)   // a missing character table: the viewer offers the "PDF-Schriften" plugin
        null
    }

    suspend fun search(q: String): List<PdfHit> {
        val query = q.trim().replace(Regex("\\s+"), " ")
        if (query.isEmpty()) return emptyList()
        val out = ArrayList<PdfHit>()
        for (i in 0 until renderer.pageCount) {
            val pt = mutex.withLock { pageText(i) } ?: continue
            var from = 0
            while (true) {
                val at = pt.text.indexOf(query, from, ignoreCase = true)
                if (at < 0) break
                val lines = ArrayList<RectF>()
                for (k in at until at + query.length) {
                    val r = pt.rects.getOrNull(k) ?: continue
                    val last = lines.lastOrNull()
                    if (last != null && kotlin.math.abs((last.top + last.bottom) / 2 - (r[1] + r[3]) / 2) < (last.bottom - last.top) * 0.6f) {
                        last.left = min(last.left, r[0]); last.right = max(last.right, r[2])
                        last.top = min(last.top, r[1]); last.bottom = max(last.bottom, r[3])
                    } else lines.add(RectF(r[0], r[1], r[2], r[3]))
                }
                if (lines.isNotEmpty()) out.add(PdfHit(i, lines))
                from = at + query.length
            }
            if (out.size > 2000) break
        }
        return out
    }

    suspend fun formInfo(): Boolean = mutex.withLock { hasForm(box()) }

    suspend fun widgets(i: Int, values: androidx.compose.runtime.snapshots.SnapshotStateMap<String, String>): List<FormWidget> =
        mutex.withLock { box()?.let { readFormWidgets(it, i, values) } ?: emptyList() }

    fun close() {
        runCatching { renderer.close() }; runCatching { pfd.close() }; runCatching { boxDoc?.close() }
    }
}

class PageText(val text: String, val rects: List<FloatArray?>)
class PdfHit(val page: Int, val rects: List<RectF>)

/** A sharp, high-resolution render of the part of the page that is currently visible. */
private class PdfTile(val bmp: Bitmap, val px0: Float, val py0: Float, val wPts: Float, val hPts: Float)

enum class PdfFit(val label: String) { Height("Höhe"), Page("Ganze Seite") }

private const val MAX_ZOOM = 24f

/** Share of non-white, non-transparent pixels (sampled) – tells whether a render actually contains the page content. */
private fun inkRatio(b: Bitmap): Float {
    var ink = 0; var n = 0
    val gx = 80; val gy = 80
    for (iy in 0 until gy) for (ix in 0 until gx) {
        val c = b.getPixel(ix * (b.width - 1) / (gx - 1), iy * (b.height - 1) / (gy - 1))
        n++
        if (AColor.alpha(c) > 20 && (AColor.red(c) < 235 || AColor.green(c) < 235 || AColor.blue(c) < 235)) ink++
    }
    return ink.toFloat() / n
}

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

/** Page colour from a tiny render of [index], so the viewer knows its background before the first real frame. */
private fun quickBgOf(r: PdfRenderer, index: Int): Color? = runCatching {
    r.openPage(index.coerceIn(0, (r.pageCount - 1).coerceAtLeast(0))).use { p ->
        val w = 64
        val h = (w * p.height / p.width.toFloat()).toInt().coerceIn(16, 256)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.eraseColor(AColor.WHITE)
        p.render(out, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        edgeColor(out)
    }
}.getOrNull()

/** Same for a file that is not open yet (null if it cannot be read, e.g. password protected). */
fun pdfQuickBg(file: File, page: Int = 0): Color? = runCatching {
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
        PdfRenderer(pfd).use { quickBgOf(it, page) }
    }
}.getOrNull()

val LocalPdfNight = androidx.compose.runtime.compositionLocalOf { false }

/** Only the pages of a PDF (no bars, no search, no editing) – used by the quick window. Returns false in [onFailed] if it cannot be read. */
@Composable
fun QuickPdfPages(file: File, modifier: Modifier = Modifier, onBg: (Color) -> Unit = {}, onFailed: () -> Unit) {
    val ctx = LocalContext.current
    val holder = remember(file) { runCatching { PdfHolder(ctx.applicationContext, file) }.getOrNull() }
    DisposableEffect(holder) { onDispose { holder?.close() } }
    val pageCount = remember(holder) { runCatching { holder?.renderer?.pageCount ?: 0 }.getOrDefault(0) }
    LaunchedEffect(holder, pageCount) { if (holder == null || pageCount == 0) onFailed() }
    if (holder == null || pageCount == 0) return
    val edit = remember(file) { PdfEditState() }
    val pager = rememberPagerState { pageCount }
    val vscope = rememberCoroutineScope()
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<PdfHit>>(emptyList()) }
    var hitIdx by remember { mutableStateOf(0) }
    var searching by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    fun goHit(i: Int) {
        if (hits.isEmpty()) return
        hitIdx = ((i % hits.size) + hits.size) % hits.size
        vscope.launch { pager.animateScrollToPage(hits[hitIdx].page) }
    }
    fun closeSearch() { searchOpen = false; hits = emptyList(); searched = false; query = "" }
    fun runSearch() {
        if (query.isBlank()) return
        vscope.launch {
            searching = true
            hits = withContext(Dispatchers.IO) { runCatching { holder.search(query) }.getOrDefault(emptyList()) }
            searching = false; searched = true
            goHit(0)
        }
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalPdfHandoffCapture provides true) {
    Box(modifier) {
        PagerScrollThumb(pager) {
            VerticalPager(pager, Modifier.fillMaxSize(), key = { it }) { index ->
                val pageHits = remember(hits, index) { hits.withIndex().filter { it.value.page == index } }
                PdfZoomPage(holder, index, PdfFit.Page, isCurrent = pager.currentPage == index,
                    hits = pageHits, activeHit = hitIdx, form = null, onFormEdit = {},
                    edit = edit, editMode = false) { onBg(it) }
            }
        }
        // search button, top right
        androidx.compose.animation.AnimatedVisibility(!searchOpen, Modifier.align(Alignment.TopEnd),
            enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut()) {
            Box(Modifier.padding(12.dp).size(44.dp).clip(RoundedCornerShape(50))
                .background(Color.Black.copy(alpha = 0.45f)).clickable { searchOpen = true }, Alignment.Center) {
                Icon(Icons.Filled.Search, "Suchen", tint = Color.White)
            }
        }
        SearchPill(
            searchOpen, query, { query = it; searched = false }, { runSearch() },
            status = when { hits.isNotEmpty() -> "${hitIdx + 1}/${hits.size}"; searched -> "Keine Treffer"; else -> null },
            statusError = hits.isEmpty() && searched, busy = searching, canNavigate = hits.isNotEmpty(),
            onPrev = { goHit(hitIdx - 1) }, onNext = { goHit(hitIdx + 1) }, onClose = { closeSearch() },
        )
    }
    }
}

@Composable
fun PdfViewerInner(state: AppState, file: File, origin: File = file) {
    val ctx = LocalContext.current
    val holder = remember(file) { runCatching { PdfHolder(ctx.applicationContext, file) }.getOrNull() }
    var fontsAsked by remember(file) { mutableStateOf(false) }
    if (PdfFonts.missing && !fontsAsked && !PdfFonts.installed(ctx)) androidx.compose.material3.AlertDialog(
        onDismissRequest = { fontsAsked = true; PdfFonts.missing = false },
        title = { Text("Schriften für dieses PDF fehlen") },
        text = { Text("Das PDF enthält asiatischen Text (Chinesisch, Japanisch oder Koreanisch). Die Seite wird angezeigt, aber Suchen, Markieren und Kopieren geht erst mit dem Plugin „PDF-Schriften (Asien)“ (ca. 3 MB), das du im Plugin-Store installierst.") },
        confirmButton = { androidx.compose.material3.TextButton({
            fontsAsked = true; PdfFonts.missing = false; state.selected.clear(); state.stack.add(Screen.Plugins)
        }) { Text("Zum Plugin-Store") } },
        dismissButton = { androidx.compose.material3.TextButton({ fontsAsked = true; PdfFonts.missing = false }) { Text("Nicht jetzt") } },
    )
    DisposableEffect(holder) { onDispose { holder?.close() } }
    val pageCount = remember(holder) { runCatching { holder?.renderer?.pageCount ?: 0 }.getOrDefault(0) }

    var night by remember { mutableStateOf(state.settings.pdfNight) }
    val backdrop = rememberGlassBackdrop() // what the page number and the save button blur
    // known right away (tiny render of the first page), so the screen never starts black and then turns white
    var docBg by remember(holder) { mutableStateOf<Color?>(holder?.let { quickBgOf(it.renderer, PdfMemory.lastPage(ctx, origin)) }) }
    val bg by animateColorAsState(
        docBg?.let { if (night) Color(1f - it.red, 1f - it.green, 1f - it.blue) else it }
            ?: if (night) Color(0xFF121212) else MaterialTheme.colorScheme.background, tween(300), label = "pdfBg")
    val fg = if (bg.luminance() < 0.5f) Color.White else Color.Black
    var fit by remember { mutableStateOf(state.settings.pdfFit) }
    val pager = rememberPagerState(initialPage = PdfMemory.lastPage(ctx, origin).coerceIn(0, (pageCount - 1).coerceAtLeast(0))) { pageCount }
    var bookmarks by remember(file) { mutableStateOf(PdfMemory.bookmarks(ctx, origin)) }
    var indexOpen by remember { mutableStateOf(false) }
    var translateText by remember { mutableStateOf<String?>(null) }
    translateText?.let { TranslateDialog(it) { translateText = null } }
    // continue where you stopped reading
    LaunchedEffect(pager.currentPage) { if (pageCount > 0) PdfMemory.setLastPage(ctx, origin, pager.currentPage) }
    val vscope = rememberCoroutineScope()
    val formValues = remember(file) { androidx.compose.runtime.mutableStateMapOf<String, String>() }
    var formDirty by remember(file) { mutableStateOf(false) }
    val hasFormFields by produceState(false, holder) { value = holder != null && withContext(Dispatchers.IO) { runCatching { holder.formInfo() }.getOrDefault(false) } }
    val formStyle = remember(file) { FormStyle() }
    val edit = remember(file) { PdfEditState() }
    var editMode by remember(file) { mutableStateOf(false) }
    var editBarH by remember { mutableIntStateOf(0) }
    var pillH by remember { mutableIntStateOf(0) }
    val barLift by androidx.compose.animation.core.animateDpAsState(
        if (editMode) with(LocalDensity.current) { editBarH.toDp() } + 16.dp else 0.dp,
        androidx.compose.animation.core.tween(300), label = "barLift",
    )
    fun saveFormNow() {
        vscope.launch {
            val out = withContext(Dispatchers.IO) {
                val dir = origin.parentFile?.takeIf { it.canWrite() } ?: ctx.getExternalFilesDir(null) ?: ctx.filesDir
                val t = uniqueFile(dir, origin.nameWithoutExtension + (if (edit.items.isNotEmpty()) "_bearbeitet.pdf" else "_ausgefüllt.pdf"))
                if (savePdfEdits(ctx, file, t, formValues.toMap(), formStyle.sizes.toMap(), formStyle.fonts.toMap(),
                        formStyle.bold.toMap(), formStyle.italic.toMap(), edit.items.toList())) t else null
            }
            if (out != null) { formDirty = false; formStyle.touched = false; edit.dirty = false; toast(ctx, "Gespeichert: ${out.name}"); state.refresh() }
            else toast(ctx, "Speichern nicht möglich")
        }
    }
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<PdfHit>>(emptyList()) }
    var hitIdx by remember { mutableStateOf(0) }
    var searching by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    fun goHit(i: Int) {
        if (hits.isEmpty()) return
        hitIdx = ((i % hits.size) + hits.size) % hits.size
        vscope.launch { pager.animateScrollToPage(hits[hitIdx].page) }
    }
    fun closeSearch() { searchOpen = false; hits = emptyList(); searched = false; query = "" }
    fun runSearch() {
        if (holder == null || query.isBlank()) return
        vscope.launch {
            searching = true
            hits = withContext(Dispatchers.IO) { runCatching { holder.search(query) }.getOrDefault(emptyList()) }
            searching = false; searched = true
            goHit(0)
        }
    }

    GlassScaffold(
        containerColor = bg,
        topBar = {
            BackTopBar(origin.name, { state.pop() }, containerColor = bg, contentColor = fg) {
                IconButton({ if (searchOpen) closeSearch() else searchOpen = true }) {
                    Icon(androidx.compose.material.icons.Icons.Filled.Search, "Suchen")
                }
                ViewerMenu(state, origin) { close ->
                    DropdownMenuItem({ Text("Ansicht: " + (if (fit == PdfFit.Height) PdfFit.Page else PdfFit.Height).label) },
                        { fit = if (fit == PdfFit.Height) PdfFit.Page else PdfFit.Height; state.settings.choosePdfFit(fit); close() })
                    DropdownMenuItem({ Text(if (pager.currentPage in bookmarks) "Lesezeichen entfernen (Seite ${pager.currentPage + 1})" else "Lesezeichen setzen (Seite ${pager.currentPage + 1})") },
                        { bookmarks = PdfMemory.toggleBookmark(ctx, origin, pager.currentPage); close() })
                    DropdownMenuItem({ Text("Lesezeichen & Inhalt …") }, { close(); indexOpen = true })
                    DropdownMenuItem({ Text("Seite ${pager.currentPage + 1} übersetzen …") }, {
                        close()
                        val pi = pager.currentPage
                        vscope.launch {
                            val t = withContext(Dispatchers.IO) { runCatching { holder?.pageText(pi)?.text }.getOrNull() }.orEmpty()
                            if (t.isBlank()) toast(ctx, "Auf dieser Seite ist kein Text (vielleicht ein Scan)") else translateText = t.trim()
                        }
                    })
                    DropdownMenuItem({ Text(if (night) "Nachtmodus aus" else "Nachtmodus") },
                        { night = !night; state.settings.choosePdfNight(night); close() })
                    DropdownMenuItem({ Text(if (editMode) "Bearbeiten beenden" else "Bearbeiten (Text, Unterschrift …)") },
                        { editMode = !editMode; if (!editMode) { edit.pen = null; edit.pending = null; edit.selected = -1 }; close() })
                    if (origin == file) DropdownMenuItem({ Text("Seiten verwalten …") }, { close(); state.stack.add(Screen.PdfPages(file)) })
                    if (hasFormFields) DropdownMenuItem({ Text("Ausgefülltes Formular speichern") }, { close(); saveFormNow() })
                }
            }
        },
    ) { pad ->
        if (holder == null || pageCount == 0) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("PDF konnte nicht geöffnet werden", color = fg)
                    Button({ openExternally(ctx, origin) }, Modifier.padding(top = 12.dp)) { Text("Extern öffnen") }
                }
            }
        } else {
            if (indexOpen) PdfIndexDialog(ctx, file, bookmarks, pager.currentPage, { p -> indexOpen = false; vscope.launch { pager.scrollToPage(p) } }) { indexOpen = false }
            Box(Modifier.padding(pad).fillMaxSize()) {
                val accent = MaterialTheme.colorScheme.primary
                // the bar must stay visible on the page: if accent and page colour are too alike, use a dark or light bar instead
                val thumbColor = if (kotlin.math.abs(accent.luminance() - bg.luminance()) < 0.3f)
                    (if (bg.luminance() > 0.5f) Color(0xFF263238) else Color(0xFFEEEEEE)) else accent
                // fill of the page number / save button when the glass effect is off: opaque (the tint laid over the page colour)
                val glassSolid = fg.copy(alpha = 0.14f).compositeOver(bg)
                androidx.compose.runtime.CompositionLocalProvider(LocalFormStyle provides formStyle, LocalPdfNight provides night, LocalThumbColor provides thumbColor) {
                PagerScrollThumb(pager) {
                VerticalPager(pager, Modifier.fillMaxSize().underBar(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(top = LocalBarInset.current), key = { it }, userScrollEnabled = !(editMode && edit.pen != null)) { index ->
                      val pageHits = remember(hits, index) { hits.withIndex().filter { it.value.page == index } }
                      PdfZoomPage(holder, index, fit, isCurrent = pager.currentPage == index,
                          hits = pageHits, activeHit = hitIdx, form = if (hasFormFields) formValues else null, onFormEdit = { formDirty = true },
                          edit = edit, editMode = editMode) { docBg = it }
                  }
                }
                }
                if (hasFormFields || edit.items.isNotEmpty()) androidx.compose.runtime.CompositionLocalProvider(LocalFormStyle provides formStyle, LocalGlassBackdrop provides (LocalBarGlass.current ?: backdrop)) {
                    FormBar(formStyle, formDirty || edit.dirty, Modifier.align(Alignment.BottomEnd).padding(bottom = barLift), fg, glassSolid) { saveFormNow() }
                }
                if (editMode) PdfEditBar(edit, { editMode = false; edit.pen = null; edit.pending = null; edit.selected = -1 },
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp).onSizeChanged { editBarH = it.height })
                SearchPill(
                    searchOpen, query, { query = it; searched = false }, { runSearch() },
                    status = when { hits.isNotEmpty() -> "${hitIdx + 1}/${hits.size}"; searched -> "Keine Treffer"; else -> null },
                    statusError = hits.isEmpty() && searched, busy = searching, canNavigate = hits.isNotEmpty(),
                    onPrev = { goHit(hitIdx - 1) }, onNext = { goHit(hitIdx + 1) }, onClose = { closeSearch() },
                )
                if (pageCount > 1) androidx.compose.runtime.CompositionLocalProvider(LocalGlassBackdrop provides (LocalBarGlass.current ?: backdrop)) {
                    Surface(
                        // vertically centred on the save button (64dp square, 16dp from the edges); while editing both sit just above the edit bar
                        Modifier.align(Alignment.BottomCenter)
                            .padding(bottom = barLift + 48.dp - with(LocalDensity.current) { (pillH / 2).toDp() })
                            .onSizeChanged { pillH = it.height }
                            .glass(RoundedCornerShape(50), fg.copy(alpha = 0.16f), glassSolid, blur = true),
                        shape = RoundedCornerShape(50),
                        color = Color.Transparent,
                    ) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (pager.currentPage in bookmarks) androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Bookmark, null,
                                Modifier.size(16.dp).padding(end = 4.dp), tint = fg)
                            Text("${pager.currentPage + 1} / $pageCount", color = fg, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfZoomPage(holder: PdfHolder, index: Int, fitMode: PdfFit, isCurrent: Boolean,
                        hits: List<IndexedValue<PdfHit>>, activeHit: Int,
                        form: androidx.compose.runtime.snapshots.SnapshotStateMap<String, String>?, onFormEdit: () -> Unit,
                        edit: PdfEditState, editMode: Boolean, onBg: (Color) -> Unit) {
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
        if (sz == null) AppCircularProgress(Modifier.align(Alignment.Center))
        else PdfPageContent(holder, index, sz.width.toFloat(), sz.height.toFloat(), w, h, fitMode, isCurrent, hits, activeHit, form, onFormEdit, edit, editMode, onBg)
    }
}

@Composable
private fun PdfPageContent(
    holder: PdfHolder, index: Int, pw: Float, ph: Float, w: Float, h: Float,
    fitMode: PdfFit, isCurrent: Boolean, hits: List<IndexedValue<PdfHit>>, activeHit: Int,
    form: androidx.compose.runtime.snapshots.SnapshotStateMap<String, String>?, onFormEdit: () -> Unit,
    edit: PdfEditState, editMode: Boolean, onBg: (Color) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val widgets by produceState<List<FormWidget>>(emptyList(), index, form != null) {
        value = if (form == null) emptyList() else withContext(Dispatchers.IO) { holder.widgets(index, form) }
    }
    // px per PDF point at zoom 1: "Höhe" fills the screen height, "Ganze Seite" shows the whole page
    val fit = when (fitMode) { PdfFit.Height -> h / ph; PdfFit.Page -> min(w / pw, h / ph) }

    var scale by remember(fitMode) { mutableFloatStateOf(1f) }
    var offX by remember(fitMode) { mutableFloatStateOf(0f) }
    var offY by remember(fitMode) { mutableFloatStateOf(0f) }
    var tile by remember(fitMode) { mutableStateOf<PdfTile?>(null) }
    var annotated by remember(index) { mutableStateOf(false) }

    // base render: exactly the displayed pixel size at zoom 1 -> crisp text and lines without resampling
    val base by produceState<Bitmap?>(null, index, fitMode, w, h) {
        val bw = (pw * fit).toInt().coerceIn(1, 4096)
        val bh = (ph * fit).toInt().coerceIn(1, 4096)
        val b = withContext(Dispatchers.IO) {
            holder.mutex.withLock {
                val normal = runCatching {
                    holder.renderer.openPage(index).use { p ->
                        val out = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                        out.eraseColor(AColor.WHITE)
                        p.render(out, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        out
                    }
                }.getOrNull()
                // pages with annotations: PDFBox draws highlights / notes more faithfully, but if it loses the page content
                // (only the drawn-on parts remain) the system render is used instead
                val viaBox = if (holder.hasAnnots(index)) {
                    val sc = min(fit * 2.5f, 4096f / max(pw, ph))
                    holder.renderAnnotated(index, sc)
                } else null
                if (viaBox != null && (normal == null || inkRatio(viaBox) >= 0.6f * inkRatio(normal))) { annotated = true; return@withLock viaBox }
                annotated = false
                normal
            }
        }
        value = b
    }
    val selOn = LocalSettings.current?.selectText != false
    var selKey by remember(index) { mutableIntStateOf(0) }
    val textLines by produceState<List<TextLine>>(emptyList(), index, isCurrent, selOn, editMode) {
        value = if (!selOn || !isCurrent || editMode) emptyList() else withContext(Dispatchers.IO) {
            holder.mutex.withLock { holder.pageText(index) }?.let { pdfLines(it) } ?: emptyList()
        }
    }
    val qrOn = LocalSettings.current?.qrDetect != false
    val qr by produceState<String?>(null, base, isCurrent, qrOn) {
        val b = base
        value = if (b != null && isCurrent && qrOn) withContext(Dispatchers.Default) { scanQr(b) } else null
    }
    var qrClosed by remember(index) { mutableStateOf(false) }
    val capture = LocalPdfHandoffCapture.current
    // in the viewer: the page the quick window showed stands in until the real render is ready
    val handoff = remember(index) { if (capture) null else PdfHandoff.peek(holder.filePath, index) }
    LaunchedEffect(base, isCurrent) {
        val b = base
        if (b != null && isCurrent) {
            if (capture) PdfHandoff.put(holder.filePath, index, b) else PdfHandoff.clear()
            onBg(withContext(Dispatchers.Default) { edgeColor(b) })
        }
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
        if (scale <= 1.05f || annotated) { tile = null; return@LaunchedEffect }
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
    val hp = remember { Paint().apply { style = Paint.Style.FILL } }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(w, h, pw, ph, fit) {
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var multi = false; var lastUp = down.uptimeMillis; var lastPos = down.position
                    var held = false   // finger rests long enough: it belongs to the text selection, not to panning
                    var decided = false; var horizontal = false
                    var accX = 0f; var accY = 0f
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pressed = event.changes.count { it.pressed }
                        if (pressed >= 2) multi = true
                        event.changes.firstOrNull()?.let {
                            if (!held && !multi && it.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis &&
                                hypot(lastPos.x - down.position.x, lastPos.y - down.position.y) < slop) held = true
                            lastUp = it.uptimeMillis; lastPos = it.position
                        }
                        if (pressed >= 2) {
                            applyTransform(event.calculateZoom(), event.calculatePan(), event.calculateCentroid(useCurrent = true))
                            event.changes.forEach { it.consume() }
                            decided = true; horizontal = true
                        } else if (pressed == 1 && held && !editMode) {
                            // long press + drag: extends the text selection, the page stays where it is
                        } else if (pressed == 1 && editMode && edit.pen != null) {
                            // drawing with the pen / marker: the finger belongs to the drawing layer
                        } else if (pressed == 1) {
                            val pan = event.calculatePan()
                            if (scale > 1.01f) {
                                // zoomed in: one finger moves the page
                                if (pan != Offset.Zero) {
                                    applyTransform(1f, pan, Offset.Unspecified)
                                    event.changes.forEach { it.consume() }
                                }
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
                    // a short tap anywhere clears the text selection (the overlay is rebuilt)
                    if (!multi && lastUp - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis &&
                        hypot(lastPos.x - down.position.x, lastPos.y - down.position.y) < slop) selKey++
                }
            }
            .pointerInput(w, h, pw, ph, fit) {
                detectTapGestures(onDoubleTap = { p -> animateTo(if (scale > 1.05f) 1f else 3f, p) })
            },
    ) {
        if (base == null && handoff == null) AppCircularProgress(Modifier.align(Alignment.Center))
        val nightMode = LocalPdfNight.current
        val nightFilter = remember { android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix(floatArrayOf(
            -1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f))) }
        Canvas(Modifier.fillMaxSize()) {
            // set inside the draw block (and read from the composable's value) so toggling night mode redraws at once
            paint.colorFilter = if (nightMode) nightFilter else null
            val s = fit * scale
            val left = w / 2f + offX - pw * s / 2f
            val top = h / 2f + offY - ph * s / 2f
            drawIntoCanvas { c ->
                val nc = c.nativeCanvas
                (base ?: handoff)?.let { nc.drawBitmap(it, null, RectF(left, top, left + pw * s, top + ph * s), paint) }
                tile?.let { t ->
                    nc.drawBitmap(
                        t.bmp, null,
                        RectF(left + t.px0 * s, top + t.py0 * s, left + (t.px0 + t.wPts) * s, top + (t.py0 + t.hPts) * s),
                        paint,
                    )
                }
                for (hv in hits) {
                    hp.color = if (hv.index == activeHit) 0x99FF9800.toInt() else 0x66FFEB3B
                    for (r in hv.value.rects) nc.drawRect(
                        left + r.left * pw * s, top + r.top * ph * s, left + r.right * pw * s, top + r.bottom * ph * s, hp)
                }
            }
        }
        // only the words around the visible part are laid out (zoomed in that is a few dozen instead of the whole page)
        val visKey by remember { androidx.compose.runtime.derivedStateOf {
            val s = fit * scale; val dw = pw * s; val dh = ph * s
            val left = w / 2f + offX - dw / 2f; val top = h / 2f + offY - dh / 2f
            listOf(
                kotlin.math.floor((-left) / dw * 16f).toInt() - 1, kotlin.math.ceil((w - left) / dw * 16f).toInt() + 1,
                kotlin.math.floor((-top) / dh * 16f).toInt() - 1, kotlin.math.ceil((h - top) / dh * 16f).toInt() + 1,
            )
        } }
        val lineGroups = remember(textLines) { groupWords(textLines) }
        val shownGroups = remember(lineGroups, visKey) {
            lineGroups.filter { g ->
                g.maxOf { it.r } * 16f >= visKey[0] && g.minOf { it.l } * 16f <= visKey[1] &&
                    g.maxOf { it.b } * 16f >= visKey[2] && g.minOf { it.t } * 16f <= visKey[3]
            }
        }
        if (shownGroups.isNotEmpty()) androidx.compose.runtime.key(selKey) {
            PlacedTextOverlay(
                emptyList(),
                { w / 2f + offX - pw * fit * scale / 2f }, { h / 2f + offY - ph * fit * scale / 2f },
                pw * fit * scale, ph * fit * scale,
                lift = 0.32f,
                groups = shownGroups,
            )
        }
        qr?.let { if (!qrClosed) QrChip(it, Modifier.align(Alignment.BottomCenter)) { qrClosed = true } }
        if (widgets.isNotEmpty()) PdfFormOverlay(widgets, form!!, onFormEdit, pw, ph, fit, w, h, { scale }, { offX }, { offY })
        PdfEditOverlay(edit, index, editMode, pw, ph, fit, w, h, { scale }, { offX }, { offY })
        if (editMode) PdfEditInput(edit, index, pw, ph, fit, w, h, { scale }, { offX }, { offY })
    }
}
