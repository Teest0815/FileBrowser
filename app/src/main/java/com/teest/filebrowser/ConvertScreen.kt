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
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.automirrored.filled.TextSnippet
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Surface
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    item {
                        Text("Wähle, was du umwandeln möchtest. Die Ergebnisse speicherst du in einem Ordner deiner Wahl.",
                            Modifier.padding(bottom = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    var n = 0
                    GROUPS.forEach { (title, tools) ->
                        item(key = "h:$title") {
                            Text(title, Modifier.padding(top = 14.dp, bottom = 6.dp, start = 4.dp), style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary)
                        }
                        items(tools, key = { it.name }) { c ->
                            val i = n++
                            Appear("tool:${c.name}", i * 40, Modifier) {
                                Surface(
                                    Modifier.fillMaxWidth().clickable {
                                        state.convertTool = c; state.convertInputs = emptyList(); state.convertResults = emptyList()
                                    },
                                    shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface,
                                ) {
                                    Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.size(40.dp)) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(toolIcon(c), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                                            }
                                        }
                                        Column(Modifier.weight(1f)) {
                                            Text(c.title, style = MaterialTheme.typography.titleSmall)
                                            Text(c.subtitle, style = MaterialTheme.typography.bodySmall, maxLines = 2,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(t.subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)

                    var step = 1
                    t.formats?.let { fl ->
                        val cur = if (format in fl) format else fl[0]
                        Step(step++, if (t == ConvertTool.ToMp3) "Qualität" else if (t == ConvertTool.ZipCreate) "Archivformat" else if (t == ConvertTool.ImageResize) "Neue Größe" else "Zielformat")
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            fl.forEach { f -> FilterChip(cur == f, { format = f }, { Text(f) }) }
                        }
                    }

                    // input files – chosen in the app's own browser
                    Step(step++, "Dateien")
                    OutlinedButton({
                        state.pickDir = state.convertInputs.firstOrNull()?.parentFile ?: state.volumes[0].root
                        state.stack.add(Screen.FilePicker(t))
                    }, Modifier.fillMaxWidth()) {
                        Text(if (state.convertInputs.isEmpty()) "Dateien auswählen"
                        else "${state.convertInputs.size} Datei(en) – Auswahl ändern")
                    }
                    if (t == ConvertTool.ImagesToPdf || t == ConvertTool.PdfMerge) {
                        // order = order of the pages / documents in the result
                        if (state.convertInputs.size > 1) Text("Reihenfolge im Ergebnis – mit den Pfeilen ändern:", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Column(Modifier.animateContentSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val list = state.convertInputs
                            list.forEachIndexed { i, f ->
                                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)) {
                                    Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text("${i + 1}", Modifier.width(22.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                        if (t == ConvertTool.ImagesToPdf) coil.compose.AsyncImage(f, null, Modifier.size(36.dp).padding(end = 8.dp), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                                        Text(f.name, Modifier.weight(1f), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                        fun move(to: Int) { state.convertInputs = list.toMutableList().also { val x = it.removeAt(i); it.add(to, x) } }
                                        IconButton({ move(i - 1) }, Modifier.size(36.dp), enabled = i > 0) { Icon(Icons.Filled.ArrowUpward, "Nach oben", Modifier.size(20.dp)) }
                                        IconButton({ move(i + 1) }, Modifier.size(36.dp), enabled = i < list.lastIndex) { Icon(Icons.Filled.ArrowDownward, "Nach unten", Modifier.size(20.dp)) }
                                        IconButton({ state.convertInputs = list.toMutableList().also { it.removeAt(i) } }, Modifier.size(36.dp)) { Icon(Icons.Filled.Close, "Entfernen", Modifier.size(20.dp)) }
                                    }
                                }
                            }
                        }
                    } else Column(Modifier.animateContentSize()) {
                        state.convertInputs.take(6).forEach {
                            Text("• ${it.name}", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (state.convertInputs.size > 6)
                            Text("… +${state.convertInputs.size - 6} weitere", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    // export location
                    Step(step, "Speicherort")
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
                    ) { Text(if (busy) "Wird konvertiert …" else "Konvertieren") }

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

private val GROUPS: List<Pair<String, List<ConvertTool>>> = listOf(
    "Bilder" to listOf(ConvertTool.ImageFormat, ConvertTool.ImageResize, ConvertTool.ImagesToPdf),
    "Dokumente & PDF" to listOf(ConvertTool.DocToPdf, ConvertTool.PdfMerge, ConvertTool.TextToPdf, ConvertTool.PdfToImages, ConvertTool.DocToText, ConvertTool.DocToHtml, ConvertTool.TableToCsv),
    "Archive" to listOf(ConvertTool.ZipCreate, ConvertTool.ZipExtract, ConvertTool.ArchiveToZip),
    "Audio & Video" to listOf(ConvertTool.ToMp3),
)

private fun toolIcon(t: ConvertTool) = when (t) {
    ConvertTool.ImageFormat -> Icons.Filled.Image
    ConvertTool.ImageResize -> Icons.Filled.PhotoSizeSelectLarge
    ConvertTool.ImagesToPdf -> Icons.Filled.Collections
    ConvertTool.PdfMerge -> Icons.Filled.MergeType
    ConvertTool.PdfToImages -> Icons.Filled.PictureAsPdf
    ConvertTool.TextToPdf -> Icons.AutoMirrored.Filled.TextSnippet
    ConvertTool.DocToPdf -> Icons.Filled.Description
    ConvertTool.DocToText -> Icons.AutoMirrored.Filled.Notes
    ConvertTool.DocToHtml -> Icons.Filled.Language
    ConvertTool.TableToCsv -> Icons.Filled.TableChart
    ConvertTool.ZipCreate -> Icons.Filled.Archive
    ConvertTool.ZipExtract -> Icons.Filled.Unarchive
    ConvertTool.ArchiveToZip -> Icons.Filled.FolderZip
    ConvertTool.ToMp3 -> Icons.Filled.AudioFile
}

@Composable
private fun Step(n: Int, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp)) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp)) {
            Box(contentAlignment = Alignment.Center) { Text("$n", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimary) }
        }
        Text(title, style = MaterialTheme.typography.titleSmall)
    }
}
