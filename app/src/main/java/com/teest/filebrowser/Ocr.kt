package com.teest.filebrowser

import androidx.compose.ui.graphics.graphicsLayer
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.em
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** One line of text with its position on the page / picture (all values 0..1 of the width / height). */
class TextLine(val text: String, val l: Float, val t: Float, val r: Float, val b: Float, val eol: Boolean = false)

/** Reads the text of a picture with Google's on-device recognizer (comes with the Play services, so it adds no size to the app). */
suspend fun recognizeLines(bmp: Bitmap): List<TextLine> = suspendCancellableCoroutine { cont ->
    try {
        val w = bmp.width.toFloat(); val h = bmp.height.toFloat()
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            .process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { res ->
                val out = ArrayList<TextLine>()
                for (b in res.textBlocks) for (ln in b.lines) {
                    val els = ln.elements.filter { it.boundingBox != null && it.text.isNotBlank() }
                    els.forEachIndexed { i, el ->
                        val r = el.boundingBox!!
                        out.add(TextLine(el.text, r.left / w, r.top / h, r.right / w, r.bottom / h, i == els.lastIndex))
                    }
                }
                if (cont.isActive) cont.resume(out)
            }
            .addOnFailureListener { if (cont.isActive) cont.resume(emptyList()) }
    } catch (_: Throwable) { if (cont.isActive) cont.resume(emptyList()) }
}

/**
 * Splits the characters of a PDF page into words. Every word is placed on its own (justified text has uneven gaps, so one
 * block per line would put the selection in the wrong place).
 */
fun pdfLines(pt: PageText): List<TextLine> {
    val out = ArrayList<TextLine>()
    val sb = StringBuilder()
    var l = 0f; var t = 0f; var r = 0f; var b = 0f; var has = false
    fun flush() {
        if (has && sb.isNotEmpty()) out.add(TextLine(sb.toString(), l, t, r, b))
        sb.setLength(0); has = false
    }
    for (k in pt.text.indices) {
        val c = pt.rects.getOrNull(k)
        val ch = pt.text[k]
        if (c == null || ch.isWhitespace()) { flush(); continue }
        if (has && kotlin.math.abs((t + b) / 2 - (c[1] + c[3]) / 2) > (b - t) * 0.6f) flush()
        if (!has) { l = c[0]; t = c[1]; r = c[2]; b = c[3]; has = true }
        else { l = minOf(l, c[0]); r = maxOf(r, c[2]); t = minOf(t, c[1]); b = maxOf(b, c[3]) }
        sb.append(ch)
    }
    flush()
    // the last word of a line ends with a line break (so copied text keeps its lines)
    return out.mapIndexed { i, w ->
        val n = out.getOrNull(i + 1)
        val eol = n == null || kotlin.math.abs((w.t + w.b) / 2 - (n.t + n.b) / 2) > (w.b - w.t) * 0.6f
        if (eol) TextLine(w.text, w.l, w.t, w.r, w.b, true) else w
    }
}

/**
 * Invisible text laid exactly over a page or picture. Because it is real text inside a selection container, the normal
 * system selection (long press, handles, copy bar) works on it. The size is given in px.
 */
/**
 * The words of a page cut into visual lines. One text element per line (instead of one per word) is far lighter to measure and
 * lay out; the words keep their exact places through a letter spacing per word (see [TextOverlay]).
 */
fun groupWords(words: List<TextLine>): List<List<TextLine>> {
    val out = ArrayList<List<TextLine>>()
    var cur = ArrayList<TextLine>()
    for (w in words) {
        val p = cur.lastOrNull()
        if (p != null) {
            val lh = p.b - p.t
            // a new line after the end of a line, when the next word starts further left, or after a wide gap (columns)
            if (p.eol || w.l < p.r - lh * 0.5f || w.l - p.r > lh * 3f) { out.add(cur); cur = ArrayList() }
        }
        cur.add(w)
    }
    if (cur.isNotEmpty()) out.add(cur)
    return out
}

