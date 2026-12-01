package com.teest.filebrowser

import android.content.Context
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

// ───────── shared helpers ─────────

fun esc(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

fun htmlPage(title: String, body: String, dark: Boolean): String {
    val bg = if (dark) "#121212" else "#ffffff"
    val fg = if (dark) "#e6e6e6" else "#1b1b1b"
    val line = if (dark) "#444" else "#cfcfcf"
    val head = if (dark) "#2a2a2a" else "#f0f0f0"
    val link = if (dark) "#8ab4f8" else "#1a56c4"
    return """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${esc(title)}</title><style>
body{margin:0;padding:16px;background:$bg;color:$fg;font:16px/1.55 sans-serif;word-wrap:break-word;overflow-wrap:anywhere}
img{max-width:100%;height:auto}a{color:$link}
table{border-collapse:collapse;margin:12px 0;font-size:14px}
td,th{border:1px solid $line;padding:4px 8px;vertical-align:top;text-align:left}th{background:$head}
.wrap{overflow-x:auto}
.slide{border:1px solid $line;border-radius:12px;padding:14px 16px;margin:0 0 18px}
.slide .num{font-size:12px;opacity:.6;margin-bottom:6px}
.li{margin:2px 0}.mk{display:inline-block;min-width:1.4em}
pre{white-space:pre-wrap}h1,h2,h3{line-height:1.25}
.note{opacity:.7;font-size:13px;border-left:3px solid $line;padding-left:10px;margin:0 0 14px}
.mail-h{background:$head;border-radius:10px;padding:10px 12px;margin-bottom:14px;font-size:14px}
.mail-h b{display:inline-block;min-width:4.5em}
</style></head><body>$body</body></html>"""
}

fun parseXml(b: ByteArray): Element {
    val f = DocumentBuilderFactory.newInstance()
    runCatching { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
    runCatching { f.isExpandEntityReferences = false }
    return f.newDocumentBuilder().parse(ByteArrayInputStream(b)).documentElement
}

fun Element.kids(): List<Element> {
    val out = ArrayList<Element>()
    var n = firstChild
    while (n != null) { if (n is Element) out.add(n); n = n.nextSibling }
    return out
}
val Element.ln: String get() = nodeName.substringAfter(':')
fun Element.kid(name: String): Element? = kids().firstOrNull { it.ln == name }
fun Element.all(name: String): List<Element> {
    val out = ArrayList<Element>()
    fun walk(e: Element) { for (k in e.kids()) { if (k.ln == name) out.add(k); walk(k) } }
    walk(this)
    return out
}

fun ZipFile.bytes(name: String): ByteArray? = getEntry(name)?.let { e -> getInputStream(e).use { it.readBytes() } }
fun ZipFile.xml(name: String): Element? = bytes(name)?.let { runCatching { parseXml(it) }.getOrNull() }

fun resolvePath(baseDir: String, target: String): String {
    if (target.startsWith("/")) return target.trimStart('/')
    val parts = ArrayList<String>()
    for (p in baseDir.split('/') + target.split('/')) {
        when {
            p.isEmpty() || p == "." -> {}
            p == ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
            else -> parts.add(p)
        }
    }
    return parts.joinToString("/")
}

/** Relationship id -> resolved part path (or raw target for external links). */
fun readRels(zip: ZipFile, relsPath: String, baseDir: String): Map<String, String> {
    val root = zip.xml(relsPath) ?: return emptyMap()
    val m = HashMap<String, String>()
    for (r in root.kids()) {
        val t = r.getAttribute("Target")
        m[r.getAttribute("Id")] = if (r.getAttribute("TargetMode") == "External") t else resolvePath(baseDir, t)
    }
    return m
}

private val IMG_OK = setOf("png", "jpg", "jpeg", "gif", "bmp", "webp", "svg")
private var mediaCounter = 0

/** Copies an image part out of the package; returns its path relative to index.html or null if unsupported. */
fun copyMedia(zip: ZipFile, part: String, out: File): String? {
    val ext = part.substringAfterLast('.', "").lowercase()
    if (ext !in IMG_OK) return null
    val data = zip.bytes(part) ?: return null
    val dir = File(out, "media").also { it.mkdirs() }
    val name = "m${mediaCounter++}_" + part.substringAfterLast('/')
    File(dir, name).writeBytes(data)
    return "media/$name"
}

fun tableHtml(rows: List<List<String>>, header: Boolean): String {
    val sb = StringBuilder("<div class=wrap><table>")
    rows.forEachIndexed { i, r ->
        sb.append("<tr>")
        for (c in r) sb.append(if (header && i == 0) "<th>" else "<td>").append(esc(c)).append(if (header && i == 0) "</th>" else "</td>")
        sb.append("</tr>")
    }
    return sb.append("</table></div>").toString()
}

fun paragraphsHtml(text: String): String =
    text.split('\n').joinToString("") { if (it.isBlank()) "<div style='height:.6em'></div>" else "<p>${esc(it)}</p>" }

// ───────── entry point ─────────

private fun head4(f: File): ByteArray = f.inputStream().use { s -> ByteArray(4).also { s.read(it) } }
private fun isZip(f: File) = head4(f).let { it[0] == 'P'.code.toByte() && it[1] == 'K'.code.toByte() }
private fun isCfb(f: File) = head4(f).let { (it[0].toInt() and 0xFF) == 0xD0 && (it[1].toInt() and 0xFF) == 0xCF }
private fun isRtf(f: File) = f.inputStream().use { s -> ByteArray(5).also { s.read(it) } }.toString(Charsets.ISO_8859_1) == "{\\rtf"

/** Converts an office/e-book file to a local HTML page (cached) and returns index.html. */
fun renderDocument(ctx: Context, f: File, dark: Boolean): File {
    val key = "${f.absolutePath.hashCode()}_${f.length()}_${f.lastModified()}_${if (dark) "d" else "l"}"
    val dir = File(ctx.cacheDir, "render/$key")
    val index = File(dir, "index.html")
    if (index.exists()) return index
    dir.deleteRecursively(); dir.mkdirs()
    val body = try {
        val e = f.ext
        when {
            isRtf(f) -> "<h3>${esc(f.name)}</h3>" + paragraphsHtml(rtfToText(f.readText(Charsets.ISO_8859_1)))
            e in CSV_EXT -> renderCsv(f)
            e in MOBI_EXT -> renderMobi(f, dir)
            e == "xps" || e == "oxps" -> renderXps(f)
            isZip(f) -> ZipFile(f).use { z ->
                when {
                    z.getEntry("word/document.xml") != null -> renderDocx(z, dir)
                    z.getEntry("ppt/presentation.xml") != null -> renderPptx(z, dir)
                    z.getEntry("xl/workbook.xml") != null -> renderXlsx(z)
                    else -> throw IllegalStateException("Unbekanntes Dokumentformat")
                }
            }
            isCfb(f) -> renderLegacy(f)
            else -> throw IllegalStateException("Unbekanntes Dokumentformat")
        }
    } catch (t: Throwable) {
        "<h3>Dokument konnte nicht angezeigt werden</h3><p>${esc(t.message ?: t.javaClass.simpleName)}</p>"
    }
    index.writeText(htmlPage(f.name, body, dark))
    return index
}

// ───────── DOCX ─────────

private class DocxCtx(
    val zip: ZipFile, val out: File, val rels: Map<String, String>,
    val styles: Map<String, String>, val numFmt: Map<String, String>,
) { val counters = HashMap<String, Int>() }

private fun renderDocx(z: ZipFile, out: File): String {
    val rels = readRels(z, "word/_rels/document.xml.rels", "word")
    val styles = HashMap<String, String>()
    z.xml("word/styles.xml")?.kids()?.filter { it.ln == "style" }?.forEach {
        styles[it.getAttribute("w:styleId")] = it.kid("name")?.getAttribute("w:val") ?: ""
    }
    val numFmt = HashMap<String, String>()
    z.xml("word/numbering.xml")?.let { root ->
        val abs = HashMap<String, Map<String, String>>()
        for (a in root.kids().filter { it.ln == "abstractNum" }) {
            abs[a.getAttribute("w:abstractNumId")] = a.kids().filter { it.ln == "lvl" }.associate {
                it.getAttribute("w:ilvl") to (it.kid("numFmt")?.getAttribute("w:val") ?: "decimal")
            }
        }
        for (n in root.kids().filter { it.ln == "num" }) {
            val id = n.getAttribute("w:numId")
            val a = abs[n.kid("abstractNumId")?.getAttribute("w:val") ?: ""] ?: continue
            for ((lvl, fmt) in a) numFmt["$id:$lvl"] = fmt
        }
    }
    val c = DocxCtx(z, out, rels, styles, numFmt)
    val body = z.xml("word/document.xml")?.kid("body") ?: return "<p>Leeres Dokument</p>"
    return docxBlocks(body, c)
}

private fun docxBlocks(parent: Element, c: DocxCtx): String {
    val sb = StringBuilder()
    for (k in parent.kids()) when (k.ln) {
        "p" -> sb.append(docxPara(k, c))
        "tbl" -> sb.append(docxTable(k, c))
        "sdt" -> k.kid("sdtContent")?.let { sb.append(docxBlocks(it, c)) }
    }
    return sb.toString()
}

private fun docxTable(t: Element, c: DocxCtx): String {
    val sb = StringBuilder("<div class=wrap><table>")
    for (tr in t.kids().filter { it.ln == "tr" }) {
        sb.append("<tr>")
        for (tc in tr.kids().filter { it.ln == "tc" }) {
            val span = tc.kid("tcPr")?.kid("gridSpan")?.getAttribute("w:val")?.toIntOrNull() ?: 1
            sb.append("<td").append(if (span > 1) " colspan=$span" else "").append(">").append(docxBlocks(tc, c)).append("</td>")
        }
        sb.append("</tr>")
    }
    return sb.append("</table></div>").toString()
}

private fun on(e: Element?): Boolean = e != null && e.getAttribute("w:val").let { it != "0" && it != "false" && it != "none" }

private fun docxRun(r: Element, c: DocxCtx): String {
    val sb = StringBuilder()
    for (k in r.kids()) when (k.ln) {
        "t" -> sb.append(esc(k.textContent))
        "tab" -> sb.append("&emsp;")
        "br", "cr" -> sb.append("<br>")
        "noBreakHyphen" -> sb.append("-")
        "drawing", "pict" -> {
            val ids = k.all("blip").map { it.getAttribute("r:embed") } + k.all("imagedata").map { it.getAttribute("r:id") }
            for (id in ids) {
                val part = c.rels[id] ?: continue
                val rel = copyMedia(c.zip, part, c.out)
                sb.append(if (rel != null) "<img src=\"$rel\">" else "<i>[Bild: ${esc(part.substringAfterLast('/'))}]</i>")
            }
        }
    }
    var html = sb.toString()
    if (html.isEmpty()) return ""
    val rpr = r.kid("rPr") ?: return html
    val css = StringBuilder()
    rpr.kid("color")?.getAttribute("w:val")?.takeIf { it.length == 6 && it != "auto" }?.let { css.append("color:#$it;") }
    rpr.kid("sz")?.getAttribute("w:val")?.toIntOrNull()?.let { css.append("font-size:${it / 2.0}pt;") }
    rpr.kid("highlight")?.getAttribute("w:val")?.takeIf { it != "none" }?.let { css.append("background:#ffeb3b66;") }
    if (css.isNotEmpty()) html = "<span style=\"$css\">$html</span>"
    if (on(rpr.kid("b"))) html = "<b>$html</b>"
    if (on(rpr.kid("i"))) html = "<i>$html</i>"
    if (on(rpr.kid("u"))) html = "<u>$html</u>"
    if (on(rpr.kid("strike"))) html = "<s>$html</s>"
    when (rpr.kid("vertAlign")?.getAttribute("w:val")) {
        "superscript" -> html = "<sup>$html</sup>"
        "subscript" -> html = "<sub>$html</sub>"
    }
    return html
}

private fun docxInline(p: Element, c: DocxCtx): String {
    val sb = StringBuilder()
    for (k in p.kids()) when (k.ln) {
        "r" -> sb.append(docxRun(k, c))
        "hyperlink" -> {
            val href = c.rels[k.getAttribute("r:id")]
            val inner = docxInline(k, c)
            sb.append(if (href != null && href.startsWith("http")) "<a href=\"${esc(href)}\">$inner</a>" else inner)
        }
        "ins", "smartTag", "fldSimple" -> sb.append(docxInline(k, c))
        "sdt" -> k.kid("sdtContent")?.let { sb.append(docxInline(it, c)) }
    }
    return sb.toString()
}

private fun docxPara(p: Element, c: DocxCtx): String {
    val ppr = p.kid("pPr")
    val styleId = ppr?.kid("pStyle")?.getAttribute("w:val").orEmpty()
    val sname = (c.styles[styleId] ?: styleId).lowercase()
    var tag = "p"
    val m = Regex("(?:heading|berschrift) ?(\\d)").find(sname)
    if (m != null) tag = "h${m.groupValues[1].toInt().coerceIn(1, 6)}"
    else if (sname == "title") tag = "h1" else if (sname == "subtitle") tag = "h2"
    val align = when (ppr?.kid("jc")?.getAttribute("w:val")) {
        "center" -> "text-align:center;"; "right", "end" -> "text-align:right;"; "both" -> "text-align:justify;"; else -> ""
    }
    val inner = docxInline(p, c)
    val numPr = ppr?.kid("numPr")
    val numId = numPr?.kid("numId")?.getAttribute("w:val")
    if (numId != null && numId != "0") {
        val lvl = numPr.kid("ilvl")?.getAttribute("w:val") ?: "0"
        val fmt = c.numFmt["$numId:$lvl"] ?: "bullet"
        val marker = if (fmt == "bullet") "•" else {
            val key = "$numId:$lvl"
            val n = (c.counters[key] ?: 0) + 1
            c.counters[key] = n
            "$n."
        }
        val indent = ((lvl.toIntOrNull() ?: 0) + 1) * 1.5
        return "<div class=li style=\"margin-left:${indent}em;$align\"><span class=mk>$marker</span>$inner</div>"
    }
    if (inner.isBlank()) return "<div style='height:.6em'></div>"
    return "<$tag style=\"$align\">$inner</$tag>"
}

// ───────── PPTX ─────────

private fun renderPptx(z: ZipFile, out: File): String {
    val pres = z.xml("ppt/presentation.xml") ?: return "<p>Leere Präsentation</p>"
    val rels = readRels(z, "ppt/_rels/presentation.xml.rels", "ppt")
    val ids = pres.all("sldId").map { it.getAttribute("r:id") }
    val sb = StringBuilder()
    ids.forEachIndexed { i, id ->
        val path = rels[id] ?: return@forEachIndexed
        val slide = z.xml(path) ?: return@forEachIndexed
        val dir = path.substringBeforeLast('/', "")
        val relsPath = "$dir/_rels/${path.substringAfterLast('/')}.rels"
        val srels = readRels(z, relsPath, dir)
        sb.append("<section class=slide><div class=num>Folie ${i + 1}</div>")
        slide.all("spTree").firstOrNull()?.let { sb.append(pptxShapes(it, z, srels, out)) }
        sb.append("</section>")
    }
    return sb.toString().ifEmpty { "<p>Keine Folien gefunden</p>" }
}

private fun pptxShapes(tree: Element, z: ZipFile, rels: Map<String, String>, out: File): String {
    val sb = StringBuilder()
    for (k in tree.kids()) when (k.ln) {
        "sp" -> {
            val ph = k.all("ph").firstOrNull()?.getAttribute("type").orEmpty()
            val hasPh = k.all("ph").isNotEmpty()
            if (ph in setOf("ftr", "sldNum", "dt")) continue
            val title = ph == "title" || ph == "ctrTitle"
            val sub = ph == "subTitle"
            val body = k.kid("txBody") ?: continue
            for (p in body.kids().filter { it.ln == "p" }) {
                val text = StringBuilder()
                for (r in p.kids()) when (r.ln) {
                    "r", "fld" -> {
                        var t = esc(r.kid("t")?.textContent.orEmpty())
                        val rp = r.kid("rPr")
                        if (rp?.getAttribute("b") == "1") t = "<b>$t</b>"
                        if (rp?.getAttribute("i") == "1") t = "<i>$t</i>"
                        text.append(t)
                    }
                    "br" -> text.append("<br>")
                }
                if (text.isEmpty()) continue
                val ppr = p.kid("pPr")
                val lvl = ppr?.getAttribute("lvl")?.toIntOrNull() ?: 0
                val bullet = ppr != null && (ppr.kid("buChar") != null || ppr.kid("buAutoNum") != null) ||
                    (hasPh && !title && !sub && ppr?.kid("buNone") == null)
                when {
                    title -> sb.append("<h2>$text</h2>")
                    sub -> sb.append("<h3>$text</h3>")
                    bullet -> sb.append("<div class=li style=\"margin-left:${(lvl + 1) * 1.3}em\"><span class=mk>•</span>$text</div>")
                    else -> sb.append("<p>$text</p>")
                }
            }
        }
        "pic" -> k.all("blip").firstOrNull()?.let { b ->
            val part = rels[b.getAttribute("r:embed")]
            val rel = part?.let { copyMedia(z, it, out) }
            if (rel != null) sb.append("<p><img src=\"$rel\"></p>")
        }
        "graphicFrame" -> k.all("tbl").firstOrNull()?.let { tbl ->
            val rows = tbl.kids().filter { it.ln == "tr" }.map { tr ->
                tr.kids().filter { it.ln == "tc" }.map { tc ->
                    tc.all("p").joinToString("\n") { p -> p.all("t").joinToString("") { it.textContent } }
                }
            }
            sb.append(tableHtml(rows, true))
        }
        "grpSp" -> sb.append(pptxShapes(k, z, rels, out))
    }
    return sb.toString()
}

// ───────── XLSX ─────────

private fun colIndex(ref: String): Int {
    var n = 0
    for (ch in ref) { if (ch in 'A'..'Z') n = n * 26 + (ch - 'A' + 1) else break }
    return n - 1
}

private fun fmtNum(d: Double): String =
    if (d == Math.floor(d) && Math.abs(d) < 1e15) d.toLong().toString()
    else java.math.BigDecimal(d).round(java.math.MathContext(12)).stripTrailingZeros().toPlainString()

fun excelDate(serial: Double): String {
    val days = Math.floor(serial).toLong()
    val secs = Math.round((serial - days) * 86400.0)
    val dt = java.time.LocalDate.of(1899, 12, 30).plusDays(days).atStartOfDay().plusSeconds(secs)
    return if (serial < 1.0) dt.toLocalTime().toString().take(8)
    else if (secs == 0L) dt.toLocalDate().toString() else dt.toLocalDate().toString() + " " + dt.toLocalTime().toString().take(5)
}

private fun renderXlsx(z: ZipFile): String {
    val shared = ArrayList<String>()
    z.xml("xl/sharedStrings.xml")?.kids()?.filter { it.ln == "si" }?.forEach { si ->
        shared.add(si.kids().filter { it.ln == "t" || it.ln == "r" }.joinToString("") { k ->
            if (k.ln == "t") k.textContent else k.kid("t")?.textContent.orEmpty()
        })
    }
    // date styles
    val dateXf = HashSet<Int>()
    z.xml("xl/styles.xml")?.let { st ->
        val custom = HashMap<Int, String>()
        st.kid("numFmts")?.kids()?.forEach { custom[it.getAttribute("numFmtId").toIntOrNull() ?: -1] = it.getAttribute("formatCode") }
        st.kid("cellXfs")?.kids()?.forEachIndexed { i, xf ->
            val id = xf.getAttribute("numFmtId").toIntOrNull() ?: 0
            val builtin = id in 14..22 || id in 27..36 || id in 45..47 || id in 50..58
            val cf = custom[id]?.replace(Regex("\"[^\"]*\""), "")?.replace(Regex("\\[[^]]*]"), "")
            if (builtin || (cf != null && Regex("[ymdhs]", RegexOption.IGNORE_CASE).containsMatchIn(cf))) dateXf.add(i)
        }
    }
    val wb = z.xml("xl/workbook.xml") ?: return "<p>Leere Arbeitsmappe</p>"
    val rels = readRels(z, "xl/_rels/workbook.xml.rels", "xl")
    val sb = StringBuilder("<p class=note>Druckvorschau: Werte und Text, keine Formeln, Diagramme oder Formatierung.</p>")
    for (sh in wb.all("sheet")) {
        val path = rels[sh.getAttribute("r:id")] ?: continue
        if ((z.getEntry(path)?.size ?: 0) > 40L * 1024 * 1024) { sb.append("<h3>${esc(sh.getAttribute("name"))}</h3><p>Blatt zu groß für die Vorschau.</p>"); continue }
        val root = z.xml(path) ?: continue
        val rows = ArrayList<List<String>>()
        var truncated = false
        val data = root.kid("sheetData")?.kids().orEmpty()
        for (row in data) {
            if (rows.size >= 3000) { truncated = true; break }
            val cells = ArrayList<String>()
            for (c in row.kids().filter { it.ln == "c" }) {
                val idx = colIndex(c.getAttribute("r"))
                if (idx !in 0 until 60) continue
                while (cells.size <= idx) cells.add("")
                val v = c.kid("v")?.textContent.orEmpty()
                cells[idx] = when (c.getAttribute("t")) {
                    "s" -> shared.getOrElse(v.toIntOrNull() ?: -1) { "" }
                    "inlineStr" -> c.all("t").joinToString("") { it.textContent }
                    "b" -> if (v == "1") "WAHR" else "FALSCH"
                    "str", "e" -> v
                    else -> v.toDoubleOrNull()?.let { d ->
                        if ((c.getAttribute("s").toIntOrNull() ?: -1) in dateXf) excelDate(d) else fmtNum(d)
                    } ?: v
                }
            }
            rows.add(cells)
        }
        val width = rows.maxOfOrNull { it.size } ?: 0
        sb.append("<h3>${esc(sh.getAttribute("name"))}</h3>")
        if (rows.isEmpty()) sb.append("<p>Leer</p>")
        else sb.append(tableHtml(rows.map { r -> r + List(width - r.size) { "" } }, false))
        if (truncated) sb.append("<p class=note>… gekürzt auf 3000 Zeilen</p>")
    }
    return sb.toString()
}

// ───────── CSV ─────────

private fun renderCsv(f: File): String {
    val text = f.inputStream().use { it.readNBytes(8 * 1024 * 1024).toString(Charsets.UTF_8) }.removePrefix("﻿")
    val delim = when (f.ext) {
        "tsv" -> '\t'; "psv" -> '|'; "ssv" -> ';'
        else -> {
            val first = text.lineSequence().firstOrNull().orEmpty()
            listOf(',', ';', '\t', '|').maxByOrNull { d -> first.count { it == d } } ?: ','
        }
    }
    val rows = ArrayList<List<String>>()
    var cur = ArrayList<String>(); val cell = StringBuilder()
    var q = false; var i = 0
    while (i < text.length && rows.size < 5000) {
        val ch = text[i]
        when {
            q && ch == '"' -> if (i + 1 < text.length && text[i + 1] == '"') { cell.append('"'); i++ } else q = false
            q -> cell.append(ch)
            ch == '"' -> q = true
            ch == delim -> { cur.add(cell.toString()); cell.setLength(0) }
            ch == '\n' || ch == '\r' -> {
                if (ch == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                cur.add(cell.toString()); cell.setLength(0); rows.add(cur); cur = ArrayList()
            }
            else -> cell.append(ch)
        }
        i++
    }
    if (cell.isNotEmpty() || cur.isNotEmpty()) { cur.add(cell.toString()); rows.add(cur) }
    if (rows.isEmpty()) return "<p>Leer</p>"
    val width = rows.maxOf { it.size }
    val note = if (rows.size >= 5000) "<p class=note>… gekürzt auf 5000 Zeilen</p>" else ""
    return tableHtml(rows.map { r -> r + List(width - r.size) { "" } }, true) + note
}

// ───────── RTF ─────────

private val RTF_SKIP = setOf("fonttbl", "colortbl", "stylesheet", "info", "pict", "header", "footer", "footnote", "object",
    "themedata", "colorschememapping", "latentstyles", "datastore", "listtable", "listoverridetable", "rsidtbl",
    "generator", "xmlnstbl", "fldinst", "headerl", "headerr", "footerl", "footerr", "private")

fun rtfToText(s: String): String {
    val sb = StringBuilder()
    val stack = ArrayList<Boolean>()
    var skip = false
    var uc = 1
    var i = 0
    val n = s.length
    while (i < n) {
        val ch = s[i]
        when (ch) {
            '{' -> { stack.add(skip); i++ }
            '}' -> { if (stack.isNotEmpty()) skip = stack.removeAt(stack.lastIndex); i++ }
            '\\' -> {
                i++
                if (i >= n) break
                val c = s[i]
                when {
                    c == '\\' || c == '{' || c == '}' -> { if (!skip) sb.append(c); i++ }
                    c == '\'' -> {
                        val hex = s.substring(i + 1, minOf(n, i + 3))
                        if (!skip) hex.toIntOrNull(16)?.let { sb.append(String(byteArrayOf(it.toByte()), charset("windows-1252"))) }
                        i += 3
                    }
                    c == '*' -> { skip = true; i++ }
                    c == '~' -> { if (!skip) sb.append(' '); i++ }
                    c == '_' -> { if (!skip) sb.append('-'); i++ }
                    c.isLetter() -> {
                        var e = i
                        while (e < n && s[e].isLetter()) e++
                        val word = s.substring(i, e)
                        var ps = e
                        if (ps < n && (s[ps] == '-' || s[ps].isDigit())) { ps++; while (ps < n && s[ps].isDigit()) ps++ }
                        val param = s.substring(e, ps).toIntOrNull()
                        i = if (ps < n && s[ps] == ' ') ps + 1 else ps
                        if (word in RTF_SKIP) skip = true
                        if (!skip) when (word) {
                            "par", "line", "sect", "page" -> sb.append('\n')
                            "tab" -> sb.append('\t')
                            "bullet" -> sb.append('•')
                            "endash" -> sb.append('–'); "emdash" -> sb.append('—')
                            "lquote" -> sb.append('‘'); "rquote" -> sb.append('’')
                            "ldblquote" -> sb.append('“'); "rdblquote" -> sb.append('”')
                            "uc" -> uc = param ?: 1
                            "u" -> if (param != null) {
                                sb.append((if (param < 0) param + 65536 else param).toChar())
                                var skipN = uc
                                while (skipN > 0 && i < n) {
                                    if (s.startsWith("\\'", i)) i += 4 else i++
                                    skipN--
                                }
                            }
                        }
                    }
                    else -> i++
                }
            }
            '\r', '\n' -> i++
            else -> { if (!skip) sb.append(ch); i++ }
        }
    }
    return sb.toString()
}

// ───────── XPS / OpenXPS (text only) ─────────

private fun renderXps(f: File): String = ZipFile(f).use { z ->
    val pages = z.entries().asSequence().map { it.name }
        .filter { Regex(".*/Pages/[^/]+\\.f?page$", RegexOption.IGNORE_CASE).matches(it) }
        .sortedWith { a, b ->
            val x = Regex("\\d+").findAll(a).lastOrNull()?.value?.toBigInteger() ?: java.math.BigInteger.ZERO
            val y = Regex("\\d+").findAll(b).lastOrNull()?.value?.toBigInteger() ?: java.math.BigInteger.ZERO
            x.compareTo(y)
        }.toList()
    if (pages.isEmpty()) return@use "<p>Keine Seiten gefunden</p>"
    val sb = StringBuilder("<p class=note>Textvorschau: Layout, Bilder und Grafiken werden nicht dargestellt.</p>")
    pages.forEachIndexed { i, name ->
        val root = z.xml(name) ?: return@forEachIndexed
        class Run(val y: Double, val x: Double, val t: String)
        val runs = root.all("Glyphs").mapNotNull { g ->
            val t = g.getAttribute("UnicodeString")
            if (t.isEmpty()) null else Run(
                g.getAttribute("OriginY").toDoubleOrNull() ?: 0.0, g.getAttribute("OriginX").toDoubleOrNull() ?: 0.0, t)
        }
        sb.append("<section class=slide><div class=num>Seite ${i + 1}</div>")
        runs.groupBy { Math.round(it.y / 4.0) }.toSortedMap().values.forEach { line ->
            sb.append("<div>").append(esc(line.sortedBy { it.x }.joinToString(" ") { it.t })).append("</div>")
        }
        sb.append("</section>")
    }
    sb.toString()
}
