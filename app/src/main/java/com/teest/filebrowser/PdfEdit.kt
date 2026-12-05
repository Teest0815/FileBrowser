package com.teest.filebrowser

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import java.io.File
import kotlin.math.max
import kotlin.math.min

/** Things the user places freely on a PDF page. Positions are fractions (0..1) of the page, origin top-left. */
enum class EditKind { Text, Stamp, Signature, Ink, Highlight }

class EditItem(val id: Int, val page: Int, val kind: EditKind) {
    var x by mutableFloatStateOf(0f)
    var y by mutableFloatStateOf(0f)
    var w by mutableFloatStateOf(0f)   // box kinds only (signature, pen, marker)
    var h by mutableFloatStateOf(0f)
    var text by mutableStateOf("")
    var color by mutableIntStateOf(0xFF000000.toInt())
    var size by mutableFloatStateOf(14f)   // pt: font size, or line width for strokes
    var bold by mutableStateOf(false)
    var strokes: List<List<Offset>> = emptyList()   // normalized (0..1) inside the item box

    val isBox get() = kind == EditKind.Signature || kind == EditKind.Ink || kind == EditKind.Highlight

    fun cloneFor(page: Int, id: Int) = EditItem(id, page, kind).also {
        it.w = w; it.h = h; it.text = text; it.color = color; it.size = size; it.bold = bold; it.strokes = strokes
    }
}

class PdfEditState {
    val items = mutableStateListOf<EditItem>()
    var selected by mutableIntStateOf(-1)
    var pending by mutableStateOf<EditItem?>(null)      // waits for a tap on the page
    var pen by mutableStateOf<EditKind?>(null)           // Ink / Highlight drawing mode
    var dirty by mutableStateOf(false)
    var color by mutableIntStateOf(0xFF000000.toInt())
    var nextId = 1
    fun item(id: Int) = items.firstOrNull { it.id == id }
}

val EDIT_COLORS = listOf(0xFF000000, 0xFF1565C0, 0xFFC62828, 0xFF2E7D32, 0xFFF9A825, 0xFFFFFFFF).map { it.toInt() }
private val STAMPS = listOf("GENEHMIGT", "ABGELEHNT", "GEPRÜFT", "ENTWURF", "VERTRAULICH", "KOPIE", "ERLEDIGT", "WICHTIG")

// ───────── saved signature ─────────

class Signature(val strokes: List<List<Offset>>, val aspect: Float)

object SigStore {
    fun load(ctx: Context): Signature? = runCatching {
        val p = ctx.getSharedPreferences("pdfsig", Context.MODE_PRIVATE)
        val raw = p.getString("s", null) ?: return null
        val strokes = raw.split("|").filter { it.isNotBlank() }.map { st ->
            st.split(";").filter { it.isNotBlank() }.map { pt -> pt.split(",").let { Offset(it[0].toFloat(), it[1].toFloat()) } }
        }
        Signature(strokes, p.getFloat("a", 2.5f))
    }.getOrNull()

    fun save(ctx: Context, s: Signature) {
        val raw = s.strokes.joinToString("|") { st -> st.joinToString(";") { "${it.x},${it.y}" } }
        ctx.getSharedPreferences("pdfsig", Context.MODE_PRIVATE).edit().putString("s", raw).putFloat("a", s.aspect).apply()
    }
}

// ───────── dialogs ─────────

