package com.teest.filebrowser.ai

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.teest.filebrowser.kit.Kit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import java.io.File

val IMAGE_EXT = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif", "avif")
val File.ext: String get() = extension.lowercase()

/**
 * Index of what is in pictures (a description, keywords and text, read by the cloud AI) and in PDFs (text layer from the app,
 * scans read by the cloud AI), kept on the phone in a small SQLite file. Pictures and scans need the NVIDIA key.
 */
object Index {
    var running by mutableStateOf(false)
    var done by mutableIntStateOf(0)
    var total by mutableIntStateOf(0)
    var current by mutableStateOf("")
    /** why the last run stopped early (key missing/rejected, no connection, ...) */
    var error by mutableStateOf<String?>(null)
    /** bumps when the search results could have changed */
    var tick by mutableIntStateOf(0)
    var count by mutableIntStateOf(-1)

    /** how many pictures/scans one run reads through the cloud (the rest follows on the next run) */
    private const val CLOUD_LIMIT = 300

    private var db: SQLiteDatabase? = null
    private var job: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var cloudUsed = 0

    @Synchronized private fun open(): SQLiteDatabase {
        db?.let { if (it.isOpen) return it }
        val d = Kit.app.openOrCreateDatabase("ai_index.db", Context.MODE_PRIVATE, null)
        d.execSQL("CREATE TABLE IF NOT EXISTS docs(path TEXT PRIMARY KEY, mtime INTEGER, size INTEGER, text TEXT, labels TEXT)")
        db = d
        return d
    }

    fun refreshCount() {
        count = runCatching { open().rawQuery("SELECT COUNT(*) FROM docs", null).use { if (it.moveToFirst()) it.getInt(0) else 0 } }.getOrDefault(0)
    }

    fun clear() { stop(); runCatching { open().execSQL("DELETE FROM docs"); open().execSQL("VACUUM") }; refreshCount(); tick++ }

    fun stop() { job?.cancel(); running = false }

    fun start(roots: List<File>) {
        if (running) return
        running = true; done = 0; total = 0; current = "Dateien suchen …"; error = null
        job = scope.launch {
            try { indexAll(roots) } catch (_: Throwable) {} finally { running = false; current = ""; tick++; refreshCount() }
        }
    }

    private fun skipDir(d: File, roots: List<File>) =
        d.name.startsWith(".") || (d.name == "Android" && roots.any { it.path == d.parent })

