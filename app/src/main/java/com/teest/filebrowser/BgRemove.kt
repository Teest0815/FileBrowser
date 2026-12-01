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

/**
 * Removes a background of roughly uniform colour: starting from the image border, every connected
 * pixel whose colour is within [tol] (RGB distance) of the dominant border colour becomes transparent.
 */
fun removeBackground(src: Bitmap, tol: Int): Bitmap {
    val w = src.width; val h = src.height
    val px = IntArray(w * h)
    src.getPixels(px, 0, w, 0, 0, w, h)
    // dominant border colour: most frequent 16-level bin among border pixels
    val bins = HashMap<Int, IntArray>() // bin -> [count, sumR, sumG, sumB]
    fun addBorder(i: Int) {
        val c = px[i]; val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
        val e = bins.getOrPut((r shr 4 shl 8) or (g shr 4 shl 4) or (b shr 4)) { IntArray(4) }
        e[0]++; e[1] += r; e[2] += g; e[3] += b
    }
    for (x in 0 until w) { addBorder(x); addBorder((h - 1) * w + x) }
    for (y in 0 until h) { addBorder(y * w); addBorder(y * w + w - 1) }
    val top = bins.values.maxByOrNull { it[0] }!!
    val br = top[1] / top[0]; val bg = top[2] / top[0]; val bb = top[3] / top[0]
    fun dist2(c: Int): Int {
        val dr = ((c shr 16) and 255) - br; val dg = ((c shr 8) and 255) - bg; val db = (c and 255) - bb
        return dr * dr + dg * dg + db * db
    }
    val thr = tol * tol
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
    // soften the edge: pixels next to the removed area that are only slightly further away become semi-transparent
    val soft = thr * 2.25f
    val out = IntArray(w * h)
    for (i in px.indices) {
        if (removed[i]) { out[i] = 0; continue }
        val x = i % w; val y = i / w
        val near = (x > 0 && removed[i - 1]) || (x < w - 1 && removed[i + 1]) || (y > 0 && removed[i - w]) || (y < h - 1 && removed[i + w])
        var c = px[i]
        if (near && thr > 0) {
            val d = dist2(c).toFloat()
            if (d < soft) {
                val a = ((d - thr) / (soft - thr)).coerceIn(0f, 1f)
                c = (((c ushr 24) * a).toInt() shl 24) or (c and 0xFFFFFF)
            }
        }
        out[i] = c
    }
    return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
}

@Composable
fun BgRemoveDialog(file: File, onDismiss: () -> Unit, onSaved: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tol by remember { mutableFloatStateOf(40f) }
    var saving by remember { mutableStateOf(false) }
    val src by produceState<Bitmap?>(null, file) { value = withContext(Dispatchers.IO) { loadBitmapScaled(file, 1000) } }
    val result by produceState<Bitmap?>(null, src, tol) {
        val s = src ?: return@produceState
        delay(120)
        value = withContext(Dispatchers.Default) { removeBackground(s, tol.toInt()) }
    }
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
                            scope.launch {
                                val out = withContext(Dispatchers.IO) {
                                    runCatching {
                                        // the preview is small, so process the full-resolution picture again for the saved file
                                        val full = loadBitmapScaled(file, 4000) ?: return@runCatching null
                                        val r = removeBackground(full, tol.toInt())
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
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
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
                    if (r == null || saving) CircularProgressIndicator()
                }
                Column(Modifier.padding(16.dp)) {
                    Text("Toleranz: ${tol.toInt()}", style = MaterialTheme.typography.labelLarge)
                    Slider(tol, { tol = it }, valueRange = 5f..160f)
                    Text("Entfernt einfarbige Hintergründe vom Bildrand aus. Mit dem Regler stellst du ein, wie ähnlich eine Farbe dem Hintergrund sein darf. Das Original bleibt erhalten.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
