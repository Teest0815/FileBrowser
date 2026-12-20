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

class Link(val id: String, val title: String, val url: String)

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
        (0 until a.length()).map { val o = a.getJSONObject(it); Link(o.getString("id"), o.getString("title"), o.getString("url")) }
    }.getOrDefault(emptyList())

    fun save(list: List<Link>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("id", it.id).put("title", it.title).put("url", it.url)) }
        file().writeText(a.toString())
        Links.rev++
    }

    fun add(title: String, url: String, icon: Bitmap?): Link {
        val l = Link(System.currentTimeMillis().toString(), title.ifBlank { host(url) }, url)
        save(load() + l)
        if (icon != null) saveIcon(l.id, icon)
        return l
    }

    fun remove(id: String) { save(load().filter { it.id != id }); icon(id).delete() }
    fun update(id: String, title: String, url: String) = save(load().map { if (it.id == id) Link(id, title.ifBlank { host(url) }, url) else it })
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

/** Icon for a home-screen shortcut. [nothing]: dark disc with the white first letter; otherwise the favicon on a dark disc. */
fun linkIcon(title: String, url: String, favicon: Bitmap?, nothing: Boolean, size: Int, adaptive: Boolean): Bitmap {
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val s = size.toFloat()
    val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    p.color = 0xFF1B1B1B.toInt()
    if (adaptive) c.drawRect(0f, 0f, s, s, p) else c.drawCircle(s / 2, s / 2, s / 2, p)
    if (!nothing && favicon != null) {
        val box = s * (if (adaptive) 0.40f else 0.52f)
        val k = minOf(box / favicon.width, box / favicon.height)
        val w = favicon.width * k; val h = favicon.height * k
        c.drawBitmap(favicon, null, RectF((s - w) / 2, (s - h) / 2, (s + w) / 2, (s + h) / 2), p)
        return bmp
    }
    val letter = (host(url).firstOrNull() ?: title.firstOrNull() ?: '?').uppercaseChar().toString()
    p.color = android.graphics.Color.WHITE
    p.textAlign = Paint.Align.CENTER
    p.typeface = android.graphics.Typeface.MONOSPACE
    p.isFakeBoldText = true
    p.textSize = s * (if (adaptive) 0.34f else 0.46f)
    c.drawText(letter, s / 2, s / 2 - (p.descent() + p.ascent()) / 2f, p)
    return bmp
}
