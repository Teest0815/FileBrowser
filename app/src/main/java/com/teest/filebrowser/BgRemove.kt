package com.teest.filebrowser

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Result of the background analysis: which pixels are background and which separate objects the rest consists of. */
class BgAnalysis(
    val w: Int, val h: Int, val px: IntArray, val removed: BooleanArray,
    val label: IntArray, val count: Int, val thr: Int, val br: Int, val bg: Int, val bb: Int,
) {
    fun dist2(c: Int): Int {
        val dr = ((c shr 16) and 255) - br; val dg = ((c shr 8) and 255) - bg; val db = (c and 255) - bb
        return dr * dr + dg * dg + db * db
    }
}

/**
 * Finds a background of roughly uniform colour: starting from the image border, every connected pixel whose colour is
 * within [tol] (RGB distance) of the dominant border colour is background. What is left is split into separate objects
 * (connected areas) so single objects can be kept or dropped.
 */
fun analyzeBackground(src: Bitmap, tol: Int): BgAnalysis {
    val w = src.width; val h = src.height
    val px = IntArray(w * h)
    src.getPixels(px, 0, w, 0, 0, w, h)
    val bins = HashMap<Int, IntArray>() // 16-level colour bin -> [count, sumR, sumG, sumB]
    fun addBorder(i: Int) {
        val c = px[i]; val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
        val e = bins.getOrPut((r shr 4 shl 8) or (g shr 4 shl 4) or (b shr 4)) { IntArray(4) }
        e[0]++; e[1] += r; e[2] += g; e[3] += b
    }
    for (x in 0 until w) { addBorder(x); addBorder((h - 1) * w + x) }
    for (y in 0 until h) { addBorder(y * w); addBorder(y * w + w - 1) }
    val top = bins.values.maxByOrNull { it[0] }!!
    val br = top[1] / top[0]; val bg = top[2] / top[0]; val bb = top[3] / top[0]
    val thr = tol * tol
    fun dist2(c: Int): Int {
        val dr = ((c shr 16) and 255) - br; val dg = ((c shr 8) and 255) - bg; val db = (c and 255) - bb
        return dr * dr + dg * dg + db * db
    }
    val removed = BooleanArray(w * h)
    val queue = IntArray(w * h)
    var qh = 0; var qt = 0
    fun seed(i: Int) { if (!removed[i] && dist2(px[i]) <= thr) { removed[i] = true; queue[qt++] = i } }
    for (x in 0 until w) { seed(x); seed((h - 1) * w + x) }
    for (y in 0 until h) { seed(y * w); seed(y * w + w - 1) }
    while (qh < qt) {
        val i = queue[qh++]
        val x = i % w; val y = i / w
        if (x > 0) seed(i - 1)
        if (x < w - 1) seed(i + 1)
        if (y > 0) seed(i - w)
        if (y < h - 1) seed(i + w)
    }
    // label the remaining pixels: every connected area is one object
    val label = IntArray(w * h) { -1 }
    var count = 0
    for (start in 0 until w * h) {
        if (removed[start] || label[start] != -1) continue
        qh = 0; qt = 0
        label[start] = count; queue[qt++] = start
        while (qh < qt) {
            val i = queue[qh++]
            val x = i % w; val y = i / w
            if (x > 0 && !removed[i - 1] && label[i - 1] == -1) { label[i - 1] = count; queue[qt++] = i - 1 }
            if (x < w - 1 && !removed[i + 1] && label[i + 1] == -1) { label[i + 1] = count; queue[qt++] = i + 1 }
            if (y > 0 && !removed[i - w] && label[i - w] == -1) { label[i - w] = count; queue[qt++] = i - w }
            if (y < h - 1 && !removed[i + w] && label[i + w] == -1) { label[i + w] = count; queue[qt++] = i + w }
        }
        count++
    }
    return BgAnalysis(w, h, px, removed, label, count, thr, br, bg, bb)
}

/**
 * Builds the cut-out. [drop] marks pixels of objects that were not chosen: they are removed (or, with [ghost], only
 * faded so they stay clickable in the preview). Edges next to removed areas are softened.
 */
