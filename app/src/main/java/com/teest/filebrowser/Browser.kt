package com.teest.filebrowser

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.CheckCircle
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

enum class FileFilter(val label: String) {
    All("Alle"), Folders("Ordner"), Images("Bilder"), Videos("Videos"), Audio("Audio"),
    Docs("Dokumente"), Archives("Archive"), Apps("Apps");

    fun matches(f: File): Boolean = when (this) {
        All -> true
        Folders -> f.isDirectory
        Images -> f.ext in IMAGE_EXT
        Videos -> f.ext in VIDEO_EXT
        Audio -> f.ext in AUDIO_EXT
        Docs -> f.ext in DOC_EXT
        Archives -> f.ext in ARCHIVE_ALL_EXT
        Apps -> f.ext == "apk"
    }
}

/** "foo" = name contains foo; "*.jpg" / "IMG_??.png" = wildcard match. */
fun nameMatcher(q: String): ((String) -> Boolean)? {
    val t = q.trim()
    if (t.isEmpty()) return null
    if ('*' in t || '?' in t) {
        val re = Regex(t.split('*').joinToString(".*") { part -> part.split('?').joinToString(".") { Regex.escape(it) } },
            RegexOption.IGNORE_CASE)
        return { re.matches(it) }
    }
    return { it.contains(t, ignoreCase = true) }
}

fun applyFilter(files: List<File>, q: String, type: FileFilter): List<File> {
    val m = nameMatcher(q)
    return files.filter { type.matches(it) && (m == null || m(it.name)) }
}

private fun volIndex(state: AppState, f: File) = state.volumes.indexOf(state.volumeOf(f))

/** Switching storage: later volume slides in from the right; inside one storage deeper = from the right. */
fun deeperDir(state: AppState, a: File, b: File): Boolean {
    val va = volIndex(state, a); val vb = volIndex(state, b)
    return if (va != vb) vb > va else b.path.length >= a.path.length
}

