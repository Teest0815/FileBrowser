package com.teest.filebrowser

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.mutableFloatStateOf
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

private val storageAnimated = HashSet<String>()

@Composable
fun StorageCard(v: Volume, onClick: () -> Unit) {
    val (total, free) = remember(v) { storageInfo(v.root) }
    val used = total - free
    val ratio = if (total > 0) used.toFloat() / total else 0f
    // the bar only fills up the first time; it must not restart when the card scrolls back into view
    var target by remember { mutableFloatStateOf(if (v.root.path in storageAnimated) ratio else 0f) }
    LaunchedEffect(v) {
        if (v.root.path !in storageAnimated) { delay(250); target = ratio; storageAnimated.add(v.root.path) }
    }
    val progress by animateFloatAsState(target, tween(1000), label = "storage")
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary),
    ) {
        Column(Modifier.padding(20.dp)) {
            Text(v.name, color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(12.dp))
            LinearProgressIndicator(
                progress = { progress },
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

@Composable
fun HomeScreen(state: AppState, recents: RecentStore, onMenu: () -> Unit) {
    val ctx = LocalContext.current
    val recent = remember(state.version, state.stack.size) { recents.get() }

    // when the SD card shows up after the first frame it is inserted above the anchored item: stay at the very top
    androidx.compose.runtime.LaunchedEffect(state.volumes.size) {
        if (state.homeVolCount != state.volumes.size) { state.homeVolCount = state.volumes.size; state.homeList.scrollToItem(0) }
    }
    Column(Modifier.fillMaxSize()) {
        MainTopBar("Files", onMenu) {
            IconButton({ state.stack.add(Screen.Search(state.volumes[0].root)) }) { Icon(Icons.Filled.Search, "Suchen") }
        }
        LazyColumn(Modifier.fillMaxSize(), state = state.homeList, contentPadding = PaddingValues(bottom = 48.dp)) {
            items(state.volumes, key = { "vol:" + it.root.path }) { v ->
                Appear("vol:${v.root.path}", 0, Modifier.animateItem()) {
                    StorageCard(v) { state.dir = v.root; state.tab = 1 }
                }
            }
            val pinned = state.pins.filter { it.exists() }
            if (pinned.isNotEmpty()) {
                item { SectionTitle("Angepinnt") }
                items(pinned, key = { "pin:" + it.path }) { f ->
                    FileRow(f, state, modifier = Modifier.animateItem(), onClick = {
                        if (f.isDirectory) { state.dir = f; state.tab = 1 }
                        else openFile(ctx, state, recents, f, listOf(f))
                    })
                }
            }
            item { SectionTitle("Kategorien") }
            item {
                Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Category.entries.chunked(3).forEachIndexed { rowIdx, row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEachIndexed { colIdx, c ->
                                Appear("cat:${c.name}", 100 + rowIdx * 90 + colIdx * 45, Modifier.weight(1f)) {
                                    Card(
                                        Modifier.fillMaxWidth().clickable { state.stack.add(Screen.CategoryList(c)) },
                                        shape = RoundedCornerShape(16.dp),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                    ) {
                                        Column(Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally) {
                                            Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp))
                                                .background(c.color.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
                                                Icon(c.icon, null, tint = c.color)
                                            }
                                            Spacer(Modifier.height(8.dp))
                                            Text(c.label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                                        }
                                    }
                                }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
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
                        AssistChip(
                            onClick = { state.dir = File(storageRoot, name); state.tab = 1 },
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
                items(recent, key = { "recent:" + it.path }) { f ->
                    FileRow(f, state, onClick = { openFile(ctx, state, recents, f, recent) }, modifier = Modifier.animateItem())
                }
            }
        }
    }
}

@Composable
fun SectionTitle(t: String) {
    Text(t, Modifier.padding(start = 20.dp, top = 24.dp, bottom = 8.dp),
        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
}

// ───────────────────────── shared pieces ─────────────────────────

@Composable
fun Breadcrumbs(dir: File, root: File, onNavigate: (File) -> Unit) {
    val parts = remember(dir, root) {
        val list = ArrayList<File>()
        var f: File? = dir
        while (f != null && f.path.startsWith(root.path)) { list.add(0, f); if (f.path == root.path) break; f = f.parentFile }
        list
    }
    val scroll = rememberScrollState()
    LaunchedEffect(dir) { delay(50); scroll.animateScrollTo(scroll.maxValue) }
    Row(Modifier.horizontalScroll(scroll).padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        parts.forEachIndexed { i, p ->
            if (i > 0) Text("›", color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton({ onNavigate(p) }) { Text(if (p.path == root.path) "Speicher" else p.name) }
        }
    }
}

@Composable
fun VolumeChips(state: AppState, current: File, onSelect: (Volume) -> Unit) {
    if (state.volumes.size < 2) return
    val cur = state.volumeOf(current)
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        state.volumes.forEach { v ->
            FilterChip(v.root.path == cur.root.path, { onSelect(v) }, { Text(v.name) })
        }
    }
}

/** Slide direction follows whether we go deeper into the tree or back up. */
fun dirTransition(deeperThan: (initial: File, target: File) -> Boolean): androidx.compose.animation.AnimatedContentTransitionScope<File>.() -> androidx.compose.animation.ContentTransform = {
    if (deeperThan(initialState, targetState))
        (slideInHorizontally(tween(260)) { it / 3 } + fadeIn(tween(260))) togetherWith
            (slideOutHorizontally(tween(260)) { -it / 4 } + fadeOut(tween(160)))
    else
        (slideInHorizontally(tween(260)) { -it / 4 } + fadeIn(tween(260))) togetherWith
            (slideOutHorizontally(tween(260)) { it / 3 } + fadeOut(tween(160)))
}

fun isDeeper(initial: File, target: File) = target.path.length >= initial.path.length

// ───────────────────────── Browser ─────────────────────────

@Composable
fun BrowserScreen(state: AppState, recents: RecentStore, onMenu: () -> Unit) {
    val ctx = LocalContext.current
    var sortMenu by remember { mutableStateOf(false) }
    var newFolder by remember { mutableStateOf(false) }
    val dir = state.dir
    val vol = state.volumeOf(dir)
    val current = remember(dir, state.version, state.showHidden, state.sort) {
        listDir(dir, state.showHidden, state.sort)
    }
    LaunchedEffect(dir) { state.selected.clear() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            AnimatedContent(state.selected.isNotEmpty(), transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(180)) },
                label = "browserBar") { selecting ->
                if (selecting) SelectionTopBar(state, current)
                else MainTopBar(if (dir.path == vol.root.path) vol.name else dir.name, onMenu) {
                    IconButton({ state.stack.add(Screen.Search(dir)) }) { Icon(Icons.Filled.Search, "Suchen") }
                    IconButton({ state.showHidden = !state.showHidden }) {
                        Icon(if (state.showHidden) Icons.Filled.Visibility else Icons.Filled.VisibilityOff, "Versteckte Dateien")
                    }
                    Box {
                        IconButton({ sortMenu = true }) { Icon(Icons.Filled.Sort, "Sortieren") }
                        DropdownMenu(sortMenu, { sortMenu = false }) {
                            SortMode.entries.forEach { m ->
                                DropdownMenuItem({ Text(m.label + if (m == state.sort) "  ✓" else "") },
                                    { state.sort = m; sortMenu = false })
                            }
                        }
                    }
                }
            }
        },
        bottomBar = { PasteBar(state, dir) },
        floatingActionButton = {
            FloatingActionButton({ newFolder = true }) { Icon(Icons.Filled.CreateNewFolder, "Neuer Ordner") }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            VolumeChips(state, dir) { state.dir = it.root }
            Breadcrumbs(dir, vol.root) { state.dir = it }
            AnimatedContent(dir, transitionSpec = dirTransition(::isDeeper), label = "dir") { d ->
                val files = remember(d, state.version, state.showHidden, state.sort) {
                    listDir(d, state.showHidden, state.sort)
                }
                if (files.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Dieser Ordner ist leer", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(Modifier.fillMaxSize(), state = state.listState("dir:" + state.dir.path), contentPadding = PaddingValues(bottom = 96.dp)) {
                        items(files, key = { it.path }) { f ->
                            FileRow(f, state, modifier = Modifier.animateItem(), onClick = {
                                if (f.isDirectory) state.dir = f else openFile(ctx, state, recents, f, files)
                            })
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
                    state.refresh()
                }) { Text("Erstellen") }
            },
            dismissButton = { TextButton({ newFolder = false }) { Text("Abbrechen") } },
        )
    }
}

// ───────────────────────── Category + Search ─────────────────────────

@Composable
fun CategoryScreen(state: AppState, recents: RecentStore, cat: Category) {
    val ctx = LocalContext.current
    val files by produceState<List<File>?>(null, cat, state.version) {
        value = withContext(Dispatchers.IO) { scanCategory(cat, state.volumes.map { it.root }) }
    }
    val list = files
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            AnimatedContent(state.selected.isNotEmpty(), transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(180)) },
                label = "catBar") { selecting ->
                if (selecting) SelectionTopBar(state, list.orEmpty())
                else BackTopBar(cat.label, { state.pop() })
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when {
                list == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                list.isEmpty() -> Text("Keine Dateien gefunden", Modifier.align(Alignment.Center),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> LazyColumn(Modifier.fillMaxSize(), state = state.listState("cat:" + cat.name)) {
                    items(list, key = { it.path }) { f ->
                        FileRow(f, state, modifier = Modifier.animateItem(),
                            onClick = { openFile(ctx, state, recents, f, list) },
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
        value = withContext(Dispatchers.IO) { searchFiles(root, state.volumes.map { it.root }, query) }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            AnimatedContent(state.selected.isNotEmpty(), transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(180)) },
                label = "searchBar") { selecting ->
                if (selecting) SelectionTopBar(state, results)
                else Row(Modifier.padding(top = 36.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ state.pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") }
                    OutlinedTextField(query, { query = it }, Modifier.weight(1f), singleLine = true,
                        placeholder = { Text("In ${state.volumeOf(root).let { if (it.root.path == root.path) it.name else root.name }} suchen") })
                }
            }
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), state = state.listState("search:" + root.path)) {
            items(results, key = { it.path }) { f ->
                FileRow(f, state, modifier = Modifier.animateItem(), onClick = {
                    if (f.isDirectory) {
                        state.dir = f; state.tab = 1; state.stack.clear()
                    } else openFile(ctx, state, recents, f, listOf(f))
                }, subtitleOverride = f.parent ?: "")
            }
        }
    }
}
