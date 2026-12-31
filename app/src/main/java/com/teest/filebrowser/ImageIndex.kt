package com.teest.filebrowser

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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import java.io.File

/**
 * Index of what is in pictures (a description, keywords and text, read by the cloud AI) and in PDFs (text layer on the phone,
 * scans read by the cloud AI), kept on the phone in a small SQLite file. Built in the background; the search uses it for
 * "Bildinhalt & Scans". Pictures and scans need the NVIDIA key; PDFs with text work without it.
 */
object ImageIndex {
    var running by mutableStateOf(false)
    var done by mutableIntStateOf(0)
    var total by mutableIntStateOf(0)
    var current by mutableStateOf("")
    /** why the last run stopped early (key missing/rejected, no connection, ...) */
    var error by mutableStateOf<String?>(null)
    /** how many pictures/scans one run reads through the cloud (the rest follows on the next run) */
    private const val CLOUD_LIMIT = 300
    /** bumps when the search results could have changed */
    var tick by mutableIntStateOf(0)

    private var db: SQLiteDatabase? = null
    private var job: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Synchronized private fun open(ctx: Context): SQLiteDatabase {
        db?.let { if (it.isOpen) return it }
        val d = ctx.applicationContext.openOrCreateDatabase("index.db", Context.MODE_PRIVATE, null)
        d.execSQL("CREATE TABLE IF NOT EXISTS docs(path TEXT PRIMARY KEY, mtime INTEGER, size INTEGER, text TEXT, labels TEXT)")
        db = d
        return d
    }

