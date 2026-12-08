package com.teest.filebrowser.storage

import android.os.Environment
import android.os.StatFs
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.teest.filebrowser.kit.Kit
import com.teest.filebrowser.kit.KitBackHandler
import com.teest.filebrowser.kit.KitScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private class Item(val file: File, val size: Long, val dir: Boolean)

/** Survives leaving the plugin screen (e.g. to open a file). */
private object St {
    val root: File = Environment.getExternalStorageDirectory()
    var dir by mutableStateOf(root)
    var rev by mutableIntStateOf(0)
}

private fun fmt(b: Long): String = when {
    b < 1024 -> "$b B"
    b < 1024L * 1024 -> "%.0f KB".format(b / 1024f)
    b < 1024L * 1024 * 1024 -> "%.1f MB".format(b / 1048576f)
    else -> "%.2f GB".format(b / 1073741824f)
}

private suspend fun dirSize(root: File): Long = withContext(Dispatchers.IO) {
    var total = 0L
    val stack = ArrayDeque<File>()
    stack.add(root)
    var n = 0
    while (stack.isNotEmpty()) {
        if (++n % 100 == 0) ensureActive()
        val d = stack.removeLast()
        val list = d.listFiles() ?: continue
        for (f in list) if (f.isDirectory) stack.add(f) else total += f.length()
    }
    total
}

/** Path as clickable parts, like in the file browser. */
@Composable
private fun Crumbs() {
    val parts = remember(St.dir) {
        val l = ArrayList<File>()
        var f: File? = St.dir
        while (f != null && f.path.startsWith(St.root.path)) { l.add(0, f); if (f.path == St.root.path) break; f = f.parentFile }
        l
    }
    val scroll = rememberScrollState()
    LaunchedEffect(St.dir) { kotlinx.coroutines.delay(50); scroll.animateScrollTo(scroll.maxValue) }
    Row(Modifier.horizontalScroll(scroll).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        parts.forEachIndexed { i, p ->
            if (i > 0) Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton({ St.dir = p }) { Text(if (p.path == St.root.path) "Speicher" else p.name) }
        }
    }
}

@Composable
fun StorageApp() {
    val scope = rememberCoroutineScope()
    var rows by remember(St.dir, St.rev) { mutableStateOf<List<Item>>(emptyList()) }
    var busy by remember(St.dir, St.rev) { mutableStateOf(true) }
    var del by remember { mutableStateOf<Item?>(null) }

    LaunchedEffect(St.dir, St.rev) {
        busy = true
        val kids = withContext(Dispatchers.IO) { St.dir.listFiles()?.toList().orEmpty() }
        rows = kids.map { Item(it, if (it.isFile) it.length() else -1L, it.isDirectory) }
        for (k in kids.filter { it.isDirectory }) {
            val s = dirSize(k)
            rows = rows.map { if (it.file == k) Item(k, s, true) else it }
        }
        busy = false
    }
    KitBackHandler(St.dir != St.root) { St.dir = St.dir.parentFile ?: St.root }

    val sorted = rows.sortedByDescending { it.size }
    val max = sorted.maxOfOrNull { it.size }?.coerceAtLeast(1L) ?: 1L
    val total = rows.sumOf { it.size.coerceAtLeast(0L) }

    // the arrow at the top leaves the plugin; the path bar and the system back button move inside the folders
    KitScreen("Speicher-Analyse") {
        Column(Modifier.fillMaxSize()) {
            Crumbs()
            Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                Text(
                    (if (busy) "Wird berechnet … " else "") + "Belegt hier: ${fmt(total)}",
                    style = MaterialTheme.typography.titleMedium,
                )
                if (St.dir == St.root) runCatching {
                    val sf = StatFs(St.root.path)
                    val all = sf.totalBytes; val free = sf.availableBytes
                    Text("Frei: ${fmt(free)} von ${fmt(all)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LinearProgressIndicator({ (1f - free.toFloat() / all).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(top = 6.dp))
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(Modifier.fillMaxSize()) {
                items(sorted, key = { it.file.path }) { it ->
                    Column(
                        Modifier.fillMaxWidth().clickable {
                            if (it.dir) St.dir = it.file else Kit.host.openFile(it.file.path)
                        }.padding(start = 20.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (it.dir) Icons.Filled.Folder else Icons.Filled.Description, null, tint = MaterialTheme.colorScheme.primary)
                            Text(it.file.name, Modifier.weight(1f).padding(horizontal = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (it.size < 0) "…" else fmt(it.size), style = MaterialTheme.typography.labelLarge)
                            IconButton({ del = it }) { Icon(Icons.Filled.Delete, "Löschen") }
                        }
                        LinearProgressIndicator(
                            { if (it.size < 0) 0f else (it.size.toFloat() / max).coerceIn(0f, 1f) },
                            Modifier.fillMaxWidth().padding(end = 16.dp, start = 36.dp),
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        )
                    }
                }
            }
        }
    }
    del?.let { d ->
        AlertDialog(
            onDismissRequest = { del = null },
            title = { Text("${d.file.name} löschen?") },
            text = { Text(if (d.dir) "Der Ordner und alles darin (${fmt(d.size.coerceAtLeast(0))}) wird endgültig gelöscht." else "Die Datei (${fmt(d.size)}) wird endgültig gelöscht.") },
            confirmButton = {
                TextButton({
                    del = null
                    scope.launch { withContext(Dispatchers.IO) { d.file.deleteRecursively() }; St.rev++ }
                }) { Text("Löschen") }
            },
            dismissButton = { TextButton({ del = null }) { Text("Abbrechen") } },
        )
    }
}
