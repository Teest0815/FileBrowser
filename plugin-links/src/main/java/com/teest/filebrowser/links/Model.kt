package com.teest.filebrowser.links

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.teest.filebrowser.kit.Kit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder

class Link(val id: String, val title: String, val url: String, val external: Boolean = false)

/** UI state that outlives the screen (the plugin view is rebuilt every time it is opened). */
object Links {
    var rev by mutableIntStateOf(0)
    /** The address the browser was opened with; null = the list of links is shown. */
    var current by mutableStateOf<String?>(null)
    var session by mutableIntStateOf(0)
    fun open(url: String) { current = normalize(url); session++ }
    fun close() { current = null }
}

object LinkStore {
    private fun file() = File(Kit.app.filesDir, "links.json")
    private fun iconDir() = File(Kit.app.filesDir, "link_icons").also { it.mkdirs() }

    fun load(): List<Link> = runCatching {
        val a = JSONArray(file().readText())
        (0 until a.length()).map { val o = a.getJSONObject(it); Link(o.getString("id"), o.getString("title"), o.getString("url"), o.optBoolean("external", false)) }
    }.getOrDefault(emptyList())

    fun save(list: List<Link>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("id", it.id).put("title", it.title).put("url", it.url).put("external", it.external)) }
        file().writeText(a.toString())
        Links.rev++
    }

    fun add(title: String, url: String, icon: Bitmap?, external: Boolean = false): Link {
        val l = Link(System.currentTimeMillis().toString(), title.ifBlank { host(url) }, url, external)
        save(load() + l)
        if (icon != null) saveIcon(l.id, icon)
        return l
    }

    fun remove(id: String) { save(load().filter { it.id != id }); icon(id).delete() }
    fun update(id: String, title: String, url: String, external: Boolean) = save(load().map { if (it.id == id) Link(id, title.ifBlank { host(url) }, url, external) else it })
    fun find(url: String): Link? = load().firstOrNull { sameUrl(it.url, url) }

    fun icon(id: String) = File(iconDir(), "$id.png")
    fun saveIcon(id: String, b: Bitmap) { runCatching { icon(id).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }; Links.rev++ }
    fun loadIcon(id: String): Bitmap? = icon(id).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
}

fun host(url: String): String = runCatching { Uri.parse(url).host?.removePrefix("www.") }.getOrNull().orEmpty().ifEmpty { url }

private fun sameUrl(a: String, b: String) = a.trimEnd('/').equals(b.trimEnd('/'), ignoreCase = true)

/** Whatever was typed: a full address, something like "example.com", or a search. */
fun normalize(input: String): String {
    val s = input.trim()
    if (s.isEmpty()) return s
    if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://.*").matches(s)) return s
    val looksLikeHost = !s.contains(' ') && (s.contains('.') || s.startsWith("localhost")) 
    return if (looksLikeHost) "https://$s" else "https://duckduckgo.com/?q=" + URLEncoder.encode(s, "UTF-8")
}

/** Last folder used to pick a picture. */
object Pick { var folder: String? = null }

/** A picture file, decoded at a sensible size and cut to a centred square. */
fun loadSquare(f: File, size: Int): Bitmap? = runCatching {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(f.path, o)
    var sample = 1
    while (o.outWidth / sample > size * 2 || o.outHeight / sample > size * 2) sample *= 2
    val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val side = minOf(b.width, b.height)
    Bitmap.createScaledBitmap(Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side), size, size, true)
}.getOrNull()

/**
 * The picture as a white silhouette (alpha only), the way the Nothing launcher draws app icons. A transparent picture uses its
 * alpha; otherwise everything that differs from the background colour (median of the border) counts as the motif.
 * Returns the picture unchanged if no clear motif is found.
 * [detail] 0 = a flat silhouette; towards 1 the inner structure of the motif stays visible (fainter white where the picture is close to the
 * background colour or dark), so a detailed picture does not turn into a blob.
 */
