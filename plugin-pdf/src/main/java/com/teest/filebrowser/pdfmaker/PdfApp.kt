package com.teest.filebrowser.pdfmaker

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Density
import com.teest.filebrowser.kit.Kit
import com.teest.filebrowser.kit.KitBackHandler
import com.teest.filebrowser.kit.KitScreen
import com.teest.filebrowser.pluginapi.PathCallback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val EXT = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif")

/** Survives leaving the screen (e.g. while picking a folder). */
private object Pd {
    var doc by mutableStateOf<Doc?>(null)
    var focus by mutableStateOf<Blk?>(null)          // block the toolbar works on
    var focusKey by mutableStateOf<Long?>(null)      // block that should get the keyboard
    val undo = ArrayList<String>()
    val redo = ArrayList<String>()
    var undoRev by mutableIntStateOf(0)
    var zoom by mutableFloatStateOf(1f)
    var imgFolder by mutableStateOf<File?>(null)
    var rev by mutableIntStateOf(0)
}

@Composable
fun PdfApp() {
    val d = Pd.doc
    if (d == null) Home() else Editor(d)
}

// ───────────────────────── Home ─────────────────────────
@Composable
private fun Home() {
    var rev by remember { mutableIntStateOf(0) }
    val list = remember(rev, Pd.rev) { Store.list() }
    var del by remember { mutableStateOf<String?>(null) }
    KitScreen("PDF-Ersteller") {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Button({ Pd.doc = Store.newDoc() }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Add, null); Spacer(Modifier.width(8.dp)); Text("Neues Dokument")
                }
                if (list.isEmpty()) Text(
                    "Schreibe Texte mit Überschriften, füge Tabellen, Bilder und Trennlinien hinzu und erstelle daraus ein PDF. Dokumente werden gespeichert und lassen sich später weiter bearbeiten.",
                    Modifier.padding(top = 20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                )
            }
            items(list, key = { it.first }) { (id, title, time) ->
                Card(Modifier.fillMaxWidth().clickable { Pd.doc = Store.load(id) }) {
                    Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Description, null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f).padding(start = 14.dp)) {
                            Text(title.ifBlank { "Ohne Titel" }, maxLines = 1, style = MaterialTheme.typography.titleMedium)
                            Text(java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(time)),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton({ del = id }) { Icon(Icons.Filled.Delete, "Löschen") }
                    }
                }
            }
        }
    }
    del?.let { id ->
        AlertDialog(
            onDismissRequest = { del = null }, title = { Text("Dokument löschen?") },
            text = { Text("Das gespeicherte Dokument wird entfernt. Bereits erstellte PDFs bleiben erhalten.") },
            confirmButton = { TextButton({ Store.delete(id); del = null; rev++ }) { Text("Löschen") } },
            dismissButton = { TextButton({ del = null }) { Text("Abbrechen") } },
        )
    }
}

// ───────────────────────── Editor ─────────────────────────
private fun close(d: Doc) { Store.save(d); Pd.doc = null; Pd.focus = null; Pd.rev++ }

private fun pickImageFolder() {
    Kit.host.pickFolder(Pd.imgFolder?.path, object : PathCallback {
        override fun onPath(path: String) { Pd.imgFolder = File(path) }
    })
}

private val COLORS = listOf(0xFF000000, 0xFF616161, 0xFFD32F2F, 0xFFE64A19, 0xFFF9A825, 0xFF388E3C, 0xFF00897B, 0xFF1976D2, 0xFF512DA8, 0xFFC2185B, 0xFF795548, 0xFFFFFFFF).map { it.toInt() }
private val PAPER_BLUE = Color(0xFF1976D2)

// ---- text editing: keeps one style per character while the text changes ----

private fun curStyle(b: Blk): CS {
    val s = b.tfv.selection
    return if (!s.collapsed) b.cs.getOrNull(s.min) ?: b.base
    else b.typing ?: b.cs.getOrNull(s.min - 1) ?: b.cs.getOrNull(s.min) ?: b.base
}

