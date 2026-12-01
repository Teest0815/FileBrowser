package com.teest.filebrowser

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

private val CP1252 = charset("windows-1252")
private fun ByteArray.le() = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)

// ───────── legacy binary Office (best-effort text extraction) ─────────

fun renderLegacy(f: File): String {
    val cfb = Cfb(f.readBytes())
    val note = "<p class=note>Altes Binärformat: es wird nur der Text angezeigt (ohne Layout, Bilder und Formatierung).</p>"
    return note + when {
        cfb.has("WordDocument") -> paragraphsHtml(docText(cfb))
        cfb.has("PowerPoint Document") -> pptText(cfb)
        cfb.has("Workbook") || cfb.has("Book") -> xlsHtml(cfb.read("Workbook") ?: cfb.read("Book")!!)
        else -> throw IllegalStateException("Unbekanntes Dokumentformat")
    }
}

private fun docText(cfb: Cfb): String {
    val wd = cfb.read("WordDocument") ?: return ""
    val b = wd.le()
    val flags = b.getShort(0x0A).toInt()
    val table = cfb.read(if (flags and 0x0200 != 0) "1Table" else "0Table")
    val ccpText = b.getInt(0x4C)
    val fcClx = b.getInt(0x1A2); val lcbClx = b.getInt(0x1A6)
    val sb = StringBuilder()
    if (table != null && lcbClx > 0 && fcClx >= 0 && fcClx + lcbClx <= table.size) {
        val t = table.le()
        var p = fcClx
        while (p < fcClx + lcbClx && table[p].toInt() == 1) p += 3 + t.getShort(p + 1).toInt() // skip Prc
        if (p < fcClx + lcbClx && table[p].toInt() == 2) {
            val lcb = t.getInt(p + 1)
            val plc = p + 5
            val n = (lcb - 4) / 12
            for (i in 0 until n) {
                val cpStart = t.getInt(plc + i * 4); val cpEnd = t.getInt(plc + (i + 1) * 4)
                var fc = t.getInt(plc + (n + 1) * 4 + i * 8 + 2)
                val compressed = fc and 0x40000000 != 0
                fc = fc and 0x3FFFFFFF
                val len = minOf(cpEnd, ccpText) - cpStart
                if (len <= 0) continue
                if (compressed) {
                    val o = fc / 2
                    if (o + len <= wd.size) sb.append(String(wd, o, len, CP1252))
                } else if (fc + len * 2 <= wd.size) sb.append(String(wd, fc, len * 2, Charsets.UTF_16LE))
            }
        }
    }
    if (sb.isEmpty()) { // very old files: plain text between fcMin and fcMac
        val start = b.getInt(0x18); val end = minOf(b.getInt(0x1C), wd.size)
        if (start in 0 until end) sb.append(String(wd, start, end - start, CP1252))
    }
    // clean control characters and field instructions
    val out = StringBuilder()
    var inField = 0
    var inInstr = false
    for (ch in sb) {
        when (ch.code) {
            0x13 -> { inField++; inInstr = true }
            0x14 -> inInstr = false
            0x15 -> { if (inField > 0) inField--; inInstr = false }
            else -> if (!inInstr) when (ch) {
                '\r', '\u000B', '\u000C' -> out.append('\n')
                '\u0007' -> out.append('\t')
                else -> if (ch.code >= 32 || ch == '\t') out.append(ch)
            }
        }
    }
    return out.toString()
}

private fun pptText(cfb: Cfb): String {
    val d = cfb.read("PowerPoint Document") ?: return ""
    val slides = ArrayList<MutableList<String>>()
    fun walk(start: Int, end: Int, inSlides: Boolean) {
        var p = start
        val bb = d.le()
        while (p + 8 <= end) {
            val verInst = bb.getShort(p).toInt() and 0xFFFF
            val type = bb.getShort(p + 2).toInt() and 0xFFFF
            val len = bb.getInt(p + 4)
            if (len < 0 || p + 8 + len > end) break
            val body = p + 8
            if (verInst and 0xF == 0xF) {
                walk(body, body + len, inSlides || (type == 0x0FF0 && (verInst shr 4) == 0))
            } else if (inSlides) when (type) {
                0x03F3 -> slides.add(ArrayList())
                0x0FA0 -> slides.lastOrNull()?.add(String(d, body, len and 1.inv(), Charsets.UTF_16LE))
                0x0FA8 -> slides.lastOrNull()?.add(String(d, body, len, CP1252))
            }
            p = body + len
        }
    }
    walk(0, d.size, false)
    val sb = StringBuilder()
    slides.forEachIndexed { i, texts ->
        sb.append("<section class=slide><div class=num>Folie ${i + 1}</div>")
        for (t in texts) for (line in t.split('\r', '\n', '\u000B')) if (line.isNotBlank()) sb.append("<p>").append(esc(line)).append("</p>")
        sb.append("</section>")
    }
    return sb.toString().ifEmpty { "<p>Kein Text gefunden</p>" }
}