fun monochrome(src: Bitmap, detail: Float = 0f): Bitmap {
    val n = if (detail > 0.01f) 256 else 128
    val b = Bitmap.createScaledBitmap(src, n, n, true)
    val px = IntArray(n * n); b.getPixels(px, 0, n, 0, 0, n, n)
    val mask = FloatArray(n * n)
    val tone = FloatArray(n * n) { 1f }
    if (px.any { (it ushr 24) < 250 }) {
        for (i in px.indices) {
            mask[i] = (px[i] ushr 24) / 255f
            if (detail > 0.01f) {
                val l = (0.299f * ((px[i] shr 16) and 255) + 0.587f * ((px[i] shr 8) and 255) + 0.114f * (px[i] and 255)) / 255f
                tone[i] = l
            }
        }
    } else {
        fun med(sel: (Int) -> Int): Int {
            val v = ArrayList<Int>()
            for (k in 0 until n) { v.add(sel(px[k])); v.add(sel(px[(n - 1) * n + k])); v.add(sel(px[k * n])); v.add(sel(px[k * n + n - 1])) }
            v.sort(); return v[v.size / 2]
        }
        val br = med { (it shr 16) and 255 }; val bg = med { (it shr 8) and 255 }; val bb = med { it and 255 }
        for (i in px.indices) {
            val dr = ((px[i] shr 16) and 255) - br; val dg = ((px[i] shr 8) and 255) - bg; val db = (px[i] and 255) - bb
            val d = kotlin.math.sqrt((dr * dr + dg * dg + db * db).toFloat())
            mask[i] = ((d - 30f) / 40f).coerceIn(0f, 1f)
            tone[i] = d
        }
        if (detail > 0.01f) {
            // how far from the background a pixel is, relative to the strongest one: this keeps edges and inner shapes
            val mx = (tone.maxOrNull() ?: 1f).coerceAtLeast(1f)
            for (i in tone.indices) tone[i] = (tone[i] / mx).coerceIn(0f, 1f)
        }
    }
    if (detail > 0.01f && px.any { (it ushr 24) < 250 }) {
        // a transparent picture: lift the shadows a little so dark details do not vanish
        for (i in tone.indices) tone[i] = Math.pow(tone[i].toDouble(), 0.6).toFloat()
    }
    val cover = mask.count { it > 0.5f } / mask.size.toFloat()
    if (cover < 0.02f || cover > 0.85f) return src
    val dt = detail.coerceIn(0f, 1f)
    val out = IntArray(n * n) { (((mask[it] * ((1f - dt) + dt * tone[it]) * 255f).toInt().coerceIn(0, 255)) shl 24) or 0xFFFFFF }
    return Bitmap.createBitmap(out, n, n, Bitmap.Config.ARGB_8888)
}

/**
 * Icon for a home-screen shortcut: [img] null = the white first letter of the site on a dark disc.
 * With a picture: [photo] = the picture fills the whole icon (own picture); otherwise (website icon) it sits in the middle of the disc.
 * [mono] draws the picture as a white silhouette on the disc (Nothing style).
 */
fun linkIcon(title: String, url: String, img: Bitmap?, photo: Boolean, mono: Boolean, size: Int, adaptive: Boolean, scale: Float = 1f, detail: Float = 0f): Bitmap {
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val s = size.toFloat()
    val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    if (img != null && photo && !mono) {
        val side0 = minOf(img.width, img.height)
        val side = (side0 / scale.coerceAtLeast(1f)).toInt().coerceAtLeast(1) // scale > 1 zooms into the middle
        val sq = Bitmap.createBitmap(img, (img.width - side) / 2, (img.height - side) / 2, side, side)
        if (scale < 1f) {
            // smaller: the picture is a round tile in the middle of the dark disc
            p.color = 0xFF1B1B1B.toInt()
            if (adaptive) c.drawRect(0f, 0f, s, s, p) else c.drawCircle(s / 2, s / 2, s / 2, p)
            val d = s * (if (adaptive) 0.667f else 1f) * scale // adaptive icons show the middle two thirds
            val r = RectF((s - d) / 2, (s - d) / 2, (s + d) / 2, (s + d) / 2)
            val l = c.saveLayer(r, null)
            c.drawCircle(s / 2, s / 2, d / 2, p)
            p.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN)
            c.drawBitmap(sq, null, r, p)
            p.xfermode = null
            c.restoreToCount(l)
            return bmp
        }
        val dst = RectF(0f, 0f, s, s)
        if (adaptive) c.drawBitmap(sq, null, dst, p)
        else {
            val l = c.saveLayer(dst, null)
            c.drawCircle(s / 2, s / 2, s / 2, p)
            p.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN)
            c.drawBitmap(sq, null, dst, p)
            p.xfermode = null
            c.restoreToCount(l)
        }
        return bmp
    }
    p.color = 0xFF1B1B1B.toInt()
    if (adaptive) c.drawRect(0f, 0f, s, s, p) else c.drawCircle(s / 2, s / 2, s / 2, p)
    if (img != null) {
        val draw = if (mono) monochrome(img, detail) else img
        val box = s * (if (adaptive) (if (mono) 0.42f else 0.40f) else (if (mono) 0.58f else 0.52f)) * scale
        val k = minOf(box / draw.width, box / draw.height)
        val w = draw.width * k; val h = draw.height * k
        val q = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (mono) q.colorFilter = android.graphics.PorterDuffColorFilter(android.graphics.Color.WHITE, android.graphics.PorterDuff.Mode.SRC_IN)
        c.drawBitmap(draw, null, RectF((s - w) / 2, (s - h) / 2, (s + w) / 2, (s + h) / 2), q)
        return bmp
    }
    val letter = (host(url).firstOrNull() ?: title.firstOrNull() ?: '?').uppercaseChar().toString()
    p.color = android.graphics.Color.WHITE
    p.textAlign = Paint.Align.CENTER
    p.typeface = android.graphics.Typeface.MONOSPACE
    p.isFakeBoldText = true
    p.textSize = s * (if (adaptive) 0.34f else 0.46f) * scale
    c.drawText(letter, s / 2, s / 2 - (p.descent() + p.ascent()) / 2f, p)
    return bmp
}
