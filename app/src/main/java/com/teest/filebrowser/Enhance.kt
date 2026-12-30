package com.teest.filebrowser

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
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

enum class EnhanceMode(val label: String, val hint: String) {
    Auto("Automatisch", "Gleicht Helligkeit, Kontrast und Farben aus und schärft leicht."),
    Document("Dokument", "Macht Papier weiß und Schrift dunkel und entfernt Schatten. Gut für Fotos von Seiten."),
    Sharpen("Schärfen", "Hebt Kanten und Details hervor."),
    Denoise("Entrauschen", "Glättet Bildrauschen, etwa bei Aufnahmen in wenig Licht."),
    Upscale("Hochskalieren 2×", "Verdoppelt Breite und Höhe und schärft nach. Die Vorschau zeigt nur die Schärfung."),
}

private fun clamp255(v: Float): Int = if (v < 0f) 0 else if (v > 255f) 255 else v.toInt()

/** Box blur of one colour channel with a running sum (fast for any radius). */
private fun boxBlurChannel(src: IntArray, w: Int, h: Int, r: Int): IntArray {
    if (r < 1) return src.copyOf()
    val tmp = IntArray(w * h)
    val out = IntArray(w * h)
    val d = 2 * r + 1
    for (y in 0 until h) {
        val row = y * w
        var sum = 0
        for (i in -r..r) sum += src[row + i.coerceIn(0, w - 1)]
        for (x in 0 until w) {
            tmp[row + x] = sum / d
            sum += src[row + (x + r + 1).coerceAtMost(w - 1)] - src[row + (x - r).coerceAtLeast(0)]
        }
    }
    for (x in 0 until w) {
        var sum = 0
        for (i in -r..r) sum += tmp[i.coerceIn(0, h - 1) * w + x]
        for (y in 0 until h) {
            out[y * w + x] = sum / d
            sum += tmp[(y + r + 1).coerceAtMost(h - 1) * w + x] - tmp[(y - r).coerceAtLeast(0) * w + x]
        }
    }
    return out
}

private val SHIFTS = intArrayOf(16, 8, 0)

private fun unsharp(px: IntArray, w: Int, h: Int, r: Int, amount: Float) {
    for (shift in SHIFTS) {
        val ch = IntArray(px.size) { (px[it] shr shift) and 255 }
        val bl = boxBlurChannel(boxBlurChannel(ch, w, h, r), w, h, r)
        val keep = (255 shl shift).inv()
        for (i in px.indices) {
            val v = clamp255(ch[i] + amount * (ch[i] - bl[i]))
            px[i] = (px[i] and keep) or (v shl shift)
        }
    }
}

private fun autoLevels(px: IntArray, s: Float) {
    val hist = Array(3) { IntArray(256) }
    for (p in px) { hist[0][(p shr 16) and 255]++; hist[1][(p shr 8) and 255]++; hist[2][p and 255]++ }
    val clip = (px.size * 0.005f).toInt()
    val lut = Array(3) { IntArray(256) }
    for (c in 0 until 3) {
        var acc = 0; var lo = 0
        while (lo < 200 && acc + hist[c][lo] <= clip) { acc += hist[c][lo]; lo++ }
        acc = 0; var hi = 255
        while (hi > lo + 40 && acc + hist[c][hi] <= clip) { acc += hist[c][hi]; hi-- }
        val range = (hi - lo).coerceAtLeast(40).toFloat()
        for (v in 0..255) {
            val st = ((v - lo) / range).coerceIn(0f, 1f) * 255f
            val t = st / 255f
            val curved = t * t * (3f - 2f * t) * 255f
            val mixed = st + (curved - st) * 0.35f
            lut[c][v] = clamp255(v + (mixed - v) * s)
        }
    }
    val sat = 1f + 0.25f * s
    for (i in px.indices) {
        val p = px[i]
        var r = lut[0][(p shr 16) and 255].toFloat()
        var g = lut[1][(p shr 8) and 255].toFloat()
        var b = lut[2][p and 255].toFloat()
        val l = 0.299f * r + 0.587f * g + 0.114f * b
        r = l + (r - l) * sat; g = l + (g - l) * sat; b = l + (b - l) * sat
        px[i] = (p and 0xFF000000.toInt()) or (clamp255(r) shl 16) or (clamp255(g) shl 8) or clamp255(b)
    }
}

/** Divides by the (blurred) paper brightness: shadows go, paper turns white, writing stays dark. */
private fun documentClean(px: IntArray, w: Int, h: Int, s: Float) {
    val r = (minOf(w, h) / 14).coerceIn(6, 150)
    val white = 255f * (1f - 0.16f * s)
    val black = 70f * s
    for (shift in SHIFTS) {
        val ch = IntArray(px.size) { (px[it] shr shift) and 255 }
        val bg = boxBlurChannel(boxBlurChannel(ch, w, h, r), w, h, r)
        val keep = (255 shl shift).inv()
        for (i in px.indices) {
            val flat = ch[i] * 255f / bg[i].coerceAtLeast(20)
            val v = clamp255((flat - black) / (white - black) * 255f)
            px[i] = (px[i] and keep) or (v shl shift)
        }
    }
}