    private suspend fun indexAll(roots: List<File>) {
        val d = open()
        val known = HashMap<String, Long>()
        d.rawQuery("SELECT path, mtime FROM docs", null).use { while (it.moveToNext()) known[it.getString(0)] = it.getLong(1) }
        val files = ArrayList<File>()
        val cloud = Ai.ready()
        for (r in roots) {
            r.walkTopDown().onEnter { !skipDir(it, roots) }.forEach { f ->
                if (f.isFile && (f.ext == "pdf" || (cloud && f.ext in IMAGE_EXT)) && f.length() > 20_000 && known[f.path] != f.lastModified()) files.add(f)
            }
            yield()
        }
        files.sortByDescending { it.lastModified() }
        total = files.size
        var fails = 0
        var cloudCalls = 0
        for (f in files) {
            if (!scope.isActive || job?.isActive == false) break
            current = f.name
            val before = cloudUsed
            val res = try { read(f, cloud && cloudCalls < CLOUD_LIMIT) } catch (e: AiError) {
                fails++
                if (fails >= 3) { error = e.message; break }
                done++; continue
            } catch (e: Exception) { null }
            if (cloudUsed != before) cloudCalls++
            if (cloudCalls >= CLOUD_LIMIT && error == null && done < total) error = "$CLOUD_LIMIT Dateien gelesen. Tippe auf „Aktualisieren“ für die nächsten."
            if (res == null) { done++; continue }   // a scan or picture that needs the cloud, not read this time
            fails = 0
            val (text, labels) = res
            val cv = ContentValues().apply {
                put("path", f.path); put("mtime", f.lastModified()); put("size", f.length())
                put("text", text.lowercase().take(6_000)); put("labels", labels.take(1_200))
            }
            d.insertWithOnConflict("docs", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            done++
            if (done % 20 == 0) { tick++; refreshCount() }
        }
        // forget files that are gone
        val gone = ArrayList<String>()
        d.rawQuery("SELECT path FROM docs", null).use { while (it.moveToNext()) { val p = it.getString(0); if (!File(p).exists()) gone.add(p) } }
        gone.forEach { d.delete("docs", "path = ?", arrayOf(it)) }
        // deleted rows leave empty space in the file: give it back
        if (gone.size > 50) runCatching { d.execSQL("VACUUM") }
    }

    // ───────── reading ─────────

    /**
     * Text (lower case) and keywords of a picture or PDF, without storing anything. Null: it needs the cloud and that is not possible
     * now (no key or the limit of this run is reached). Throws [AiError] when the cloud fails.
     */
    private suspend fun read(f: File, allowCloud: Boolean): Pair<String, String>? =
        if (f.ext == "pdf") pdfText(f, allowCloud)?.let { it to "" } else if (allowCloud) imageInfo(f) else null

    fun sampled(f: File, maxDim: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0) return null
        var sm = 1
        while (maxOf(o.outWidth, o.outHeight) / sm > maxDim) sm *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sm })
    }

    private suspend fun imageInfo(f: File): Pair<String, String>? {
        val bmp = sampled(f, 1400) ?: return null
        try {
            cloudUsed++
            val a = Ai.ask("Analysiere dieses Bild für eine Dateisuche. Antworte genau in diesem Format und sonst nichts:\n" +
                "BESCHREIBUNG: <ein deutscher Satz>\nSTICHWORTE: <10 kurze Stichwörter auf Deutsch und Englisch, durch Komma getrennt>\n" +
                "TEXT: <jeden lesbaren Text im Bild wörtlich, sonst leer lassen>", bmp, maxTokens = 600)
            fun part(tag: String, next: String?): String {
                val i = a.indexOf(tag); if (i < 0) return ""
                val st = i + tag.length
                val en = next?.let { n -> a.indexOf(n, st).takeIf { it >= 0 } } ?: a.length
                return a.substring(st, en).trim()
            }
            if (!a.contains("BESCHREIBUNG:")) return "" to a.lowercase().replace(',', ' ')
            val desc = part("BESCHREIBUNG:", "STICHWORTE:")
            val kw = part("STICHWORTE:", "TEXT:")
            return part("TEXT:", null).lowercase() to "$desc $kw".lowercase().replace(',', ' ')
        } finally { bmp.recycle() }
    }

    /** One page of a PDF as a picture (white background). */
    fun renderPage(f: File, index: Int, width: Int = 1400): Bitmap? = runCatching {
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { r ->
                if (index >= r.pageCount) return null
                r.openPage(index).use { p ->
                    val h = (width * p.height / p.width.toFloat()).toInt().coerceIn(200, 3000)
                    Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888).also { b ->
                        b.eraseColor(android.graphics.Color.WHITE)
                        p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
            }
        }
    }.getOrNull()

    private suspend fun pdfText(f: File, allowCloud: Boolean): String? {
        if (f.length() > 60_000_000L) return ""
        val txt = Kit.host.pdfText(f.path, 8)
        if (txt.trim().length >= 40) return txt.lowercase()
        // a scan: no text layer, the cloud reads the first pages
        if (!allowCloud) return null
        val pages = runCatching { ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { PdfRenderer(it).use { r -> r.pageCount } } }.getOrDefault(0)
        if (pages == 0) return ""
        val sb = StringBuilder()
        cloudUsed++
        for (i in 0 until minOf(4, pages)) {
            val bmp = renderPage(f, i) ?: continue
            try {
                sb.append(Ai.ask("Schreibe den gesamten Text dieser Dokumentseite wörtlich ab. Gib nur den Text aus, keine Kommentare.", bmp, maxTokens = 1500)).append('\n')
            } finally { bmp.recycle() }
        }
        return sb.toString().lowercase()
    }

    /** What the index knows about a file (lower case text and keywords). */
    fun info(f: File): Pair<String, String>? = runCatching {
        open().rawQuery("SELECT text, labels FROM docs WHERE path = ?", arrayOf(f.path)).use {
            if (it.moveToFirst()) it.getString(0) to it.getString(1) else null
        }
    }.getOrNull()

    // ───────── searching ─────────

    fun search(query: String, root: File, limit: Int = 1000): List<File> {
        val words = query.trim().lowercase().split(Regex("\\s+")).map { it.replace("*", "").replace("?", "") }.filter { it.length >= 2 }
        if (words.isEmpty()) return emptyList()
        fun esc(s: String) = s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        val where = words.joinToString(" AND ") { "(text LIKE ? ESCAPE '\\' OR labels LIKE ? ESCAPE '\\')" } + " AND path LIKE ? ESCAPE '\\'"
        val args = ArrayList<String>()
        words.forEach { args.add("%" + esc(it) + "%"); args.add("%" + esc(it) + "%") }
        args.add(esc(root.path.trimEnd('/')) + "/%")
        val out = ArrayList<File>()
        runCatching {
            open().rawQuery("SELECT path FROM docs WHERE $where ORDER BY mtime DESC LIMIT $limit", args.toTypedArray()).use {
                while (it.moveToNext()) { val f = File(it.getString(0)); if (f.exists()) out.add(f) }
            }
        }
        return out
    }
}
