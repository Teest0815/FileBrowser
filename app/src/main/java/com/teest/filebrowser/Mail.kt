package com.teest.filebrowser

import android.util.Base64
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset

class MailAttachment(val name: String, val data: ByteArray, val mime: String = "application/octet-stream")

class MailMessage(
    val headers: List<Pair<String, String>>,
    val html: String?,
    val text: String?,
    val attachments: List<MailAttachment>,
    val inline: Map<String, MailAttachment>,
    val note: String? = null,
)

private fun charsetOf(name: String?): Charset =
    runCatching { Charset.forName(name ?: "utf-8") }.getOrDefault(Charsets.UTF_8)

private fun qpDecode(b: ByteArray, header: Boolean = false): ByteArray {
    val out = java.io.ByteArrayOutputStream(b.size)
    var i = 0
    while (i < b.size) {
        val c = b[i].toInt().toChar()
        when {
            c == '=' && i + 2 < b.size + 0 && i + 2 <= b.lastIndex &&
                Character.digit(b[i + 1].toInt().toChar(), 16) >= 0 && Character.digit(b[i + 2].toInt().toChar(), 16) >= 0 -> {
                out.write(Character.digit(b[i + 1].toInt().toChar(), 16) * 16 + Character.digit(b[i + 2].toInt().toChar(), 16)); i += 3
            }
            c == '=' && i + 1 <= b.lastIndex && (b[i + 1].toInt().toChar() == '\n' || b[i + 1].toInt().toChar() == '\r') -> {
                i++
                if (b[i].toInt().toChar() == '\r' && i + 1 <= b.lastIndex && b[i + 1].toInt().toChar() == '\n') i++
                i++
            }
            header && c == '_' -> { out.write(' '.code); i++ }
            else -> { out.write(b[i].toInt()); i++ }
        }
    }
    return out.toByteArray()
}

private fun decodeWords(s: String): String =
    Regex("=\\?([^?]+)\\?([bBqQ])\\?([^?]*)\\?=").replace(s.replace(Regex("\\?=\\s+=\\?"), "?==?")) { m ->
        runCatching {
            val cs = charsetOf(m.groupValues[1].substringBefore('*'))
            val raw = if (m.groupValues[2].equals("b", true)) Base64.decode(m.groupValues[3], Base64.DEFAULT)
                      else qpDecode(m.groupValues[3].toByteArray(Charsets.ISO_8859_1), true)
            String(raw, cs)
        }.getOrDefault(m.value)
    }

private class Entity(val headers: List<Pair<String, String>>, val body: ByteArray) {
    fun h(name: String) = headers.firstOrNull { it.first.equals(name, true) }?.second
}

private fun splitEntity(b: ByteArray): Entity {
    var sep = -1; var sepLen = 0
    for (i in 0 until b.size - 1) {
        if (b[i] == '\n'.code.toByte() && b[i + 1] == '\n'.code.toByte()) { sep = i; sepLen = 2; break }
        if (i + 3 < b.size && b[i] == '\r'.code.toByte() && b[i + 1] == '\n'.code.toByte() && b[i + 2] == '\r'.code.toByte() && b[i + 3] == '\n'.code.toByte()) { sep = i; sepLen = 4; break }
    }
    val headText = String(b, 0, if (sep < 0) b.size else sep, Charsets.ISO_8859_1)
    val body = if (sep < 0) ByteArray(0) else b.copyOfRange(sep + sepLen, b.size)
    val headers = ArrayList<Pair<String, String>>()
    for (line in headText.split(Regex("\r?\n"))) {
        if (line.isEmpty()) continue
        if ((line[0] == ' ' || line[0] == '\t') && headers.isNotEmpty()) {
            val l = headers.removeAt(headers.lastIndex); headers.add(l.first to (l.second + " " + line.trim()))
        } else {
            val c = line.indexOf(':'); if (c > 0) headers.add(line.substring(0, c).trim() to line.substring(c + 1).trim())
        }
    }
    return Entity(headers, body)
}

