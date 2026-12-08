package com.teest.filebrowser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import android.text.TextPaint
import java.io.File
import java.util.zip.ZipInputStream

enum class ConvertTool(val title: String, val subtitle: String, val exts: Set<String>?, val formats: List<String>? = null) {
    ImageFormat("Bildformat ändern", "JPG, PNG, WEBP, BMP, ICO, TGA, PPM oder TIFF", IMAGE_EXT,
        listOf("PNG", "JPG", "WEBP", "BMP", "ICO", "TGA", "PPM", "TIFF")),
    ImageResize("Bildgröße ändern", "Bilder verkleinern", IMAGE_EXT, listOf("75 %", "50 %", "25 %")),
    ImagesToPdf("Bilder → PDF", "Mehrere Bilder zu einer PDF", IMAGE_EXT),
    PdfMerge("PDFs zusammenfügen", "Mehrere PDF-Dateien zu einer PDF, in der Reihenfolge der Auswahl", setOf("pdf")),
    PdfToImages("PDF → Bilder", "Jede Seite als PNG", setOf("pdf")),
    TextToPdf("Text → PDF", "Textdateien als PDF", TEXT_EXT),
    DocToPdf("Dokument → PDF", "Word, Excel, PowerPoint, RTF, CSV, E-Books, HTML (vereinfachtes Layout)", DOC_CONV_EXT),
    DocToText("Dokument → Text", "Nur der Text als .txt", DOC_CONV_EXT),
    DocToHtml("Dokument → HTML", "Als Webseite speichern", DOC_CONV_EXT),
    TableToCsv("Tabelle → CSV", "Excel-Blätter als CSV", XLS_EXT),
    ZipCreate("Archiv erstellen", "Dateien und Ordner als ZIP, TAR.GZ, TAR.BZ2 oder 7Z", null, listOf("ZIP", "TAR.GZ", "TAR.BZ2", "7Z")),
    ZipExtract("Archiv entpacken", "Archiv in Ordner entpacken", ARCHIVE_ALL_EXT),
    ArchiveToZip("Archiv → ZIP", "7z, RAR, TAR … als ZIP neu packen", ARCHIVE_ALL_EXT),
    ToMp3("Audio/Video → MP3", "Tonspur von Videos (MP4, MKV …) oder Audiodateien als MP3", VIDEO_EXT + (AUDIO_EXT - MIDI_EXT - "mp3"),
        listOf("128 kbit/s", "192 kbit/s", "256 kbit/s", "320 kbit/s")),
}

val defaultExportDir: File get() = File(storageRoot, "Download/FileBrowser")

fun toolFor(f: File): ConvertTool = when {
    f.ext in IMAGE_EXT -> ConvertTool.ImageFormat
    f.ext in VIDEO_EXT || f.ext in AUDIO_EXT -> ConvertTool.ToMp3
    f.ext == "pdf" -> ConvertTool.PdfToImages
    f.ext in ARCHIVE_ALL_EXT -> ConvertTool.ZipExtract
    f.ext in DOC_CONV_EXT -> ConvertTool.DocToPdf
    f.ext in TEXT_EXT -> ConvertTool.TextToPdf
    else -> ConvertTool.ZipCreate
}

/** A file name that can never point outside its folder (no separators, no "..", no control characters). */
fun safeFileName(n: String?): String {
    val c = (n ?: "").substringAfterLast('/').substringAfterLast('\\')
        .filter { it.code >= 32 && it != ':' && it != '*' && it != '?' && it != '"' && it != '<' && it != '>' && it != '|' }
        .trim().trimStart('.').take(120)
    return c.ifBlank { "datei" }
}

fun displayName(ctx: Context, uri: Uri): String {
    if (uri.scheme == "file") return File(uri.path!!).name
    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) return safeFileName(it.getString(0))
    }
    return safeFileName(uri.lastPathSegment)
}

private fun baseName(n: String) = n.substringBeforeLast('.', n)

private fun decodeBitmap(ctx: Context, uri: Uri, maxSide: Int = 2400): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 && uri.scheme == "file") {
        val f = File(uri.path!!)
        if (f.ext in IMAGE_CUSTOM_EXT) return decodeCustomImage(f)
    }
    var sample = 1
    while (bounds.outWidth / sample > maxSide || bounds.outHeight / sample > maxSide) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
}