fun renderCutout(a: BgAnalysis, drop: BooleanArray?, ghost: Boolean): Bitmap {
    val w = a.w; val h = a.h; val px = a.px; val thr = a.thr
    val soft = thr * 2.25f
    fun gone(i: Int) = a.removed[i] || (drop != null && drop[i] && !ghost)
    val out = IntArray(w * h)
    for (i in px.indices) {
        if (gone(i)) { out[i] = 0; continue }
        var c = px[i]
        if (drop != null && drop[i]) { // ghost preview of a dropped object
            out[i] = (((c ushr 24) * 0.22f).toInt() shl 24) or (c and 0xFFFFFF); continue
        }
        val x = i % w; val y = i / w
        val near = (x > 0 && gone(i - 1)) || (x < w - 1 && gone(i + 1)) || (y > 0 && gone(i - w)) || (y < h - 1 && gone(i + w))
        if (near && thr > 0) {
            val d = a.dist2(c).toFloat()
            if (d < soft) {
                val al = ((d - thr) / (soft - thr)).coerceIn(0f, 1f)
                c = (((c ushr 24) * al).toInt() shl 24) or (c and 0xFFFFFF)
            }
        }
        out[i] = c
    }
    return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
}

private fun dropMask(a: BgAnalysis, keep: Set<Int>?): BooleanArray? {
    if (keep == null) return null
    val flag = BooleanArray(a.count) { it !in keep }
    return BooleanArray(a.w * a.h) { val l = a.label[it]; l >= 0 && flag[l] }
}

/** Full-resolution version of the choice made on the small preview: objects are matched by position. */
private fun dropMaskFull(full: BgAnalysis, prev: BgAnalysis, keep: Set<Int>?): BooleanArray? {
    if (keep == null) return null
    val sx = prev.w.toFloat() / full.w; val sy = prev.h.toFloat() / full.h
    val keepPrev = BooleanArray(prev.count) { it in keep }
    fun keptAt(px: Int, py: Int): Boolean {
        var l = prev.label[py * prev.w + px]
        if (l >= 0) return keepPrev[l]
        // an edge pixel that is background in the preview: belongs to a neighbouring kept object?
        for (dy in -1..1) for (dx in -1..1) {
            val x = px + dx; val y = py + dy
            if (x in 0 until prev.w && y in 0 until prev.h) {
                l = prev.label[y * prev.w + x]
                if (l >= 0 && keepPrev[l]) return true
            }
        }
        return false
    }
    return BooleanArray(full.w * full.h) {
        if (full.removed[it]) false
        else keptAt(((it % full.w) * sx).toInt().coerceIn(0, prev.w - 1), ((it / full.w) * sy).toInt().coerceIn(0, prev.h - 1)).not()
    }
}

