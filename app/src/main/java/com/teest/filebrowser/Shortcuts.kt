package com.teest.filebrowser

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.exifinterface.media.ExifInterface
import java.io.File

const val ACTION_OPEN_SHORTCUT = "com.teest.filebrowser.OPEN_SHORTCUT"

/** Decodes any supported image, scaled so its longer side is at most [maxSide], with EXIF rotation applied. */
fun loadBitmapScaled(f: File, maxSide: Int): Bitmap? = runCatching {
    if (f.ext in IMAGE_CUSTOM_EXT) {
        val b = decodeCustomImage(f) ?: return null
        val s = maxSide.toFloat() / maxOf(b.width, b.height)
        return if (s < 1f) Bitmap.createScaledBitmap(b, (b.width * s).toInt().coerceAtLeast(1), (b.height * s).toInt().coerceAtLeast(1), true) else b
    }
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(f.path, o)
    var sample = 1
    while (o.outWidth / sample > maxSide * 2 || o.outHeight / sample > maxSide * 2) sample *= 2
    var b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    if (f.ext in setOf("jpg", "jpeg")) {
        val deg = when (ExifInterface(f.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f }
        if (deg != 0f) b = Bitmap.createBitmap(b, 0, 0, b.width, b.height, android.graphics.Matrix().apply { postRotate(deg) }, true)
    }
    val s = maxSide.toFloat() / maxOf(b.width, b.height)
    if (s < 1f) Bitmap.createScaledBitmap(b, (b.width * s).toInt().coerceAtLeast(1), (b.height * s).toInt().coerceAtLeast(1), true) else b
}.getOrNull()

private fun centerCrop(src: Bitmap, size: Int): Bitmap {
    val side = minOf(src.width, src.height)
    val sq = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
    return Bitmap.createScaledBitmap(sq, size, size, true)
}

private fun letterIcon(f: File, size: Int): Bitmap {
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = (if (f.isDirectory) androidx.compose.ui.graphics.Color(0xFFFFB300) else f.colorFor()).toArgb()
    c.drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), size * 0.22f, size * 0.22f, p)
    p.color = android.graphics.Color.WHITE
    p.textAlign = Paint.Align.CENTER
    p.isFakeBoldText = true
    val label = if (f.isDirectory) f.name.take(1).uppercase() else f.ext.take(4).uppercase().ifEmpty { "?" }
    p.textSize = size * (if (label.length > 3) 0.26f else 0.34f)
    c.drawText(label, size / 2f, size / 2f - (p.descent() + p.ascent()) / 2f, p)
    return bmp
}

/**
 * Icon in the style of the Nothing launcher: a dark disc with a thin white line glyph.
 * [adaptive] = full square background with a smaller glyph, for launchers that cut the icon to their own shape.
 */