/** Applies a change of look to the selected characters, or to what is typed next when nothing is selected. */
private fun applyStyle(b: Blk, f: (CS) -> CS) {
    val s = b.tfv.selection
    if (!s.collapsed) b.cs = b.cs.mapIndexed { i, c -> if (i >= s.min && i < s.max) f(c) else c }
    else { val n = f(curStyle(b)); b.typing = n; if (b.text.isEmpty()) b.base = n }
}

private fun applyAll(b: Blk, f: (CS) -> CS) { b.cs = b.cs.map(f); b.base = f(b.base); b.typing = null }

private fun onEdit(doc: Doc, b: Blk, nv: TextFieldValue) {
    val old = b.tfv.text; val nt = nv.text
    if (nt == old) {
        if (nv.selection != b.tfv.selection) b.typing = null
        b.tfv = nv; return
    }
    val m = minOf(old.length, nt.length)
    var p = 0; while (p < m && old[p] == nt[p]) p++
    var s = 0; while (s < m - p && old[old.length - 1 - s] == nt[nt.length - 1 - s]) s++
    val ins = nt.length - p - s
    val st = b.typing ?: b.cs.getOrNull(p - 1) ?: b.cs.getOrNull(p) ?: b.base
    val cs = b.cs.subList(0, p) + List(ins) { st } + b.cs.subList(old.length - s, old.length)
    if (nt.isEmpty()) b.base = st
    if (ins == 0) b.typing = null
    if (!nt.contains('\n') || cs.size != nt.length) {
        b.tfv = nv; b.cs = if (cs.size == nt.length) cs else List(nt.length) { st }; return
    }
    // Enter: the text is split into paragraphs
    val parts = ArrayList<Pair<String, List<CS>>>()
    var from = 0
    for (k in 0..nt.length) if (k == nt.length || nt[k] == '\n') { parts.add(nt.substring(from, k) to cs.subList(from, k)); from = k + 1 }
    b.tfv = TextFieldValue(parts[0].first, TextRange(parts[0].first.length)); b.cs = parts[0].second
    var at = doc.blocks.indexOf(b) + 1
    var last: Blk = b
    for (k in 1 until parts.size) {
        val nb = Blk("text").apply {
            align = b.align; list = b.list
            this.base = parts[k].second.firstOrNull() ?: st
            tfv = TextFieldValue(parts[k].first, TextRange(0)); this.cs = parts[k].second
        }
        doc.blocks.add(at++, nb); last = nb
    }
    Pd.focus = last; Pd.focusKey = last.key
}

/** Backspace at the start of a paragraph: remove the list marker, or join it with the paragraph before. */
private fun backAtStart(doc: Doc, b: Blk): Boolean {
    val s = b.tfv.selection
    if (!s.collapsed || s.start != 0) return false
    if (b.list != 0) { b.list = 0; return true }
    val i = doc.blocks.indexOf(b)
    if (i <= 0) return false
    val prev = doc.blocks[i - 1]
    if (prev.kind != "text") { if (b.text.isEmpty()) { doc.blocks.removeAt(i); Pd.focus = prev }; return true }
    val pos = prev.text.length
    prev.cs = prev.cs + b.cs
    prev.tfv = TextFieldValue(prev.text + b.text, TextRange(pos))
    doc.blocks.removeAt(i)
    Pd.focus = prev; Pd.focusKey = prev.key
    return true
}

private fun insertBlocks(doc: Doc, vararg nb: Blk) {
    val f = Pd.focus
    var at = (if (f != null) doc.blocks.indexOf(f) else -1).let { if (it < 0) doc.blocks.size else it + 1 }
    nb.forEach { doc.blocks.add(at++, it) }
    if (at >= doc.blocks.size) doc.blocks.add(Blk("text"))
    Pd.focus = nb.last()
}

// ---- screen ----