private fun param(value: String?, name: String): String? {
    if (value == null) return null
    Regex("(?i)(?:^|;)\\s*$name\\*?\\s*=\\s*(?:\"([^\"]*)\"|([^;]*))").find(value)?.let {
        return (it.groupValues[1].ifEmpty { it.groupValues[2] }).trim()
    }
    return null
}

private fun transferDecode(e: Entity): ByteArray = when (e.h("Content-Transfer-Encoding")?.trim()?.lowercase()) {
    "base64" -> runCatching { Base64.decode(e.body, Base64.DEFAULT) }.getOrDefault(e.body)
    "quoted-printable" -> qpDecode(e.body)
    else -> e.body
}

private class Collector {
    var html: String? = null
    var text: String? = null
    val atts = ArrayList<MailAttachment>()
    val inline = HashMap<String, MailAttachment>()
}

private fun walkEntity(e: Entity, c: Collector, depth: Int = 0) {
    val ct = e.h("Content-Type") ?: "text/plain"
    val type = ct.substringBefore(';').trim().lowercase()
    val disp = e.h("Content-Disposition")
    if (type.startsWith("multipart/") && depth < 12) {
        val boundary = param(ct, "boundary") ?: return
        val body = String(e.body, Charsets.ISO_8859_1)
        val marker = "--$boundary"
        val parts = body.split(marker).drop(1)
        for (p in parts) {
            if (p.startsWith("--")) break
            val raw = p.removePrefix("\r\n").removePrefix("\n").toByteArray(Charsets.ISO_8859_1)
            walkEntity(splitEntity(raw), c, depth + 1)
        }
        return
    }
    val data = transferDecode(e)
    val filename = param(disp, "filename") ?: param(ct, "name")
    val isAttachment = disp?.trim()?.lowercase()?.startsWith("attachment") == true || filename != null && !type.startsWith("text/")
    val cid = e.h("Content-ID")?.trim()?.trim('<', '>')
    if (!isAttachment && type == "text/plain" && c.text == null) { c.text = String(data, charsetOf(param(ct, "charset"))); return }
    if (!isAttachment && type == "text/html" && c.html == null) { c.html = String(data, charsetOf(param(ct, "charset"))); return }
    if (type == "message/delivery-status" || type == "text/calendar" && filename == null) return
    val att = MailAttachment(decodeWords(filename ?: (type.substringAfter('/') + ".bin")).replace(Regex("[/\\\\]"), "_"), data, type)
    if (cid != null) c.inline[cid] = att
    if (disp?.trim()?.lowercase()?.startsWith("inline") != true || cid == null || filename != null) c.atts.add(att)
}

private fun headerList(e: Entity): List<Pair<String, String>> {
    val want = listOf("From" to "Von", "To" to "An", "Cc" to "Cc", "Date" to "Datum", "Subject" to "Betreff")
    return want.mapNotNull { (k, label) -> e.h(k)?.let { label to decodeWords(it) } }
}

private fun parseMime(bytes: ByteArray): MailMessage {
    val e = splitEntity(bytes)
    val c = Collector()
    walkEntity(e, c)
    return MailMessage(headerList(e), c.html, c.text, c.atts, c.inline)
}

// ───────── MSG (OLE2) ─────────

private fun parseMsg(bytes: ByteArray): MailMessage {
    val cfb = Cfb(bytes)
    fun str(prefix: String, id: String): String? {
        cfb.read("${prefix}__substg1.0_${id}001F")?.let { return String(it, Charsets.UTF_16LE) }
        cfb.read("${prefix}__substg1.0_${id}001E")?.let { return String(it, charset("windows-1252")) }
        return null
    }
    val subject = str("", "0037")
    val from = listOfNotNull(str("", "0C1A"), str("", "5D01") ?: str("", "0C1F")).distinct().let {
        if (it.size == 2) "${it[0]} <${it[1]}>" else it.firstOrNull()
    }
    val to = str("", "0E04"); val cc = str("", "0E03")
    val body = str("", "1000")
    val html = cfb.read("__substg1.0_10130102")?.let { String(it, Charsets.UTF_8) } ?: str("", "1013")
    val headers = ArrayList<Pair<String, String>>()
    from?.let { headers.add("Von" to it) }; to?.let { headers.add("An" to it) }; cc?.let { headers.add("Cc" to it) }
    subject?.let { headers.add("Betreff" to it) }
    val atts = ArrayList<MailAttachment>()
    val inline = HashMap<String, MailAttachment>()
    for (dir in cfb.children("").filter { it.startsWith("__attach_version1.0_") }) {
        val p = "$dir/"
        val data = cfb.read("${p}__substg1.0_37010102") ?: continue
        val name = str(p, "3707") ?: str(p, "3704") ?: "Anhang"
        val att = MailAttachment(name.replace(Regex("[/\\\\]"), "_"), data)
        str(p, "3712")?.let { inline[it.trim('<', '>')] = att }
        atts.add(att)
    }
    val note = if (html == null && body == null) "Der Nachrichtentext (RTF-komprimiert) kann nicht angezeigt werden." else null
    return MailMessage(headers, html, body, atts, inline, note)
}

