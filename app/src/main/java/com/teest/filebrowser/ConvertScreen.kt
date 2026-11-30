package com.teest.filebrowser

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ConvertScreen(state: AppState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tool by remember { mutableStateOf<ConvertTool?>(null) }
    var inputs by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var format by remember { mutableStateOf("PNG") }
    var busy by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<File>>(emptyList()) }

    // a file was sent here from the browser: preselect a matching tool
    val preset = state.convertPreset
    androidx.compose.runtime.LaunchedEffect(preset) {
        if (preset != null) {
            val ext = File(preset.path ?: "").ext
            tool = when {
                ext in IMAGE_EXT -> ConvertTool.ImageFormat
                ext == "pdf" -> ConvertTool.PdfToImages
                ext in ARCHIVE_EXT -> ConvertTool.ZipExtract
                ext in TEXT_EXT -> ConvertTool.TextToPdf
                else -> ConvertTool.ZipCreate
            }
            inputs = listOf(preset)
            results = emptyList()
            state.convertPreset = null
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) { inputs = uris; results = emptyList() }
    }

    val t = tool
    if (t == null) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("Konverter", Modifier.padding(top = 32.dp, bottom = 4.dp),
                    style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text("Ergebnisse landen in Download/FileBrowser", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(ConvertTool.entries.toList()) { c ->
                Card(Modifier.fillMaxWidth().clickable { tool = c; inputs = emptyList(); results = emptyList() },
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.padding(18.dp)) {
                        Text(c.title, style = MaterialTheme.typography.titleMedium)
                        Text(c.subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        return
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(t.title, Modifier.padding(top = 32.dp), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(t.subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)

        if (t == ConvertTool.ImageFormat) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("PNG", "JPG", "WEBP").forEach { f ->
                    FilterChip(format == f, { format = f }, { Text(f) })
                }
            }
        }

        OutlinedButton({ picker.launch(t.mimes) }, Modifier.fillMaxWidth()) {
            Text(if (inputs.isEmpty()) "Dateien auswählen" else "${inputs.size} Datei(en) – andere wählen")
        }
        if (inputs.isNotEmpty()) {
            Text(inputs.take(5).joinToString("\n") { displayName(ctx, it) } +
                if (inputs.size > 5) "\n… +${inputs.size - 5}" else "",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Button(
            enabled = inputs.isNotEmpty() && !busy,
            onClick = {
                busy = true
                scope.launch {
                    val r = withContext(Dispatchers.IO) {
                        runCatching { runConversion(ctx, t, inputs, format) }
                    }
                    busy = false
                    r.onSuccess { results = it; toast(ctx, "Fertig: ${it.size} Ergebnis(se)"); state.refresh() }
                        .onFailure { toast(ctx, "Fehler: ${it.message}") }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Konvertieren") }

        if (busy) CircularProgressIndicator()

        if (results.isNotEmpty()) {
            Text("Erstellt:", fontWeight = FontWeight.SemiBold)
            results.forEach { f ->
                Row(Modifier.fillMaxWidth().clickable {
                    state.dir = if (f.isDirectory) f else (f.parentFile ?: outputDir)
                    state.tab = 1
                }) { Text("• ${f.name}", color = MaterialTheme.colorScheme.primary) }
            }
        }

        OutlinedButton({ tool = null; inputs = emptyList(); results = emptyList() }) { Text("Zurück zur Auswahl") }
    }
}
