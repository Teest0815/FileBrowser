package com.teest.filebrowser.pdfmaker

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private fun esc(t: String) = t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

private fun hex(c: Int) = "%06X".format(c and 0xFFFFFF)

private fun font(f: Int) = when (f) { 1 -> "Times New Roman"; 2 -> "Courier New"; else -> "Arial" }

private fun run(text: String, c: CS): String {
    val rpr = StringBuilder("<w:rPr><w:rFonts w:ascii=\"${font(c.font)}\" w:hAnsi=\"${font(c.font)}\" w:cs=\"${font(c.font)}\"/>")
    if (c.bold) rpr.append("<w:b/>")
    if (c.italic) rpr.append("<w:i/>")
    if (c.strike) rpr.append("<w:strike/>")
    rpr.append("<w:color w:val=\"${hex(c.color)}\"/><w:sz w:val=\"${c.size * 2}\"/>")
    if (c.underline) rpr.append("<w:u w:val=\"single\"/>")
    rpr.append("</w:rPr>")
    val parts = text.split('\n')
    val body = parts.joinToString("<w:br/>") { line -> line.split('\t').joinToString("<w:tab/>") { "<w:t xml:space=\"preserve\">${esc(it)}</w:t>" } }
    return "<w:r>$rpr$body</w:r>"
}

private fun jc(a: Int) = when (a) { 1 -> "center"; 2 -> "right"; else -> "left" }

private const val NS = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" " +
    "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" " +
    "xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\" " +
    "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" " +
    "xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\""