@Composable
fun TextOverlay(lines: List<TextLine>, wPx: Float, hPx: Float, lift: Float = 0.08f, groups: List<List<TextLine>>? = null) {
    if ((groups?.isEmpty() ?: lines.isEmpty()) || wPx <= 0f || hPx <= 0f) return
    val gs = groups ?: remember(lines) { groupWords(lines) }
    val d = LocalDensity.current
    val measurer = rememberTextMeasurer()
    // the width of a space at the reference size (100 px), measured once
    val spaceRef = remember {
        val st = TextStyle(fontSize = with(d) { 100f.toSp() })
        (measurer.measure("a a", st, softWrap = false, maxLines = 1).size.width - measurer.measure("aa", st, softWrap = false, maxLines = 1).size.width).toFloat()
    }
    // the usual blue of the system selection, not the app's accent colour
    val blue = androidx.compose.foundation.text.selection.TextSelectionColors(Color(0xFF2196F3), Color(0xFF2196F3).copy(alpha = 0.4f))
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.text.selection.LocalTextSelectionColors provides blue) {
    SelectionContainer(Modifier.size(with(d) { wPx.toDp() }, with(d) { hPx.toDp() })) {
        Box(Modifier.fillMaxSize()) {
            for (g in gs) androidx.compose.runtime.key(g.first()) { // keyed by its first word, so a selection survives lines coming and going
                val top = g.minOf { it.t }; val bottom = g.maxOf { it.b }
                val lh = (bottom - top) * hPx
                val ok = lh >= 2f && !lh.isNaN() && g.all { (it.r - it.l) * wPx >= 1f }
                if (ok) {
                    // each word's width at the reference size (measured once per line)
                    val refs = remember(g) {
                        g.map { measurer.measure(it.text, TextStyle(fontSize = with(d) { 100f.toSp() }), softWrap = false, maxLines = 1).size.width.toFloat() }
                    }
                    // one font size for the line (the median of what each word would need), then each word is stretched to its real
                    // width with a letter spacing, and the gaps between the words are matched the same way
                    val sizes = g.indices.map { i -> if (refs[i] > 0f) 100f * (g[i].r - g[i].l) * wPx / refs[i] else lh * 0.8f }.sorted()
                    val fs = sizes[sizes.size / 2].coerceIn(lh * 0.15f, lh * 3f)
                    // spacings in em: the text stays the same at every zoom (only the font size changes), so a selection survives zooming
                    val text = remember(g) {
                        androidx.compose.ui.text.buildAnnotatedString {
                            g.forEachIndexed { i, w ->
                                val wordW = (w.r - w.l) * wPx
                                val natural = refs[i] * fs / 100f
                                val ls = ((wordW - natural) / w.text.length).coerceIn(-fs * 0.5f, fs * 2f)
                                withStyle(androidx.compose.ui.text.SpanStyle(letterSpacing = (ls / fs).em)) { append(w.text) }
                                if (i < g.lastIndex) {
                                    val gap = (g[i + 1].l - w.r) * wPx
                                    val sp = (gap - spaceRef * fs / 100f).coerceIn(-fs, fs * 6f)
                                    withStyle(androidx.compose.ui.text.SpanStyle(letterSpacing = (sp / fs).em)) { append(" ") }
                                } else append(if (w.eol) "\n" else " ")
                            }
                        }
                    }
                    Text(
                        text,
                        style = TextStyle(color = Color.Transparent, fontSize = with(d) { fs.toSp() }, lineHeight = with(d) { lh.toSp() },
                            platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
                            lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center, androidx.compose.ui.text.style.LineHeightStyle.Trim.None)),
                        softWrap = false, maxLines = 1,
                        modifier = Modifier
                            .offset { IntOffset((g.first().l * wPx).toInt(), (top * hPx - lh * lift).toInt()) }
                            .wrapContentWidth(Alignment.Start, unbounded = true),
                    )
                }
            }
        }
    }
    }
}

/**
 * The overlay in real screen pixels: [left]/[top] is where the page or picture starts inside its container.
 * (A scaling graphicsLayer would move the system's selection handles to wrong places, so the size is really changed.)
 */
@Composable
fun PlacedTextOverlay(lines: List<TextLine>, left: () -> Float, top: () -> Float, wPx: Float, hPx: Float, extraScale: () -> Float = { 1f }, lift: Float = 0.08f, groups: List<List<TextLine>>? = null) {
    if ((groups?.isEmpty() ?: lines.isEmpty()) || wPx <= 0f || hPx <= 0f) return
    val d = LocalDensity.current
    Box(Modifier.fillMaxSize().wrapContentSize(Alignment.TopStart, unbounded = true).offset { IntOffset(left().toInt(), top().toInt()) }
        .graphicsLayer { val k = extraScale(); scaleX = k; scaleY = k; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f) }.size(with(d) { wPx.toDp() }, with(d) { hPx.toDp() })) {
        TextOverlay(lines, wPx, hPx, lift, groups)
    }
}