@Composable
private fun Editor(doc: Doc) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var pickImages by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var setup by remember { mutableStateOf(false) }
    var exportMenu by remember { mutableStateOf(false) }
    KitBackHandler { close(doc) }
    LaunchedEffect(doc) { while (true) { delay(3000); Store.save(doc) } }
    // undo history: a snapshot whenever the document has changed (checked twice a second)
    var last by remember(doc) { mutableStateOf(doc.toJson().toString()) }
    LaunchedEffect(doc) {
        Pd.undo.clear(); Pd.redo.clear()
        while (true) {
            delay(500)
            val now = doc.toJson().toString()
            if (now != last) { Pd.undo.add(last); if (Pd.undo.size > 60) Pd.undo.removeAt(0); Pd.redo.clear(); last = now; Pd.undoRev++ }
        }
    }
    fun restore(json: String) {
        val o = org.json.JSONObject(json)
        val a = o.getJSONArray("blocks")
        doc.title = o.optString("title", doc.title); doc.pageNumbers = o.optBoolean("pn", true)
        doc.margin = o.optInt("m", 50); doc.landscape = o.optBoolean("ls"); doc.header = o.optString("hd"); doc.footer = o.optString("ft")
        doc.blocks.clear(); for (i in 0 until a.length()) doc.blocks.add(Blk.fromJson(a.getJSONObject(i)))
        if (doc.blocks.isEmpty()) doc.blocks.add(Blk("text"))
        Pd.focus = null; last = json; Pd.undoRev++
    }
    val onUndo = { if (Pd.undo.isNotEmpty()) { val cur = doc.toJson().toString(); val p = Pd.undo.removeAt(Pd.undo.lastIndex); Pd.redo.add(cur); restore(p) } }
    val onRedo = { if (Pd.redo.isNotEmpty()) { val cur = doc.toJson().toString(); val p = Pd.redo.removeAt(Pd.redo.lastIndex); Pd.undo.add(cur); restore(p) } }
    DisposableEffect(doc) { onDispose { Store.save(doc) } }

    fun export(docx: Boolean) {
        Store.save(doc)
        busy = true
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS).also { it.mkdirs() }
                    val base = doc.title.trim().ifBlank { "Dokument" }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                    val ext = if (docx) "docx" else "pdf"
                    var f = File(dir, "$base.$ext"); var n = 2
                    while (f.exists()) { f = File(dir, "$base ($n).$ext"); n++ }
                    if (docx) renderDocx(doc, f) else renderPdf(doc, f)
                    f
                }
            }
            busy = false
            res.onSuccess { Kit.host.toast("Gespeichert in Downloads: ${it.name}"); Kit.host.openFile(it.path) }
                .onFailure { Kit.host.toast("Fehler: ${it.message}") }
        }
    }

    KitScreen(doc.title.ifBlank { "Dokument" }, onBack = { close(doc) }, actions = {
        IconButton({ rename = true }) { Icon(Icons.Filled.Edit, "Dateiname") }
        IconButton({ setup = true }) { Icon(Icons.Filled.Tune, "Seite einrichten") }
        if (busy) CircularProgressIndicator(Modifier.padding(end = 12.dp, start = 8.dp).size(22.dp), strokeWidth = 2.dp)
        else Box {
            FilledTonalButton({ exportMenu = true }, contentPadding = PaddingValues(start = 14.dp, end = 8.dp)) {
                Icon(Icons.Filled.PictureAsPdf, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Export"); Icon(Icons.Filled.ArrowDropDown, null)
            }
            DropdownMenu(exportMenu, { exportMenu = false }) {
                DropdownMenuItem({ Text("Als PDF speichern") }, { exportMenu = false; export(false) }, leadingIcon = { Icon(Icons.Filled.PictureAsPdf, null) })
                DropdownMenuItem({ Text("Als Word-Datei (.docx)") }, { exportMenu = false; export(true) }, leadingIcon = { Icon(Icons.Filled.Description, null) })
            }
        }
        Spacer(Modifier.width(8.dp))
    }) {
        Column(Modifier.fillMaxSize()) {
            Toolbar(doc, onImages = { pickImages = true }, onUndo = onUndo, onRedo = onRedo)
            val d = LocalDensity.current
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().background(Color(0xFF8A8E99))) {
                val base = constraints.maxWidth - with(d) { 16.dp.toPx() }
                val paper = base * Pd.zoom
                val sc = paper / doc.pageW                   // pixels per pt: the page on screen is as wide as the PDF page
                val m = with(d) { (doc.margin * sc).toDp() }
                val pageDp = with(d) { paper.toDp() }
                val list: @Composable () -> Unit = {
                    LazyColumn(Modifier.width(pageDp).fillMaxHeight()) {
                        item(key = "top") {
                            Box(Modifier.fillMaxWidth().height(m.coerceAtLeast(with(d) { (28 * sc).toDp() })).background(Color.White).padding(horizontal = m), contentAlignment = Alignment.BottomCenter) {
                                MarginField(doc.header, { doc.header = it }, "Kopfzeile", TextAlign.Center, sc, d)
                            }
                        }
                        items(doc.blocks, key = { it.key }) { b ->
                            val idx = doc.blocks.indexOf(b)
                            var num = 0
                            if (b.kind == "text" && b.list == 2) { var k = idx; while (k >= 0 && doc.blocks[k].kind == "text" && doc.blocks[k].list == 2) { num++; k-- } }
                            PaperBlock(doc, b, num, sc, d, Modifier.fillMaxWidth().background(Color.White).padding(horizontal = m))
                        }
                        item(key = "bottom") {
                            Box(Modifier.fillMaxWidth().height(m.coerceAtLeast(with(d) { (34 * sc).toDp() })).background(Color.White).clickable {
                                val last = doc.blocks.lastOrNull()
                                if (last == null || last.kind != "text" || last.text.isNotEmpty()) doc.blocks.add(Blk("text"))
                                Pd.focus = doc.blocks.last(); Pd.focusKey = doc.blocks.last().key
                            }.padding(horizontal = m), contentAlignment = Alignment.TopCenter) {
                                MarginField(doc.footer, { doc.footer = it }, "Fußzeile", TextAlign.Start, sc, d)
                            }
                        }
                        item(key = "gap") { Spacer(Modifier.height(24.dp)) }
                    }
                }
                if (Pd.zoom <= 1f) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { list() }
                else Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) { list() }
            }
            // status bar: words and zoom
            Surface(tonalElevation = 3.dp) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    val words = doc.blocks.sumOf { b -> if (b.kind == "text") b.text.trim().split(Regex("\\s+")).count { it.isNotEmpty() } else 0 }
                    val chars = doc.blocks.sumOf { b -> if (b.kind == "text") b.text.length else 0 }
                    Text("$words Wörter · $chars Zeichen", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    IconButton({ Pd.zoom = (Pd.zoom - 0.25f).coerceAtLeast(0.5f) }, Modifier.size(36.dp)) { Icon(Icons.Filled.Remove, "Verkleinern", Modifier.size(18.dp)) }
                    Text("${(Pd.zoom * 100).toInt()} %", Modifier.widthIn(min = 44.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
                    IconButton({ Pd.zoom = (Pd.zoom + 0.25f).coerceAtMost(2.5f) }, Modifier.size(36.dp)) { Icon(Icons.Filled.Add, "Vergrößern", Modifier.size(18.dp)) }
                }
            }
        }
    }
    if (setup) PageSetup(doc) { setup = false }
    if (rename) {
        var t by remember { mutableStateOf(doc.title) }
        AlertDialog(
            onDismissRequest = { rename = false }, title = { Text("Dateiname") },
            text = { OutlinedTextField(t, { t = it }, singleLine = true, suffix = { Text(".pdf") }) },
            confirmButton = { TextButton({ doc.title = t; rename = false }) { Text("OK") } },
            dismissButton = { TextButton({ rename = false }) { Text("Abbrechen") } },
        )
    }
    if (pickImages) ImagePicker({ pickImages = false }) { files ->
        pickImages = false
        insertBlocks(doc, *files.map { f -> Blk("image").apply { path = f.path } }.toTypedArray())
    }
}