/** Runs one conversion. [format] is used by ImageFormat ("PNG", "JPG", "WEBP"). Returns created files. */
fun runConversion(ctx: Context, tool: ConvertTool, uris: List<Uri>, format: String, out: File): List<File> {
    out.mkdirs()
    val results = ArrayList<File>()
    when (tool) {
        ConvertTool.ImageFormat -> for (u in uris) {
            val bmp = decodeBitmap(ctx, u, if (format in setOf("BMP", "ICO", "TGA", "PPM", "TIFF")) 4096 else 8000) ?: continue
            if (format in setOf("BMP", "ICO", "TGA", "PPM", "TIFF")) {
                val f = uniqueFile(out, baseName(displayName(ctx, u)) + "." + format.lowercase())
                if (encodeExtra(bmp, format, f)) results += f
                continue
            }
            val (fmt, ext) = when (format) {
                "PNG" -> Bitmap.CompressFormat.PNG to "png"
                "WEBP" -> (if (android.os.Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY
                           else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP) to "webp"
                else -> Bitmap.CompressFormat.JPEG to "jpg"
            }
            val src = if (fmt == Bitmap.CompressFormat.JPEG && bmp.hasAlpha()) {
                Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888).also {
                    Canvas(it).apply { drawColor(Color.WHITE); drawBitmap(bmp, 0f, 0f, null) }
                }
            } else bmp
            val f = uniqueFile(out, baseName(displayName(ctx, u)) + "." + ext)
            f.outputStream().use { src.compress(fmt, 92, it) }
            results += f
        }

        ConvertTool.ImageResize -> for (u in uris) {
            val pct = format.substringBefore(' ').toIntOrNull() ?: 50
            val bmp = decodeBitmap(ctx, u, 8000) ?: continue
            val scaled = Bitmap.createScaledBitmap(bmp, (bmp.width * pct / 100).coerceAtLeast(1), (bmp.height * pct / 100).coerceAtLeast(1), true)
            val name = baseName(displayName(ctx, u))
            val keepJpeg = displayName(ctx, u).substringAfterLast('.', "").lowercase() in setOf("jpg", "jpeg")
            val f = uniqueFile(out, "${name}_$pct.${if (keepJpeg) "jpg" else "png"}")
            val src = if (keepJpeg && scaled.hasAlpha()) Bitmap.createBitmap(scaled.width, scaled.height, Bitmap.Config.ARGB_8888).also {
                Canvas(it).apply { drawColor(Color.WHITE); drawBitmap(scaled, 0f, 0f, null) } } else scaled
            f.outputStream().use { src.compress(if (keepJpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, 92, it) }
            results += f
        }

        ConvertTool.DocToPdf -> for (u in uris) results += documentToPdf(ctx, uriToFile(ctx, u), out)
        ConvertTool.DocToText -> for (u in uris) results += documentToText(ctx, uriToFile(ctx, u), out)
        ConvertTool.DocToHtml -> for (u in uris) results += documentToHtml(ctx, uriToFile(ctx, u), out)
        ConvertTool.TableToCsv -> for (u in uris) results += tablesToCsv(ctx, uriToFile(ctx, u), out)
        ConvertTool.ArchiveToZip -> for (u in uris) results += archiveToZip(ctx, uriToFile(ctx, u), out)
        ConvertTool.ToMp3 -> for (u in uris) results += audioToMp3(ctx, uriToFile(ctx, u), out, format.substringBefore(' ').toIntOrNull() ?: 192)

        ConvertTool.PdfMerge -> {
            com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(ctx.applicationContext)
            val merger = com.tom_roush.pdfbox.multipdf.PDFMergerUtility()
            val tmp = uniqueFile(out, "Zusammengefügt.pdf")
            val docs = ArrayList<com.tom_roush.pdfbox.pdmodel.PDDocument>()
            try {
                val target = com.tom_roush.pdfbox.pdmodel.PDDocument()
                for (u in uris) {
                    val d = com.tom_roush.pdfbox.pdmodel.PDDocument.load(uriToFile(ctx, u)); docs.add(d)
                    merger.appendDocument(target, d)
                }
                target.save(tmp); target.close()
            } finally { docs.forEach { runCatching { it.close() } } }
            results += tmp
        }
        ConvertTool.ImagesToPdf -> {
            val pdf = PdfDocument()
            uris.forEachIndexed { i, u ->
                val bmp = decodeBitmap(ctx, u) ?: return@forEachIndexed
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(bmp.width, bmp.height, i + 1).create())
                page.canvas.drawBitmap(bmp, 0f, 0f, null)
                pdf.finishPage(page)
            }
            val name = if (uris.size == 1) baseName(displayName(ctx, uris[0])) else "Bilder"
            val f = uniqueFile(out, "$name.pdf")
            f.outputStream().use { pdf.writeTo(it) }
            pdf.close()
            results += f
        }

        ConvertTool.PdfToImages -> for (u in uris) {
            val pfd = ctx.contentResolver.openFileDescriptor(u, "r") ?: continue
            pfd.use {
                PdfRenderer(it).use { r ->
                    val dir = uniqueFile(out, baseName(displayName(ctx, u)))
                    dir.mkdirs()
                    for (p in 0 until r.pageCount) {
                        r.openPage(p).use { page ->
                            val bmp = Bitmap.createBitmap(page.width * 2, page.height * 2, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            File(dir, "Seite_%03d.png".format(p + 1)).outputStream()
                                .use { s -> bmp.compress(Bitmap.CompressFormat.PNG, 100, s) }
                        }
                    }
                    results += dir
                }
            }
        }

        ConvertTool.TextToPdf -> for (u in uris) {
            val text = ctx.contentResolver.openInputStream(u)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: continue
            val pdf = PdfDocument()
            val w = 595; val h = 842; val margin = 40f
            val paint = TextPaint().apply { textSize = 10f; typeface = android.graphics.Typeface.MONOSPACE; isAntiAlias = true }
            val lineH = paint.fontSpacing
            val maxW = w - margin * 2
            val lines = ArrayList<String>()
            for (raw in text.replace("\t", "    ").lines()) {
                var s = raw
                if (s.isEmpty()) { lines += ""; continue }
                while (s.isNotEmpty()) {
                    val n = paint.breakText(s, true, maxW, null).coerceAtLeast(1)
                    lines += s.substring(0, n); s = s.substring(n)
                }
            }
            val perPage = ((h - margin * 2) / lineH).toInt().coerceAtLeast(1)
            val pages = lines.chunked(perPage).ifEmpty { listOf(emptyList()) }
            pages.forEachIndexed { i, chunk ->
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(w, h, i + 1).create())
                var y = margin + lineH
                for (l in chunk) { page.canvas.drawText(l, margin, y, paint); y += lineH }
                pdf.finishPage(page)
            }
            val f = uniqueFile(out, baseName(displayName(ctx, u)) + ".pdf")
            f.outputStream().use { pdf.writeTo(it) }
            pdf.close()
            results += f
        }

        ConvertTool.ZipCreate -> results += createArchive(ctx, uris, format, out)

        ConvertTool.ZipExtract -> for (u in uris) {
            val dir = uniqueFile(out, baseName(displayName(ctx, u)))
            if (u.scheme == "file") extractArchiveAll(File(u.path!!), dir)
            else ctx.contentResolver.openInputStream(u)?.use { extractZip(it, dir) }
            results += dir
        }
    }
    return results
}

fun extractZip(input: java.io.InputStream, dir: File) {
    dir.mkdirs()
    val canonical = dir.canonicalPath
    var entries = 0
    var total = 0L
    ZipInputStream(input.buffered()).use { zis ->
        var e = zis.nextEntry
        while (e != null) {
            if (++entries > 500_000) throw java.io.IOException("Archiv hat zu viele Einträge")
            val target = File(dir, e.name)
            // zip-slip protection
            if (target.canonicalPath.startsWith(canonical + File.separator)) {
                if (e.isDirectory) target.mkdirs()
                else {
                    target.parentFile?.mkdirs()
                    // zip-bomb protection: cap the unpacked size
                    target.outputStream().use { o ->
                        val buf = ByteArray(65536)
                        while (true) {
                            val r = zis.read(buf); if (r < 0) break
                            total += r
                            if (total > 64L shl 30) throw java.io.IOException("Archiv ist entpackt zu groß")
                            o.write(buf, 0, r)
                        }
                    }
                }
            }
            e = zis.nextEntry
        }
    }
}
