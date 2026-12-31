package com.teest.filebrowser.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.teest.filebrowser.kit.Kit
import com.teest.filebrowser.kit.KitBackHandler
import com.teest.filebrowser.kit.KitScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/** UI state shared between the app's requests and the screens. */
object AiUi {
    var screen by mutableStateOf(0)           // 0 home, 1 translate
    var translateInput by mutableStateOf("")

    fun openTranslate(text: String) { translateInput = text.take(12000); screen = 1 }
}

@Composable
fun AiApp() {
    KitBackHandler(enabled = AiUi.screen != 0) { AiUi.screen = 0 }
    if (AiUi.screen == 1) TranslateScreen() else HomeScreen()
}

@Composable
private fun HomeScreen() {
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf(Ai.key()) }
    var vision by remember { mutableStateOf(Ai.visionModel()) }
    var text by remember { mutableStateOf(Ai.textModel()) }
    var show by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var consent by remember { mutableStateOf(Ai.indexConsent()) }
    LaunchedEffect(Index.tick) { Index.refreshCount() }

    KitScreen("KI-Funktionen") {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("NVIDIA-Key", style = MaterialTheme.typography.titleSmall)
                    Text("Bildsuche, Übersetzen und sprechende Dateinamen laufen über deinen Key von build.nvidia.com. " +
                        "Dafür werden Texte und verkleinerte Bilder an NVIDIA gesendet, nur wenn du eine dieser Funktionen benutzt.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(key, { key = it.trim(); Ai.setKey(key) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("API-Key (nvapi-…)") },
                        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ show = !show }) { Text(if (show) "Verbergen" else "Anzeigen") }
                        OutlinedButton({
                            busy = true; status = "Teste …"
                            scope.launch {
                                status = try {
                                    val a = Ai.ask("Antworte nur mit dem Wort OK.", maxTokens = 8)
                                    val b = Ai.ask("Antworte nur mit dem Wort OK.", Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).also { it.eraseColor(android.graphics.Color.WHITE) }, maxTokens = 8)
                                    "Funktioniert. Textmodell: ${a.take(20)}, Bildmodell: ${b.take(20)}"
                                } catch (e: AiError) { e.message ?: "Fehler" } catch (e: Exception) { "Fehler: " + (e.message ?: e.javaClass.simpleName) }
                                busy = false
                            }
                        }, enabled = key.isNotEmpty() && !busy) { Text("Verbindung testen") }
                    }
                    if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall,
                        color = if (status.startsWith("Funktioniert")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(vision, { vision = it; Ai.setVisionModel(it) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Bildmodell") },
                        supportingText = { Text("Standard: ${Ai.DEFAULT_VISION}") })
                    OutlinedTextField(text, { text = it; Ai.setTextModel(it) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Textmodell") },
                        supportingText = { Text("Standard: ${Ai.DEFAULT_TEXT}") })
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Suche nach Bildinhalt und Scans", style = MaterialTheme.typography.titleSmall)
                    Text(if (Index.running) "Wird gelesen … ${Index.done}/${Index.total}" else "${Index.count.coerceAtLeast(0)} Dateien im Index",
                        style = MaterialTheme.typography.bodyMedium)
                    if (Index.running) Text(Index.current, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    Index.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    Text("Der Index entsteht auch in der Dateisuche (Chip „Bildinhalt & Scans“). Pro Durchlauf werden höchstens 300 Bilder oder Scans über die API gelesen, die neuesten zuerst.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Fotos an NVIDIA senden erlaubt", Modifier.weight(1f))
                        Switch(consent, { consent = it; Ai.setIndexConsent(it) })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({
                            if (Index.running) Index.stop() else {
                                val roots = listOf(android.os.Environment.getExternalStorageDirectory())
                                Index.start(roots)
                            }
                        }) { Text(if (Index.running) "Stopp" else "Index aktualisieren") }
                        OutlinedButton({ Index.clear() }, enabled = !Index.running) { Text("Index leeren") }
                    }
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Übersetzen", style = MaterialTheme.typography.titleSmall)
                    Text("Text aus Bildern, Textdateien und PDFs übersetzt du direkt im jeweiligen Menü („Übersetzen …“). Hier kannst du auch eigenen Text eingeben.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button({ AiUi.openTranslate("") }) { Text("Text übersetzen") }
                }
            }
            Text("Datei-Namen und Ordner nach Inhalt schlägt dieses Plugin im Dateibrowser vor: beim Umbenennen („Automatisch (KI)“) und beim Sortieren.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private val LANGS = listOf("de", "en", "es", "fr", "it", "pt", "nl", "pl", "tr", "ru", "uk", "ar", "zh", "ja", "ko", "hi",
    "sv", "da", "no", "fi", "cs", "el", "ro", "hu", "he", "vi", "id", "th")

private fun langName(tag: String) = Locale(tag).getDisplayLanguage(Locale.GERMAN).replaceFirstChar { it.uppercase() }

/** Cuts a long text into pieces the model handles well, at line ends where possible. */
private fun chunks(text: String): List<String> {
    val out = ArrayList<String>()
    val cur = StringBuilder()
    for (line in text.split('\n')) {
        var l = line
        while (l.length > 3000) {
            val cut = l.lastIndexOf(". ", 3000).let { if (it < 200) 3000 else it + 1 }
            if (cur.isNotEmpty()) { out.add(cur.toString()); cur.setLength(0) }
            out.add(l.substring(0, cut)); l = l.substring(cut).trimStart()
        }
        if (cur.length + l.length > 3000 && cur.isNotEmpty()) { out.add(cur.toString()); cur.setLength(0) }
        if (cur.isNotEmpty()) cur.append('\n')
        cur.append(l)
    }
    if (cur.isNotEmpty()) out.add(cur.toString())
    return out
}

private var lastTarget = "de"

@Composable
private fun TranslateScreen() {
    var input by remember { mutableStateOf(AiUi.translateInput) }
    var target by remember { mutableStateOf(lastTarget) }
    var output by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var dstMenu by remember { mutableStateOf(false) }

    LaunchedEffect(input, target) {
        lastTarget = target
        if (!Ai.ready()) { error = "Zum Übersetzen wird der NVIDIA-Key gebraucht. Trage ihn auf der Startseite dieses Plugins ein."; return@LaunchedEffect }
        delay(900)
        if (input.isBlank()) { output = ""; error = null; busy = false; return@LaunchedEffect }
        busy = true; error = null; output = ""
        try {
            val sb = StringBuilder()
            for (part in chunks(input)) {
                val a = Ai.ask("Übersetze den folgenden Text ins ${langName(target)}. Ist er schon in dieser Sprache, gib ihn unverändert aus. " +
                    "Behalte Zeilenumbrüche und Aufzählungen bei. Gib nur die Übersetzung aus, keine Erklärungen.\n\n" + part, maxTokens = 3000, temperature = 0.1f)
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(a)
                output = sb.toString()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: AiError) {
            error = e.message
        } catch (e: Throwable) {
            error = "Übersetzen nicht möglich: " + (e.message ?: e.javaClass.simpleName)
        }
        busy = false
    }

    KitScreen("Übersetzen", onBack = { AiUi.screen = 0 }) {
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Sprache wird erkannt  →", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Box {
                    OutlinedButton({ dstMenu = true }) { Text(langName(target), maxLines = 1) }
                    DropdownMenu(dstMenu, { dstMenu = false }) {
                        LANGS.forEach { t -> DropdownMenuItem({ Text(langName(t)) }, { target = t; dstMenu = false }) }
                    }
                }
            }
            OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth().weight(1f).padding(top = 4.dp), label = { Text("Text") })
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Übersetzung", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                if (busy) CircularProgressIndicator(Modifier.padding(end = 8.dp).size(22.dp), strokeWidth = 2.dp)
                IconButton({
                    (Kit.app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Übersetzung", output))
                    Kit.host.toast("Kopiert")
                }, enabled = output.isNotEmpty()) { Icon(Icons.Filled.ContentCopy, "Kopieren") }
            }
            Box(Modifier.fillMaxWidth().weight(1f).padding(bottom = 12.dp)) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                    SelectionContainer { Text(output, style = MaterialTheme.typography.bodyLarge) }
                }
            }
        }
    }
}
