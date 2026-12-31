package com.teest.filebrowser

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
            AppLinearProgress(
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
        val keys = listOf("pins", "cats", "quick", "recent")
        val order = state.settings.homeOrder.split(',').filter { it in keys }.let { o -> o + keys.filter { it !in o } }
        val hidden = state.settings.homeHidden.split(',').toSet()
        val idle = !state.homeList.isScrollInProgress && !ThumbDrag.active
        ThumbLazyColumn(Modifier.fillMaxSize(), state = state.homeList, contentPadding = PaddingValues(bottom = 48.dp),
            active = { state.homeList.canScrollBackward && state.homeList.firstVisibleItemIndex > 0 }) {
            items(state.volumes, key = { "vol:" + it.root.path }) { v ->
                Appear("vol:${v.root.path}", 0, Modifier) {
                    StorageCard(v) { state.dir = v.root; state.tab = 1 }
                }
            }
            order.filter { it !in hidden }.forEach { key ->
                when (key) {
                    "pins" -> {
                        val pinned = state.pins.filter { it.exists() }
                        if (pinned.isNotEmpty()) {
                            item(key = "h:pins") { SectionTitle("Angepinnt") }
                            items(pinned, key = { "pin:" + it.path }) { f ->
                                FileRow(f, state, modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = if (idle) androidx.compose.animation.core.spring(stiffness = 400f) else null), onClick = {
                                    if (f.isDirectory) { state.dir = f; state.tab = 1 }
                                    else openFile(ctx, state, recents, f, listOf(f))
                                })
                            }
                        }
                    }
                    "cats" -> {
                        item(key = "h:cats") { SectionTitle("Kategorien") }
                        item(key = "cats") {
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
                                                            .background(typeColor(c.color).copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
                                                            Icon(c.icon, null, tint = typeColor(c.color))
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
                    }
                    "quick" -> {
                        item(key = "h:quick") { SectionTitle("Schnellzugriff") }
                        item(key = "quick") {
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
                    }
                    "recent" -> {
                        item(key = "h:recent") { SectionTitle("Zuletzt geöffnet") }
                        if (recent.isEmpty()) {
                            item(key = "recent:none") {
                                Text("Noch keine Dateien geöffnet", Modifier.padding(horizontal = 20.dp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        } else {
                            items(recent, key = { "recent:" + it.path }) { f ->
                                FileRow(f, state, onClick = { openFile(ctx, state, recents, f, recent) }, modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = if (idle) androidx.compose.animation.core.spring(stiffness = 400f) else null))
                            }
                        }
                    }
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
            FilterChip(v.root.path == cur.root.path, { onSelect(v) }, { Text(v.name) }, shape = androidx.compose.foundation.shape.CircleShape)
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

/** Like [isDeeper], but switching between storages follows the order of the storage chips (left to right). */
fun deeperAcross(state: AppState, initial: File, target: File): Boolean {
    val a = state.volumes.indexOf(state.volumeOf(initial)); val b = state.volumes.indexOf(state.volumeOf(target))
    return if (a != b) b > a else isDeeper(initial, target)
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
                list == null -> AppCircularProgress(Modifier.align(Alignment.Center))
                list.isEmpty() -> Text("Keine Dateien gefunden", Modifier.align(Alignment.Center),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> ThumbLazyColumn(Modifier.fillMaxSize(), state = state.listState("cat:" + cat.name)) {
                    items(list, key = { it.path }) { f ->
                        FileRow(f, state, modifier = Modifier,
                            onClick = { openFile(ctx, state, recents, f, list) },
                            subtitleOverride = "${formatSize(f.length())} · ${f.parentFile?.name}")
                    }
                }
            }
        }
    }
}

private enum class SearchSort(val label: String) { Relevance("Beste Treffer"), Name("Name"), Newest("Neueste"), Biggest("Größte") }

@Composable
fun SearchScreen(state: AppState, recents: RecentStore, root: File) {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(FileFilter.All) }
    var minSize by remember { mutableStateOf(0L) }
    var age by remember { mutableStateOf(0) }
    var content by remember { mutableStateOf(false) }
    var smart by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(SearchSort.Relevance) }
    var sizeMenu by remember { mutableStateOf(false) }
    var ageMenu by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    val opts = SearchOpts(query, type, minSize, age, content)
    var busy by remember { mutableStateOf(false) }
    var askConsent by remember { mutableStateOf(false) }
    val ai = remember(smart) { if (smart) aiService(ctx) else null }
    var aiPoll by remember { mutableStateOf(0) }
    // the plugin's index state lives in the plugin: look at it a few times a second while the chip is on
    androidx.compose.runtime.LaunchedEffect(smart, ai) {
        while (smart && ai != null) { delay(700); aiPoll++ }
    }
    androidx.compose.runtime.LaunchedEffect(smart, ai) {
        // first use: build the index in the background (pictures go to the cloud AI only after the user agreed once)
        if (ai != null && !ai.indexRunning()) {
            if (ai.ready() && !ai.indexConsent()) askConsent = true
            else ai.startIndex(state.volumes.map { it.root.path })
        }
    }
    if (askConsent && ai != null) androidx.compose.material3.AlertDialog(
        onDismissRequest = { askConsent = false },
        title = { Text("Bilder an NVIDIA senden?") },
        text = { Text("Für die Suche nach Bildinhalt und Text werden deine Fotos und gescannten PDFs verkleinert an die NVIDIA-API gesendet und dort von einem KI-Modell gelesen. " +
            "Pro Durchlauf sind es höchstens 300 Dateien, die neuesten zuerst, und es zählt gegen das Kontingent deines Keys. Ohne Zustimmung werden nur PDFs mit Text durchsucht.") },
        confirmButton = { androidx.compose.material3.TextButton({
            ai.setIndexConsent(true); askConsent = false; ai.startIndex(state.volumes.map { it.root.path })
        }) { Text("Erlauben") } },
        dismissButton = { androidx.compose.material3.TextButton({
            askConsent = false; ai.startIndex(state.volumes.map { it.root.path })
        }) { Text("Nur PDFs") } },
    )
    val indexTick = if (smart && ai != null) ai.indexTick() else 0
    val found by produceState<List<File>>(emptyList(), query, type, minSize, age, content, smart, indexTick, state.version) {
        if (!opts.active) { value = emptyList(); busy = false; return@produceState }
        busy = true
        delay(300)
        value = withContext(Dispatchers.IO) {
            val job = coroutineContext[kotlinx.coroutines.Job]
            val byName = searchFiles(root, state.volumes.map { it.root }, opts, { job?.isActive == false })
            if (!smart || query.isBlank()) byName else {
                val minTime = if (age > 0) System.currentTimeMillis() - age * 86_400_000L else 0L
                val seen = byName.mapTo(HashSet()) { it.path }
                val extra = (ai?.search(query, root.path)?.map { File(it) } ?: emptyList()).filter {
                    it.path !in seen && type.matches(it) && (minSize <= 0 || it.length() >= minSize) && (minTime == 0L || it.lastModified() >= minTime)
                }
                byName + extra
            }
        }
        busy = false
    }
    val first = query.trim().split(' ').firstOrNull().orEmpty().replace("*", "").replace("?", "").lowercase()
    val results = remember(found, sort, first) {
        when (sort) {
            SearchSort.Relevance -> found.sortedWith(compareBy({ f -> f.name.lowercase().indexOf(first).let { if (first.isEmpty() || it < 0) 999 else it } }, { it.name.length }))
            SearchSort.Name -> found.sortedBy { it.name.lowercase() }
            SearchSort.Newest -> found.sortedByDescending { it.lastModified() }
            SearchSort.Biggest -> found.sortedByDescending { if (it.isFile) it.length() else -1L }
        }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            AnimatedContent(state.selected.isNotEmpty(), transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(180)) },
                label = "searchBar") { selecting ->
                if (selecting) SelectionTopBar(state, results)
                else Column(Modifier.padding(top = 36.dp)) {
                    Row(Modifier.padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ state.pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") }
                        OutlinedTextField(query, { query = it }, Modifier.weight(1f), singleLine = true,
                            placeholder = { Text("In ${state.volumeOf(root).let { if (it.root.path == root.path) it.name else root.name }} suchen") },
                            trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Filled.Close, "Leeren") } })
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FileFilter.entries.forEach { t ->
                            FilterChip(type == t, { type = t }, { Text(t.label) }, shape = androidx.compose.foundation.shape.CircleShape)
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box {
                            FilterChip(minSize > 0, { sizeMenu = true }, { Text(if (minSize == 0L) "Größe" else "ab " + formatSize(minSize)) }, shape = androidx.compose.foundation.shape.CircleShape)
                            AppMenu(sizeMenu, { sizeMenu = false }) {
                                listOf(0L to "Beliebig", 1_000_000L to "ab 1 MB", 10_000_000L to "ab 10 MB", 100_000_000L to "ab 100 MB", 1_000_000_000L to "ab 1 GB").forEach { (v, n) ->
                                    DropdownMenuItem({ Text(n) }, { minSize = v; sizeMenu = false })
                                }
                            }
                        }
                        Box {
                            FilterChip(age > 0, { ageMenu = true }, { Text(when (age) { 0 -> "Datum"; 1 -> "Heute"; 7 -> "7 Tage"; 30 -> "30 Tage"; else -> "1 Jahr" }) }, shape = androidx.compose.foundation.shape.CircleShape)
                            AppMenu(ageMenu, { ageMenu = false }) {
                                listOf(0 to "Beliebig", 1 to "Heute", 7 to "Letzte 7 Tage", 30 to "Letzte 30 Tage", 365 to "Letztes Jahr").forEach { (v, n) ->
                                    DropdownMenuItem({ Text(n) }, { age = v; ageMenu = false })
                                }
                            }
                        }
                        FilterChip(content, { content = !content }, { Text("Auch im Text") }, shape = androidx.compose.foundation.shape.CircleShape)
                        FilterChip(smart, { smart = !smart }, { Text("Bildinhalt & Scans") }, shape = androidx.compose.foundation.shape.CircleShape)
                        Box {
                            FilterChip(false, { sortMenu = true }, { Text("Sortiert: " + sort.label) }, shape = androidx.compose.foundation.shape.CircleShape)
                            AppMenu(sortMenu, { sortMenu = false }) {
                                SearchSort.entries.forEach { m -> DropdownMenuItem({ Text(m.label) }, { sort = m; sortMenu = false }) }
                            }
                        }
                    }
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            ThumbLazyColumn(Modifier.fillMaxSize(), state = state.listState("search:" + root.path)) {
                if (smart) item(key = "index") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (ai == null) {
                            Text("Für die Suche nach Bildinhalt und Scans das Plugin „KI-Funktionen“ im Plugin-Store installieren und dort den NVIDIA-Key eintragen.",
                                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            val tickNow = aiPoll   // re-read on every poll
                            val running = ai.indexRunning()
                            Column(Modifier.weight(1f)) {
                                if (running) {
                                    val p = ai.indexProgress()
                                    Text("Bilder und Scans werden gelesen … ${p[0]}/${p[1]}", style = MaterialTheme.typography.labelLarge)
                                    Text(ai.indexCurrent(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                } else {
                                    Text("${ai.indexCount()} Dateien im Index", style = MaterialTheme.typography.labelLarge)
                                    val err = ai.indexError()
                                    val hint = err
                                        ?: if (!ai.ready()) "Bilder und Scans lesen geht mit deinem NVIDIA-Key (im Plugin „KI-Funktionen“). Bis dahin werden nur PDFs mit Text durchsucht."
                                        else "Gefunden werden Text in Bildern, gescannte PDFs und Motive (z. B. Hund, Strand). Der Index liegt auf dem Gerät, gelesen wird über die NVIDIA-API."
                                    Text(hint, style = MaterialTheme.typography.bodySmall,
                                        color = if (err != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            androidx.compose.material3.TextButton({
                                if (running) ai.stopIndex()
                                else if (ai.ready() && !ai.indexConsent()) askConsent = true
                                else ai.startIndex(state.volumes.map { it.root.path })
                            }) { Text(if (running) "Stopp" else "Aktualisieren") }
                        }
                    }
                }
                if (opts.active && !busy) item(key = "count") {
                    Text(if (results.isEmpty()) "Keine Treffer" else "${results.size} Treffer" + if (results.size >= 1000) " (Anzeige begrenzt)" else "",
                        Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(results, key = { it.path }) { f ->
                    FileRow(f, state, modifier = Modifier, onClick = {
                        if (f.isDirectory) {
                            state.dir = f; state.tab = 1; state.stack.clear()
                        } else openFile(ctx, state, recents, f, listOf(f))
                    }, subtitleOverride = (if (f.isFile) formatSize(f.length()) + " · " else "") + (f.parent ?: ""))
                }
            }
            if (busy) AppCircularProgress(Modifier.align(Alignment.TopCenter).padding(top = 24.dp))
            if (!opts.active) Text("Tippe einen Namen ein oder wähle einen Filter.\nMehrere Wörter, * und ? werden verstanden.",
                Modifier.align(Alignment.Center).padding(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}