// ---- toolbar ----

@Composable
private fun TBtn(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, active: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    // active: very light version of the accent colour with a black symbol; otherwise the normal text colour
    val cs = MaterialTheme.colorScheme
    val light = androidx.compose.ui.graphics.lerp(cs.primary, Color.White, 0.82f)
    IconButton(onClick, Modifier.size(40.dp), enabled = enabled, colors = IconButtonDefaults.iconButtonColors(
        containerColor = if (active) light else Color.Transparent,
        contentColor = if (active) Color.Black else cs.onSurface, disabledContentColor = cs.onSurface.copy(alpha = 0.38f))) {
        Icon(icon, desc, Modifier.size(22.dp))
    }
}

@Composable
private fun Toolbar(doc: Doc, onImages: () -> Unit, onUndo: () -> Unit, onRedo: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    var fontMenu by remember { mutableStateOf(false) }
    var styleMenu by remember { mutableStateOf(false) }
    var colorDlg by remember { mutableStateOf(false) }
    val f = Pd.focus?.takeIf { it in doc.blocks }
    val isText = f != null && f.kind == "text"
    val cur = if (isText) curStyle(f!!) else CS()
    Surface(tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(tab == 0, { tab = 0 }, { Text("Start") })
                FilterChip(tab == 1, { tab = 1 }, { Text("Einfügen") })
                Spacer(Modifier.weight(1f))
                val rev = Pd.undoRev
                TBtn(Icons.AutoMirrored.Filled.Undo, "Rückgängig", enabled = rev >= 0 && Pd.undo.isNotEmpty()) { onUndo() }
                TBtn(Icons.AutoMirrored.Filled.Redo, "Wiederholen", enabled = rev >= 0 && Pd.redo.isNotEmpty()) { onRedo() }
                val i = if (f != null) doc.blocks.indexOf(f) else -1
                TBtn(Icons.Filled.ArrowUpward, "Nach oben", enabled = f != null && i > 0) { doc.blocks.removeAt(i); doc.blocks.add(i - 1, f!!) }
                TBtn(Icons.Filled.ArrowDownward, "Nach unten", enabled = f != null && i < doc.blocks.lastIndex) { doc.blocks.removeAt(i); doc.blocks.add(i + 1, f!!) }
                TBtn(Icons.Filled.Delete, "Block löschen", enabled = f != null) {
                    doc.blocks.removeAt(i); if (doc.blocks.isEmpty()) doc.blocks.add(Blk("text")); Pd.focus = null
                }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                if (tab == 0) {
                    Box {
                        TextButton({ styleMenu = true }, enabled = isText) { Text("Format"); Icon(Icons.Filled.ArrowDropDown, null) }
                        DropdownMenu(styleMenu, { styleMenu = false }) {
                            listOf("Normal" to Triple(12, false, 0), "Titel" to Triple(26, true, 1), "Überschrift 1" to Triple(18, true, 0), "Überschrift 2" to Triple(14, true, 0)).forEach { (n, v) ->
                                DropdownMenuItem({ Text(n) }, { styleMenu = false; f?.let { b -> applyAll(b) { c -> c.copy(size = v.first, bold = v.second) }; if (v.third == 1) b.align = 1 } })
                            }
                        }
                    }
                    Box {
                        TextButton({ fontMenu = true }, enabled = isText) { Text(listOf("Sans", "Serif", "Mono")[cur.font]); Icon(Icons.Filled.ArrowDropDown, null) }
                        DropdownMenu(fontMenu, { fontMenu = false }) {
                            listOf("Sans", "Serif", "Mono").forEachIndexed { k, n -> DropdownMenuItem({ Text(n) }, { fontMenu = false; f?.let { b -> applyStyle(b) { c -> c.copy(font = k) } } }) }
                        }
                    }
                    TBtn(Icons.Filled.Remove, "Kleiner", enabled = isText) { f?.let { b -> applyStyle(b) { c -> c.copy(size = (c.size - 1).coerceAtLeast(6)) } } }
                    Text("${cur.size}", Modifier.widthIn(min = 24.dp), textAlign = TextAlign.Center)
                    TBtn(Icons.Filled.Add, "Größer", enabled = isText) { f?.let { b -> applyStyle(b) { c -> c.copy(size = (c.size + 1).coerceAtMost(96)) } } }
                    TBtn(Icons.Filled.FormatBold, "Fett", cur.bold, isText) { f?.let { b -> applyStyle(b) { c -> c.copy(bold = !cur.bold) } } }
                    TBtn(Icons.Filled.FormatItalic, "Kursiv", cur.italic, isText) { f?.let { b -> applyStyle(b) { c -> c.copy(italic = !cur.italic) } } }
                    TBtn(Icons.Filled.FormatUnderlined, "Unterstrichen", cur.underline, isText) { f?.let { b -> applyStyle(b) { c -> c.copy(underline = !cur.underline) } } }
                    TBtn(Icons.Filled.StrikethroughS, "Durchgestrichen", cur.strike, isText) { f?.let { b -> applyStyle(b) { c -> c.copy(strike = !cur.strike) } } }
                    IconButton({ colorDlg = true }, Modifier.size(40.dp), enabled = isText) {
                        Box(Modifier.size(22.dp).clip(CircleShape).background(Color(cur.color)).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
                    }
                    val al = f?.align ?: 0
                    val canBlock = f != null && f.kind != "break" && f.kind != "table" && f.kind != "line"
                    TBtn(Icons.Filled.FormatAlignLeft, "Links", canBlock && al == 0, canBlock) { f?.align = 0 }
                    TBtn(Icons.Filled.FormatAlignCenter, "Zentriert", canBlock && al == 1, canBlock) { f?.align = 1 }
                    TBtn(Icons.Filled.FormatAlignRight, "Rechts", canBlock && al == 2, canBlock) { f?.align = 2 }
                    TBtn(Icons.Filled.FormatListBulleted, "Aufzählung", isText && f!!.list == 1, isText) { f?.let { it.list = if (it.list == 1) 0 else 1 } }
                    TBtn(Icons.Filled.FormatListNumbered, "Nummerierung", isText && f!!.list == 2, isText) { f?.let { it.list = if (it.list == 2) 0 else 2 } }
                } else {
                    AssistChip({ insertBlocks(doc, Blk("table")) }, { Text("Tabelle") }, leadingIcon = { Icon(Icons.Filled.TableChart, null, Modifier.size(18.dp)) })
                    AssistChip(onImages, { Text("Bilder") }, leadingIcon = { Icon(Icons.Filled.Image, null, Modifier.size(18.dp)) })
                    AssistChip({ insertBlocks(doc, Blk("line")) }, { Text("Linie") }, leadingIcon = { Icon(Icons.Filled.HorizontalRule, null, Modifier.size(18.dp)) })
                    AssistChip({ insertBlocks(doc, Blk("break")) }, { Text("Seitenumbruch") }, leadingIcon = { Icon(Icons.Filled.InsertPageBreak, null, Modifier.size(18.dp)) })
                    FilterChip(doc.pageNumbers, { doc.pageNumbers = !doc.pageNumbers }, { Text("Seitenzahlen") })
                }
            }
            if (f != null && f.kind == "table") TableTools(f)
            if (f != null && f.kind == "image") Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Breite ${(f.pct * 100).toInt()} %", style = MaterialTheme.typography.bodySmall)
                Slider(f.pct, { f.pct = it }, Modifier.weight(1f).padding(horizontal = 8.dp), valueRange = 0.2f..1f)
                FilterChip(f.wrap, { f.wrap = !f.wrap }, { Text("Text umfließen") })
            }
        }
    }
    if (colorDlg && f != null) AlertDialog(
        onDismissRequest = { colorDlg = false }, title = { Text("Textfarbe") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                COLORS.chunked(6).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { c ->
                            Box(Modifier.size(38.dp).clip(CircleShape).background(Color(c)).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                .clickable { applyStyle(f) { s -> s.copy(color = c) }; colorDlg = false })
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ colorDlg = false }) { Text("Schließen") } },
    )
}