@Composable
private fun SignatureDialog(initial: Signature?, onDone: (Signature) -> Unit, onDismiss: () -> Unit) {
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var cur by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var boxSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize(1, 1)) }
    var loaded by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Unterschrift") },
        text = {
            Column {
                Text(if (initial != null && strokes.isEmpty() && !loaded) "Gespeicherte Unterschrift – oder neu zeichnen:" else "Mit dem Finger unterschreiben:",
                    style = MaterialTheme.typography.bodySmall)
                Box(
                    Modifier.padding(top = 8.dp).fillMaxWidth().height(170.dp)
                        .background(Color.White, RoundedCornerShape(12.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { loaded = true; cur = listOf(it) },
                                onDragEnd = { if (cur.isNotEmpty()) strokes.add(cur); cur = emptyList() },
                                onDragCancel = { if (cur.isNotEmpty()) strokes.add(cur); cur = emptyList() },
                            ) { ch, _ -> ch.consume(); cur = cur + ch.position }
                        },
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        boxSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt())
                        val st = Stroke(5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        fun draw(pts: List<Offset>) {
                            if (pts.size == 1) drawCircle(Color.Black, 2.5f, pts[0])
                            else drawPath(Path().apply { pts.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }, Color.Black, style = st)
                        }
                        if (initial != null && !loaded && strokes.isEmpty()) {
                            val pad = 24f
                            val w = size.width - 2 * pad; val h = w / initial.aspect.coerceAtLeast(0.2f)
                            val sc = min(1f, (size.height - 2 * pad) / h)
                            val ww = w * sc; val hh = h * sc
                            val ox = (size.width - ww) / 2; val oy = (size.height - hh) / 2
                            initial.strokes.forEach { s -> draw(s.map { Offset(ox + it.x * ww, oy + it.y * hh) }) }
                        }
                        strokes.forEach { draw(it) }
                        if (cur.isNotEmpty()) draw(cur)
                    }
                }
            }
        },
        confirmButton = {
            TextButton({
                val use = initial != null && strokes.isEmpty() && !loaded
                if (use) onDone(initial!!)
                else {
                    val all = strokes.flatten()
                    if (all.isEmpty()) { onDismiss(); return@TextButton }
                    val minX = all.minOf { it.x }; val maxX = all.maxOf { it.x }
                    val minY = all.minOf { it.y }; val maxY = all.maxOf { it.y }
                    val bw = max(maxX - minX, 1f); val bh = max(maxY - minY, 1f)
                    onDone(Signature(strokes.map { s -> s.map { Offset((it.x - minX) / bw, (it.y - minY) / bh) } }, bw / bh))
                }
            }) { Text("Setzen") }
        },
        dismissButton = {
            Row {
                TextButton({ strokes.clear(); cur = emptyList(); loaded = true }) { Text("Löschen") }
                TextButton(onDismiss) { Text("Abbrechen") }
            }
        },
    )
}

@Composable
private fun TextDialog(title: String, initial: String, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var t by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) },
        text = { OutlinedTextField(t, { t = it }, Modifier.fillMaxWidth(), minLines = 1, maxLines = 5) },
        confirmButton = { TextButton({ if (t.isNotBlank()) onDone(t) else onDismiss() }) { Text("OK") } },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } },
    )
}

@Composable
private fun StampDialog(onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var custom by remember { mutableStateOf("") }
    val today = remember { java.text.SimpleDateFormat("dd.MM.yyyy", java.util.Locale.GERMANY).format(java.util.Date()) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Stempel") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                (STAMPS + today).chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { s -> FilledTonalButton({ onPick(s) }, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 4.dp)) { Text(s, maxLines = 1, style = MaterialTheme.typography.labelMedium) } }
                    }
                }
                OutlinedTextField(custom, { custom = it }, Modifier.fillMaxWidth(), label = { Text("Eigener Text") }, singleLine = true)
            }
        },
        confirmButton = { TextButton({ if (custom.isNotBlank()) onPick(custom) }, enabled = custom.isNotBlank()) { Text("Eigenen setzen") } },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } },
    )
}

// ───────── tool bar ─────────