/** Saves the document as a Word file (.docx): text with its formats, lists, tables, images, header, footer and page setup. */
fun renderDocx(doc: Doc, out: File) {
    val body = StringBuilder()
    val media = ArrayList<Pair<String, ByteArray>>()      // name in word/media, data
    val rels = StringBuilder()
    var numbered = 0
    var imgId = 0
    val contentTw = (doc.pageW - 2 * doc.margin) * 20

    for (b in doc.blocks) {
        if (b.kind != "text") numbered = 0
        when (b.kind) {
            "text" -> {
                numbered = if (b.list == 2) numbered + 1 else 0
                val ppr = StringBuilder("<w:pPr>")
                if (b.list != 0) ppr.append("<w:ind w:left=\"440\" w:hanging=\"440\"/>")
                ppr.append("<w:jc w:val=\"${jc(b.align)}\"/></w:pPr>")
                val runs = StringBuilder()
                if (b.list != 0) runs.append(run((if (b.list == 1) "•" else "$numbered.") + "\t", b.cs.firstOrNull() ?: b.base))
                var i = 0
                val cs = b.cs
                if (cs.size == b.text.length) while (i < cs.size) {
                    var j = i; while (j < cs.size && cs[j] == cs[i]) j++
                    runs.append(run(b.text.substring(i, j), cs[i])); i = j
                }
                body.append("<w:p>$ppr$runs</w:p>")
            }
            "line" -> body.append("<w:p><w:pPr><w:pBdr><w:bottom w:val=\"single\" w:sz=\"6\" w:space=\"1\" w:color=\"BFBFBF\"/></w:pBdr></w:pPr></w:p>")
            "break" -> body.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>")
            "table" -> {
                val cols = b.rows.maxOfOrNull { it.size } ?: 0
                if (cols == 0) continue
                val cw = contentTw / cols
                body.append("<w:tbl><w:tblPr><w:tblW w:w=\"$contentTw\" w:type=\"dxa\"/><w:tblBorders>")
                for (side in listOf("top", "left", "bottom", "right", "insideH", "insideV")) body.append("<w:$side w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"808080\"/>")
                body.append("</w:tblBorders></w:tblPr><w:tblGrid>")
                repeat(cols) { body.append("<w:gridCol w:w=\"$cw\"/>") }
                body.append("</w:tblGrid>")
                b.rows.forEachIndexed { ri, row ->
                    val head = b.header && ri == 0
                    body.append("<w:tr>")
                    for (c in 0 until cols) {
                        body.append("<w:tc><w:tcPr><w:tcW w:w=\"$cw\" w:type=\"dxa\"/>")
                        if (head) body.append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"E6E8EE\"/>")
                        body.append("</w:tcPr><w:p>${run(row.getOrElse(c) { "" }, CS(bold = head, size = 11))}</w:p></w:tc>")
                    }
                    body.append("</w:tr>")
                }
                body.append("</w:tbl><w:p/>")
            }
            "image" -> {
                val bmp = loadBitmap(File(b.path), 1600) ?: continue
                val png = File(b.path).extension.equals("png", true)
                val bos = ByteArrayOutputStream()
                bmp.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 88, bos)
                imgId++
                val name = "image$imgId." + if (png) "png" else "jpg"
                media.add(name to bos.toByteArray())
                rels.append("<Relationship Id=\"rImg$imgId\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"media/$name\"/>")
                var wPt = (doc.pageW - 2 * doc.margin) * b.pct
                var hPt = wPt * bmp.height / bmp.width
                val maxH = (doc.pageH - 2 * doc.margin - 20).toFloat()
                if (hPt > maxH) { hPt = maxH; wPt = hPt * bmp.width / bmp.height }
                val cx = (wPt * 12700).toLong(); val cy = (hPt * 12700).toLong()
                body.append("<w:p><w:pPr><w:jc w:val=\"${jc(b.align)}\"/></w:pPr><w:r><w:drawing>" +
                    "<wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent cx=\"$cx\" cy=\"$cy\"/><wp:docPr id=\"$imgId\" name=\"Bild $imgId\"/>" +
                    "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:pic>" +
                    "<pic:nvPicPr><pic:cNvPr id=\"$imgId\" name=\"$name\"/><pic:cNvPicPr/></pic:nvPicPr>" +
                    "<pic:blipFill><a:blip r:embed=\"rImg$imgId\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>" +
                    "<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr>" +
                    "</pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>")
                bmp.recycle()
            }
        }
    }

    val hasHeader = doc.header.isNotBlank()
    val hasFooter = doc.footer.isNotBlank() || doc.pageNumbers
    val m = doc.margin * 20
    val sect = StringBuilder("<w:sectPr>")
    if (hasHeader) { sect.append("<w:headerReference w:type=\"default\" r:id=\"rHdr\"/>"); rels.append("<Relationship Id=\"rHdr\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/header\" Target=\"header1.xml\"/>") }
    if (hasFooter) { sect.append("<w:footerReference w:type=\"default\" r:id=\"rFtr\"/>"); rels.append("<Relationship Id=\"rFtr\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/footer\" Target=\"footer1.xml\"/>") }
    sect.append("<w:pgSz w:w=\"${doc.pageW * 20}\" w:h=\"${doc.pageH * 20}\"${if (doc.landscape) " w:orient=\"landscape\"" else ""}/>")
    sect.append("<w:pgMar w:top=\"$m\" w:right=\"$m\" w:bottom=\"$m\" w:left=\"$m\" w:header=\"500\" w:footer=\"500\" w:gutter=\"0\"/></w:sectPr>")

    val grey = "<w:rPr><w:color w:val=\"808080\"/><w:sz w:val=\"18\"/></w:rPr>"
    val header = "<w:hdr $NS><w:p><w:pPr><w:jc w:val=\"center\"/></w:pPr><w:r>$grey<w:t xml:space=\"preserve\">${esc(doc.header)}</w:t></w:r></w:p></w:hdr>"
    val footer = "<w:ftr $NS><w:p><w:pPr><w:tabs><w:tab w:val=\"right\" w:pos=\"$contentTw\"/></w:tabs></w:pPr>" +
        "<w:r>$grey<w:t xml:space=\"preserve\">${esc(doc.footer)}</w:t></w:r>" +
        (if (doc.pageNumbers) "<w:r>$grey<w:tab/><w:t xml:space=\"preserve\">Seite </w:t></w:r><w:fldSimple w:instr=\" PAGE \"><w:r>$grey<w:t>1</w:t></w:r></w:fldSimple>" else "") +
        "</w:p></w:ftr>"

    val xmlHead = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
    val types = "$xmlHead<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
        "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
        "<Default Extension=\"png\" ContentType=\"image/png\"/><Default Extension=\"jpg\" ContentType=\"image/jpeg\"/>" +
        "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
        (if (hasHeader) "<Override PartName=\"/word/header1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.header+xml\"/>" else "") +
        (if (hasFooter) "<Override PartName=\"/word/footer1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.footer+xml\"/>" else "") +
        "</Types>"

    ZipOutputStream(out.outputStream().buffered()).use { z ->
        fun put(name: String, data: ByteArray) { z.putNextEntry(ZipEntry(name)); z.write(data); z.closeEntry() }
        put("[Content_Types].xml", types.toByteArray())
        put("_rels/.rels", ("$xmlHead<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>").toByteArray())
        put("word/document.xml", "$xmlHead<w:document $NS><w:body>$body$sect</w:body></w:document>".toByteArray())
        put("word/_rels/document.xml.rels", "$xmlHead<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">$rels</Relationships>".toByteArray())
        if (hasHeader) put("word/header1.xml", "$xmlHead$header".toByteArray())
        if (hasFooter) put("word/footer1.xml", "$xmlHead$footer".toByteArray())
        media.forEach { (n, d) -> put("word/media/$n", d) }
    }
}