private fun denoise(px: IntArray, w: Int, h: Int, a: Float) {
    val src = px.copyOf()
    val win = IntArray(9)
    for (y in 1 until h - 1) for (x in 1 until w - 1) {
        val i = y * w + x
        var res = src[i] and 0xFF000000.toInt()
        for (c in 0 until 3) {
            val shift = 16 - 8 * c
            var k = 0
            for (dy in -1..1) for (dx in -1..1) win[k++] = (src[i + dy * w + dx] shr shift) and 255
            // insertion sort of 9 values, the middle one is the median
            for (m in 1 until 9) { val v = win[m]; var j = m - 1; while (j >= 0 && win[j] > v) { win[j + 1] = win[j]; j-- }; win[j + 1] = v }
            val orig = (src[i] shr shift) and 255
            res = res or (clamp255(orig + (win[4] - orig) * a) shl shift)
        }
        px[i] = res
    }
}

/** Returns an improved copy of [src]; [s] is the strength 0..1. */
fun enhanceBitmap(src: Bitmap, mode: EnhanceMode, s: Float): Bitmap {
    val base = if (mode == EnhanceMode.Upscale) {
        var nw = src.width * 2; var nh = src.height * 2
        while (nw.toLong() * nh > 36_000_000L) { nw = nw * 9 / 10; nh = nh * 9 / 10 }
        Bitmap.createScaledBitmap(src, nw, nh, true)
    } else src
    val w = base.width; val h = base.height
    val px = IntArray(w * h)
    base.getPixels(px, 0, w, 0, 0, w, h)
    when (mode) {
        EnhanceMode.Auto -> { autoLevels(px, s); unsharp(px, w, h, 1, 0.5f * s) }
        EnhanceMode.Document -> documentClean(px, w, h, s)
        EnhanceMode.Sharpen -> unsharp(px, w, h, 2, 0.4f + 1.6f * s)
        EnhanceMode.Denoise -> denoise(px, w, h, 0.3f + 0.7f * s)
        EnhanceMode.Upscale -> unsharp(px, w, h, 2, 0.5f + 1.0f * s)
    }
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    out.setPixels(px, 0, w, 0, 0, w, h)
    if (base !== src) base.recycle()
    return out
}

@Composable
fun EnhanceDialog(file: File, onDismiss: () -> Unit, onSaved: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(EnhanceMode.Auto) }
    var strength by remember { mutableFloatStateOf(0.7f) }
    var saving by remember { mutableStateOf(false) }
    var showOriginal by remember { mutableStateOf(false) }
    val src by produceState<Bitmap?>(null, file) { value = withContext(Dispatchers.IO) { loadBitmapScaled(file, 1000) } }
    val result by produceState<Bitmap?>(null, src, mode, strength) {
        val s = src ?: return@produceState
        delay(150)
        value = withContext(Dispatchers.Default) { runCatching { enhanceBitmap(s, mode, strength) }.getOrNull() }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onDismiss) { Icon(Icons.Filled.Close, "Schließen") }
                    Text("Bild verbessern", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Button(
                        enabled = result != null && !saving,
                        onClick = {
                            saving = true
                            scope.launch {
                                val out = withContext(Dispatchers.IO) {
                                    runCatching {
                                        // the preview is small: improve the full picture again for the saved file
                                        val full = loadBitmapScaled(file, if (mode == EnhanceMode.Upscale) 2000 else 3000) ?: return@runCatching null
                                        val r = enhanceBitmap(full, mode, strength)
                                        val jpeg = file.ext in setOf("jpg", "jpeg")
                                        val target = uniqueFile(file.parentFile ?: storageRoot, file.nameWithoutExtension + "_verbessert." + (if (jpeg) "jpg" else "png"))
                                        target.outputStream().use { r.compress(if (jpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, 95, it) }
                                        target
                                    }.getOrNull()
                                }
                                saving = false
                                if (out == null) toast(ctx, "Speichern fehlgeschlagen")
                                else { toast(ctx, "Gespeichert: ${out.name}"); onSaved(); onDismiss() }
                            }
                        },
                        modifier = Modifier.padding(end = 12.dp),
                    ) { Text("Als Kopie speichern") }
                }
                Box(
                    Modifier.weight(1f).fillMaxWidth().pointerInput(Unit) {
                        detectTapGestures(onPress = { showOriginal = true; tryAwaitRelease(); showOriginal = false })
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    val shown = if (showOriginal) src else (result ?: src)
                    if (shown != null) Image(shown.asImageBitmap(), null, Modifier.fillMaxSize().padding(8.dp), contentScale = ContentScale.Fit)
                    if (src == null || saving) AppCircularProgress()
                    else if (result == null) AppCircularProgress(Modifier.align(Alignment.TopCenter).padding(top = 12.dp))
                    Text(if (showOriginal) "Original" else "Gedrückt halten: Original ansehen", Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(Modifier.padding(16.dp)) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                        EnhanceMode.entries.forEach { m -> FilterChip(mode == m, { mode = m }, { Text(m.label) }) }
                    }
                    Text("Stärke: ${(strength * 100).toInt()} %", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 10.dp))
                    Slider(strength, { strength = it }, valueRange = 0.1f..1f)
                    Text(mode.hint + " Das Original bleibt erhalten, gespeichert wird eine Kopie.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