private fun nothingIcon(f: File, size: Int, adaptive: Boolean): Bitmap {
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val s = size.toFloat()
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = 0xFF1B1B1B.toInt()
    if (adaptive) c.drawRect(0f, 0f, s, s, p) else c.drawCircle(s / 2, s / 2, s / 2, p)
    val g = s * (if (adaptive) 0.34f else 0.46f) // edge of the glyph box
    val cx = s / 2; val cy = s / 2
    val w = g * 0.10f
    p.color = android.graphics.Color.WHITE
    p.style = Paint.Style.STROKE
    p.strokeWidth = w; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
    p.pathEffect = android.graphics.CornerPathEffect(g * 0.09f)
    val e = f.ext
    val path = android.graphics.Path()
    when {
        f.isDirectory -> {
            val l = cx - g / 2; val r = cx + g / 2; val t = cy - g * 0.36f; val b = cy + g * 0.36f
            path.moveTo(l, t); path.lineTo(l + g * 0.38f, t); path.lineTo(l + g * 0.52f, t + g * 0.14f)
            path.lineTo(r, t + g * 0.14f); path.lineTo(r, b); path.lineTo(l, b); path.close()
            c.drawPath(path, p)
        }
        f.isFile && e in IMAGE_EXT -> {
            val l = cx - g / 2; val r = cx + g / 2; val t = cy - g * 0.4f; val b = cy + g * 0.4f
            c.drawRoundRect(RectF(l, t, r, b), g * 0.1f, g * 0.1f, p)
            c.drawCircle(l + g * 0.30f, t + g * 0.27f, g * 0.08f, p)
            path.moveTo(l + g * 0.04f, b - g * 0.04f); path.lineTo(l + g * 0.38f, cy + g * 0.02f)
            path.lineTo(l + g * 0.58f, cy + g * 0.22f); path.lineTo(l + g * 0.72f, cy + g * 0.08f); path.lineTo(r - g * 0.04f, b - g * 0.12f)
            c.drawPath(path, p)
        }
        f.isFile && e in VIDEO_EXT -> {
            val l = cx - g / 2; val r = cx + g / 2; val t = cy - g * 0.4f; val b = cy + g * 0.4f
            c.drawRoundRect(RectF(l, t, r, b), g * 0.14f, g * 0.14f, p)
            p.style = Paint.Style.FILL
            path.moveTo(cx - g * 0.1f, cy - g * 0.18f); path.lineTo(cx + g * 0.2f, cy); path.lineTo(cx - g * 0.1f, cy + g * 0.18f); path.close()
            c.drawPath(path, p)
        }
        f.isFile && e in AUDIO_EXT -> {
            val nx = cx - g * 0.12f; val ny = cy + g * 0.26f
            p.style = Paint.Style.FILL
            c.drawOval(RectF(nx - g * 0.2f, ny - g * 0.14f, nx + g * 0.2f, ny + g * 0.14f), p)
            p.style = Paint.Style.STROKE
            val sx = nx + g * 0.19f
            c.drawLine(sx, ny, sx, cy - g * 0.42f, p)
            path.moveTo(sx, cy - g * 0.42f); path.lineTo(sx + g * 0.3f, cy - g * 0.28f); path.lineTo(sx + g * 0.3f, cy - g * 0.12f)
            c.drawPath(path, p)
        }
        else -> {
            // a page with a folded corner and the file type on it
            val pw = g * 0.72f
            val l = cx - pw / 2; val r = cx + pw / 2; val t = cy - g / 2; val b = cy + g / 2; val fold = g * 0.26f
            path.moveTo(l, t); path.lineTo(r - fold, t); path.lineTo(r, t + fold); path.lineTo(r, b); path.lineTo(l, b); path.close()
            c.drawPath(path, p)
            val fp = android.graphics.Path()
            fp.moveTo(r - fold, t); fp.lineTo(r - fold, t + fold); fp.lineTo(r, t + fold)
            c.drawPath(fp, p)
            val label = e.take(4).uppercase()
            if (label.isNotEmpty()) {
                p.style = Paint.Style.FILL; p.pathEffect = null
                p.textAlign = Paint.Align.CENTER; p.typeface = android.graphics.Typeface.MONOSPACE; p.isFakeBoldText = true
                p.textSize = g * (if (label.length > 3) 0.17f else 0.21f)
                c.drawText(label, cx, cy + g * 0.26f, p)
            } else {
                c.drawLine(l + pw * 0.22f, cy + g * 0.1f, r - pw * 0.22f, cy + g * 0.1f, p)
                c.drawLine(l + pw * 0.22f, cy + g * 0.28f, r - pw * 0.4f, cy + g * 0.28f, p)
            }
        }
    }
    return bmp
}

/** Settings of the cut-out of a own picture in the Nothing style. */
class CutoutOpts(val sens: Float = 1f, val details: Boolean = false, val invert: Boolean = false)

/**
 * Own picture in the Nothing style: the subject is separated from the background and drawn in white on the dark disc.
 * A transparent PNG uses its alpha channel. Otherwise the background colour is taken from the picture's border, and
 * every pixel that differs enough from it (threshold by Otsu's method, scaled by [CutoutOpts.sens]) belongs to the subject.
 */