@Composable
private fun TableTools(b: Blk) {
    val rows = b.rows
    val cols = rows.maxOfOrNull { it.size } ?: 1
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        AssistChip({ b.rows = rows + listOf(List(cols) { "" }) }, { Text("+ Zeile") })
        AssistChip({ if (rows.size > 1) b.rows = rows.dropLast(1) }, { Text("− Zeile") })
        AssistChip({ b.rows = rows.map { it + "" } }, { Text("+ Spalte") })
        AssistChip({ if (cols > 1) b.rows = rows.map { it.take(cols - 1) } }, { Text("− Spalte") })
        FilterChip(b.header, { b.header = !b.header }, { Text("Kopfzeile") })
    }
}

// ---- the page ----

private fun rich(text: String, cs: List<CS>, sc: Float, d: Density): AnnotatedString {
    if (cs.size != text.length) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        var i = 0
        while (i < cs.size) {
            var j = i; while (j < cs.size && cs[j] == cs[i]) j++
            val c = cs[i]
            addStyle(SpanStyle(
                fontSize = with(d) { (c.size * sc).toSp() },
                fontWeight = if (c.bold) FontWeight.Bold else FontWeight.Normal,
                fontStyle = if (c.italic) FontStyle.Italic else FontStyle.Normal,
                fontFamily = when (c.font) { 1 -> FontFamily.Serif; 2 -> FontFamily.Monospace; else -> FontFamily.SansSerif },
                color = Color(c.color),
                textDecoration = TextDecoration.combine(listOfNotNull(
                    if (c.underline) TextDecoration.Underline else null, if (c.strike) TextDecoration.LineThrough else null)),
            ), i, j)
            i = j
        }
    }
}

