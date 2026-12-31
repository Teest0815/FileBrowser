package com.teest.filebrowser.cleaner

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PhotoLibrary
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

    /** Every photo on the device (not in app folders or hidden folders). */
    suspend fun loadAll() {
        loading = true
        val root = android.os.Environment.getExternalStorageDirectory()
        val l = withContext(Dispatchers.IO) {
            root.walkTopDown()
                .onEnter { !(it.name.startsWith(".") || (it.parentFile == root && it.name == "Android")) }
                .filter { it.isFile && it.extension.lowercase() in EXT }
                .sortedByDescending { it.lastModified() }.toList()
        }
        folder = "Alle Fotos"; files = l; index = 0; marked.clear(); loading = false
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
    if (Dup.active) { DupScreen(); return }
    KitScreen("Foto-Aufräumer", actions = {
        if (Cl.folder != null) IconButton({ pickFolder() }) { Icon(Icons.Filled.FolderOpen, "Ordner wählen") }
    }) {
        when {
            Cl.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            Cl.folder == null -> StartScreen()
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
private fun StartScreen() {
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(32.dp))
        Surface(shape = androidx.compose.foundation.shape.CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(96.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.PhotoLibrary, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
        Text("Fotos aussortieren", Modifier.padding(top = 20.dp), style = MaterialTheme.typography.headlineSmall)
        Text("Wische durch deine Fotos: nach links zum Löschen, nach rechts zum Behalten. Gelöscht wird erst am Ende, nach deiner Bestätigung.",
            Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        FilledTonalButton({ scope.launch { Cl.loadAll() } }, Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Icon(Icons.Filled.PhotoLibrary, null); Spacer(Modifier.width(10.dp)); Text("Alle Fotos")
        }
        OutlinedButton({ pickFolder() }, Modifier.fillMaxWidth().padding(top = 12.dp)) {
            Icon(Icons.Filled.FolderOpen, null); Spacer(Modifier.width(10.dp)); Text("Anderen Ordner wählen")
        }
        Text("Doppelte Fotos", Modifier.padding(top = 28.dp), style = MaterialTheme.typography.titleMedium)
        Text("Findet identische und ähnliche Fotos (Serienbilder, Kopien) und lässt dich die überflüssigen löschen.",
            Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        FilledTonalButton({ Dup.scanAll() }, Modifier.fillMaxWidth().padding(top = 4.dp)) { Text("Duplikate in allen Fotos suchen") }
        OutlinedButton({
            Kit.host.pickFolder(null, object : PathCallback { override fun onPath(path: String) { Dup.scanFolder(path) } })
        }, Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Duplikate in einem Ordner suchen") }
    }
}

@Composable
private fun Swipe() {
    val scope = rememberCoroutineScope()
    val file = Cl.files[Cl.index]
    val next = Cl.files.getOrNull(Cl.index + 1)
    val offX = remember(Cl.index) { Animatable(0f) }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current

    fun decide(delete: Boolean) {
        scope.launch {
            offX.animateTo(if (delete) -1500f else 1500f, tween(200))
            if (delete) Cl.marked.add(file)
            Cl.index++
        }
    }

    Column(Modifier.fillMaxSize()) {
        LinearProgressIndicator({ Cl.index.toFloat() / Cl.files.size }, Modifier.fillMaxWidth().padding(horizontal = 20.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${Cl.index + 1} von ${Cl.files.size}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            if (Cl.marked.isNotEmpty()) Surface(shape = androidx.compose.foundation.shape.CircleShape, color = Color(0x33E53935)) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Delete, null, Modifier.size(16.dp), tint = Color(0xFFE53935))
                    Text(" ${Cl.marked.size}", color = Color(0xFFE53935), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        val a = min(1f, abs(offX.value) / 320f)
        val tint = if (offX.value < 0) Color(0xFFE53935) else Color(0xFF43A047)
        Box(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp).pointerInput(file) {
                var passed = false
                detectHorizontalDragGestures(
                    onDragStart = { passed = false },
                    onDragEnd = {
                        val x = offX.value
                        if (abs(x) > 260f) decide(x < 0) else scope.launch { offX.animateTo(0f, spring()) }
                    },
                    onDragCancel = { scope.launch { offX.animateTo(0f, spring()) } },
                ) { c, dx ->
                    c.consume()
                    scope.launch { offX.snapTo(offX.value + dx) }
                    val over = abs(offX.value) > 260f
                    if (over && !passed) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                    passed = over
                }
            },
        ) {
            // the next photo already sits exactly where it will be, so nothing jumps after the swipe
            if (next != null) Card(Modifier.fillMaxSize().padding(vertical = 4.dp), shape = RoundedCornerShape(28.dp)) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    AsyncImage(next, null, Kit.imageLoader, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                }
            }
            Card(
                Modifier.fillMaxSize().padding(vertical = 4.dp)
                    .graphicsLayer { translationX = offX.value; rotationZ = offX.value / 70f }
                    .clickable { Kit.host.openImages(listOf(file.path), 0) },
                shape = RoundedCornerShape(28.dp),
                border = if (a > 0.05f) androidx.compose.foundation.BorderStroke(4.dp, tint.copy(alpha = a)) else null,
            ) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    AsyncImage(file, file.name, Kit.imageLoader, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    if (a > 0.05f) {
                        Box(Modifier.fillMaxSize().background(tint.copy(alpha = 0.25f * a)))
                        Icon(
                            if (offX.value < 0) Icons.Filled.Delete else Icons.Filled.Favorite, null,
                            Modifier.align(if (offX.value < 0) Alignment.TopEnd else Alignment.TopStart).padding(24.dp).size(56.dp).graphicsLayer { alpha = a },
                            tint = Color.White,
                        )
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(file.name, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            Text(
                java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(file.lastModified())) + " · " + fmt(file.length()),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 16.dp, top = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledIconButton({ decide(true) }, Modifier.size(72.dp), colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color(0xFFE53935))) {
                Icon(Icons.Filled.Delete, "Löschen", Modifier.size(32.dp), tint = Color.White)
            }
            FilledTonalIconButton({
                if (Cl.index > 0) { Cl.index--; Cl.marked.remove(Cl.files[Cl.index]) }
            }, Modifier.size(48.dp), enabled = Cl.index > 0) { Icon(Icons.AutoMirrored.Filled.Undo, "Rückgängig") }
            FilledIconButton({ decide(false) }, Modifier.size(72.dp), colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color(0xFF43A047))) {
                Icon(Icons.Filled.Favorite, "Behalten", Modifier.size(32.dp), tint = Color.White)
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
