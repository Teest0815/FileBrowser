package com.teest.filebrowser

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

// ───────────────────────── Home ─────────────────────────

@Composable
fun HomeScreen(state: AppState, recents: RecentStore) {
    val ctx = LocalContext.current
    val (total, free) = remember { storageInfo() }
    val used = total - free
    val recent = remember(state.version, state.stack.size) { recents.get() }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 48.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Files", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f))
                IconButton({ state.stack.add(Screen.Search(storageRoot)) }) { Icon(Icons.Filled.Search, "Suchen") }
            }
        }
        item {
            Card(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).clickable { state.dir = storageRoot; state.tab = 1 },
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary),
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text("Interner Speicher", color = MaterialTheme.colorScheme.onPrimary,
                        style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(
                        progress = { if (total > 0) used.toFloat() / total else 0f },
                        modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                        color = MaterialTheme.colorScheme.onPrimary,
                        trackColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.3f),
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("${formatSize(used)} belegt · ${formatSize(free)} frei von ${formatSize(total)}",
                        color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item { SectionTitle("Kategorien") }
        item {
            val cats = Category.entries
            Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                cats.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { c ->
                            Card(
                                Modifier.weight(1f).clickable { state.stack.add(Screen.CategoryList(c)) },
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            ) {
                                Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(c.color.copy(alpha = 0.15f)),
                                        contentAlignment = Alignment.Center) {
                                        Icon(c.icon, null, tint = c.color)
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    Text(c.label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }
        item { SectionTitle("Schnellzugriff") }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Download" to Icons.Filled.Download, "DCIM" to Icons.Filled.PhotoCamera,
                    "Documents" to Icons.Filled.Description).forEach { (name, icon) ->
                    val d = File(storageRoot, name)
                    androidx.compose.material3.AssistChip(
                        onClick = { state.dir = d; state.tab = 1 },
                        label = { Text(name) },
                        leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) },
                    )
                }
            }
        }
        item { SectionTitle("Zuletzt geöffnet") }
        if (recent.isEmpty()) {
            item {
                Text("Noch keine Dateien geöffnet", Modifier.padding(horizontal = 20.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            items(recent) { f -> FileRow(f, state, onClick = { openFile(ctx, state, recents, f, recent) }) }
        }
    }
}

@Composable
fun SectionTitle(t: String) {
    Text(t, Modifier.padding(start = 20.dp, top = 24.dp, bottom = 8.dp),
        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
}

// ───────────────────────── Browser ─────────────────────────

@Composable
fun BrowserScreen(state: AppState, recents: RecentStore) {
    val ctx = LocalContext.current
    var sortMenu by remember { mutableStateOf(false) }
    var newFolder by remember { mutableStateOf(false) }
    val dir = state.dir
    val files = remember(dir, state.version, state.showHidden, state.sort) {
        listDir(dir, state.showHidden, state.sort)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            FloatingActionButton({ newFolder = true }) { Icon(Icons.Filled.CreateNewFolder, "Neuer Ordner") }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp, top = 40.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(if (dir == storageRoot) "Interner Speicher" else dir.name,
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton({ state.stack.add(Screen.Search(dir)) }) { Icon(Icons.Filled.Search, "Suchen") }
                IconButton({ state.showHidden = !state.showHidden }) {
                    Icon(if (state.showHidden) Icons.Filled.Visibility else Icons.Filled.VisibilityOff, "Versteckte Dateien")
                }
                Box {
                    IconButton({ sortMenu = true }) { Icon(Icons.Filled.Sort, "Sortieren") }
                    DropdownMenu(sortMenu, { sortMenu = false }) {
                        SortMode.entries.forEach { m ->
                            DropdownMenuItem(
                                { Text(m.label + if (m == state.sort) "  ✓" else "") },
                                { state.sort = m; sortMenu = false },
                            )
                        }
                    }
                }
            }
            Breadcrumbs(dir) { state.dir = it }
            if (files.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Dieser Ordner ist leer", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 96.dp)) {
                    items(files, key = { it.path }) { f ->
                        FileRow(f, state, onClick = {
                            if (f.isDirectory) state.dir = f else openFile(ctx, state, recents, f, files)
                        })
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
                    state.refresh()
                }) { Text("Erstellen") }
            },
            dismissButton = { TextButton({ newFolder = false }) { Text("Abbrechen") } },
        )
    }
}

@Composable
fun Breadcrumbs(dir: File, onNavigate: (File) -> Unit) {
    val parts = remember(dir) {
        val list = ArrayList<File>()
        var f: File? = dir
        while (f != null && f.path.startsWith(storageRoot.path)) { list.add(0, f); f = f.parentFile }
        list
    }
    val scroll = rememberScrollState()
    LaunchedEffect(dir) { scroll.scrollTo(scroll.maxValue) }
    Row(Modifier.horizontalScroll(scroll).padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        parts.forEachIndexed { i, p ->
            if (i > 0) Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton({ onNavigate(p) }) { Text(if (p == storageRoot) "Speicher" else p.name) }
        }
    }
}

// ───────────────────────── Category + Search ─────────────────────────

@Composable
fun CategoryScreen(state: AppState, recents: RecentStore, cat: Category) {
    val ctx = LocalContext.current
    val files by produceState<List<File>?>(null, cat, state.version) {
        value = withContext(Dispatchers.IO) { scanCategory(cat) }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { BackTopBar(cat.label, { state.stack.removeAt(state.stack.lastIndex) }) },
    ) { pad ->
        val list = files
        Box(Modifier.padding(pad).fillMaxSize()) {
            when {
                list == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                list.isEmpty() -> Text("Keine Dateien gefunden", Modifier.align(Alignment.Center),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(list, key = { it.path }) { f ->
                        FileRow(f, state, onClick = { openFile(ctx, state, recents, f, list) },
                            subtitleOverride = "${formatSize(f.length())} · ${f.parentFile?.name}")
                    }
                }
            }
        }
    }
}

@Composable
fun SearchScreen(state: AppState, recents: RecentStore, root: File) {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
    val results by produceState<List<File>>(emptyList(), query, state.version) {
        if (query.length < 2) { value = emptyList(); return@produceState }
        delay(300)
        value = withContext(Dispatchers.IO) { searchFiles(root, query) }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Row(Modifier.padding(top = 36.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ state.stack.removeAt(state.stack.lastIndex) }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück")
                }
                OutlinedTextField(query, { query = it }, Modifier.weight(1f), singleLine = true,
                    placeholder = { Text("In ${if (root == storageRoot) "Speicher" else root.name} suchen") })
            }
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            items(results, key = { it.path }) { f ->
                FileRow(f, state, onClick = {
                    if (f.isDirectory) {
                        state.dir = f; state.tab = 1; state.stack.clear()
                    } else openFile(ctx, state, recents, f, listOf(f))
                }, subtitleOverride = f.parent?.removePrefix(storageRoot.path) ?: "")
            }
        }
    }
}