// ───────── XLS (BIFF8) ─────────

private class Rec(val type: Int, val data: ByteArray)

private fun biffRecords(d: ByteArray, from: Int = 0): List<Rec> {
    val out = ArrayList<Rec>()
    var p = from
    while (p + 4 <= d.size) {
        val type = (d[p].toInt() and 0xFF) or ((d[p + 1].toInt() and 0xFF) shl 8)
        val len = (d[p + 2].toInt() and 0xFF) or ((d[p + 3].toInt() and 0xFF) shl 8)
        if (p + 4 + len > d.size) break
        out.add(Rec(type, d.copyOfRange(p + 4, p + 4 + len)))
        p += 4 + len
    }
    return out
}

private class Chunks(val chunks: List<ByteArray>) {
    var ci = 0; var pos = 0
    fun avail() = chunks[ci].size - pos
    fun u8(): Int { while (avail() <= 0 && ci < chunks.lastIndex) { ci++; pos = 0 }; return if (avail() > 0) chunks[ci][pos++].toInt() and 0xFF else 0 }
    fun u16() = u8() or (u8() shl 8)
    fun u32() = u16() or (u16() shl 16)
    fun skip(n: Int) { var k = n; while (k > 0) { if (avail() <= 0) { if (ci >= chunks.lastIndex) return; ci++; pos = 0 } ; val t = minOf(k, avail()); pos += t; k -= t } }
    fun done() = ci >= chunks.lastIndex && avail() <= 0
}

private fun readSst(recs: List<Rec>, idx: Int): List<String> {
    val chunks = ArrayList<ByteArray>()
    chunks.add(recs[idx].data)
    var j = idx + 1
    while (j < recs.size && recs[j].type == 0x003C) { chunks.add(recs[j].data); j++ }
    val r = Chunks(chunks)
    r.skip(4)
    val unique = r.u32()
    val out = ArrayList<String>()
    for (s in 0 until unique) {
        if (r.done()) break
        val cch = r.u16(); val flags = r.u8()
        val runs = if (flags and 8 != 0) r.u16() else 0
        val ext = if (flags and 4 != 0) r.u32() else 0
        var wide = flags and 1 != 0
        val sb = StringBuilder()
        var left = cch
        while (left > 0) {
            if (r.avail() <= 0) {
                if (r.ci >= r.chunks.lastIndex) break
                r.ci++; r.pos = 0
                wide = r.u8() and 1 != 0
            }
            val w = if (wide) 2 else 1
            val take = minOf(left, maxOf(1, r.avail() / w))
            for (k in 0 until take) sb.append(if (wide) r.u16().toChar() else r.u8().toChar())
            left -= take
        }
        r.skip(runs * 4 + ext)
        out.add(sb.toString())
    }
    return out
}

private fun rkValue(rk: Int): Double {
    var v = if (rk and 2 != 0) (rk shr 2).toDouble() else java.lang.Double.longBitsToDouble((rk.toLong() and 0xFFFFFFFCL) shl 32)
    if (rk and 1 != 0) v /= 100.0
    return v
}

private fun numStr(d: Double) =
    if (d == Math.floor(d) && Math.abs(d) < 1e15) d.toLong().toString()
    else java.math.BigDecimal(d).round(java.math.MathContext(12)).stripTrailingZeros().toPlainString()