// ───────── TNEF (winmail.dat) ─────────

private fun parseTnef(b: ByteArray): MailMessage {
    val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
    require(b.size > 6 && bb.getInt(0) == 0x223E9F78) { "Keine TNEF-Datei" }
    var p = 6
    val atts = ArrayList<MailAttachment>()
    var name: String? = null
    while (p + 9 <= b.size) {
        val level = b[p].toInt(); val id = bb.getInt(p + 1); val len = bb.getInt(p + 5)
        val d = p + 9
        if (len < 0 || d + len > b.size) break
        if (level == 2) when (id) {
            0x00069002 -> name = null
            0x00018010 -> name = String(b, d, len, charset("windows-1252")).trimEnd('\u0000')
            0x0006800F -> atts.add(MailAttachment((name ?: "Anhang ${atts.size + 1}").replace(Regex("[/\\\\]"), "_"), b.copyOfRange(d, d + len)))
        }
        p = d + len + 2
    }
    return MailMessage(emptyList(), null, null, atts, emptyMap(),
        "Diese Datei (winmail.dat) enthält nur die Anhänge einer Outlook-Nachricht.")
}

fun parseMail(f: File): MailMessage {
    val b = f.readBytes()
    return when {
        f.name.equals("winmail.dat", true) || (b.size > 4 && b[0] == 0x78.toByte() && b[1] == 0x9F.toByte() && b[2] == 0x3E.toByte()) -> parseTnef(b)
        b.size > 8 && (b[0].toInt() and 0xFF) == 0xD0 && (b[1].toInt() and 0xFF) == 0xCF -> parseMsg(b)
        f.ext == "emlx" -> {
            val nl = b.indexOf('\n'.code.toByte())
            val count = String(b, 0, maxOf(nl, 0), Charsets.ISO_8859_1).trim().toIntOrNull()
            parseMime(if (count != null && nl >= 0) b.copyOfRange(nl + 1, minOf(b.size, nl + 1 + count)) else b)
        }
        else -> parseMime(b)
    }
}

fun mailBodyHtml(m: MailMessage): String {
    val sb = StringBuilder()
    if (m.headers.isNotEmpty()) {
        sb.append("<div class=mail-h>")
        for ((k, v) in m.headers) sb.append("<div><b>").append(esc(k)).append("</b> ").append(esc(v)).append("</div>")
        sb.append("</div>")
    }
    m.note?.let { sb.append("<p class=note>").append(esc(it)).append("</p>") }
    val html = m.html
    if (html != null) {
        var h = html.replace(Regex("(?is)<script.*?</script>"), "")
        h = Regex("(?i)cid:([^\"')\\s>]+)").replace(h) { r ->
            val a = m.inline[r.groupValues[1]]
            if (a != null && a.data.size < 6_000_000)
                "data:${a.mime};base64," + Base64.encodeToString(a.data, Base64.NO_WRAP) else r.value
        }
        sb.append(Regex("(?is)<body[^>]*>(.*)</body>").find(h)?.groupValues?.get(1) ?: h)
    } else if (m.text != null) sb.append("<pre>").append(esc(m.text)).append("</pre>")
    return sb.toString()
}
