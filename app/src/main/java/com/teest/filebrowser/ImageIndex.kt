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
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.yield
import java.io.File
import kotlin.coroutines.resume

/**
 * Index of what is in pictures (text via OCR, things via image labels) and in scanned PDFs (OCR), kept on the phone
 * in a small SQLite file. Built in the background; the search uses it for "Bildinhalt & Scans".
 */
object ImageIndex {
    var running by mutableStateOf(false)
    var done by mutableIntStateOf(0)
    var total by mutableIntStateOf(0)
    var current by mutableStateOf("")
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
        running = true; done = 0; total = 0; current = "Dateien suchen …"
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
        for (r in roots) {
            r.walkTopDown().onEnter { !skipDir(it, roots) }.forEach { f ->
                if (f.isFile && (f.ext in IMAGE_EXT || f.ext == "pdf") && f.length() > 20_000 && known[f.path] != f.lastModified()) files.add(f)
            }
            yield()
        }
        files.sortByDescending { it.lastModified() }
        total = files.size
        for (f in files) {
            if (!scope.isActive || job?.isActive == false) break
            current = f.name
            val (text, labels) = runCatching { read(ctx, f) }.getOrDefault("" to "")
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

    /** Text (original case) and label words of a picture or PDF, without storing anything. */
    suspend fun read(ctx: Context, f: File): Pair<String, String> =
        if (f.ext == "pdf") pdfText(ctx, f) to "" else imageInfo(f)

    /** Label words in German (first the German ones) for display and folder names. */
    fun germanLabels(labels: String): List<String> =
        labels.split(' ').filter { it.isNotBlank() }.mapNotNull { l -> DE_LABELS[l]?.split(' ')?.firstOrNull() }.distinct()

    private fun sampled(f: File, maxDim: Int): Bitmap? {
        if (f.ext in IMAGE_CUSTOM_EXT) return decodeCustomImage(f)
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var sm = 1
        while (maxOf(o.outWidth, o.outHeight) / sm > maxDim) sm *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sm })
    }

    private suspend fun imageInfo(f: File): Pair<String, String> {
        val bmp = sampled(f, 1600) ?: return "" to ""
        try {
            val text = recognizeLines(bmp).joinToString("") { it.text + if (it.eol) "\n" else " " }
            val labels = labelImage(bmp)
            val words = labels.map { it.lowercase() }.flatMap { l -> listOf(l) + (DE_LABELS[l]?.split(' ') ?: emptyList()) }
            return text to words.distinct().joinToString(" ")
        } finally { bmp.recycle() }
    }

    private suspend fun pdfText(ctx: Context, f: File): String {
        if (f.length() > 60_000_000L) return ""
        var txt = ""
        runCatching {
            com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(ctx)
            com.tom_roush.pdfbox.pdmodel.PDDocument.load(f).use { doc ->
                val st = com.tom_roush.pdfbox.text.PDFTextStripper()
                st.startPage = 1; st.endPage = minOf(8, doc.numberOfPages)
                txt = st.getText(doc)
            }
        }
        if (txt.trim().length >= 40) return txt
        // a scan: no text layer, read the first pages like pictures
        val sb = StringBuilder()
        runCatching {
            ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { r ->
                    for (i in 0 until minOf(6, r.pageCount)) {
                        val bmp = r.openPage(i).use { p ->
                            val w = 1400
                            val h = (w * p.height / p.width.toFloat()).toInt().coerceIn(200, 3000)
                            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
                                b.eraseColor(android.graphics.Color.WHITE)
                                p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            }
                        }
                        sb.append(recognizeLines(bmp).joinToString("") { it.text + if (it.eol) "\n" else " " }).append('\n')
                        bmp.recycle()
                    }
                }
            }
        }
        return sb.toString()
    }

    private val labeler by lazy { ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.62f).build()) }

    /** What is in the picture (English names, as the model knows them). */
    suspend fun labelImage(bmp: Bitmap): List<String> = suspendCancellableCoroutine { cont ->
        runCatching {
            labeler.process(InputImage.fromBitmap(bmp, 0))
                .addOnSuccessListener { r -> if (cont.isActive) cont.resume(r.map { it.text }) }
                .addOnFailureListener { if (cont.isActive) cont.resume(emptyList()) }
        }.onFailure { if (cont.isActive) cont.resume(emptyList()) }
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

/** German words for the labels the model finds most often (so "Hund" or "Strand" find the pictures). */
private val DE_LABELS: Map<String, String> = mapOf(
    "dog" to "hund", "cat" to "katze kater", "bird" to "vogel", "horse" to "pferd", "fish" to "fisch", "animal" to "tier", "pet" to "haustier",
    "insect" to "insekt", "butterfly" to "schmetterling", "cow" to "kuh rind", "sheep" to "schaf", "rabbit" to "hase kaninchen",
    "flower" to "blume blüte", "plant" to "pflanze", "tree" to "baum", "garden" to "garten", "leaf" to "blatt", "grass" to "gras wiese", "forest" to "wald",
    "sky" to "himmel", "cloud" to "wolke wolken", "sun" to "sonne", "sunset" to "sonnenuntergang", "sunrise" to "sonnenaufgang", "night" to "nacht",
    "mountain" to "berg berge", "hill" to "hügel", "snow" to "schnee", "ice" to "eis", "sea" to "meer", "ocean" to "ozean meer", "beach" to "strand",
    "water" to "wasser", "lake" to "see", "river" to "fluss", "waterfall" to "wasserfall", "sand" to "sand", "island" to "insel", "landscape" to "landschaft",
    "food" to "essen speise", "dish" to "gericht essen", "meal" to "mahlzeit essen", "fruit" to "obst frucht", "vegetable" to "gemüse", "dessert" to "nachtisch dessert",
    "cake" to "kuchen torte", "pizza" to "pizza", "drink" to "getränk trinken", "coffee" to "kaffee", "bread" to "brot", "meat" to "fleisch", "cuisine" to "küche essen",
    "car" to "auto wagen", "vehicle" to "fahrzeug", "bicycle" to "fahrrad rad", "motorcycle" to "motorrad", "bus" to "bus", "train" to "zug bahn", "airplane" to "flugzeug",
    "aircraft" to "flugzeug", "boat" to "boot", "ship" to "schiff", "truck" to "lkw laster", "road" to "straße weg", "street" to "straße", "bridge" to "brücke",
    "building" to "gebäude haus", "house" to "haus", "tower" to "turm", "church" to "kirche", "castle" to "burg schloss", "city" to "stadt", "skyscraper" to "hochhaus wolkenkratzer",
    "room" to "zimmer raum", "furniture" to "möbel", "table" to "tisch", "chair" to "stuhl", "sofa" to "sofa couch", "bed" to "bett", "kitchen" to "küche", "window" to "fenster",
    "person" to "person mensch", "people" to "menschen leute", "face" to "gesicht", "smile" to "lächeln", "child" to "kind", "baby" to "baby", "hair" to "haare", "crowd" to "menge",
    "selfie" to "selfie", "clothing" to "kleidung", "shoe" to "schuh", "hat" to "hut mütze", "glasses" to "brille", "jeans" to "jeans hose", "dress" to "kleid",
    "sport" to "sport", "ball" to "ball", "football" to "fußball", "concert" to "konzert", "stage" to "bühne", "fireworks" to "feuerwerk", "party" to "feier party",
    "toy" to "spielzeug", "book" to "buch", "paper" to "papier", "text" to "text", "screenshot" to "bildschirmfoto", "art" to "kunst", "painting" to "gemälde", "poster" to "plakat",
    "phone" to "handy telefon", "computer" to "computer rechner", "laptop" to "laptop", "screen" to "bildschirm", "television" to "fernseher", "camera" to "kamera",
    "wedding" to "hochzeit", "christmas" to "weihnachten", "birthday" to "geburtstag", "fashion" to "mode", "jewellery" to "schmuck", "tattoo" to "tattoo",
)
