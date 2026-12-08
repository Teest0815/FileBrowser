package com.teest.filebrowser.pdfmaker

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.teest.filebrowser.kit.Kit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private var keyCounter = 0L

/** Look of one character. Sizes are in pt (the PDF page is 595 x 842 pt). */
data class CS(
    val bold: Boolean = false, val italic: Boolean = false, val underline: Boolean = false, val strike: Boolean = false,
    val color: Int = 0xFF000000.toInt(), val size: Int = 12, val font: Int = 0,   // font: 0 sans, 1 serif, 2 mono
)

/** One block of a document: kind is "text" (a paragraph), "table", "image", "break" (page break) or "line". */
class Blk(val kind: String) {
    val key = keyCounter++
    var tfv by mutableStateOf(TextFieldValue(""))
    var cs by mutableStateOf<List<CS>>(emptyList())      // one entry per character of the text
    var base by mutableStateOf(CS())                      // look of an empty paragraph
    var typing by mutableStateOf<CS?>(null)               // look for the next typed characters (set from the toolbar)
    var align by mutableIntStateOf(0)                     // 0 left, 1 centre, 2 right
    var list by mutableIntStateOf(0)                      // 0 none, 1 bullets, 2 numbers
    var rows by mutableStateOf(listOf(listOf("", ""), listOf("", "")))
    var header by mutableStateOf(true)
    var path by mutableStateOf("")
    var pct by mutableFloatStateOf(1f)
    var wrap by mutableStateOf(false)                      // image: text flows around it (PDF)

    val text: String get() = tfv.text

    fun setText(t: String, style: CS) { tfv = TextFieldValue(t, TextRange(t.length)); cs = List(t.length) { style }; base = style }

    fun toJson(): JSONObject {
        val runs = JSONArray()
        var i = 0
        while (i < cs.size) {
            var j = i; while (j < cs.size && cs[j] == cs[i]) j++
            runs.put(run(j - i, cs[i])); i = j
        }
        return JSONObject().put("k", kind).put("t", text).put("c", runs).put("d", run(0, base)).put("a", align).put("l", list)
            .put("r", JSONArray(rows.map { JSONArray(it) })).put("h", header).put("p", path).put("w", pct.toDouble()).put("wr", wrap)
    }

    companion object {
        private fun run(n: Int, c: CS) = JSONArray().put(n)
            .put((if (c.bold) 1 else 0) or (if (c.italic) 2 else 0) or (if (c.underline) 4 else 0) or (if (c.strike) 8 else 0))
            .put(c.color).put(c.size).put(c.font)

        private fun style(a: JSONArray) = a.getInt(1).let { f ->
            CS((f and 1) != 0, (f and 2) != 0, (f and 4) != 0, (f and 8) != 0, a.getInt(2), a.getInt(3), a.getInt(4))
        }

        fun fromJson(o: JSONObject) = Blk(o.getString("k")).also {
            val t = o.optString("t")
            it.align = o.optInt("a"); it.header = o.optBoolean("h", true); it.path = o.optString("p"); it.pct = o.optDouble("w", 1.0).toFloat(); it.wrap = o.optBoolean("wr")
            it.list = o.optInt("l")
            val r = o.optJSONArray("r")
            if (r != null && r.length() > 0) it.rows = (0 until r.length()).map { i -> val row = r.getJSONArray(i); (0 until row.length()).map { j -> row.getString(j) } }
            val runs = o.optJSONArray("c")
            val out = ArrayList<CS>()
            if (runs != null) for (i in 0 until runs.length()) { val a = runs.getJSONArray(i); val s = style(a); repeat(a.getInt(0)) { out.add(s) } }
            else {   // older documents: one style for the whole paragraph
                val st = o.optInt("s", 2)
                val s = CS(bold = o.optBoolean("b") || st < 2, italic = o.optBoolean("i"), size = when (st) { 0 -> 26; 1 -> 18; else -> 12 })
                repeat(t.length) { out.add(s) }
            }
            it.tfv = TextFieldValue(t)
            it.cs = if (out.size == t.length) out else List(t.length) { CS() }
            o.optJSONArray("d")?.let { d -> it.base = style(d) } ?: it.cs.firstOrNull()?.let { s -> it.base = s }
        }
    }
}

class Doc(val id: String) {
    var title by mutableStateOf("Neues Dokument")
    var pageNumbers by mutableStateOf(true)
    var margin by mutableIntStateOf(50)                    // pt: 25 narrow, 50 normal, 70 wide
    var landscape by mutableStateOf(false)
    var header by mutableStateOf("")
    var footer by mutableStateOf("")
    val blocks = mutableStateListOf<Blk>()

    val pageW: Int get() = if (landscape) 842 else 595
    val pageH: Int get() = if (landscape) 595 else 842

    fun toJson() = JSONObject().put("title", title).put("pn", pageNumbers).put("m", margin).put("ls", landscape).put("hd", header).put("ft", footer).put("blocks", JSONArray(blocks.map { it.toJson() }))
}

/** Documents are kept as small JSON files, so they can be edited again later. */
object Store {
    private val dir get() = File(Kit.app.filesDir, "pdfmaker").also { it.mkdirs() }

    fun newDoc(): Doc = Doc(System.currentTimeMillis().toString()).also {
        it.blocks.add(Blk("text").apply { setText("Titel", CS(bold = true, size = 26)); align = 1 })
        it.blocks.add(Blk("text"))
    }

    fun save(d: Doc) { try { File(dir, d.id + ".json").writeText(d.toJson().toString()) } catch (_: Throwable) { } }

    fun load(id: String): Doc? = try {
        val o = JSONObject(File(dir, "$id.json").readText())
        Doc(id).also { d ->
            d.title = o.optString("title", "Dokument"); d.pageNumbers = o.optBoolean("pn", true)
            d.margin = o.optInt("m", 50); d.landscape = o.optBoolean("ls"); d.header = o.optString("hd"); d.footer = o.optString("ft")
            val a = o.getJSONArray("blocks"); for (i in 0 until a.length()) d.blocks.add(Blk.fromJson(a.getJSONObject(i)))
            if (d.blocks.isEmpty()) d.blocks.add(Blk("text"))
        }
    } catch (_: Throwable) { null }

    /** id, title, last change, newest first */
    fun list(): List<Triple<String, String, Long>> = (dir.listFiles() ?: emptyArray()).filter { it.extension == "json" }.mapNotNull {
        try { Triple(it.nameWithoutExtension, JSONObject(it.readText()).optString("title", "Dokument"), it.lastModified()) } catch (_: Throwable) { null }
    }.sortedByDescending { it.third }

    fun delete(id: String) { File(dir, "$id.json").delete() }
}
