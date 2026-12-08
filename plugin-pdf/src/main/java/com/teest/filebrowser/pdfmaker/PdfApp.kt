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
private fun close(d: Doc) { Store.save(d); Pd.doc = null; Pd.rev++ }

private fun pickImageFolder() {
    Kit.host.pickFolder(Pd.imgFolder?.path, object : PathCallback {
        override fun onPath(path: String) { Pd.imgFolder = File(path) }
    })
}

@Composable
private fun Editor(doc: Doc) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var pickImages by remember { mutableStateOf(false) }
    KitBackHandler { close(doc) }
    LaunchedEffect(doc) { while (true) { delay(3000); Store.save(doc) } }
    DisposableEffect(doc) { onDispose { Store.save(doc) } }

    fun export() {
        Store.save(doc)
        busy = true
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS).also { it.mkdirs() }
                    val base = doc.title.trim().ifBlank { "Dokument" }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                    var f = File(dir, "$base.pdf"); var n = 2
                    while (f.exists()) { f = File(dir, "$base ($n).pdf"); n++ }
                    renderPdf(doc, f); f
                }
            }
            busy = false
            res.onSuccess { Kit.host.toast("Gespeichert in Downloads: ${it.name}"); Kit.host.openFile(it.path) }
                .onFailure { Kit.host.toast("Fehler: ${it.message}") }
        }
    }

    KitScreen(doc.title.ifBlank { "Dokument" }, onBack = { close(doc) }, actions = {
        if (busy) CircularProgressIndicator(Modifier.padding(end = 12.dp).size(22.dp), strokeWidth = 2.dp)
        else FilledTonalButton({ export() }, contentPadding = PaddingValues(horizontal = 14.dp)) {
            Icon(Icons.Filled.PictureAsPdf, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("PDF")
        }
        Spacer(Modifier.width(8.dp))
    }) {
        Column(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    OutlinedTextField(doc.title, { doc.title = it }, Modifier.fillMaxWidth(), label = { Text("Dateiname") }, singleLine = true)
                    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Switch(doc.pageNumbers, { doc.pageNumbers = it }); Spacer(Modifier.width(10.dp)); Text("Seitenzahlen")
                    }
                }
                items(doc.blocks, key = { it.key }) { b ->
                    val i = doc.blocks.indexOf(b)
                    BlockCard(b, i == 0, i == doc.blocks.lastIndex,
                        up = { if (i > 0) { doc.blocks.removeAt(i); doc.blocks.add(i - 1, b) } },
                        down = { if (i < doc.blocks.lastIndex) { doc.blocks.removeAt(i); doc.blocks.add(i + 1, b) } },
                        remove = { doc.blocks.remove(b) })
                }
                item { Spacer(Modifier.height(8.dp)) }
            }
            Surface(tonalElevation = 3.dp) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip({ doc.blocks.add(Blk("text").apply { style = 1 }) }, { Text("Überschrift") }, leadingIcon = { Icon(Icons.Filled.Title, null, Modifier.size(18.dp)) })
                    AssistChip({ doc.blocks.add(Blk("text")) }, { Text("Text") }, leadingIcon = { Icon(Icons.Filled.TextFields, null, Modifier.size(18.dp)) })
                    AssistChip({ doc.blocks.add(Blk("table")) }, { Text("Tabelle") }, leadingIcon = { Icon(Icons.Filled.TableChart, null, Modifier.size(18.dp)) })
                    AssistChip({ pickImages = true }, { Text("Bilder") }, leadingIcon = { Icon(Icons.Filled.Image, null, Modifier.size(18.dp)) })
                    AssistChip({ doc.blocks.add(Blk("line")) }, { Text("Linie") }, leadingIcon = { Icon(Icons.Filled.HorizontalRule, null, Modifier.size(18.dp)) })
                    AssistChip({ doc.blocks.add(Blk("break")) }, { Text("Seitenumbruch") }, leadingIcon = { Icon(Icons.Filled.InsertPageBreak, null, Modifier.size(18.dp)) })
                }
            }
        }
    }
    if (pickImages) ImagePicker({ pickImages = false }) { files ->
        pickImages = false
        files.forEach { f -> doc.blocks.add(Blk("image").apply { path = f.path }) }
    }
}

