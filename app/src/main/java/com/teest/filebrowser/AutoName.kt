package com.teest.filebrowser

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Suggests a name from what is in a file (a PDF title, text in a picture, or - with the NVIDIA key - what the cloud AI sees). */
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

    private const val NAME_PROMPT = "Gib einen kurzen, sprechenden Dateinamen für diesen Inhalt: höchstens 5 Wörter, Deutsch, ohne Dateiendung, " +
        "ohne Sonderzeichen. Bei einem Dokument oder Beleg nimm Art und Absender (z. B. Rechnung Telekom März). Bei einem Foto das Motiv (z. B. Sonnenuntergang am Strand). " +
        "Antworte nur mit dem Namen."

    private fun cleanAnswer(a: String): String? =
        a.lines().firstOrNull { it.isNotBlank() }?.trim()?.trim('"', '\'', '„', '“', '*', '`', '.')?.replace(Regex("\\.(jpe?g|png|pdf|txt)$", RegexOption.IGNORE_CASE), "")
            ?.takeIf { it.length in 3..80 }

    private suspend fun cloudName(ctx: Context, bmp: android.graphics.Bitmap): String? = runCatching {
        cleanAnswer(Ai.ask(ctx, NAME_PROMPT, bmp, maxTokens = 40, temperature = 0.3f))
    }.getOrNull()

    /** A new name without the extension, or null when nothing useful was found. */
    suspend fun suggest(ctx: Context, f: File): String? {
        val ext = f.ext
        val cloud = Ai.ready(ctx)
        val name: String? = when {
            ext in IMAGE_EXT -> {
                val bmp = ImageIndex.sampled(f, 1280)
                try {
                    val ai = if (cloud && bmp != null) cloudName(ctx, bmp) else null
                    if (ai != null) ai else {
                        // without the key: the first line of readable text in the picture (on-phone text recognition)
                        val text = bmp?.let { b -> runCatching { recognizeLines(b).joinToString("") { it.text + if (it.eol) "\n" else " " } }.getOrDefault("") }.orEmpty()
                        val title = titleFrom(text)
                        if (title != null && text.count { it.isLetter() } >= 40) (if (f.name.startsWith("Screenshot", ignoreCase = true)) "Screenshot " else "") + title else null
                    }
                } finally { bmp?.recycle() }
            }
            ext == "pdf" -> {
                val meta = runCatching {
                    com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(ctx)
                    com.tom_roush.pdfbox.pdmodel.PDDocument.load(f).use { it.documentInformation?.title }
                }.getOrNull()?.let { clean(it) }?.takeIf { it.length in 4..90 && it.count { c -> c.isLetter() } >= 4 && !it.endsWith(".doc") && !it.endsWith(".docx") }
                meta ?: titleFrom(ImageIndex.pdfLayerText(ctx, f)) ?: if (cloud) {
                    val bmp = ImageIndex.renderPage(f, 0, 1200)
                    try { bmp?.let { cloudName(ctx, it) } } finally { bmp?.recycle() }
                } else null
            }
            ext in TEXT_EXT || ext in setOf("md", "txt") -> runCatching {
                titleFrom(f.useLines { it.take(40).joinToString("\n") })
            }.getOrNull()
            else -> null
        }
        return name?.let { safeFileName(it).trim().ifBlank { null } }
    }

    /** Folder name for a file when sorting by content. */
    suspend fun contentFolder(ctx: Context, f: File): String {
        if (f.ext !in IMAGE_EXT) return typeFolder(f)
        val known = ImageIndex.info(ctx, f)
        if (known != null && known.first.count { it.isLetter() } >= 60) return "Bilder mit Text"
        if (!Ai.ready(ctx)) return "Bilder"
        val bmp = ImageIndex.sampled(f, 1024) ?: return "Bilder"
        try {
            val a = runCatching {
                Ai.ask(ctx, "Welches Hauptthema hat dieses Bild? Antworte mit genau einem deutschen Wort (Hauptwort, z. B. Strand, Hund, Rechnung, Essen, Auto, Person, Screenshot). Nur das Wort.", bmp, maxTokens = 8)
            }.getOrNull() ?: return "Bilder"
            return a.lines().firstOrNull()?.trim()?.trim('"', '.', '*', ' ')?.takeIf { it.length in 3..24 && !it.contains(' ') }?.replaceFirstChar { it.uppercase() } ?: "Bilder"
        } finally { bmp.recycle() }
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