private fun nothingCutout(src: Bitmap, size: Int, adaptive: Boolean, o: CutoutOpts): Bitmap {
    val n = 256
    val sq = centerCrop(src, n)
    val px = IntArray(n * n); sq.getPixels(px, 0, n, 0, 0, n, n)
    val mask = FloatArray(n * n)
    if (px.any { (it ushr 24) < 250 }) {
        for (i in px.indices) mask[i] = (px[i] ushr 24) / 255f
    } else {
        fun med(sel: (Int) -> Int): Float {
            val v = ArrayList<Int>()
            for (k in 0 until n) for (t in 0..1) {
                v.add(sel(px[t * n + k])); v.add(sel(px[(n - 1 - t) * n + k])); v.add(sel(px[k * n + t])); v.add(sel(px[k * n + n - 1 - t]))
            }
            v.sort(); return v[v.size / 2].toFloat()
        }
        val br = med { (it shr 16) and 255 }; val bg = med { (it shr 8) and 255 }; val bb = med { it and 255 }
        val dist = FloatArray(n * n)
        val hist = IntArray(443)
        for (i in px.indices) {
            val dr = ((px[i] shr 16) and 255) - br; val dg = ((px[i] shr 8) and 255) - bg; val db = (px[i] and 255) - bb
            val d = kotlin.math.sqrt(dr * dr + dg * dg + db * db)
            dist[i] = d; hist[d.toInt().coerceIn(0, 442)]++
        }
        // Otsu: the threshold that separates "like the background" from "different" best
        val total = n * n.toFloat(); var sumAll = 0f
        for (k in hist.indices) sumAll += k * hist[k]
        var wB = 0f; var sumB = 0f; var best = -1f; var thr = 40f
        for (k in hist.indices) {
            wB += hist[k]; if (wB == 0f) continue
            val wF = total - wB; if (wF == 0f) break
            sumB += k * hist[k]
            val mB = sumB / wB; val mF = (sumAll - sumB) / wF
            val between = wB * wF * (mB - mF) * (mB - mF)
            if (between > best) { best = between; thr = k.toFloat() }
        }
        val t = (thr * o.sens).coerceIn(10f, 300f)
        for (i in mask.indices) mask[i] = ((dist[i] - t * 0.85f) / (t * 0.3f)).coerceIn(0f, 1f)
        // specks smaller than 0.2 % of the picture are noise
        val seen = BooleanArray(n * n); val stack = IntArray(n * n)
        for (st in mask.indices) {
            if (seen[st] || mask[st] < 0.5f) continue
            var sp = 0; stack[sp++] = st; seen[st] = true
            val comp = ArrayList<Int>()
            while (sp > 0) {
                val i = stack[--sp]; comp.add(i)
                val x = i % n; val y = i / n
                if (x > 0 && !seen[i - 1] && mask[i - 1] >= 0.5f) { seen[i - 1] = true; stack[sp++] = i - 1 }
                if (x < n - 1 && !seen[i + 1] && mask[i + 1] >= 0.5f) { seen[i + 1] = true; stack[sp++] = i + 1 }
                if (y > 0 && !seen[i - n] && mask[i - n] >= 0.5f) { seen[i - n] = true; stack[sp++] = i - n }
                if (y < n - 1 && !seen[i + n] && mask[i + n] >= 0.5f) { seen[i + n] = true; stack[sp++] = i + n }
            }
            if (comp.size < n * n * 0.002f) comp.forEach { mask[it] = 0f }
        }
    }
    if (o.invert) for (i in mask.indices) mask[i] = 1f - mask[i]
    // bounding box of the subject
    var x0 = n; var y0 = n; var x1 = -1; var y1 = -1
    for (i in mask.indices) if (mask[i] >= 0.5f) { val x = i % n; val y = i / n; if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y }
    if (x1 < 0) return centerCrop(src, size)
    val bw = x1 - x0 + 1; val bh = y1 - y0 + 1
    // soften the edge a little, then build the white subject; with details its brightness follows the picture
    val soft = FloatArray(n * n)
    for (y in 1 until n - 1) for (x in 1 until n - 1) {
        var a = 0f
        for (dy in -1..1) for (dx in -1..1) a += mask[(y + dy) * n + x + dx]
        soft[y * n + x] = a / 9f
    }
    var lo = 1f; var hi = 0f
    fun lum(c: Int) = (0.299f * ((c shr 16) and 255) + 0.587f * ((c shr 8) and 255) + 0.114f * (c and 255)) / 255f
    if (o.details) for (i in px.indices) if (mask[i] >= 0.5f) { val l = lum(px[i]); if (l < lo) lo = l; if (l > hi) hi = l }
    val fg = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
    val out = IntArray(bw * bh)
    for (y in 0 until bh) for (x in 0 until bw) {
        val i = (y + y0) * n + x + x0
        val a = (soft[i] * 255f).toInt().coerceIn(0, 255)
        val v = if (o.details && hi > lo + 0.02f) (0.35f + 0.65f * ((lum(px[i]) - lo) / (hi - lo)).coerceIn(0f, 1f)) else 1f
        val g = (v * 255f).toInt()
        out[y * bw + x] = (a shl 24) or (g shl 16) or (g shl 8) or g
    }
    fg.setPixels(out, 0, bw, 0, 0, bw, bh)
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val s = size.toFloat()
    val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    p.color = 0xFF1B1B1B.toInt()
    if (adaptive) c.drawRect(0f, 0f, s, s, p) else c.drawCircle(s / 2, s / 2, s / 2, p)
    val box = s * (if (adaptive) 0.42f else 0.58f)
    val k = minOf(box / bw, box / bh)
    val dw = bw * k; val dh = bh * k
    c.drawBitmap(fg, null, RectF((s - dw) / 2, (s - dh) / 2, (s + dw) / 2, (s + dh) / 2), p)
    return bmp
}

