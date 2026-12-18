package com.teest.filebrowser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private class ArchItem(val name: String, val path: String, val isDir: Boolean, val size: Long)

private val naturalOrder = Comparator<String> { a, b ->
    val x = Regex("\\d+|\\D+").findAll(a.lowercase()).map { it.value }.toList()
    val y = Regex("\\d+|\\D+").findAll(b.lowercase()).map { it.value }.toList()
    var r = 0
    for (i in 0 until minOf(x.size, y.size)) {
        val p = x[i]; val q = y[i]
        r = if (p[0].isDigit() && q[0].isDigit()) p.toBigInteger().compareTo(q.toBigInteger()) else p.compareTo(q)
        if (r != 0) break
    }
    if (r != 0) r else x.size - y.size
}

@Composable
fun ArchiveViewer(state: AppState, recents: RecentStore, file: File) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var prefix by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var unlockTick by remember { mutableStateOf(0) }
    var ask by remember(file) { mutableStateOf(false) }
    var wrong by remember(file) { mutableStateOf(false) }
    var checking by remember(file) { mutableStateOf(false) }
    val entries by produceState<List<ArchEntry>?>(null, file, unlockTick) {
        value = withContext(Dispatchers.IO) {
            if (ArchiveLock.needsPassword(file)) { ask = true; null }
            else runCatching { listArchive(file) }.getOrNull() ?: emptyList()
        }
    }
    val items = remember(entries, prefix) {
        val folders = LinkedHashSet<String>()
        val files = ArrayList<ArchItem>()
        for (e in entries.orEmpty()) {
            val n = e.path.replace('\\', '/').trimStart('/')
            if (!n.startsWith(prefix) || n == prefix) continue
            val rest = n.substring(prefix.length)
            val slash = rest.indexOf('/')
            if (slash >= 0) folders.add(rest.substring(0, slash))
            else if (!e.isDir) files.add(ArchItem(rest, e.path, false, e.size))
            else folders.add(rest)
        }
        folders.sorted().map { ArchItem(it, prefix + it + "/", true, 0) } + files.sortedWith(compareBy(naturalOrder) { it.name })
    }
    fun up() { prefix = prefix.trimEnd('/').substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" } }
    BackHandler(enabled = prefix.isNotEmpty()) { up() }

    val isComic = file.ext in setOf("cbz", "cbr")

    GlassScaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            BackTopBar(if (prefix.isEmpty()) file.name else prefix.trimEnd('/').substringAfterLast('/'),
                { if (prefix.isNotEmpty()) up() else state.pop() }) {
                if (isComic) IconButton({
                    if (busy) return@IconButton
                    busy = true
                    scope.launch {
                        val pages = withContext(Dispatchers.IO) {
                            entries.orEmpty().filter { !it.isDir && File(it.path).ext in IMAGE_EXT }
                                .sortedWith(compareBy(naturalOrder) { it.path })
                                .mapNotNull { runCatching { extractArchiveEntry(ctx, file, it.path) }.getOrNull() }
                        }
                        busy = false
                        if (pages.isEmpty()) toast(ctx, "Keine Bilder gefunden")
                        else state.stack.add(Screen.ImageView(pages, 0))
                    }
                }) { Icon(Icons.Filled.AutoStories, "Lesen") }
            }
        },
        bottomBar = {
            Button(
                {
                    if (busy) return@Button
                    busy = true
                    scope.launch {
                        val target = uniqueFile(file.parentFile ?: storageRoot, file.name.substringBefore('.'))
                        val ok = withContext(Dispatchers.IO) { runCatching { extractArchiveAll(file, target) }.isSuccess }
                        busy = false
                        toast(ctx, if (ok) "Entpackt nach ${target.name}" else "Entpacken fehlgeschlagen")
                        state.refresh()
                    }
                },
                Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
            ) { Text("Alles hier entpacken") }
        },
    ) { pad ->
        if (ask) PasswordDialog("Archiv ist geschützt", file.name, wrong, checking, onSubmit = { pw ->
            checking = true; wrong = false
            scope.launch {
                val ok = withContext(Dispatchers.IO) { runCatching { ArchiveLock.tryPassword(file, pw) }.getOrDefault(false) }
                checking = false
                if (ok) { ask = false; unlockTick++ } else wrong = true
            }
        }, onCancel = { state.pop() })
        Box(Modifier.padding(pad).fillMaxSize()) {
            if (entries == null) { if (!ask) AppCircularProgress(Modifier.align(Alignment.Center)) }
            else if (items.isEmpty()) Text("Leer oder nicht lesbar", Modifier.align(Alignment.Center),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            else ThumbLazyColumn(Modifier.fillMaxSize()) {
                items(items, key = { it.path }) { item ->
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = !busy) {
                            if (item.isDir) prefix = item.path
                            else {
                                busy = true
                                scope.launch {
                                    val out = withContext(Dispatchers.IO) { runCatching { extractArchiveEntry(ctx, file, item.path) }.getOrNull() }
                                    busy = false
                                    if (out == null) toast(ctx, "Datei konnte nicht gelesen werden")
                                    else openFile(ctx, state, recents, out, listOf(out), addRecent = false)
                                }
                            }
                        }.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        FileIcon(if (item.isDir) File("/") else File(item.name))
                        Column(Modifier.weight(1f)) {
                            Text(item.name, maxLines = 1, style = MaterialTheme.typography.bodyLarge)
                            Text(if (item.isDir) "Ordner" else formatSize(item.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (busy) AppLinearProgress(Modifier.fillMaxWidth().align(Alignment.TopCenter))
        }
    }
}