@Composable
fun BgRemoveDialog(file: File, onDismiss: () -> Unit, onSaved: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tol by remember { mutableFloatStateOf(40f) }
    var saving by remember { mutableStateOf(false) }
    val src by produceState<Bitmap?>(null, file) { value = withContext(Dispatchers.IO) { loadBitmapScaled(file, 1000) } }
    val analysis by produceState<BgAnalysis?>(null, src, tol) {
        val s = src ?: return@produceState
        delay(120)
        value = withContext(Dispatchers.Default) { analyzeBackground(s, tol.toInt()) }
    }
    // objects the user tapped; empty = keep everything
    val chosen = remember(analysis) { mutableStateListOf<Int>() }
    val result by produceState<Bitmap?>(null, analysis, chosen.toList()) {
        val a = analysis ?: return@produceState
        val keep = chosen.toSet().takeIf { it.isNotEmpty() }
        value = withContext(Dispatchers.Default) { renderCutout(a, dropMask(a, keep), ghost = true) }
    }
    var boxW by remember { mutableFloatStateOf(0f) }
    var boxH by remember { mutableFloatStateOf(0f) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onDismiss) { Icon(Icons.Filled.Close, "Schließen") }
                    Text("Hintergrund entfernen", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Button(
                        enabled = result != null && !saving,
                        onClick = {
                            saving = true
                            val a = analysis; val keepSet = chosen.toSet().takeIf { it.isNotEmpty() }
                            scope.launch {
                                val out = withContext(Dispatchers.IO) {
                                    runCatching {
                                        // the preview is small, so process the full-resolution picture again for the saved file
                                        val full = loadBitmapScaled(file, 3000) ?: return@runCatching null
                                        val fa = analyzeBackground(full, tol.toInt())
                                        val r = renderCutout(fa, if (a != null) dropMaskFull(fa, a, keepSet) else null, ghost = false)
                                        val target = uniqueFile(file.parentFile ?: storageRoot, file.nameWithoutExtension + "_ohne_Hintergrund.png")
                                        target.outputStream().use { r.compress(Bitmap.CompressFormat.PNG, 100, it) }
                                        target
                                    }.getOrNull()
                                }
                                saving = false
                                if (out == null) toast(ctx, "Speichern fehlgeschlagen")
                                else { toast(ctx, "Gespeichert: ${out.name}"); onSaved(); onDismiss() }
                            }
                        },
                        modifier = Modifier.padding(end = 12.dp),
                    ) { Text("Als PNG speichern") }
                }
                Box(
                    Modifier.weight(1f).fillMaxWidth().onSizeChanged { boxW = it.width.toFloat(); boxH = it.height.toFloat() }
                        .pointerInput(analysis) {
                            detectTapGestures { tap ->
                                val a = analysis ?: return@detectTapGestures
                                val pad = 8.dp.toPx()
                                val scale = minOf((boxW - 2 * pad) / a.w, (boxH - 2 * pad) / a.h)
                                val ox = (boxW - a.w * scale) / 2f; val oy = (boxH - a.h * scale) / 2f
                                val ix = ((tap.x - ox) / scale).toInt(); val iy = ((tap.y - oy) / scale).toInt()
                                if (ix !in 0 until a.w || iy !in 0 until a.h) return@detectTapGestures
                                // the tapped object – or the nearest one within a small radius, so thin objects are easy to hit
                                var hit = a.label[iy * a.w + ix]
                                var r = 1
                                while (hit < 0 && r <= 14) {
                                    var best = Int.MAX_VALUE
                                    for (dy in -r..r) for (dx in -r..r) {
                                        val x = ix + dx; val y = iy + dy
                                        if (x in 0 until a.w && y in 0 until a.h) {
                                            val l = a.label[y * a.w + x]
                                            val d = dx * dx + dy * dy
                                            if (l >= 0 && d < best) { best = d; hit = l }
                                        }
                                    }
                                    r += 3
                                }
                                if (hit >= 0) { if (hit in chosen) chosen.remove(hit) else chosen.add(hit) }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        val s = 24.dp.toPx()
                        var y = 0f; var row = 0
                        while (y < size.height) {
                            var x = 0f; var col = row
                            while (x < size.width) {
                                drawRect(if (col % 2 == 0) Color(0xFFBDBDBD) else Color(0xFFE0E0E0), Offset(x, y), Size(s, s))
                                x += s; col++
                            }
                            y += s; row++
                        }
                    }
                    val r = result
                    if (r != null) Image(r.asImageBitmap(), null, Modifier.fillMaxSize().padding(8.dp), contentScale = ContentScale.Fit)
                    if (r == null || saving) AppCircularProgress()
                }
                Column(Modifier.padding(16.dp)) {
                    val n = analysis?.count ?: 0
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            when {
                                chosen.isNotEmpty() -> "${chosen.size} von $n Objekten werden behalten"
                                n > 1 -> "$n Objekte erkannt – tippe auf die, die du behalten willst"
                                else -> "Alles Sichtbare wird behalten"
                            },
                            Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                        )
                        if (chosen.isNotEmpty()) TextButton({ chosen.clear() }) { Text("Alle behalten") }
                    }
                    Text("Toleranz: ${tol.toInt()}", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                    Slider(tol, { tol = it }, valueRange = 5f..160f)
                    Text("Entfernt einfarbige Hintergründe vom Bildrand aus. Nicht gewählte Objekte erscheinen blass und werden nicht gespeichert; erneutes Tippen wählt ein Objekt ab. Das Original bleibt erhalten.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