fun shortcutIcon(f: File, custom: Bitmap?, size: Int = 192, nothing: Boolean = false, adaptive: Boolean = false, cut: CutoutOpts = CutoutOpts()): Bitmap = when {
    custom != null -> if (nothing) nothingCutout(custom, size, adaptive, cut) else centerCrop(custom, size)
    nothing -> nothingIcon(f, size, adaptive)
    f.isFile && f.ext in IMAGE_EXT -> loadBitmapScaled(f, 512)?.let { centerCrop(it, size) } ?: letterIcon(f, size)
    else -> letterIcon(f, size)
}

fun createShortcut(ctx: Context, f: File, title: String, icon: Bitmap, adaptive: Boolean = false): Boolean {
    if (!ShortcutManagerCompat.isRequestPinShortcutSupported(ctx)) return false
    val id = "file_${f.path.hashCode()}_${System.currentTimeMillis()}"
    val label = title.ifBlank { f.name }
    // the icon is kept in the app's own data so the task title/icon survive; this is the only data a shortcut needs
    val iconFile = File(ctx.filesDir, "shortcuts").also { it.mkdirs() }.let { File(it, "$id.png") }
    runCatching { iconFile.outputStream().use { icon.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    val intent = Intent(ctx, ShortcutActivity::class.java).setAction(ACTION_OPEN_SHORTCUT)
        .setData(android.net.Uri.fromFile(f).buildUpon().fragment(id).build())
        .putExtra("path", f.path).putExtra("title", label).putExtra("icon", iconFile.path)
    val info = ShortcutInfoCompat.Builder(ctx, id)
        .setShortLabel(label.take(24))
        .setLongLabel(label)
        .setIcon(if (adaptive) IconCompat.createWithAdaptiveBitmap(icon) else IconCompat.createWithBitmap(icon))
        .setIntent(intent)
        .build()
    return ShortcutManagerCompat.requestPinShortcut(ctx, info, null)
}

/** Square crop with pan and pinch-zoom; returns the visible part. */
@Composable
fun CropDialog(src: Bitmap, onDone: (Bitmap) -> Unit, onCancel: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var off by remember { mutableStateOf(Offset.Zero) }
    var side by remember { mutableFloatStateOf(1f) }
    val cover by remember { derivedStateOf { side / minOf(src.width, src.height) } }
    fun clamp(o: Offset, sc: Float): Offset {
        val mx = maxOf(0f, (src.width * cover * sc - side) / 2f); val my = maxOf(0f, (src.height * cover * sc - side) / 2f)
        return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Ausschnitt wählen") },
        text = {
            Box(
                Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(Color.Black)
                    .onSizeChanged { side = it.width.toFloat() }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 8f)
                            off = clamp(off + pan, scale)
                        }
                    },
            ) {
                Image(src.asImageBitmap(), null, Modifier.fillMaxSize().graphicsLayer(
                    scaleX = scale, scaleY = scale, translationX = off.x, translationY = off.y), contentScale = ContentScale.Crop)
            }
        },
        confirmButton = {
            TextButton({
                val k = cover * scale
                val half = side / (2f * k)
                val cx = src.width / 2f - off.x / k; val cy = src.height / 2f - off.y / k
                val left = (cx - half).toInt().coerceIn(0, src.width - 1)
                val top = (cy - half).toInt().coerceIn(0, src.height - 1)
                val w = (half * 2).toInt().coerceIn(1, src.width - left)
                val h = (half * 2).toInt().coerceIn(1, src.height - top)
                onDone(Bitmap.createScaledBitmap(Bitmap.createBitmap(src, left, top, w, h), 256, 256, true))
            }) { Text("Übernehmen") }
        },
        dismissButton = { TextButton(onCancel) { Text("Abbrechen") } },
    )
}

