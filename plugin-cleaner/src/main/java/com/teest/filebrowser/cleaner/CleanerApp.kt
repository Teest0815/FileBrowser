package com.teest.filebrowser.cleaner

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.teest.filebrowser.kit.Kit
import com.teest.filebrowser.kit.KitScreen
import com.teest.filebrowser.pluginapi.PathCallback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.min

private val EXT = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")

/** Survives leaving the screen (e.g. to pick a folder or look at a photo). */
private object Cl {
    var folder by mutableStateOf<String?>(null)
    var files by mutableStateOf<List<File>>(emptyList())
    var index by mutableIntStateOf(0)
    val marked = mutableStateListOf<File>()
    var loading by mutableStateOf(false)

    suspend fun load(path: String) {
        loading = true
        val l = withContext(Dispatchers.IO) {
            File(path).listFiles()?.filter { it.isFile && it.extension.lowercase() in EXT }?.sortedByDescending { it.lastModified() }.orEmpty()
        }
        folder = path; files = l; index = 0; marked.clear(); loading = false
    }
}

private fun fmt(b: Long): String = if (b < 1048576L) "%.0f KB".format(b / 1024f) else "%.1f MB".format(b / 1048576f)

private fun pickFolder() {
    Kit.host.pickFolder(Cl.folder, object : PathCallback {
        override fun onPath(path: String) { MainScope().launch { Cl.load(path) } }
    })
}

@Composable
fun CleanerApp() {
    KitScreen("Foto-Aufräumer", actions = {
        if (Cl.folder != null) IconButton({ pickFolder() }) { Icon(Icons.Filled.FolderOpen, "Ordner wählen") }
    }) {
        when {
            Cl.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            Cl.folder == null -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Fotos durchgehen und aussortieren", style = MaterialTheme.typography.titleMedium)
                    Text("Nach links wischen = löschen, nach rechts = behalten. Gelöscht wird erst am Ende nach Bestätigung.",
                        Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button({ pickFolder() }) { Text("Ordner wählen") }
                }
            }
            Cl.files.isEmpty() -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("In diesem Ordner sind keine Fotos.")
                    Button({ pickFolder() }, Modifier.padding(top = 12.dp)) { Text("Anderen Ordner wählen") }
                }
            }
            Cl.index >= Cl.files.size -> Summary()
            else -> Swipe()
        }
    }
}

@Composable
private fun Swipe() {
    val scope = rememberCoroutineScope()
    val file = Cl.files[Cl.index]
    val offX = remember(Cl.index) { Animatable(0f) }

    fun decide(delete: Boolean) {
        scope.launch {
            offX.animateTo(if (delete) -1500f else 1500f, tween(180))
            if (delete) Cl.marked.add(file)
            Cl.index++
        }
    }

    Column(Modifier.fillMaxSize()) {
        Text("${Cl.index + 1} / ${Cl.files.size} · ${Cl.marked.size} zum Löschen", Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(
            Modifier.weight(1f).fillMaxWidth().pointerInput(file) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        val x = offX.value
                        if (abs(x) > 260f) decide(x < 0) else scope.launch { offX.animateTo(0f, spring()) }
                    },
                    onDragCancel = { scope.launch { offX.animateTo(0f, spring()) } },
                ) { c, dx -> c.consume(); scope.launch { offX.snapTo(offX.value + dx) } }
            },
        ) {
            AsyncImage(
                file, file.name, Kit.imageLoader,
                Modifier.fillMaxSize().padding(8.dp)
                    .graphicsLayer { translationX = offX.value; rotationZ = offX.value / 60f }
                    .clickable { Kit.host.openImages(listOf(file.path), 0) },
                contentScale = ContentScale.Fit,
            )
            val a = min(1f, abs(offX.value) / 300f)
            if (a > 0.05f) Text(
                if (offX.value < 0) "LÖSCHEN" else "BEHALTEN",
                Modifier.align(Alignment.Center).graphicsLayer { alpha = a },
                color = if (offX.value < 0) Color(0xFFE53935) else Color(0xFF43A047),
                style = MaterialTheme.typography.displaySmall,
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledIconButton({ decide(true) }, Modifier.size(64.dp), colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color(0xFFE53935))) {
                Icon(Icons.Filled.Close, "Löschen", tint = Color.White)
            }
            IconButton({
                if (Cl.index > 0) { Cl.index--; Cl.marked.remove(Cl.files[Cl.index]) }
            }, enabled = Cl.index > 0) { Icon(Icons.AutoMirrored.Filled.Undo, "Rückgängig") }
            FilledIconButton({ decide(false) }, Modifier.size(64.dp), colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color(0xFF43A047))) {
                Icon(Icons.Filled.Check, "Behalten", tint = Color.White)
            }
        }
    }
}

@Composable
private fun Summary() {
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    val size = Cl.marked.sumOf { it.length() }
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Fertig", style = MaterialTheme.typography.headlineSmall)
            Text(
                if (Cl.marked.isEmpty()) "Du hast alle Fotos behalten."
                else "${Cl.marked.size} Fotos (${fmt(size)}) zum Löschen markiert.",
                Modifier.padding(vertical = 12.dp),
            )
            if (Cl.marked.isNotEmpty()) Button({ confirm = true }) { Text("Jetzt löschen") }
            OutlinedButton({ Cl.index = 0; Cl.marked.clear() }, Modifier.padding(top = 8.dp)) { Text("Noch einmal durchgehen") }
            TextButton({ Kit.host.close() }) { Text("Schließen") }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("${Cl.marked.size} Fotos löschen?") },
        text = { Text("Die Fotos werden endgültig gelöscht und lassen sich nicht wiederherstellen.") },
        confirmButton = {
            TextButton({
                confirm = false
                val list = Cl.marked.toList()
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { list.count { it.delete() } }
                    Cl.files = Cl.files - list.toSet(); Cl.marked.clear(); Cl.index = 0
                    Kit.host.toast("$ok Fotos gelöscht")
                }
            }) { Text("Löschen") }
        },
        dismissButton = { TextButton({ confirm = false }) { Text("Abbrechen") } },
    )
}