private fun xlsHtml(wb: ByteArray): String {
    val recs = biffRecords(wb)
    val sstIdx = recs.indexOfFirst { it.type == 0x00FC }
    val sst = if (sstIdx >= 0) readSst(recs, sstIdx) else emptyList()
    // sheets in file order: BOF(0x809) records after the workbook globals
    val names = recs.filter { it.type == 0x0085 }.map { r ->
        val b = r.data.le()
        val cch = r.data[6].toInt() and 0xFF
        val wide = r.data[7].toInt() and 1 != 0
        if (wide) String(r.data, 8, cch * 2, Charsets.UTF_16LE) else String(r.data, 8, cch, CP1252)
    }
    val bofs = recs.indices.filter { recs[it].type == 0x0809 }.drop(1)
    val sb = StringBuilder("<p class=note>Druckvorschau: Werte und Text, keine Formeln, Diagramme oder Formatierung.</p>")
    for ((si, start) in bofs.withIndex()) {
        val cells = HashMap<Long, String>()
        var maxR = 0; var maxC = 0
        var pendingFormula = -1L
        fun put(r: Int, c: Int, v: String) {
            if (r > 3000 || c >= 60) return
            cells[r.toLong() shl 16 or c.toLong()] = v; if (r > maxR) maxR = r; if (c > maxC) maxC = c
        }
        var i = start + 1
        while (i < recs.size && recs[i].type != 0x000A) {
            val r = recs[i]; val b = r.data.le()
            when (r.type) {
                0x00FD -> put(b.getShort(0).toInt() and 0xFFFF, b.getShort(2).toInt() and 0xFFFF, sst.getOrElse(b.getInt(6)) { "" })
                0x0203 -> put(b.getShort(0).toInt() and 0xFFFF, b.getShort(2).toInt() and 0xFFFF, numStr(b.getDouble(6)))
                0x027E -> put(b.getShort(0).toInt() and 0xFFFF, b.getShort(2).toInt() and 0xFFFF, numStr(rkValue(b.getInt(6))))
                0x00BD -> {
                    val row = b.getShort(0).toInt() and 0xFFFF; val first = b.getShort(2).toInt() and 0xFFFF
                    val n = (r.data.size - 6) / 6
                    for (k in 0 until n) put(row, first + k, numStr(rkValue(b.getInt(4 + k * 6 + 2))))
                }
                0x0204 -> {
                    val cch = b.getShort(6).toInt() and 0xFFFF
                    val wide = r.data.size >= 9 + cch * 2 && (r.data.size - 8) >= cch * 2 && cch * 2 == r.data.size - 8
                    put(b.getShort(0).toInt() and 0xFFFF, b.getShort(2).toInt() and 0xFFFF,
                        if (wide) String(r.data, 8, cch * 2, Charsets.UTF_16LE) else String(r.data, 8, minOf(cch, r.data.size - 8), CP1252))
                }
                0x0006 -> {
                    val row = b.getShort(0).toInt() and 0xFFFF; val col = b.getShort(2).toInt() and 0xFFFF
                    if ((r.data[12].toInt() and 0xFF) == 0xFF && (r.data[13].toInt() and 0xFF) == 0xFF) {
                        if (r.data[6].toInt() == 0) pendingFormula = row.toLong() shl 16 or col.toLong()
                    } else put(row, col, numStr(b.getDouble(6)))
                }
                0x0207 -> if (pendingFormula >= 0) {
                    val cch = b.getShort(0).toInt() and 0xFFFF
                    val wide = r.data.size > 2 && r.data[2].toInt() and 1 != 0
                    val s = if (wide) String(r.data, 3, minOf(cch * 2, r.data.size - 3), Charsets.UTF_16LE)
                            else String(r.data, 3, minOf(cch, r.data.size - 3), CP1252)
                    put((pendingFormula shr 16).toInt(), (pendingFormula and 0xFFFF).toInt(), s)
                    pendingFormula = -1
                }
            }
            i++
        }
        sb.append("<h3>${esc(names.getOrElse(si) { "Blatt ${si + 1}" })}</h3>")
        if (cells.isEmpty()) sb.append("<p>Leer</p>")
        else sb.append(tableHtml((0..maxR).map { r -> (0..maxC).map { c -> cells[r.toLong() shl 16 or c.toLong()].orEmpty() } }, false))
    }
    return sb.toString()
}

// ───────── MOBI / AZW / PalmDOC ─────────

