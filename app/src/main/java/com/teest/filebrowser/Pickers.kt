package com.teest.filebrowser

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File

/** In-app file picker (multi-select) used by the converter instead of the system dialog. */
@Composable
fun FilePickerScreen(state: AppState, tool: ConvertTool) {
    val picked = remember { mutableStateListOf<File>().apply { addAll(state.convertInputs) } }
    val dir = state.pickDir
    val vol = state.volumeOf(dir)
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { BackTopBar("Dateien auswählen", { state.pop() }) },
        bottomBar = {
            Surface(tonalElevation = 4.dp) {
                Button(
                    {
                        state.convertInputs = picked.toList(); state.convertResults = emptyList(); state.pop()
                    },
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                    enabled = picked.isNotEmpty(),
                ) { Text(if (picked.isEmpty()) "Nichts ausgewählt" else "${picked.size} Datei(en) übernehmen") }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            VolumeChips(state, dir) { state.pickDir = it.root }
            Breadcrumbs(dir, vol.root) { state.pickDir = it }
            AnimatedContent(dir, transitionSpec = dirTransition { a, b -> deeperAcross(state, a, b) }, label = "pickDir") { d ->
                val items = remember(d) {
                    listDir(d, false, SortMode.Name).filter { it.isDirectory || tool.exts == null || it.ext in tool.exts }
                }
                if (items.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Keine passenden Dateien hier", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else LazyColumn(Modifier.fillMaxSize()) {
                    items(items, key = { it.path }) { f ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                if (f.isDirectory) state.pickDir = f
                                else if (f in picked) picked.remove(f) else picked.add(f)
                            }.padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            FileIcon(f)
                            Column(Modifier.weight(1f)) {
                                Text(f.name, maxLines = 1, style = MaterialTheme.typography.bodyLarge)
                                Text(if (f.isDirectory) "Ordner" else formatSize(f.length()),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (f.isFile) Checkbox(f in picked, { if (it) picked.add(f) else picked.remove(f) })
                        }
                    }
                }
            }
        }
    }
}

/** In-app folder picker for the export location. */
@Composable
fun FolderPickerScreen(state: AppState) {
    val ctx = LocalContext.current
    val dir = state.pickDir
    val vol = state.volumeOf(dir)
    var newFolder by remember { mutableStateOf(false) }
    var tick by remember { mutableStateOf(0) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { BackTopBar("Speicherort wählen", { state.pop() }) },
        bottomBar = {
            Surface(tonalElevation = 4.dp) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp)) {
                Text(dir.path.removePrefix(vol.root.path).ifEmpty { "/" }.let { vol.name + (if (it == "/") "" else it) },
                    Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 2,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ newFolder = true }) { Text("Neuer Ordner") }
                    Button({
                        val cb = state.folderPickCallback
                        if (cb != null) { cb(dir); state.folderPickCallback = null } else state.exportDir = dir
                        state.pop()
                    }, Modifier.weight(1f)) { Text("Diesen Ordner wählen") }
                }
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            VolumeChips(state, dir) { state.pickDir = it.root }
            Breadcrumbs(dir, vol.root) { state.pickDir = it }
            AnimatedContent(dir, transitionSpec = dirTransition { a, b -> deeperAcross(state, a, b) }, label = "folderDir") { d ->
                val folders = remember(d, tick) { listDir(d, false, SortMode.Name).filter { it.isDirectory } }
                if (folders.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Keine Unterordner", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                    items(folders, key = { it.path }) { f ->
                        Row(
                            Modifier.fillMaxWidth().clickable { state.pickDir = f }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            FileIcon(f)
                            Text(f.name, Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        }
    }
    if (newFolder) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { newFolder = false },
            title = { Text("Neuer Ordner") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") }) },
            confirmButton = {
                TextButton({
                    newFolder = false
                    val ok = name.isNotBlank() && !name.contains('/') && File(dir, name).mkdirs()
                    toast(ctx, if (ok) "Ordner erstellt" else "Erstellen fehlgeschlagen")
                    tick++
                }) { Text("Erstellen") }
            },
            dismissButton = { TextButton({ newFolder = false }) { Text("Abbrechen") } },
        )
    }
}
