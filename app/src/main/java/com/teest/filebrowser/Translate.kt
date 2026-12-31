package com.teest.filebrowser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import java.util.Locale

/** Languages offered in the picker. */
private val LANGS = listOf("de", "en", "es", "fr", "it", "pt", "nl", "pl", "tr", "ru", "uk", "ar", "zh", "ja", "ko", "hi",
    "sv", "da", "no", "fi", "cs", "el", "ro", "hu", "he", "vi", "id", "th")

private fun langName(tag: String) = Locale(tag).getDisplayLanguage(Locale.GERMAN).replaceFirstChar { it.uppercase() }

/** Cuts a long text into pieces the translator handles well, at line ends where possible. */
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

/** Translation by the cloud AI (NVIDIA key from the settings). The source language is detected by the model. */
@Composable
fun TranslateDialog(initialText: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var input by remember { mutableStateOf(initialText.take(12000)) }
    var target by remember { mutableStateOf(lastTarget) }
    var output by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var dstMenu by remember { mutableStateOf(false) }
    val hasKey = remember { Ai.ready(ctx) }

    LaunchedEffect(input, target) {
        lastTarget = target
        if (!hasKey) { error = "Zum Übersetzen wird der NVIDIA-Key gebraucht. Trage ihn in den Einstellungen unter „KI (NVIDIA)“ ein."; return@LaunchedEffect }
        delay(900)
        if (input.isBlank()) { output = ""; error = null; busy = false; return@LaunchedEffect }
        busy = true; error = null; output = ""
        try {
            val sb = StringBuilder()
            for (part in chunks(input)) {
                val a = Ai.ask(ctx, "Übersetze den folgenden Text ins ${langName(target)}. Ist er schon in dieser Sprache, gib ihn unverändert aus. " +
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

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onDismiss) { Icon(Icons.Filled.Close, "Schließen") }
                    Text("Übersetzen", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Sprache wird erkannt", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, null)
                    Box(Modifier.weight(1f)) {
                        OutlinedButton({ dstMenu = true }, Modifier.fillMaxWidth()) { Text(langName(target), maxLines = 1) }
                        DropdownMenu(dstMenu, { dstMenu = false }) {
                            LANGS.forEach { t -> DropdownMenuItem({ Text(langName(t)) }, { target = t; dstMenu = false }) }
                        }
                    }
                }
                OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth().weight(1f).padding(top = 4.dp), label = { Text("Text") })
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Übersetzung", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    if (busy) AppCircularProgress(Modifier.padding(end = 8.dp).size(22.dp))
                    IconButton({
                        (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Übersetzung", output))
                        toast(ctx, "Kopiert")
                    }, enabled = output.isNotEmpty()) { Icon(Icons.Filled.ContentCopy, "Kopieren") }
                }
                Box(Modifier.fillMaxWidth().weight(1f).padding(bottom = 12.dp)) {
                    val e = error
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        if (e != null) Text(e, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                        SelectionContainer { Text(output, style = MaterialTheme.typography.bodyLarge) }
                    }
                }
            }
        }
    }
}
