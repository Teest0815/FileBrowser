package com.teest.filebrowser.ai

import android.graphics.Bitmap
import com.teest.filebrowser.pluginapi.AiService
import com.teest.filebrowser.pluginapi.TextCallback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/** What the app uses (search, naming). */
object AiServiceImpl : AiService {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun ready() = Ai.ready()
    override fun indexConsent() = Ai.indexConsent()
    override fun setIndexConsent(v: Boolean) = Ai.setIndexConsent(v)
    override fun indexRunning() = Index.running
    override fun indexProgress() = intArrayOf(Index.done, Index.total)
    override fun indexCurrent() = Index.current
    override fun indexError() = Index.error
    override fun indexCount(): Int { if (Index.count < 0) Index.refreshCount(); return Index.count }
    override fun indexTick() = Index.tick
    override fun startIndex(roots: List<String>) = Index.start(roots.map { File(it) })
    override fun stopIndex() = Index.stop()
    override fun clearIndex() = Index.clear()
    override fun search(query: String, rootPath: String): List<String> = Index.search(query, File(rootPath)).map { it.path }

    private const val NAME_PROMPT = "Gib einen kurzen, sprechenden Dateinamen für diesen Inhalt: höchstens 5 Wörter, Deutsch, ohne Dateiendung, " +
        "ohne Sonderzeichen. Bei einem Dokument oder Beleg nimm Art und Absender (z. B. Rechnung Telekom März). Bei einem Foto das Motiv (z. B. Sonnenuntergang am Strand). " +
        "Antworte nur mit dem Namen."

    private fun cleanName(a: String): String? =
        a.lines().firstOrNull { it.isNotBlank() }?.trim()?.trim('"', '\'', '„', '“', '*', '`', '.')
            ?.replace(Regex("\\.(jpe?g|png|pdf|txt)$", RegexOption.IGNORE_CASE), "")?.takeIf { it.length in 3..80 }

    override fun suggestName(path: String, callback: TextCallback) {
        scope.launch {
            val f = File(path)
            val bmp: Bitmap? = if (f.ext == "pdf") Index.renderPage(f, 0, 1200) else Index.sampled(f, 1280)
            val name = try {
                if (bmp == null || !Ai.ready()) "" else cleanName(Ai.ask(NAME_PROMPT, bmp, maxTokens = 40, temperature = 0.3f)).orEmpty()
            } catch (_: Exception) { "" } finally { bmp?.recycle() }
            callback.onText(name)
        }
    }

    override fun contentFolder(path: String, callback: TextCallback) {
        scope.launch {
            val f = File(path)
            val known = Index.info(f)
            if (known != null && known.first.count { it.isLetter() } >= 60) { callback.onText("Bilder mit Text"); return@launch }
            val bmp = if (Ai.ready()) Index.sampled(f, 1024) else null
            val word = try {
                if (bmp == null) "" else Ai.ask("Welches Hauptthema hat dieses Bild? Antworte mit genau einem deutschen Wort (Hauptwort, z. B. Strand, Hund, Rechnung, Essen, Auto, Person, Screenshot). Nur das Wort.", bmp, maxTokens = 8)
                    .lines().firstOrNull()?.trim()?.trim('"', '.', '*', ' ')?.takeIf { it.length in 3..24 && !it.contains(' ') }?.replaceFirstChar { it.uppercase() }.orEmpty()
            } catch (_: Exception) { "" } finally { bmp?.recycle() }
            callback.onText(word)
        }
    }
}