@Composable
fun ShortcutDialog(file: File, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val nothingDefault = LocalNothing.current
    var title by remember { mutableStateOf(file.nameWithoutExtension.ifEmpty { file.name }) }
    var custom by remember { mutableStateOf<Bitmap?>(null) }
    var cropSrc by remember { mutableStateOf<Bitmap?>(null) }
    cropSrc?.let { src -> CropDialog(src, { custom = it; cropSrc = null }, { cropSrc = null }) }
    var nothingStyle by remember { mutableStateOf(nothingDefault) }
    var sens by remember { mutableStateOf(1f) }
    var details by remember { mutableStateOf(false) }
    var invert by remember { mutableStateOf(false) }
    val cut = CutoutOpts(sens, details, invert)
    val preview = remember(custom, nothingStyle, sens, details, invert) { shortcutIcon(file, custom, 192, nothing = nothingStyle, cut = cut) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) cropSrc = runCatching {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
            var s = 1
            while (o.outWidth / s > 1024 || o.outHeight / s > 1024) s *= 2
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }
        }.getOrNull()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Verknüpfung auf Startseite") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Image(preview.asImageBitmap(), null, Modifier.size(64.dp).clip(if (nothingStyle) androidx.compose.foundation.shape.CircleShape else RoundedCornerShape(14.dp)))
                    OutlinedTextField(title, { title = it }, label = { Text("Titel") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    androidx.compose.material3.Switch(nothingStyle, { nothingStyle = it })
                    Text(if (custom == null) "Nothing-Stil (dunkler Kreis, weißes Symbol)" else "Nothing-Stil (Motiv freistellen)", style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
                }
                if (nothingStyle && custom != null) {
                    Column {
                        Text("Freistellung", style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
                        androidx.compose.material3.Slider(sens, { sens = it }, valueRange = 0.4f..1.8f)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            androidx.compose.material3.Switch(details, { details = it }); Text("Details behalten", style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            androidx.compose.material3.Switch(invert, { invert = it }); Text("Umkehren (Hintergrund ↔ Motiv)", style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ pick.launch("image/*") }) { Text("Eigenes Bild …") }
                    if (file.isFile && file.ext in IMAGE_EXT) TextButton({ cropSrc = loadBitmapScaled(file, 1200) }) { Text("Zuschneiden") }
                    if (custom != null) TextButton({ custom = null }) { Text("Zurücksetzen") }
                }
            }
        },
        confirmButton = {
            TextButton({
                val styled = nothingStyle
                val ok = createShortcut(ctx, file, title, shortcutIcon(file, custom, if (styled) 432 else 192, nothing = styled, adaptive = styled, cut = cut), adaptive = styled)
                if (!ok) toast(ctx, "Dein Launcher unterstützt keine Verknüpfungen")
                onDismiss()
            }) { Text("Hinzufügen") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } },
    )
}