@Composable
fun PdfEditBar(st: PdfEditState, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var dlg by remember { mutableStateOf<String?>(null) }   // "text", "sig", "stamp", "edit"
    val sel = st.item(st.selected)

    fun template(kind: EditKind) = EditItem(0, 0, kind).also { it.color = st.color }

    when (dlg) {
        "text" -> TextDialog("Text", "", { t -> st.pen = null; st.pending = template(EditKind.Text).also { it.text = t; it.size = 14f }; dlg = null }, { dlg = null })
        "edit" -> sel?.let { s -> TextDialog("Text ändern", s.text, { t -> s.text = t; st.dirty = true; dlg = null }, { dlg = null }) }
        "stamp" -> StampDialog({ t ->
            st.pen = null
            st.pending = template(EditKind.Stamp).also { it.text = t; it.size = 18f; it.bold = true; if (it.color == 0xFF000000.toInt() || it.color == 0xFFFFFFFF.toInt()) it.color = 0xFFC62828.toInt() }
            dlg = null
        }, { dlg = null })
        "sig" -> SignatureDialog(SigStore.load(ctx), { sg ->
            SigStore.save(ctx, sg); st.pen = null
            st.pending = template(EditKind.Signature).also { it.strokes = sg.strokes; it.w = 0.3f; it.h = 0.3f / sg.aspect.coerceIn(0.5f, 12f); it.size = 2.2f }
            dlg = null
        }, { dlg = null })
    }

    Surface(modifier.padding(horizontal = 10.dp), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceVariant, shadowElevation = 8.dp) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (st.pending != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Tippe auf die Seite, um es zu platzieren", Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium)
                TextButton({ st.pending = null }) { Text("Abbrechen") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                @Composable fun tool(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, on: Boolean = false, click: () -> Unit) =
                    FilterChip(on, click, { Text(label) }, leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) })
                tool("Text", Icons.Filled.TextFields) { dlg = "text" }
                tool("Unterschrift", Icons.Filled.Draw) { dlg = "sig" }
                tool("Stempel", Icons.Filled.Approval) { dlg = "stamp" }
                tool("Stift", Icons.Filled.Create, st.pen == EditKind.Ink) {
                    st.pending = null; st.pen = if (st.pen == EditKind.Ink) null else EditKind.Ink
                    if (st.color == 0xFFF9A825.toInt() || st.color == 0xFFFFFFFF.toInt()) st.color = 0xFF000000.toInt()
                }
                tool("Marker", Icons.Filled.Highlight, st.pen == EditKind.Highlight) {
                    st.pending = null; st.pen = if (st.pen == EditKind.Highlight) null else EditKind.Highlight
                    if (st.pen != null) st.color = 0xFFF9A825.toInt()
                }
                IconButton(onClose) { Icon(Icons.Filled.Close, "Bearbeiten beenden") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                val cur = sel?.color ?: st.color
                EDIT_COLORS.forEach { c ->
                    Box(Modifier.size(28.dp).background(Color(c), CircleShape)
                        .border(if (c == cur) 3.dp else 1.dp, if (c == cur) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
                        .clickable { st.color = c; sel?.let { it.color = c; st.dirty = true } })
                }
                if (sel != null) {
                    VerticalDivider(Modifier.height(24.dp))
                    TextButton({
                        if (sel.isBox) { val cx = sel.x + sel.w / 2; val cy = sel.y + sel.h / 2; sel.w *= 0.88f; sel.h *= 0.88f; sel.x = cx - sel.w / 2; sel.y = cy - sel.h / 2 }
                        else sel.size = max(5f, sel.size - 2f)
                        st.dirty = true
                    }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("A−") }
                    TextButton({
                        if (sel.isBox) { val cx = sel.x + sel.w / 2; val cy = sel.y + sel.h / 2; sel.w *= 1.14f; sel.h *= 1.14f; sel.x = cx - sel.w / 2; sel.y = cy - sel.h / 2 }
                        else sel.size = min(120f, sel.size + 2f)
                        st.dirty = true
                    }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("A+") }
                    if (sel.kind == EditKind.Text || sel.kind == EditKind.Stamp) {
                        IconButton({ dlg = "edit" }) { Icon(Icons.Filled.Edit, "Text ändern") }
                    }
                    if (sel.kind == EditKind.Text) FilterChip(sel.bold, { sel.bold = !sel.bold; st.dirty = true }, { Text("F") })
                    IconButton({ st.items.remove(sel); st.selected = -1; st.dirty = true }) { Icon(Icons.Filled.Delete, "Löschen") }
                }
            }
        }
    }
}

// ───────── on the page ─────────

@Composable
private fun EditItemView(st: PdfEditState, it: EditItem, fit: Float, pw: Float, ph: Float, interactive: Boolean) {
    val dens = LocalDensity.current
    val selected = interactive && st.selected == it.id
    val px = it.size * fit
    var m = Modifier.then(if (selected) Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary) else Modifier)
    if (interactive) m = m
        .pointerInput(it.id) { detectTapGestures { _ -> st.selected = it.id } }
        .pointerInput(it.id) {
            detectDragGestures(onDragStart = { _ -> st.selected = it.id }) { ch, d ->
                ch.consume()
                it.x = (it.x + d.x / (pw * fit)).coerceIn(-0.2f, 1.1f); it.y = (it.y + d.y / (ph * fit)).coerceIn(-0.2f, 1.1f)
                st.dirty = true
            }
        }
    when (it.kind) {
        EditKind.Text -> Text(it.text, m, color = Color(it.color), softWrap = false,
            style = TextStyle(fontSize = with(dens) { px.toSp() }, lineHeight = with(dens) { (px * 1.2f).toSp() },
                fontWeight = if (it.bold) FontWeight.Bold else FontWeight.Normal))
        EditKind.Stamp -> Box(
            m.border(with(dens) { (px * 0.12f).toDp() }, Color(it.color), RoundedCornerShape(with(dens) { (px * 0.2f).toDp() }))
                .padding(horizontal = with(dens) { (px * 0.5f).toDp() }, vertical = with(dens) { (px * 0.3f).toDp() }),
        ) { Text(it.text.uppercase(), color = Color(it.color), softWrap = false, fontWeight = FontWeight.Bold, style = TextStyle(fontSize = with(dens) { px.toSp() }, lineHeight = with(dens) { (px * 1.2f).toSp() })) }
        else -> Canvas(m.fillMaxSize()) {
            val col = Color(it.color).let { c -> if (it.kind == EditKind.Highlight) c.copy(alpha = 0.35f) else c }
            val stroke = Stroke(px, cap = StrokeCap.Round, join = StrokeJoin.Round)
            it.strokes.forEach { s ->
                val pts = s.map { p -> Offset(p.x * size.width, p.y * size.height) }
                if (pts.size == 1) drawCircle(col, px / 2f, pts[0])
                else drawPath(Path().apply { pts.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }, col, style = stroke)
            }
        }
    }
}