@Composable
private fun PaperBlock(doc: Doc, b: Blk, num: Int, sc: Float, d: Density, modifier: Modifier) {
    val selected = Pd.focus === b
    val frame = if (selected && b.kind != "text") Modifier.border(BorderStroke(1.5.dp, PAPER_BLUE)) else Modifier
    CompositionLocalProvider(LocalContentColor provides Color.Black) {
        Box(modifier) {
            when (b.kind) {
                "text" -> ParagraphField(doc, b, num, sc, d)
                "line" -> Box(Modifier.fillMaxWidth().then(frame).clickable { Pd.focus = b }.padding(vertical = 8.dp)) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Color.LightGray))
                }
                "break" -> Box(Modifier.fillMaxWidth().then(frame).clickable { Pd.focus = b }.padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                    Text("— Seitenumbruch —", color = Color.Gray, fontSize = with(d) { (10 * sc).toSp() })
                }
                "image" -> Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = when (b.align) { 1 -> Alignment.Center; 2 -> Alignment.CenterEnd; else -> Alignment.CenterStart }) {
                    AsyncImage(File(b.path), null, Kit.imageLoader, Modifier.fillMaxWidth(b.pct).then(frame).clickable { Pd.focus = b }, contentScale = ContentScale.FillWidth)
                }
                "table" -> Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).then(frame)) {
                    val cols = b.rows.maxOfOrNull { it.size } ?: 1
                    b.rows.forEachIndexed { r, row ->
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                            for (c in 0 until cols) {
                                val head = b.header && r == 0
                                BasicTextField(
                                    row.getOrElse(c) { "" },
                                    { v -> b.rows = b.rows.mapIndexed { ri, rw -> if (ri != r) rw else rw.mapIndexed { ci, x -> if (ci == c) v else x } } },
                                    Modifier.weight(1f).fillMaxHeight().background(if (head) Color(0xFFE6E8EE) else Color.White)
                                        .border(0.7.dp, Color.Gray).padding(with(d) { (5 * sc).toDp() })
                                        .onFocusChanged { if (it.isFocused) Pd.focus = b },
                                    textStyle = TextStyle(fontSize = with(d) { (11 * sc).toSp() }, fontWeight = if (head) FontWeight.Bold else FontWeight.Normal, color = Color.Black),
                                    cursorBrush = SolidColor(PAPER_BLUE),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ParagraphField(doc: Doc, b: Blk, num: Int, sc: Float, d: Density) {
    val fr = remember { FocusRequester() }
    LaunchedEffect(Pd.focusKey) {
        if (Pd.focusKey == b.key) { runCatching { fr.requestFocus() }; Pd.focusKey = null }
    }
    val vt = remember(b.cs, sc) { VisualTransformation { t -> TransformedText(rich(t.text, b.cs, sc, d), OffsetMapping.Identity) } }
    val size = with(d) { (b.base.size * sc).toSp() }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        if (b.list != 0) Text(if (b.list == 1) "•" else "$num.", Modifier.width(with(d) { (22 * sc).toDp() }), fontSize = size, color = Color.Black)
        BasicTextField(
            b.tfv, { onEdit(doc, b, it) },
            Modifier.weight(1f).focusRequester(fr).onFocusChanged { if (it.isFocused) Pd.focus = b }
                .onPreviewKeyEvent { e -> e.type == KeyEventType.KeyDown && e.key == Key.Backspace && backAtStart(doc, b) },
            textStyle = TextStyle(fontSize = size, color = Color.Black, textAlign = when (b.align) { 1 -> TextAlign.Center; 2 -> TextAlign.End; else -> TextAlign.Start }),
            cursorBrush = SolidColor(PAPER_BLUE), visualTransformation = vt,
        )
    }
}

@Composable
private fun MarginField(value: String, onChange: (String) -> Unit, hint: String, align: TextAlign, sc: Float, d: Density) {
    BasicTextField(
        value, onChange, Modifier.fillMaxWidth(),
        textStyle = TextStyle(fontSize = with(d) { (9 * sc).toSp() }, color = Color.Gray, textAlign = align),
        cursorBrush = SolidColor(PAPER_BLUE), singleLine = true,
        decorationBox = { inner ->
            Box(contentAlignment = when (align) { TextAlign.Center -> Alignment.Center; else -> Alignment.CenterStart }) {
                if (value.isEmpty()) Text(hint, color = Color(0xFFBDBDBD), fontSize = with(d) { (9 * sc).toSp() }, modifier = Modifier.fillMaxWidth(), textAlign = align)
                inner()
            }
        },
    )
}

@Composable
private fun PageSetup(doc: Doc, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose, title = { Text("Seite einrichten") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Ausrichtung", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!doc.landscape, { doc.landscape = false }, { Text("Hochformat") })
                    FilterChip(doc.landscape, { doc.landscape = true }, { Text("Querformat") })
                }
                Text("Seitenränder", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(25 to "Schmal", 50 to "Normal", 70 to "Breit").forEach { (v, n) -> FilterChip(doc.margin == v, { doc.margin = v }, { Text(n) }) }
                }
                OutlinedTextField(doc.header, { doc.header = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Kopfzeile") })
                OutlinedTextField(doc.footer, { doc.footer = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Fußzeile") })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(doc.pageNumbers, { doc.pageNumbers = it }); Spacer(Modifier.width(10.dp)); Text("Seitenzahlen")
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Fertig") } },
    )
}

// ───────────────────────── Image picker ─────────────────────────
@Composable
private fun ImagePicker(onDismiss: () -> Unit, onDone: (List<File>) -> Unit) {
    val root = android.os.Environment.getExternalStorageDirectory()
    val folder = Pd.imgFolder ?: File(root, "DCIM/Camera").takeIf { it.isDirectory } ?: File(root, "Pictures").takeIf { it.isDirectory } ?: root
    val images = remember(folder) {
        folder.listFiles()?.filter { it.isFile && it.extension.lowercase() in EXT }?.sortedByDescending { it.lastModified() }.orEmpty()
    }
    val picked = remember(folder) { mutableStateListOf<File>() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Bilder wählen") },
        text = {
            Column {
                TextButton({ pickImageFolder() }) { Icon(Icons.Filled.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text(folder.name.ifBlank { "Speicher" }) }
                if (images.isEmpty()) Text("Keine Bilder in diesem Ordner.", Modifier.padding(16.dp))
                else LazyVerticalGrid(GridCells.Fixed(3), Modifier.height(320.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(images, key = { it.path }) { f ->
                        val idx = picked.indexOf(f)
                        Box(Modifier.aspectRatio(1f).clip(MaterialTheme.shapes.small).clickable { if (idx >= 0) picked.remove(f) else picked.add(f) }) {
                            AsyncImage(f, null, Kit.imageLoader, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            if (idx >= 0) {
                                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)))
                                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(22.dp)) {
                                    Box(contentAlignment = Alignment.Center) { Text("${idx + 1}", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelSmall) }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ onDone(picked.toList()) }, enabled = picked.isNotEmpty()) { Text(if (picked.isEmpty()) "Hinzufügen" else "${picked.size} hinzufügen") } },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } },
    )
}