@Composable
fun FilterBar(pane: PaneState, count: Int, onSelectAll: () -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                pane.filterQuery, { pane.filterQuery = it }, Modifier.weight(1f), singleLine = true,
                placeholder = { Text("Name oder *.jpg") },
                trailingIcon = {
                    if (pane.filterQuery.isNotEmpty()) IconButton({ pane.filterQuery = "" }) { Icon(Icons.Filled.Clear, "Leeren") }
                },
            )
            FilledTonalButton(onSelectAll) { Text("Auswählen ($count)") }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FileFilter.entries.forEach { t ->
                FilterChip(pane.filterType == t, { pane.filterType = t }, { Text(t.label) }, shape = androidx.compose.foundation.shape.CircleShape)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BrowserScreen(state: AppState, recents: RecentStore, onMenu: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var sortMenu by remember { mutableStateOf(false) }
    var newFolder by remember { mutableStateOf(false) }
    var width by remember { mutableIntStateOf(1) }
    val pager = rememberPagerState(initialPage = state.activePane) { 2 }
    LaunchedEffect(pager.currentPage) { state.activePane = pager.currentPage }
    val pane = state.panes[state.activePane]
    val dir = pane.dir
    val vol = state.volumeOf(dir)
    LaunchedEffect(state.activePane, dir) { state.selected.clear() }

    // dragging towards the screen edge flips to the other page
    val dragging = state.dragFiles.isNotEmpty()
    val edge = with(LocalDensity.current) { 56.dp.toPx() }
    LaunchedEffect(dragging) {
        if (!dragging) return@LaunchedEffect
        snapshotFlow {
            val x = state.dragPos.x
            when { x < edge -> 0; x > width - edge -> 1; else -> -1 }
        }.distinctUntilChanged().collectLatest { target ->
            if (target >= 0 && pager.currentPage != target) { delay(350); pager.animateScrollToPage(target) }
        }
    }

    Box(Modifier.fillMaxSize().onSizeChanged { width = it.width }) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
              Column {
                AnimatedContent(state.selected.isNotEmpty(), transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(180)) },
                    label = "browserBar") { selecting ->
                    if (selecting) SelectionTopBar(state, pane.visible)
                    else MainTopBar((if (dir.path == vol.root.path) vol.name else dir.name), onMenu) {
                        IconButton({ pane.filterOpen = !pane.filterOpen }) {
                            Icon(Icons.Filled.FilterList, "Filter",
                                tint = if (pane.filterOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        }
                        IconButton({ state.stack.add(Screen.Search(dir)) }) { Icon(Icons.Filled.Search, "Suchen") }
                        IconButton({ state.showHidden = !state.showHidden }) {
                            Icon(if (state.showHidden) Icons.Filled.Visibility else Icons.Filled.VisibilityOff, "Versteckte Dateien")
                        }
                        Box {
                            IconButton({ sortMenu = true }) { Icon(Icons.Filled.Sort, "Sortieren") }
                            AppMenu(sortMenu, { sortMenu = false }) {
                                SortMode.entries.forEach { m ->
                                    DropdownMenuItem({ Text(m.label + if (m == state.sort) "  ✓" else "") },
                                        { state.sort = m; sortMenu = false })
                                }
                                androidx.compose.material3.HorizontalDivider()
                                DropdownMenuItem({ Text("Umgekehrte Reihenfolge" + if (state.sortDesc) "  ✓" else "") },
                                    { state.sortDesc = !state.sortDesc; sortMenu = false })
                                DropdownMenuItem({ Text("Ansicht: " + listOf("Liste", "Kompakt", "Raster")[state.settings.listMode]) },
                                    { state.settings.chooseListMode((state.settings.listMode + 1) % 3); sortMenu = false })
                            }
                        }
                    }
                }
                // two thin lines under the top bar; the active one slides along with the swipe
        val lineOn = MaterialTheme.colorScheme.primary
        val lineOff = MaterialTheme.colorScheme.outlineVariant
        Box(
            Modifier.fillMaxWidth().height(4.dp).graphicsLayer { translationY = -10.dp.toPx() }.padding(horizontal = 56.dp).drawBehind {
                val gap = 8.dp.toPx(); val h = 2.dp.toPx()
                val w = (size.width - gap) / 2
                val r = androidx.compose.ui.geometry.CornerRadius(h / 2, h / 2)
                for (i in 0..1) drawRoundRect(lineOff, androidx.compose.ui.geometry.Offset(i * (w + gap), 0f), androidx.compose.ui.geometry.Size(w, h), r)
                val pos = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, 1f)
                drawRoundRect(lineOn, androidx.compose.ui.geometry.Offset(pos * (w + gap), 0f), androidx.compose.ui.geometry.Size(w, h), r)
            },
        ) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (i in 0..1) Box(Modifier.weight(1f).fillMaxSize().clickable { scope.launch { pager.animateScrollToPage(i) } })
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
                HorizontalPager(
                    pager, Modifier.weight(1f).fillMaxWidth(),
                    beyondViewportPageCount = 1, // keep the other pane alive so a drag started here survives the page flip
                    userScrollEnabled = !dragging,
                ) { p -> PaneContent(state, recents, p) }
            }
        }

        // drag ghost
        if (dragging) {
            Surface(
                Modifier.offset { IntOffset(state.dragPos.x.roundToInt() - 120, state.dragPos.y.roundToInt() - 200) },
                shape = RoundedCornerShape(14.dp), tonalElevation = 8.dp, shadowElevation = 10.dp,
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Text(
                    if (state.dragFiles.size == 1) state.dragFiles[0].name else "${state.dragFiles.size} Elemente",
                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp), maxLines = 1,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }

    // drop on the other pane: copy or move
    val drop = state.pendingDrop
    if (drop != null) {
        val target = state.panes[state.activePane].dir
        if (drop.fromPane == state.activePane) {
            LaunchedEffect(drop) { state.pendingDrop = null }
        } else {
            val name = if (target.path == state.volumeOf(target).root.path) state.volumeOf(target).name else target.name
            fun run(move: Boolean) {
                state.pendingDrop = null
                scope.launch {
                    val n = withContext(Dispatchers.IO) { pasteInto(target, drop.files, move) }
                    toast(ctx, "$n von ${drop.files.size} " + if (move) "verschoben" else "kopiert")
                    state.selected.clear()
                    state.refresh()
                }
            }
            AlertDialog(
                onDismissRequest = { state.pendingDrop = null },
                title = { Text(if (drop.files.size == 1) drop.files[0].name else "${drop.files.size} Elemente") },
                text = { Text("nach „$name“") },
                confirmButton = {
                    Row {
                        TextButton({ run(false) }) { Text("Kopieren") }
                        TextButton({ run(true) }) { Text("Verschieben") }
                    }
                },
                dismissButton = { TextButton({ state.pendingDrop = null }) { Text("Abbrechen") } },
            )
        }
    }

    // dropped onto a folder of the list: copy or move there
    val fd = state.folderDrop
    if (fd != null) {
        fun run(move: Boolean) {
            state.folderDrop = null
            scope.launch {
                val n = withContext(Dispatchers.IO) { pasteInto(fd.target, fd.files, move) }
                toast(ctx, "$n von ${fd.files.size} " + if (move) "verschoben" else "kopiert")
                state.selected.clear()
                state.refresh()
            }
        }
        AlertDialog(
            onDismissRequest = { state.folderDrop = null },
            title = { Text(if (fd.files.size == 1) fd.files[0].name else "${fd.files.size} Elemente") },
            text = { Text("nach „${fd.target.name}“") },
            confirmButton = {
                Row {
                    TextButton({ run(false) }) { Text("Kopieren") }
                    TextButton({ run(true) }) { Text("Verschieben") }
                }
            },
            dismissButton = { TextButton({ state.folderDrop = null }) { Text("Abbrechen") } },
        )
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
private fun PaneContent(state: AppState, recents: RecentStore, idx: Int) {
    val pane = state.panes[idx]
    val vol = state.volumeOf(pane.dir)
    Column(Modifier.fillMaxSize()) {
        VolumeChips(state, pane.dir) { pane.dir = it.root }
        Breadcrumbs(pane.dir, vol.root) { pane.dir = it }
        if (pane.filterOpen) FilterBar(pane, pane.visible.size) {
            pane.visible.forEach { if (it !in state.selected) state.selected.add(it) }
        }
        AnimatedContent(pane.dir, transitionSpec = {
            if (volIndex(state, initialState) != volIndex(state, targetState)) {
                // another storage: a shorter swipe (half the width) combined with a fade
                val fwd = volIndex(state, targetState) > volIndex(state, initialState)
                val spec = tween<androidx.compose.ui.unit.IntOffset>(280, easing = androidx.compose.animation.core.FastOutSlowInEasing)
                val fade = tween<Float>(220)
                if (fwd) (slideInHorizontally(spec) { it / 2 } + fadeIn(fade)) togetherWith (slideOutHorizontally(spec) { -it / 2 } + fadeOut(fade))
                else (slideInHorizontally(spec) { -it / 2 } + fadeIn(fade)) togetherWith (slideOutHorizontally(spec) { it / 2 } + fadeOut(fade))
            } else dirTransition { a, b -> deeperDir(state, a, b) }.invoke(this)
        }, label = "dir$idx") { d ->
            DirList(state, recents, idx, d)
        }
    }
}

/** Swipe right = select, swipe left = share (files) / pin (folders). The row always snaps back. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun SwipeRow(f: File, state: AppState, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val box = androidx.compose.material3.rememberSwipeToDismissBoxState(confirmValueChange = { v ->
        when (v) {
            androidx.compose.material3.SwipeToDismissBoxValue.StartToEnd -> if (f in state.selected) state.selected.remove(f) else state.selected.add(f)
            androidx.compose.material3.SwipeToDismissBoxValue.EndToStart -> if (f.isFile) shareFile(ctx, f) else state.togglePin(f)
            else -> {}
        }
        false
    })
    androidx.compose.material3.SwipeToDismissBox(
        box, enableDismissFromEndToStart = state.selected.isEmpty(),
        backgroundContent = {
            val right = box.dismissDirection == androidx.compose.material3.SwipeToDismissBoxValue.StartToEnd
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 24.dp),
                contentAlignment = if (right) Alignment.CenterStart else Alignment.CenterEnd) {
                Icon(if (right) Icons.Filled.CheckCircle else if (f.isFile) Icons.Filled.Share else Icons.Filled.PushPin, null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        },
    ) { Box(Modifier.background(MaterialTheme.colorScheme.background)) { content() } }
}

@Composable
private fun DirList(state: AppState, recents: RecentStore, idx: Int, d: File) {
    val ctx = LocalContext.current
    val pane = state.panes[idx]
    val cacheKey = d.path + "|" + state.sort + state.sortDesc + state.showHidden
    val listing = remember(d) { mutableStateOf<List<File>?>(state.dirCache[cacheKey]) }
    var animate by remember(d) { mutableStateOf(false) }
    // the folder opens immediately; entries show up as soon as they are read (names first, final sort after)
    LaunchedEffect(d, state.version, state.showHidden, state.sort, state.sortDesc) {
        val all = withContext(Dispatchers.IO) {
            d.listFiles()?.filter { state.showHidden || !it.name.startsWith(".") } ?: emptyList()
        }
        repeat(2) { androidx.compose.runtime.withFrameNanos { } } // let the slide start before the list is composed
        if (listing.value == null) listing.value = withContext(Dispatchers.Default) { all.sortedBy { it.name.lowercase() } }
        val sorted = withContext(Dispatchers.Default) { sortFiles(all, state.sort, state.sortDesc) }
        listing.value = sorted
        state.dirCache[cacheKey] = sorted
        if (state.dirCache.size > 60) state.dirCache.keys.firstOrNull { it != cacheKey }?.let { state.dirCache.remove(it) }
        // item animations only start once the list has settled, so opening a folder never plays a re-sort animation
        repeat(2) { androidx.compose.runtime.withFrameNanos { } }
        animate = true
    }
    val all = listing.value
    val filtering = pane.filterOpen && (pane.filterQuery.isNotBlank() || pane.filterType != FileFilter.All)
    val shown = remember(all, pane.filterQuery, pane.filterType, pane.filterOpen) {
        if (all == null) null else if (filtering) applyFilter(all, pane.filterQuery, pane.filterType) else all
    }
    if (d == pane.dir) LaunchedEffect(shown) { pane.visible = shown.orEmpty() }
    // folder sizes: measured one after another in the background; shown in the rows as soon as they are known
    val showSizes = state.settings.folderSizes
    LaunchedEffect(shown, showSizes, state.version) {
        if (!showSizes) return@LaunchedEffect
        for (f in shown.orEmpty()) {
            if (!f.isDirectory) continue
            if (FolderInfo.map[f.path]?.ver == state.version) continue
            FolderInfo.map[f.path] = measureFolder(f, state.version)
        }
    }
    val mode = state.settings.listMode
    val listBounds = remember { arrayOfNulls<androidx.compose.ui.geometry.Rect>(1) }
    Box(
        Modifier.fillMaxSize().onGloballyPositioned { listBounds[0] = it.boundsInWindow() }
            .pointerInput(shown) {
                // The long press + drag belongs to the list, not to a row: a row that scrolls out of view is removed
                // from the composition and would end its gesture, which stopped the selecting / dragging halfway.
                val thumbZone = 40.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val b = listBounds[0] ?: return@awaitEachGesture
                    if (down.position.x > size.width - thumbZone) return@awaitEachGesture
                    val start = b.topLeft + down.position
                    val key = state.rowRects.entries.firstOrNull { it.value.contains(start) }?.key ?: return@awaitEachGesture
                    // own wait for the long press: the row's click handling has already consumed the touch, which makes the
                    // ready-made awaitLongPressOrCancellation give up at once
                    val cancelled = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        var done = false
                        while (!done) {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            val ch = ev.changes.firstOrNull { it.id == down.id }
                            if (ch == null || !ch.pressed || (ch.position - down.position).getDistance() > viewConfiguration.touchSlop) done = true
                        }
                        true
                    }
                    if (cancelled != null) return@awaitEachGesture // lifted or moved (scrolling) before the long press
                    beginRowDrag(state, File(key), b.topLeft + down.position)
                    try {
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            ch.consume()
                            if (!ch.pressed) break
                            moveRowDrag(state, b.topLeft + ch.position)
                        }
                    } finally { endRowDrag(state) }
                }
            },
    ) {
        when {
            shown == null -> {}
            shown.isEmpty() -> Text(
                if (filtering) "Keine Treffer" else "Dieser Ordner ist leer", Modifier.align(Alignment.Center),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            mode == 2 -> {
                val gs = state.gridState("grid$idx:" + d.path)
                val anim = animate && !gs.isScrollInProgress && !ThumbDrag.active
                GridScrollThumb(gs) {
                    androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                        androidx.compose.foundation.lazy.grid.GridCells.Adaptive(104.dp), Modifier.fillMaxSize(), state = gs,
                        contentPadding = PaddingValues(start = 8.dp, end = 12.dp, top = 4.dp, bottom = 96.dp),
                    ) {
                        gridItems(shown, key = { it.path }) { f ->
                            FileTile(f, state, { if (f.isDirectory) pane.dir = f else openFile(ctx, state, recents, f, shown) },
                                Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = if (anim) androidx.compose.animation.core.spring(stiffness = 400f) else null))
                        }
                    }
                }
            }
            else -> {
              val ls = state.listState("dir$idx:" + d.path)
              val anim = animate && !ls.isScrollInProgress && !ThumbDrag.active
              // while dragging near the top or bottom edge of this list it scrolls, so that far-away folders can be reached
              val dragOn = (state.dragFiles.isNotEmpty() || state.rangeSelecting) && idx == state.activePane
              val zone = with(LocalDensity.current) { 88.dp.toPx() }
              LaunchedEffect(dragOn) {
                  if (!dragOn) return@LaunchedEffect
                  var last = 0L
                  var held = 0f // seconds the finger has stayed in the edge zone: the longer, the faster
                  while (true) {
                      val now = androidx.compose.runtime.withFrameNanos { it }
                      val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0.001f, 0.05f)
                      last = now
                      val b = listBounds[0]
                      var dir = 0f; var depth = 0f
                      if (b != null) {
                          val y = state.dragPos.y
                          if (y < b.top + zone) { dir = -1f; depth = ((b.top + zone - y) / zone).coerceIn(0f, 1f) }
                          else if (y > b.bottom - zone) { dir = 1f; depth = ((y - (b.bottom - zone)) / zone).coerceIn(0f, 1f) }
                      }
                      if (dir == 0f) { held = 0f; continue }
                      held += dt
                      // 1500 px/s at the start of the zone up to 4500 px/s deep in it, and up to 3x faster after 1.5 s
                      val speed = (1500f + 3000f * depth) * (1f + 2f * (held / 1.5f).coerceAtMost(1f))
                      ls.scrollBy(dir * speed * dt)
                      if (state.rangeSelecting) updateRangeSelection(state)
                  }
              }
              ThumbLazyColumn(
                Modifier.fillMaxSize(), state = ls,
                contentPadding = PaddingValues(bottom = 96.dp),
            ) {
                items(shown, key = { it.path }) { f ->
                    val row: @Composable () -> Unit = {
                        FileRow(f, state, draggable = true, onClick = {
                            if (f.isDirectory) pane.dir = f else openFile(ctx, state, recents, f, shown)
                        })
                    }
                    Box(Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = if (anim) androidx.compose.animation.core.spring(stiffness = 400f) else null)) { if (state.settings.swipeActions) SwipeRow(f, state, row) else row() }
                }
              }
            }
        }
        if (all == null) AppLinearProgress(Modifier.fillMaxWidth().align(Alignment.TopCenter))
    }
}