@Composable
fun PdfEditOverlay(
    st: PdfEditState, page: Int, interactive: Boolean, pw: Float, ph: Float, fit: Float, w: Float, h: Float,
    scale: () -> Float, offX: () -> Float, offY: () -> Float,
) {
    val items = st.items.filter { it.page == page }
    if (items.isEmpty()) return
    Layout(
        content = { items.forEach { key(it.id) { EditItemView(st, it, fit, pw, ph, interactive) } } },
        modifier = Modifier.fillMaxSize(),
    ) { ms, c ->
        val pls = ms.mapIndexed { i, m ->
            val it = items[i]
            if (it.isBox) m.measure(Constraints.fixed(max(1, (it.w * pw * fit).toInt()), max(1, (it.h * ph * fit).toInt())))
            else m.measure(Constraints())
        }
        layout(c.maxWidth, c.maxHeight) {
            val s = scale()
            val left = w / 2f + offX() - pw * fit * s / 2f
            val top = h / 2f + offY() - ph * fit * s / 2f
            for (i in pls.indices) {
                val it = items[i]
                pls[i].placeWithLayer((left + it.x * pw * fit * s).toInt(), (top + it.y * ph * fit * s).toInt()) {
                    scaleX = s; scaleY = s; transformOrigin = TransformOrigin(0f, 0f)
                }
            }
        }
    }
}