    fun count(ctx: Context): Int = runCatching {
        open(ctx).rawQuery("SELECT COUNT(*) FROM docs", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
    }.getOrDefault(0)

    fun clear(ctx: Context) { stop(); runCatching { open(ctx).execSQL("DELETE FROM docs") }; tick++ }

    fun stop() { job?.cancel(); running = false }

    fun start(ctx: Context, roots: List<File>) {
        if (running) return
        val app = ctx.applicationContext
        running = true; done = 0; total = 0; current = "Dateien suchen …"; error = null
        job = scope.launch {
            try { indexAll(app, roots) } catch (_: Throwable) {} finally { running = false; current = ""; tick++ }
        }
    }

    private fun skipDir(d: File, roots: List<File>) =
        d.name.startsWith(".") || (d.name == "Android" && roots.any { it.path == d.parent })

    private suspend fun indexAll(ctx: Context, roots: List<File>) {
        val d = open(ctx)
        val known = HashMap<String, Long>()
        d.rawQuery("SELECT path, mtime FROM docs", null).use { while (it.moveToNext()) known[it.getString(0)] = it.getLong(1) }
        val files = ArrayList<File>()
        val cloud = Ai.ready(ctx)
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
            val res = try { read(ctx, f, cloud && cloudCalls < CLOUD_LIMIT) } catch (e: AiError) {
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
                put("text", text.lowercase().take(30_000)); put("labels", labels)
            }
            d.insertWithOnConflict("docs", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            done++
            if (done % 20 == 0) tick++
        }
        // forget files that are gone
        val gone = ArrayList<String>()
        d.rawQuery("SELECT path FROM docs", null).use { while (it.moveToNext()) { val p = it.getString(0); if (!File(p).exists()) gone.add(p) } }
        gone.forEach { d.delete("docs", "path = ?", arrayOf(it)) }
    }

    // ───────── reading ─────────

    private var cloudUsed = 0

    /**
     * Text (lower case) and keywords of a picture or PDF, without storing anything. Null: it needs the cloud and that is not possible
     * now (no key or the limit of this run is reached). Throws [AiError] when the cloud fails.
     */
    suspend fun read(ctx: Context, f: File, allowCloud: Boolean = Ai.ready(ctx)): Pair<String, String>? =
        if (f.ext == "pdf") pdfText(ctx, f, allowCloud)?.let { it to "" } else if (allowCloud) imageInfo(ctx, f) else null

    fun sampled(f: File, maxDim: Int): Bitmap? {
        if (f.ext in IMAGE_CUSTOM_EXT) return decodeCustomImage(f)
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var sm = 1
        while (maxOf(o.outWidth, o.outHeight) / sm > maxDim) sm *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sm })
    }

    private suspend fun imageInfo(ctx: Context, f: File): Pair<String, String>? {
        val bmp = sampled(f, 1400) ?: return null
        try {
            cloudUsed++
            val a = Ai.ask(ctx, "Analysiere dieses Bild für eine Dateisuche. Antworte genau in diesem Format und sonst nichts:\n" +
                "BESCHREIBUNG: <ein deutscher Satz>\nSTICHWORTE: <10 kurze Stichwörter auf Deutsch und Englisch, durch Komma getrennt>\n" +
                "TEXT: <jeden lesbaren Text im Bild wörtlich, sonst leer lassen>", bmp, maxTokens = 600)
            fun part(tag: String, next: String?): String {
                val i = a.indexOf(tag); if (i < 0) return ""
                val st = i + tag.length
                val en = next?.let { n -> a.indexOf(n, st).takeIf { it >= 0 } } ?: a.length
                return a.substring(st, en).trim()
            }
            val desc = part("BESCHREIBUNG:", "STICHWORTE:")
            val kw = part("STICHWORTE:", "TEXT:")
            val txt = part("TEXT:", null)
            val clean = if (a.contains("BESCHREIBUNG:")) (txt to "$desc $kw") else ("" to a)
            return clean.first.lowercase() to clean.second.lowercase().replace(',', ' ')
        } finally { bmp.recycle() }
    }

    /** Text layer of a PDF on the phone (first pages), without the cloud. */
    fun pdfLayerText(ctx: Context, f: File): String {
        if (f.length() > 60_000_000L) return ""
        return runCatching {
            com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(ctx)
            com.tom_roush.pdfbox.pdmodel.PDDocument.load(f).use { doc ->
                val st = com.tom_roush.pdfbox.text.PDFTextStripper()
                st.startPage = 1; st.endPage = minOf(8, doc.numberOfPages)
                st.getText(doc)
            }
        }.getOrDefault("")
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

    private suspend fun pdfText(ctx: Context, f: File, allowCloud: Boolean): String? {
        val txt = pdfLayerText(ctx, f)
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
                sb.append(Ai.ask(ctx, "Schreibe den gesamten Text dieser Dokumentseite wörtlich ab. Gib nur den Text aus, keine Kommentare.", bmp, maxTokens = 1500)).append('\n')
            } finally { bmp.recycle() }
        }
        return sb.toString().lowercase()
    }

    /** What the index knows about a file (lower case text and label words), for names and sorting. */
    fun info(ctx: Context, f: File): Pair<String, String>? = runCatching {
        open(ctx).rawQuery("SELECT text, labels FROM docs WHERE path = ?", arrayOf(f.path)).use {
            if (it.moveToFirst()) it.getString(0) to it.getString(1) else null
        }
    }.getOrNull()

    // ───────── searching ─────────

    fun search(ctx: Context, query: String, root: File, limit: Int = 1000): List<File> {
        val words = query.trim().lowercase().split(Regex("\\s+")).map { it.replace("*", "").replace("?", "") }.filter { it.length >= 2 }
        if (words.isEmpty()) return emptyList()
        fun esc(s: String) = s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        val where = words.joinToString(" AND ") { "(text LIKE ? ESCAPE '\\' OR labels LIKE ? ESCAPE '\\')" } + " AND path LIKE ? ESCAPE '\\'"
        val args = ArrayList<String>()
        words.forEach { args.add("%" + esc(it) + "%"); args.add("%" + esc(it) + "%") }
        args.add(esc(root.path.trimEnd('/')) + "/%")
        val out = ArrayList<File>()
        runCatching {
            open(ctx).rawQuery("SELECT path FROM docs WHERE $where ORDER BY mtime DESC LIMIT $limit", args.toTypedArray()).use {
                while (it.moveToNext()) { val f = File(it.getString(0)); if (f.exists()) out.add(f) }
            }
        }
        return out
    }
}