@Composable
private fun AlignButtons(b: Blk) {
    Row {
        listOf(Icons.Filled.FormatAlignLeft, Icons.Filled.FormatAlignCenter, Icons.Filled.FormatAlignRight).forEachIndexed { i, ic ->
            IconButton({ b.align = i }, Modifier.size(40.dp)) {
                Icon(ic, null, tint = if (b.align == i) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun BlockCard(b: Blk, first: Boolean, last: Boolean, up: () -> Unit, down: () -> Unit, remove: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when (b.kind) { "text" -> when (b.style) { 0 -> "Titel"; 1 -> "Überschrift"; else -> "Text" }; "table" -> "Tabelle"; "image" -> "Bild"; "line" -> "Trennlinie"; else -> "Seitenumbruch" },
                    Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                )
                IconButton(up, Modifier.size(40.dp), enabled = !first) { Icon(Icons.Filled.ArrowUpward, "Nach oben") }
                IconButton(down, Modifier.size(40.dp), enabled = !last) { Icon(Icons.Filled.ArrowDownward, "Nach unten") }
                IconButton(remove, Modifier.size(40.dp)) { Icon(Icons.Filled.Delete, "Entfernen") }
            }
            Column(Modifier.padding(end = 8.dp)) {
                when (b.kind) {
                    "text" -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(b.style == 0, { b.style = 0 }, { Text("Titel") })
                                FilterChip(b.style == 1, { b.style = 1 }, { Text("Überschrift") })
                                FilterChip(b.style == 2, { b.style = 2 }, { Text("Text") })
                                FilterChip(b.bold, { b.bold = !b.bold }, { Icon(Icons.Filled.FormatBold, "Fett", Modifier.size(18.dp)) })
                                FilterChip(b.italic, { b.italic = !b.italic }, { Icon(Icons.Filled.FormatItalic, "Kursiv", Modifier.size(18.dp)) })
                            }
                        }
                        AlignButtons(b)
                        OutlinedTextField(b.text, { b.text = it }, Modifier.fillMaxWidth(), placeholder = { Text("Text eingeben …") })
                    }
                    "table" -> TableEditor(b)
                    "image" -> {
                        AsyncImage(File(b.path), null, Kit.imageLoader, Modifier.fillMaxWidth().height(150.dp).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceVariant), contentScale = ContentScale.Fit)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Breite ${(b.pct * 100).toInt()} %", style = MaterialTheme.typography.bodySmall)
                            Slider(b.pct, { b.pct = it }, Modifier.weight(1f).padding(horizontal = 8.dp), valueRange = 0.2f..1f)
                            AlignButtons(b)
                        }
                    }
                    else -> {}
                }
            }
        }
    }
}

@Composable
private fun TableEditor(b: Blk) {
    val rows = b.rows
    val cols = rows.maxOfOrNull { it.size } ?: 1
    fun set(r: Int, c: Int, v: String) {
        b.rows = rows.mapIndexed { ri, row -> if (ri != r) row else row.mapIndexed { ci, x -> if (ci == c) v else x } }
    }
    rows.forEachIndexed { r, row ->
        Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (c in 0 until cols) OutlinedTextField(
                row.getOrElse(c) { "" }, { set(r, c, it) }, Modifier.weight(1f),
                textStyle = MaterialTheme.typography.bodySmall.copy(fontWeight = if (b.header && r == 0) androidx.compose.ui.text.font.FontWeight.Bold else null),
            )
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        AssistChip({ b.rows = rows + listOf(List(cols) { "" }) }, { Text("+ Zeile") })
        AssistChip({ if (rows.size > 1) b.rows = rows.dropLast(1) }, { Text("− Zeile") })
        AssistChip({ b.rows = rows.map { it + "" } }, { Text("+ Spalte") })
        AssistChip({ if (cols > 1) b.rows = rows.map { it.take(cols - 1) } }, { Text("− Spalte") })
        FilterChip(b.header, { b.header = !b.header }, { Text("Kopfzeile") })
    }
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
