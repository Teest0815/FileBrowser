package com.teest.filebrowser

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** One line of text with its position on the page / picture (all values 0..1 of the width / height). */
class TextLine(val text: String, val l: Float, val t: Float, val r: Float, val b: Float)

/** Reads the text of a picture with Google's on-device recognizer (comes with the Play services, so it adds no size to the app). */
suspend fun recognizeLines(bmp: Bitmap): List<TextLine> = suspendCancellableCoroutine { cont ->
    try {
        val w = bmp.width.toFloat(); val h = bmp.height.toFloat()
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            .process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { res ->
                val out = ArrayList<TextLine>()
                for (b in res.textBlocks) for (ln in b.lines) {
                    val r = ln.boundingBox ?: continue
                    if (ln.text.isNotBlank()) out.add(TextLine(ln.text, r.left / w, r.top / h, r.right / w, r.bottom / h))
                }
                if (cont.isActive) cont.resume(out)
            }
            .addOnFailureListener { if (cont.isActive) cont.resume(emptyList()) }
    } catch (_: Throwable) { if (cont.isActive) cont.resume(emptyList()) }
}

/** Splits the characters of a PDF page into lines. */
fun pdfLines(pt: PageText): List<TextLine> {
    val out = ArrayList<TextLine>()
    val sb = StringBuilder()
    var l = 0f; var t = 0f; var r = 0f; var b = 0f; var has = false
    fun flush() {
        val s = sb.toString().trim()
        if (has && s.isNotEmpty()) out.add(TextLine(s, l, t, r, b))
        sb.setLength(0); has = false
    }
    for (k in pt.text.indices) {
        val c = pt.rects.getOrNull(k)
        if (c == null) { if (sb.isNotEmpty()) sb.append(' '); continue }
        if (has && kotlin.math.abs((t + b) / 2 - (c[1] + c[3]) / 2) > (b - t) * 0.6f) flush()
        if (!has) { l = c[0]; t = c[1]; r = c[2]; b = c[3]; has = true }
        else { l = minOf(l, c[0]); r = maxOf(r, c[2]); t = minOf(t, c[1]); b = maxOf(b, c[3]) }
        sb.append(pt.text[k])
    }
    flush()
    return out
}

/**
 * Invisible text laid exactly over a page or picture. Because it is real text inside a selection container, the normal
 * system selection (long press, handles, copy bar) works on it. The size is given in px.
 */
@Composable
fun TextOverlay(lines: List<TextLine>, wPx: Float, hPx: Float) {
    if (lines.isEmpty() || wPx <= 0f || hPx <= 0f) return
    val d = LocalDensity.current
    val measurer = rememberTextMeasurer()
    SelectionContainer(Modifier.size(with(d) { wPx.toDp() }, with(d) { hPx.toDp() })) {
        Box(Modifier.fillMaxSize()) {
            for (ln in lines) {
                val lw = (ln.r - ln.l) * wPx
                val lh = ((ln.b - ln.t) * hPx).coerceAtLeast(4f)
                val fs = lh * 0.8f
                val style = remember(ln, wPx, hPx) {
                    TextStyle(color = Color.Transparent, fontSize = with(d) { fs.toSp() }, lineHeight = with(d) { lh.toSp() })
                }
                val natural = remember(ln, wPx, hPx) {
                    measurer.measure(ln.text, style, softWrap = false, maxLines = 1).size.width.toFloat()
                }
                Text(
                    ln.text, style = style, softWrap = false, maxLines = 1,
                    modifier = Modifier
                        .offset { IntOffset((ln.l * wPx).toInt(), (ln.t * hPx).toInt()) }
                        .wrapContentWidth(Alignment.Start, unbounded = true)
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(0f, 0f)
                            scaleX = if (natural > 0f) lw / natural else 1f
                        },
                )
            }
        }
    }
}
