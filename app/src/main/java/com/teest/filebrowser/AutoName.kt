package com.teest.filebrowser

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Suggests a name from what is in a file (a PDF title, text in a picture, or - with the AI plugin and its key - what the cloud AI sees). */
object AutoName {
    private fun clean(l: String) = l.trim().replace(Regex("\\s+"), " ")

    /** The first line that looks like a heading or a sentence, not noise from the OCR. */
    fun titleFrom(text: String): String? {
        val line = text.lines().map { clean(it) }.firstOrNull { l ->
            val letters = l.count { it.isLetter() }
            l.length in 6..90 && letters >= 5 && letters.toFloat() / l.length > 0.6f
        } ?: return null
        var t = line.trim(' ', '.', ':', '-', '_', ',', ';')
        if (t.length > 48) t = t.take(48).substringBeforeLast(' ', t.take(48))
        return t.ifBlank { null }
    }

    private fun date(f: File) = SimpleDateFormat("yyyy-MM-dd", Locale.GERMANY).format(Date(f.lastModified()))

    private fun sample(f: File, maxDim: Int): android.graphics.Bitmap? {
        if (f.ext in IMAGE_CUSTOM_EXT) return decodeCustomImage(f)
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(f.path, o)
        var sm = 1
        while (maxOf(o.outWidth, o.outHeight) / sm > maxDim) sm *= 2
        return android.graphics.BitmapFactory.decodeFile(f.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sm })
    }

    private fun pdfLayerText(ctx: Context, f: File): String = runCatching {
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(ctx)
        com.tom_roush.pdfbox.pdmodel.PDDocument.load(f).use { doc ->
            val st = com.tom_roush.pdfbox.text.PDFTextStripper()
            st.startPage = 1; st.endPage = minOf(3, doc.numberOfPages)
            st.getText(doc)
        }
    }.getOrDefault("")

    /** A new name without the extension, or null when nothing useful was found. The AI plugin (with its key) is asked for pictures and scans. */
    suspend fun suggest(ctx: Context, f: File): String? {
        val ext = f.ext
        val ai = aiService(ctx)?.takeIf { it.ready() }
        val name: String? = when {
            ext in IMAGE_EXT -> ai?.nameFor(f.path) ?: run {
                // without the plugin/key: the first line of readable text in the picture (on-phone text recognition)
                val bmp = sample(f, 1280)
                try {
                    val text = bmp?.let { b -> runCatching { recognizeLines(b).joinToString("") { it.text + if (it.eol) "\n" else " " } }.getOrDefault("") }.orEmpty()
                    val title = titleFrom(text)
                    if (title != null && text.count { it.isLetter() } >= 40) (if (f.name.startsWith("Screenshot", ignoreCase = true)) "Screenshot " else "") + title else null
                } finally { bmp?.recycle() }
            }
            ext == "pdf" -> {
                val meta = runCatching {
                    com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(ctx)
                    com.tom_roush.pdfbox.pdmodel.PDDocument.load(f).use { it.documentInformation?.title }
                }.getOrNull()?.let { clean(it) }?.takeIf { it.length in 4..90 && it.count { c -> c.isLetter() } >= 4 && !it.endsWith(".doc") && !it.endsWith(".docx") }
                meta ?: titleFrom(pdfLayerText(ctx, f)) ?: ai?.nameFor(f.path)
            }
            ext in TEXT_EXT || ext in setOf("md", "txt") -> runCatching {
                titleFrom(f.useLines { it.take(40).joinToString("\n") })
            }.getOrNull()
            else -> null
        }
        return name?.let { safeFileName(it).trim().ifBlank { null } }
    }

    /** Folder name for a file when sorting by content (the AI plugin names the topic of pictures). */
    suspend fun contentFolder(ctx: Context, f: File): String {
        if (f.ext !in IMAGE_EXT) return typeFolder(f)
        val ai = aiService(ctx)?.takeIf { it.ready() } ?: return "Bilder"
        return ai.folderFor(f.path) ?: "Bilder"
    }

    fun typeFolder(f: File): String = when {
        f.isDirectory -> "Ordner"
        f.ext in IMAGE_EXT -> "Bilder"
        f.ext in VIDEO_EXT -> "Videos"
        f.ext in AUDIO_EXT -> "Musik"
        f.ext in DOC_EXT || f.ext == "pdf" || f.ext in TEXT_EXT -> "Dokumente"
        f.ext in ARCHIVE_ALL_EXT -> "Archive"
        f.ext == "apk" -> "Apps"
        else -> "Sonstiges"
    }

    private val MONTHS = listOf("Januar", "Februar", "März", "April", "Mai", "Juni", "Juli", "August", "September", "Oktober", "November", "Dezember")

    fun dateFolder(f: File): String {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = f.lastModified() }
        return "${c.get(java.util.Calendar.YEAR)}/" + "%02d".format(c.get(java.util.Calendar.MONTH) + 1) + " " + MONTHS[c.get(java.util.Calendar.MONTH)]
    }
}