private fun palmDecompress(b: ByteArray): ByteArray {
    val out = java.io.ByteArrayOutputStream(b.size * 3)
    val buf = ByteArray(b.size * 8 + 4096)
    var o = 0
    var i = 0
    fun put(x: Int) { if (o < buf.size) buf[o++] = x.toByte() }
    while (i < b.size) {
        val c = b[i++].toInt() and 0xFF
        when {
            c in 1..8 -> { repeat(c) { if (i < b.size) put(b[i++].toInt()) } }
            c < 0x80 -> put(c)
            c >= 0xC0 -> { put(' '.code); put(c xor 0x80) }
            else -> {
                if (i >= b.size) break
                val v = (c shl 8) or (b[i++].toInt() and 0xFF)
                val dist = (v shr 3) and 0x7FF; val len = (v and 7) + 3
                if (dist == 0 || dist > o) continue
                repeat(len) { put(buf[o - dist].toInt()) }
            }
        }
        if (o >= buf.size) break
    }
    out.write(buf, 0, o)
    return out.toByteArray()
}

private fun trailingSize(rec: ByteArray, flags: Int): Int {
    var total = 0
    var fl = flags shr 1
    while (fl != 0) {
        if (fl and 1 != 0) {
            var size = rec.size - total
            var v = 0; var shift = 0
            while (size > 0) {
                val x = rec[size - 1].toInt() and 0xFF
                v = v or ((x and 0x7F) shl shift); shift += 7; size--
                if (x and 0x80 != 0 || shift >= 28) break
            }
            total += v
        }
        fl = fl shr 1
    }
    if (flags and 1 != 0 && rec.size - total - 1 >= 0) total += (rec[rec.size - total - 1].toInt() and 3) + 1
    return total
}

fun renderMobi(f: File, out: File): String {
    val d = f.readBytes()
    val b = d.le()
    val n = b.getShort(76).toInt() and 0xFFFF
    if (n < 2) throw IllegalStateException("Keine lesbaren Datensätze")
    val offs = IntArray(n + 1) { if (it < n) b.getInt(78 + it * 8) else d.size }
    fun rec(i: Int) = d.copyOfRange(offs[i], offs[i + 1].coerceAtMost(d.size))
    val r0 = rec(0); val h = r0.le()
    val comp = h.getShort(0).toInt() and 0xFFFF
    val recCount = h.getShort(8).toInt() and 0xFFFF
    val enc = h.getShort(12).toInt() and 0xFFFF
    if (enc != 0) throw IllegalStateException("Dieses E-Book ist durch DRM geschützt und kann nicht angezeigt werden.")
    if (comp == 17480) throw IllegalStateException("Dieses Kompressionsverfahren (HUFF/CDIC) wird nicht unterstützt.")
    val isMobi = r0.size > 20 && String(r0, 16, 4, Charsets.ISO_8859_1) == "MOBI"
    var charset = CP1252
    var extra = 0
    var firstImage = -1
    if (isMobi) {
        if (h.getInt(28) == 65001) charset = Charsets.UTF_8
        val hl = h.getInt(20)
        if (hl >= 0xE4 && r0.size >= 0xF4) extra = h.getShort(0xF2).toInt() and 0xFFFF
        if (r0.size >= 112) firstImage = h.getInt(108)
    }
    val text = java.io.ByteArrayOutputStream()
    for (i in 1..minOf(recCount, n - 1)) {
        var r = rec(i)
        if (extra != 0) r = r.copyOf(maxOf(0, r.size - trailingSize(r, extra)))
        text.write(if (comp == 2) palmDecompress(r) else r)
    }
    var html = text.toString(charset.name())
    if (!isMobi || !html.contains("<")) return paragraphsHtml(html.replace("\r\n", "\n").replace('\r', '\n'))
    html = html.replace(Regex("(?is)<script.*?</script>"), "").replace(Regex("(?is)<mbp:pagebreak\\s*/?>"), "<hr>")
    if (firstImage > 0) {
        val dir = File(out, "img").also { it.mkdirs() }
        html = Regex("(?i)<img[^>]*?recindex=\"?(\\d+)\"?[^>]*>").replace(html) { m ->
            val idx = firstImage + m.groupValues[1].toInt() - 1
            if (idx <= 0 || idx >= n) return@replace ""
            val data = rec(idx)
            val ext = when {
                data.size > 3 && data[0] == 0xFF.toByte() && data[1] == 0xD8.toByte() -> "jpg"
                data.size > 3 && data[1] == 'P'.code.toByte() && data[2] == 'N'.code.toByte() -> "png"
                data.size > 3 && data[0] == 'G'.code.toByte() && data[1] == 'I'.code.toByte() -> "gif"
                else -> return@replace ""
            }
            val name = "i$idx.$ext"
            File(dir, name).writeBytes(data)
            "<img src=\"img/$name\">"
        }
    }
    return html
}