/** Catches the tap that places a pending item, and the strokes of the pen / marker. */
@Composable
fun PdfEditInput(
    st: PdfEditState, page: Int, pw: Float, ph: Float, fit: Float, w: Float, h: Float,
    scale: () -> Float, offX: () -> Float, offY: () -> Float,
) {
    fun toNorm(p: Offset): Offset {
        val s = fit * scale()
        val left = w / 2f + offX() - pw * s / 2f
        val top = h / 2f + offY() - ph * s / 2f
        return Offset((p.x - left) / (pw * s), (p.y - top) / (ph * s))
    }
    if (st.pending != null) {
        Box(Modifier.fillMaxSize().pointerInput(page) {
            detectTapGestures { p ->
                val t = st.pending ?: return@detectTapGestures
                val n = toNorm(p)
                if (n.x !in 0f..1f || n.y !in 0f..1f) return@detectTapGestures
                val item = t.cloneFor(page, st.nextId++)
                if (item.isBox) { item.x = n.x - item.w / 2; item.y = n.y - item.h / 2 } else { item.x = n.x; item.y = n.y }
                st.items.add(item); st.selected = item.id; st.pending = null; st.dirty = true
            }
        })
    }
    val pen = st.pen
    if (pen != null) {
        var cur by remember { mutableStateOf<List<Offset>>(emptyList()) }
        val width = if (pen == EditKind.Highlight) 14f else 2.5f
        Box(Modifier.fillMaxSize().pointerInput(pen, page) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                down.consume()
                val pts = mutableListOf(down.position)
                cur = pts.toList()
                while (true) {
                    val ev = awaitPointerEvent()
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) break
                    pts.add(ch.position); ch.consume(); cur = pts.toList()
                }
                cur = emptyList()
                val n = pts.map { toNorm(it) }
                if (n.isEmpty()) return@awaitEachGesture
                val padX = width / 2f / pw; val padY = width / 2f / ph
                val minX = n.minOf { it.x }; val maxX = n.maxOf { it.x }
                val minY = n.minOf { it.y }; val maxY = n.maxOf { it.y }
                val bx = minX - padX; val by = minY - padY
                val bw = max(maxX - minX + 2 * padX, 2 * padX); val bh = max(maxY - minY + 2 * padY, 2 * padY)
                val item = EditItem(st.nextId++, page, pen)
                item.x = bx; item.y = by; item.w = bw; item.h = bh; item.color = st.color; item.size = width
                item.strokes = listOf(n.map { Offset((it.x - bx) / bw, (it.y - by) / bh) })
                st.items.add(item); st.selected = -1; st.dirty = true
            }
        }) {
            Canvas(Modifier.fillMaxSize()) {
                if (cur.size > 1) {
                    val col = Color(st.color).let { c -> if (pen == EditKind.Highlight) c.copy(alpha = 0.35f) else c }
                    drawPath(Path().apply { cur.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }, col,
                        style = Stroke(width * fit * scale(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
        }
    }
}

// ───────── writing into the PDF ─────────

private fun cleanFor(font: PDType1Font, s: String): String = buildString {
    for (ch in s) { if (ch == '\n') append(ch) else try { font.encode(ch.toString()); append(ch) } catch (_: Throwable) { append('?') } }
}

fun drawEditItems(doc: PDDocument, items: List<EditItem>) {
    for ((pageIdx, list) in items.groupBy { it.page }) {
        if (pageIdx >= doc.numberOfPages) continue
        val page = doc.getPage(pageIdx)
        if (page.rotation % 360 != 0) continue
        val cb = page.cropBox
        PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
            for (it in list) {
                val r = ((it.color shr 16) and 0xFF) / 255f; val g = ((it.color shr 8) and 0xFF) / 255f; val b = (it.color and 0xFF) / 255f
                val left = cb.lowerLeftX + it.x * cb.width
                val top = cb.upperRightY - it.y * cb.height
                when (it.kind) {
                    EditKind.Text, EditKind.Stamp -> {
                        val stamp = it.kind == EditKind.Stamp
                        val font = if (it.bold || stamp) PDType1Font.HELVETICA_BOLD else PDType1Font.HELVETICA
                        val text = cleanFor(font, if (stamp) it.text.uppercase() else it.text)
                        val lines = text.split("\n")
                        val lead = it.size * 1.2f
                        var ox = left; var oy = top
                        if (stamp) {
                            val padH = it.size * 0.5f; val padV = it.size * 0.3f
                            val tw = lines.maxOf { l -> font.getStringWidth(l) / 1000f * it.size }
                            val bw = tw + 2 * padH; val bh = lead * lines.size + 2 * padV
                            cs.setStrokingColor(r, g, b); cs.setLineWidth(it.size * 0.12f)
                            cs.addRect(left, top - bh, bw, bh); cs.stroke()
                            ox = left + padH; oy = top - padV
                        }
                        cs.beginText(); cs.setFont(font, it.size); cs.setNonStrokingColor(r, g, b)
                        cs.newLineAtOffset(ox, oy - it.size)
                        lines.forEachIndexed { i, l -> if (i > 0) cs.newLineAtOffset(0f, -lead); cs.showText(l) }
                        cs.endText()
                    }
                    else -> {
                        val bw = it.w * cb.width; val bh = it.h * cb.height
                        cs.saveGraphicsState()
                        if (it.kind == EditKind.Highlight) cs.setGraphicsStateParameters(PDExtendedGraphicsState().apply { strokingAlphaConstant = 0.35f; nonStrokingAlphaConstant = 0.35f })
                        cs.setStrokingColor(r, g, b); cs.setNonStrokingColor(r, g, b)
                        cs.setLineWidth(it.size); cs.setLineCapStyle(1); cs.setLineJoinStyle(1)
                        for (s in it.strokes) {
                            if (s.isEmpty()) continue
                            cs.moveTo(left + s[0].x * bw, top - s[0].y * bh)
                            if (s.size == 1) cs.lineTo(left + s[0].x * bw + 0.01f, top - s[0].y * bh)
                            for (i in 1 until s.size) cs.lineTo(left + s[i].x * bw, top - s[i].y * bh)
                            cs.stroke()
                        }
                        cs.restoreGraphicsState()
                    }
                }
            }
        }
    }
}

/** Loads the file fresh, applies the filled-in form and the placed items, and writes a copy. */
fun savePdfEdits(
    ctx: Context, file: File, out: File, values: Map<String, String>, sizes: Map<String, Float>, fonts: Map<String, Int>,
    bold: Map<String, Boolean>, italic: Map<String, Boolean>, items: List<EditItem>,
): Boolean = try {
    com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(ctx.applicationContext)
    val doc = PDDocument.load(file)
    try { saveFormCopy(doc, values, out, sizes, fonts, bold, italic) { drawEditItems(it, items) } } finally { runCatching { doc.close() } }
} catch (_: Throwable) { false }
