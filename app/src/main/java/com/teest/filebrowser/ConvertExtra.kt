package com.teest.filebrowser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.Html
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.text.HtmlCompat
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

val DOC_CONV_EXT = OFFICE_EXT + MOBI_EXT + WEB_EXT

/** Local file for a Uri (content Uris are copied to the cache first). */
fun uriToFile(ctx: Context, u: Uri): File {
    if (u.scheme == "file") return File(u.path!!)
    val f = File(File(ctx.cacheDir, "convert_in").also { it.mkdirs() }, displayName(ctx, u))
    ctx.contentResolver.openInputStream(u)?.use { i -> f.outputStream().use { i.copyTo(it) } }
    return f
}

// ───────── image encoders without Android support ─────────

private fun flatten(src: Bitmap): Bitmap =
    if (!src.hasAlpha()) src else Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888).also {
        Canvas(it).apply { drawColor(Color.WHITE); drawBitmap(src, 0f, 0f, null) }
    }

private fun le(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

fun encodeBmp(src: Bitmap): ByteArray {
    val b = flatten(src); val w = b.width; val h = b.height
    val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
    val row = (w * 3 + 3) / 4 * 4
    val buf = le(54 + row * h)
    buf.put('B'.code.toByte()).put('M'.code.toByte()).putInt(54 + row * h).putInt(0).putInt(54)
    buf.putInt(40).putInt(w).putInt(h).putShort(1).putShort(24).putInt(0).putInt(row * h).putInt(2835).putInt(2835).putInt(0).putInt(0)
    val line = ByteArray(row)
    for (y in h - 1 downTo 0) {
        for (x in 0 until w) {
            val c = px[y * w + x]
            line[x * 3] = c.toByte(); line[x * 3 + 1] = (c shr 8).toByte(); line[x * 3 + 2] = (c shr 16).toByte()
        }
        buf.put(line)
    }
    return buf.array()
}

fun encodeIco(src: Bitmap): ByteArray {
    val s = 256f / maxOf(src.width, src.height)
    val b = if (s < 1f) Bitmap.createScaledBitmap(src, (src.width * s).toInt().coerceAtLeast(1), (src.height * s).toInt().coerceAtLeast(1), true) else src
    val png = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    val buf = le(22 + png.size)
    buf.putShort(0).putShort(1).putShort(1)
    buf.put((if (b.width >= 256) 0 else b.width).toByte()).put((if (b.height >= 256) 0 else b.height).toByte())
    buf.put(0).put(0).putShort(1).putShort(32).putInt(png.size).putInt(22)
    buf.put(png)
    return buf.array()
}

fun encodeTga(src: Bitmap): ByteArray {
    val w = src.width; val h = src.height
    val px = IntArray(w * h); src.getPixels(px, 0, w, 0, 0, w, h)
    val buf = ByteBuffer.allocate(18 + w * h * 4)
    buf.put(0).put(0).put(2).put(ByteArray(9)).put((w and 255).toByte()).put((w shr 8).toByte())
        .put((h and 255).toByte()).put((h shr 8).toByte()).put(32).put(0x28)
    for (c in px) buf.put(c.toByte()).put((c shr 8).toByte()).put((c shr 16).toByte()).put((c ushr 24).toByte())
    return buf.array()
}

fun encodePpm(src: Bitmap): ByteArray {
    val b = flatten(src); val w = b.width; val h = b.height
    val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
    val head = "P6\n$w $h\n255\n".toByteArray()
    val out = ByteArray(head.size + w * h * 3)
    System.arraycopy(head, 0, out, 0, head.size)
    var o = head.size
    for (c in px) { out[o++] = (c shr 16).toByte(); out[o++] = (c shr 8).toByte(); out[o++] = c.toByte() }
    return out
}

fun encodeTiff(src: Bitmap): ByteArray {
    val w = src.width; val h = src.height
    val px = IntArray(w * h); src.getPixels(px, 0, w, 0, 0, w, h)
    val dataOff = 142
    val buf = le(dataOff + w * h * 4)
    buf.put('I'.code.toByte()).put('I'.code.toByte()).putShort(42).putInt(8)
    buf.putShort(10)
    fun tag(id: Int, type: Int, count: Int, value: Int) { buf.putShort(id.toShort()).putShort(type.toShort()).putInt(count).putInt(value) }
    tag(256, 4, 1, w); tag(257, 4, 1, h); tag(258, 3, 4, 134); tag(259, 3, 1, 1); tag(262, 3, 1, 2)
    tag(273, 4, 1, dataOff); tag(277, 3, 1, 4); tag(278, 4, 1, h); tag(279, 4, 1, w * h * 4); tag(338, 3, 1, 2)
    buf.putInt(0)
    repeat(4) { buf.putShort(8) }
    for (c in px) buf.put((c shr 16).toByte()).put((c shr 8).toByte()).put(c.toByte()).put((c ushr 24).toByte())
    return buf.array()
}

/** Writes [bmp] in one of the extra formats; returns the file extension. */
fun encodeExtra(bmp: Bitmap, format: String, target: File): Boolean {
    val bytes = when (format) {
        "BMP" -> encodeBmp(bmp); "ICO" -> encodeIco(bmp); "TGA" -> encodeTga(bmp)
        "PPM" -> encodePpm(bmp); "TIFF" -> encodeTiff(bmp); else -> return false
    }
    target.writeBytes(bytes)
    return true
}

// ───────── archives ─────────

private fun gather(ctx: Context, uris: List<Uri>): List<Pair<String, File>> {
    val res = ArrayList<Pair<String, File>>()
    val used = HashSet<String>()
    for (u in uris) {
        val f = uriToFile(ctx, u)
        if (f.isDirectory) {
            f.walkTopDown().filter { it.isFile }.forEach { res += (f.name + "/" + it.relativeTo(f).invariantSeparatorsPath) to it }
        } else {
            var n = f.name; var k = 1
            while (!used.add(n)) { n = f.nameWithoutExtension + " ($k)" + (if (f.extension.isEmpty()) "" else "." + f.extension); k++ }
            res += n to f
        }
    }
    return res
}

fun createArchive(ctx: Context, uris: List<Uri>, format: String, out: File): File {
    val entries = gather(ctx, uris)
    val base = if (uris.size == 1) uriToFile(ctx, uris[0]).nameWithoutExtension.ifEmpty { "Archiv" } else "Archiv"
    when (format) {
        "TAR.GZ", "TAR.BZ2" -> {
            val f = uniqueFile(out, "$base." + format.lowercase())
            val raw = f.outputStream().buffered()
            val comp = if (format == "TAR.GZ") GzipCompressorOutputStream(raw) else BZip2CompressorOutputStream(raw)
            TarArchiveOutputStream(comp).use { tar ->
                tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                for ((name, file) in entries) {
                    tar.putArchiveEntry(TarArchiveEntry(file, name))
                    file.inputStream().use { it.copyTo(tar) }
                    tar.closeArchiveEntry()
                }
            }
            return f
        }
        "7Z" -> {
            val f = uniqueFile(out, "$base.7z")
            SevenZOutputFile(f).use { sz ->
                for ((name, file) in entries) {
                    sz.putArchiveEntry(sz.createArchiveEntry(file, name))
                    file.inputStream().use { i -> val b = ByteArray(65536); var n: Int; while (i.read(b).also { n = it } > 0) sz.write(b, 0, n) }
                    sz.closeArchiveEntry()
                }
            }
            return f
        }
        else -> {
            val f = uniqueFile(out, "$base.zip")
            ZipOutputStream(f.outputStream().buffered()).use { zos ->
                for ((name, file) in entries) {
                    zos.putNextEntry(ZipEntry(name))
                    file.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            return f
        }
    }
}

fun archiveToZip(ctx: Context, src: File, out: File): File {
    val tmp = File(ctx.cacheDir, "arch2zip_${System.nanoTime()}")
    try {
        extractArchiveAll(src, tmp)
        val f = uniqueFile(out, src.nameWithoutExtension.removeSuffix(".tar") + ".zip")
        ZipOutputStream(f.outputStream().buffered()).use { zos ->
            tmp.walkTopDown().filter { it.isFile }.forEach {
                zos.putNextEntry(ZipEntry(it.relativeTo(tmp).invariantSeparatorsPath))
                it.inputStream().use { i -> i.copyTo(zos) }
                zos.closeEntry()
            }
        }
        return f
    } finally { tmp.deleteRecursively() }
}

// ───────── documents ─────────

/** HTML of a document: a web file is used as is, everything else is rendered by [renderDocument]. */
private fun htmlSource(ctx: Context, f: File): File = if (f.ext in WEB_EXT) f else renderDocument(ctx, f, false)

private fun htmlToSpanned(ctx: Context, html: File, maxW: Int, maxH: Int): Spanned {
    var h = html.readText()
    h = Regex("(?is)<style.*?</style>|<script.*?</script>|<head>.*?</head>").replace(h, "")
    h = h.replace(Regex("(?i)</t[dh]>"), " &nbsp;|&nbsp; ").replace(Regex("(?i)</tr>"), "<br>")
    val base = html.parentFile
    val getter = Html.ImageGetter { src ->
        runCatching {
            val bmp = BitmapFactory.decodeFile(File(base, Uri.decode(src)).path) ?: return@runCatching null
            val s = minOf(1f, maxW.toFloat() / bmp.width, maxH.toFloat() / bmp.height)
            BitmapDrawable(ctx.resources, bmp).apply { setBounds(0, 0, (bmp.width * s).toInt(), (bmp.height * s).toInt()) }
        }.getOrNull()
    }
    return HtmlCompat.fromHtml(h, HtmlCompat.FROM_HTML_MODE_LEGACY, getter, null)
}

/** Simplified layout: text, headings, lists and images; tables become "a | b | c" lines. */
fun documentToPdf(ctx: Context, f: File, out: File): File {
    val pw = 595; val ph = 842; val m = 48
    val tw = pw - 2 * m; val pageH = ph - 2 * m
    val sp = htmlToSpanned(ctx, htmlSource(ctx, f), tw, pageH)
    val paint = TextPaint().apply { textSize = 11f; isAntiAlias = true }
    val layout = StaticLayout.Builder.obtain(sp, 0, sp.length, paint, tw).setLineSpacing(0f, 1.15f).build()
    val pdf = PdfDocument()
    var line = 0; var no = 1
    while (line < layout.lineCount && no <= 800) {
        val top = layout.getLineTop(line)
        var end = line
        while (end < layout.lineCount && layout.getLineBottom(end) - top <= pageH) end++
        if (end == line) end = line + 1
        val height = layout.getLineBottom(end - 1) - top
        val page = pdf.startPage(PdfDocument.PageInfo.Builder(pw, ph, no).create())
        val c = page.canvas
        c.save()
        c.translate(m.toFloat(), m.toFloat())
        c.clipRect(0f, 0f, tw.toFloat(), height.toFloat())
        c.translate(0f, -top.toFloat())
        layout.draw(c)
        c.restore()
        pdf.finishPage(page)
        line = end; no++
    }
    if (no == 1) pdf.finishPage(pdf.startPage(PdfDocument.PageInfo.Builder(pw, ph, 1).create()))
    val target = uniqueFile(out, f.nameWithoutExtension + ".pdf")
    target.outputStream().use { pdf.writeTo(it) }
    pdf.close()
    return target
}

fun documentToText(ctx: Context, f: File, out: File): File {
    val sp = htmlToSpanned(ctx, htmlSource(ctx, f), 1, 1)
    val target = uniqueFile(out, f.nameWithoutExtension + ".txt")
    target.writeText(sp.toString().replace('￼', ' ').replace(Regex("\n{3,}"), "\n\n").trim())
    return target
}

fun documentToHtml(ctx: Context, f: File, out: File): File {
    if (f.ext in WEB_EXT) return uniqueFile(out, f.name).also { f.copyTo(it) }
    val idx = renderDocument(ctx, f, false)
    val dir = idx.parentFile!!
    return if (File(dir, "media").exists() || File(dir, "img").exists()) {
        uniqueFile(out, f.nameWithoutExtension).also { dir.copyRecursively(it) }
    } else uniqueFile(out, f.nameWithoutExtension + ".html").also { idx.copyTo(it) }
}

fun tablesToCsv(ctx: Context, f: File, out: File): List<File> {
    val html = renderDocument(ctx, f, false).readText()
    val tables = Regex("(?is)<table>(.*?)</table>").findAll(html).map { it.groupValues[1] }.toList()
    fun clean(s: String) = s.replace(Regex("(?s)<[^>]*>"), "").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&amp;", "&")
    val res = ArrayList<File>()
    tables.forEachIndexed { i, t ->
        val sb = StringBuilder()
        for (row in Regex("(?is)<tr>(.*?)</tr>").findAll(t)) {
            sb.append(Regex("(?is)<t[dh][^>]*>(.*?)</t[dh]>").findAll(row.groupValues[1]).joinToString(";") { c ->
                val v = clean(c.groupValues[1])
                if (v.contains(';') || v.contains('"') || v.contains('\n')) "\"" + v.replace("\"", "\"\"") + "\"" else v
            }).append('\n')
        }
        val name = f.nameWithoutExtension + if (tables.size > 1) "_Blatt${i + 1}" else ""
        res += uniqueFile(out, "$name.csv").also { it.writeText(sb.toString(), Charsets.UTF_8) }
    }
    return res
}
