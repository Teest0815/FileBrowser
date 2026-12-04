package com.teest.filebrowser

import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ConvertScreen(state: AppState, onMenu: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var format by remember { mutableStateOf("PNG") }
    var busy by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        MainTopBar(state.convertTool?.title ?: "Konverter", onMenu)
        AnimatedContent(
            targetState = state.convertTool,
            transitionSpec = {
                if (targetState != null)
                    (slideInHorizontally(tween(260)) { it / 3 } + fadeIn(tween(260))) togetherWith
                        (slideOutHorizontally(tween(260)) { -it / 4 } + fadeOut(tween(160)))
                else
                    (slideInHorizontally(tween(260)) { -it / 4 } + fadeIn(tween(260))) togetherWith
                        (slideOutHorizontally(tween(260)) { it / 3 } + fadeOut(tween(160)))
            },
            label = "convertTool",
        ) { t ->
            if (t == null) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        Text("Ergebnisse speicherst du in einem Ordner deiner Wahl.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    itemsIndexed(ConvertTool.entries.toList()) { i, c ->
                        Appear("tool:${c.name}", i * 60, Modifier) {
                            Card(
                                Modifier.fillMaxWidth().clickable {
                                    state.convertTool = c; state.convertInputs = emptyList(); state.convertResults = emptyList()
                                },
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            ) {
                                Column(Modifier.padding(18.dp)) {
                                    Text(c.title, style = MaterialTheme.typography.titleMedium)
                                    Text(c.subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            } else {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(t.subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    t.formats?.let { fl ->
                        val cur = if (format in fl) format else fl[0]
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            fl.forEach { f -> FilterChip(cur == f, { format = f }, { Text(f) }) }
                        }
                    }

                    // input files – chosen in the app's own browser
                    OutlinedButton({
                        state.pickDir = state.convertInputs.firstOrNull()?.parentFile ?: state.volumes[0].root
                        state.stack.add(Screen.FilePicker(t))
                    }, Modifier.fillMaxWidth()) {
                        Text(if (state.convertInputs.isEmpty()) "Dateien auswählen"
                        else "${state.convertInputs.size} Datei(en) – Auswahl ändern")
                    }
                    Column(Modifier.animateContentSize()) {
                        state.convertInputs.take(6).forEach {
                            Text("• ${it.name}", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (state.convertInputs.size > 6)
                            Text("… +${state.convertInputs.size - 6} weitere", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    // export location
                    Card(
                        Modifier.fillMaxWidth().clickable {
                            state.pickDir = if (state.exportDir.exists()) state.exportDir else state.volumes[0].root
                            state.folderPickCallback = null; state.stack.add(Screen.FolderPicker)
                        },
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Filled.Folder, null, tint = MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f)) {
                                Text("Speicherort", style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(state.exportDir.path, style = MaterialTheme.typography.bodyMedium)
                            }
                            TextButton({
                                state.pickDir = if (state.exportDir.exists()) state.exportDir else state.volumes[0].root
                                state.folderPickCallback = null; state.stack.add(Screen.FolderPicker)
                            }) { Text("Ändern") }
                        }
                    }

                    Button(
                        enabled = state.convertInputs.isNotEmpty() && !busy,
                        onClick = {
                            busy = true
                            val files = state.convertInputs
                            val out = state.exportDir
                            scope.launch {
                                val r = withContext(Dispatchers.IO) {
                                    runCatching { runConversion(ctx, t, files.map { Uri.fromFile(it) }, t.formats?.let { fl -> if (format in fl) format else fl[0] } ?: "", out) }
                                }
                                busy = false
                                r.onSuccess {
                                    state.convertResults = it
                                    toast(ctx, "Fertig: ${it.size} Ergebnis(se)")
                                    state.refresh()
                                }.onFailure { toast(ctx, "Fehler: ${it.message}") }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Konvertieren") }

                    AnimatedVisibility(busy) { AppCircularProgress() }

                    AnimatedVisibility(state.convertResults.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Erstellt (antippen zum Öffnen des Ordners):", fontWeight = FontWeight.SemiBold)
                            state.convertResults.forEach { f ->
                                Text("• ${f.name}", color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.clickable {
                                        state.dir = if (f.isDirectory) f else (f.parentFile ?: state.exportDir)
                                        state.tab = 1
                                    })
                            }
                        }
                    }

                    OutlinedButton({
                        state.convertTool = null; state.convertInputs = emptyList(); state.convertResults = emptyList()
                    }) { Text("Zurück zur Auswahl") }
                }
            }
        }
    }
}
