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
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { c ->
    addOnSuccessListener { if (c.isActive) c.resume(it) }
    addOnFailureListener { if (c.isActive) c.resumeWithException(it) }
}

/** Languages offered in the pickers (all of them are supported by the offline translator). */
private val LANGS = listOf("de", "en", "es", "fr", "it", "pt", "nl", "pl", "tr", "ru", "uk", "ar", "zh", "ja", "ko", "hi",
    "sv", "da", "no", "fi", "cs", "el", "ro", "hu", "he", "vi", "id", "th")

private fun langName(tag: String) = Locale(tag).getDisplayLanguage(Locale.GERMAN).replaceFirstChar { it.uppercase() }

/** Cuts a long text into pieces the translator handles well, at line ends where possible. */
private fun chunks(text: String): List<String> {
    val out = ArrayList<String>()
    val cur = StringBuilder()
    for (line in text.split('\n')) {
        var l = line
        while (l.length > 1200) {
            val cut = l.lastIndexOf(". ", 1200).let { if (it < 200) 1200 else it + 1 }
            if (cur.isNotEmpty()) { out.add(cur.toString()); cur.setLength(0) }
            out.add(l.substring(0, cut)); l = l.substring(cut).trimStart()
        }
        if (cur.length + l.length > 1200 && cur.isNotEmpty()) { out.add(cur.toString()); cur.setLength(0) }
        if (cur.isNotEmpty()) cur.append('\n')
        cur.append(l)
    }
    if (cur.isNotEmpty()) out.add(cur.toString())
    return out
}

private var lastTarget = "de"

/** Translation on the phone (Google ML Kit): the language model is loaded once (about 30 MB), then it works without internet. */
@Composable
fun TranslateDialog(initialText: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var input by remember { mutableStateOf(initialText.take(12000)) }
    var source by remember { mutableStateOf<String?>(null) }   // null = detect
    var target by remember { mutableStateOf(lastTarget) }
    var detected by remember { mutableStateOf<String?>(null) }
    var output by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var srcMenu by remember { mutableStateOf(false) }
    var dstMenu by remember { mutableStateOf(false) }

    LaunchedEffect(input, source, target) {
        lastTarget = target
        delay(500)
        if (input.isBlank()) { output = ""; error = null; busy = false; return@LaunchedEffect }
        busy = true; error = null
        try {
            val srcTag = source ?: run {
                val t = LanguageIdentification.getClient().identifyLanguage(input.take(600)).awaitTask()
                if (t == "und") null else t
            }
            detected = srcTag
            val all = TranslateLanguage.getAllLanguages()
            if (srcTag == null || srcTag !in all) { error = "Die Sprache wurde nicht erkannt. Wähle sie oben aus."; output = ""; busy = false; return@LaunchedEffect }
            if (srcTag == target) { output = input; busy = false; return@LaunchedEffect }
            val tr = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(srcTag).setTargetLanguage(target).build())
            try {
                status = "Sprachmodell wird geladen (nur beim ersten Mal, braucht Internet) …"
                tr.downloadModelIfNeeded(DownloadConditions.Builder().build()).awaitTask()
                status = ""
                val sb = StringBuilder()
                for (part in chunks(input)) {
                    if (sb.isNotEmpty()) sb.append('\n')
                    sb.append(tr.translate(part).awaitTask())
                }
                output = sb.toString()
            } finally { tr.close() }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            error = "Übersetzen nicht möglich: " + (e.message ?: e.javaClass.simpleName) + ". Beim ersten Mal wird eine Internetverbindung für das Sprachmodell gebraucht."
        }
        status = ""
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
                    Box(Modifier.weight(1f)) {
                        OutlinedButton({ srcMenu = true }, Modifier.fillMaxWidth()) {
                            Text(if (source == null) "Erkennen" + (detected?.let { " (${langName(it)})" } ?: "") else langName(source!!), maxLines = 1)
                        }
                        DropdownMenu(srcMenu, { srcMenu = false }) {
                            DropdownMenuItem({ Text("Automatisch erkennen") }, { source = null; srcMenu = false })
                            LANGS.forEach { t -> DropdownMenuItem({ Text(langName(t)) }, { source = t; srcMenu = false }) }
                        }
                    }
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
                        if (status.isNotEmpty()) Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        if (e != null) Text(e, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                        SelectionContainer { Text(output, style = MaterialTheme.typography.bodyLarge) }
                    }
                }
            }
        }
    }
}
