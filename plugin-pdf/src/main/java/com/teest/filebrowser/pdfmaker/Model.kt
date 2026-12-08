package com.teest.filebrowser.pdfmaker

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.teest.filebrowser.kit.Kit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private var keyCounter = 0L

/** One building block of a document: kind is "text", "table", "image", "break" (page break) or "line". */
class Blk(val kind: String) {
    val key = keyCounter++
    var text by mutableStateOf("")
    var style by mutableIntStateOf(2)          // 0 title, 1 heading, 2 body
    var bold by mutableStateOf(false)
    var italic by mutableStateOf(false)
    var align by mutableIntStateOf(0)          // 0 left, 1 centre, 2 right
    var rows by mutableStateOf(listOf(listOf("", ""), listOf("", "")))
    var header by mutableStateOf(true)
    var path by mutableStateOf("")
    var pct by mutableFloatStateOf(1f)

    fun toJson() = JSONObject().put("k", kind).put("t", text).put("s", style).put("b", bold).put("i", italic).put("a", align)
        .put("r", JSONArray(rows.map { JSONArray(it) })).put("h", header).put("p", path).put("w", pct.toDouble())

    companion object {
        fun fromJson(o: JSONObject) = Blk(o.getString("k")).also {
            it.text = o.optString("t"); it.style = o.optInt("s", 2); it.bold = o.optBoolean("b"); it.italic = o.optBoolean("i")
            it.align = o.optInt("a"); it.header = o.optBoolean("h", true); it.path = o.optString("p"); it.pct = o.optDouble("w", 1.0).toFloat()
            val r = o.optJSONArray("r")
            if (r != null && r.length() > 0) it.rows = (0 until r.length()).map { i -> val row = r.getJSONArray(i); (0 until row.length()).map { j -> row.getString(j) } }
        }
    }
}

class Doc(val id: String) {
    var title by mutableStateOf("Neues Dokument")
    var pageNumbers by mutableStateOf(true)
    val blocks = mutableStateListOf<Blk>()

    fun toJson() = JSONObject().put("title", title).put("pn", pageNumbers).put("blocks", JSONArray(blocks.map { it.toJson() }))
}

/** Documents are kept as small JSON files, so they can be edited again later. */
object Store {
    private val dir get() = File(Kit.app.filesDir, "pdfmaker").also { it.mkdirs() }

    fun newDoc(): Doc = Doc(System.currentTimeMillis().toString()).also { it.blocks.add(Blk("text").apply { style = 0; text = "Titel" }) }

    fun save(d: Doc) { try { File(dir, d.id + ".json").writeText(d.toJson().toString()) } catch (_: Throwable) { } }

    fun load(id: String): Doc? = try {
        val o = JSONObject(File(dir, "$id.json").readText())
        Doc(id).also { d ->
            d.title = o.optString("title", "Dokument"); d.pageNumbers = o.optBoolean("pn", true)
            val a = o.getJSONArray("blocks"); for (i in 0 until a.length()) d.blocks.add(Blk.fromJson(a.getJSONObject(i)))
        }
    } catch (_: Throwable) { null }

    /** id, title, last change, newest first */
    fun list(): List<Triple<String, String, Long>> = (dir.listFiles() ?: emptyArray()).filter { it.extension == "json" }.mapNotNull {
        try { Triple(it.nameWithoutExtension, JSONObject(it.readText()).optString("title", "Dokument"), it.lastModified()) } catch (_: Throwable) { null }
    }.sortedByDescending { it.third }

    fun delete(id: String) { File(dir, "$id.json").delete() }
}
