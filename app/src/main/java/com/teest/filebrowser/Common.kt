package com.teest.filebrowser

import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.foundation.border
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

fun toast(ctx: Context, msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()

private val appeared = HashSet<String>()

/**
 * Fades + slides its content in after [delayMs]. Each [key] only animates the first time it is shown:
 * items scrolled out of and back into a LazyColumn must not replay the entrance.
 */
@Composable
fun Appear(key: String, delayMs: Int = 0, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    // animate only alpha/offset in the draw layer: the item keeps its real size from the first frame,
    // so nothing above the viewport changes height and the list never jumps
    val progress = remember { androidx.compose.animation.core.Animatable(if (key in appeared) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (progress.value < 1f) {
            delay(delayMs.toLong())
            progress.animateTo(1f, tween(300))
        }
        appeared.add(key)
    }
    Box(modifier.graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * size.height / 6f
    }) { content() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackTopBar(
    title: String,
    onBack: () -> Unit,
    containerColor: Color = MaterialTheme.colorScheme.background,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    actions: @Composable () -> Unit = {},
) {
    if (LocalChromeless.current) return
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") } },
        actions = { actions() },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = containerColor,
            titleContentColor = contentColor,
            navigationIconContentColor = contentColor,
            actionIconContentColor = contentColor,
        ),
    )
}

/** Frosted-glass look: translucent fill, light top gradient and a thin bright edge. With the setting off it is a plain [solid] fill. */
@Composable
fun Modifier.glass(shape: androidx.compose.ui.graphics.Shape, glass: Color, solid: Color): Modifier {
    if (LocalSettings.current?.glass == false) return this.background(solid, shape)
    return this.background(glass, shape)
        .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f), Color.Transparent)), shape)
        .border(0.6.dp, Color.White.copy(alpha = 0.24f), shape)
}

/** Dropdown menu in the app's look: frosted-glass fill and a light edge (plain surface when the glass setting is off). */
@Composable
fun AppMenu(expanded: Boolean, onDismissRequest: () -> Unit, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val glass = LocalSettings.current?.glass != false
    val base = MaterialTheme.colorScheme.surfaceContainer
    androidx.compose.material3.DropdownMenu(
        expanded, onDismissRequest,
        shape = RoundedCornerShape(16.dp),
        containerColor = if (glass) base.copy(alpha = 0.82f) else base,
        border = if (glass) androidx.compose.foundation.BorderStroke(0.6.dp, Color.White.copy(alpha = 0.24f)) else null,
        content = content,
    )
}

/** "Weitere Optionen" row that unfolds the less common menu items in place, so the menu stays short. */
@Composable
fun MoreSection(content: @Composable () -> Unit) {
    var more by remember { mutableStateOf(false) }
    DropdownMenuItem(
        { Text(if (more) "Weniger" else "Weitere Optionen") }, { more = !more },
        trailingIcon = { Icon(if (more) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null) },
    )
    androidx.compose.animation.AnimatedVisibility(more) { Column { content() } }
}

/** True while a file opened from a home-screen shortcut is shown: viewers hide their top bar. */
val LocalChromeless = androidx.compose.runtime.compositionLocalOf { false }

/** Three-dot menu used by all file viewers: viewer specific [extra] items first, then the common file actions. */
@Composable
fun ViewerMenu(state: AppState, file: File, extra: @Composable (close: () -> Unit) -> Unit = {}) {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var shortcut by remember { mutableStateOf(false) }
    if (shortcut) ShortcutDialog(file) { shortcut = false }
    var imgPrint by remember { mutableStateOf(false) }
    var del by remember { mutableStateOf(false) }
    val printScope = rememberCoroutineScope()
    if (imgPrint) ImagePrintDialog(file) { imgPrint = false }
    if (del) AlertDialog(
        onDismissRequest = { del = false },
        title = { Text("Löschen?") },
        text = { Text("${file.name} wird endgültig gelöscht.") },
        confirmButton = {
            TextButton({
                del = false
                if (file.delete()) { toast(ctx, "Gelöscht"); state.refresh(); state.pop() } else toast(ctx, "Löschen fehlgeschlagen")
            }) { Text("Löschen") }
        },
        dismissButton = { TextButton({ del = false }) { Text("Abbrechen") } },
    )
    Box {
        IconButton({ open = true }) { Icon(Icons.Filled.MoreVert, "Menü") }
        AppMenu(open, { open = false }) {
            extra { open = false }
            DropdownMenuItem({ Text("Teilen") }, { open = false; shareFile(ctx, file) })
            DropdownMenuItem({ Text("Öffnen mit …") }, { open = false; openExternally(ctx, file) })
            DropdownMenuItem({ Text("Löschen") }, { open = false; del = true })
            MoreSection {
                DropdownMenuItem({ Text("Konvertieren …") }, { open = false; state.sendToConvert(listOf(file)) })
                DropdownMenuItem({ Text("Als ZIP packen") }, {
                    open = false
                    val z = zipSingle(file)
                    toast(ctx, if (z != null) "Erstellt: ${z.name}" else "ZIP erstellen fehlgeschlagen")
                    state.refresh()
                })
                DropdownMenuItem({ Text("Per WLAN senden …") }, { open = false; state.stack.add(Screen.Share(listOf(file), file.parentFile ?: state.dir)) })
                DropdownMenuItem({ Text("Verknüpfung auf Startseite") }, { open = false; shortcut = true })
                if (isPrintable(file)) DropdownMenuItem({ Text("Drucken …") }, {
                    open = false
                    if (kindOf(file) == Kind.Image) imgPrint = true else printScope.launch { printAnyFile(ctx, file) }
                })
            }
        }
    }
}

/** Top bar with the three-line menu button on the left. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainTopBar(title: String, onMenu: () -> Unit, actions: @Composable () -> Unit = {}) {
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = { IconButton(onClick = onMenu) { Icon(Icons.Filled.Menu, "Menü") } },
        actions = { actions() },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
    )
}

/** Replaces the normal top bar while files are selected. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectionTopBar(state: AppState, all: List<File>) {
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var bulkRename by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    TopAppBar(
        title = { Text("${state.selected.size} ausgewählt", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium) },
        navigationIcon = { IconButton({ state.selected.clear() }) { Icon(Icons.Filled.Close, "Auswahl beenden") } },
        actions = {
            IconButton({
                state.clip = state.selected.toList(); state.clipMove = false
                toast(ctx, "${state.clip.size} kopiert – Ordner öffnen und einfügen"); state.selected.clear()
            }) { Icon(Icons.Filled.ContentCopy, "Kopieren") }
            IconButton({
                state.clip = state.selected.toList(); state.clipMove = true
                toast(ctx, "${state.clip.size} zum Verschieben vorgemerkt"); state.selected.clear()
            }) { Icon(Icons.Filled.ContentCut, "Verschieben") }
            IconButton({ confirmDelete = true }) { Icon(Icons.Filled.Delete, "Löschen") }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "Mehr") }
                AppMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Alle auswählen") }, {
                        menu = false
                        all.forEach { if (it !in state.selected) state.selected.add(it) }
                    })
                    DropdownMenuItem({ Text("Umbenennen …") }, { menu = false; bulkRename = true })
                    DropdownMenuItem({ Text("Anpinnen") }, {
                        menu = false
                        state.selected.toList().forEach { if (!state.isPinned(it)) state.togglePin(it) }
                        state.selected.clear()
                    })
                    DropdownMenuItem({ Text("Per WLAN senden …") }, {
                        menu = false
                        state.stack.add(Screen.Share(state.selected.toList(), state.dir))
                    })
                    DropdownMenuItem({ Text("Konvertieren …") }, {
                        menu = false; state.sendToConvert(state.selected.toList())
                    })
                }
            }
        },
        colors = if (LocalNothing.current) TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
            actionIconContentColor = MaterialTheme.colorScheme.onSurface,
        ) else TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    )
    if (bulkRename) {
        val sel = state.selected.toList()
        if (sel.size == 1) SingleRename(state, sel[0]) { bulkRename = false } else BulkRenameDialog(state, sel) { bulkRename = false }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("${state.selected.size} Elemente löschen?") },
            text = { Text("Die ausgewählten Dateien werden endgültig gelöscht.") },
            confirmButton = {
                TextButton({
                    confirmDelete = false
                    val n = state.selected.count { if (it.isDirectory) it.deleteRecursively() else it.delete() }
                    toast(ctx, "$n gelöscht")
                    state.selected.clear(); state.refresh()
                }) { Text("Löschen") }
            },
            dismissButton = { TextButton({ confirmDelete = false }) { Text("Abbrechen") } },
        )
    }
}

/** Slides up from the bottom while something is in the clipboard. */
@Composable
fun PasteBar(state: AppState, target: File) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    AnimatedVisibility(
        state.clip.isNotEmpty(),
        enter = slideInVertically(tween(260)) { it } + fadeIn(),
        exit = slideOutVertically(tween(200)) { it } + fadeOut(),
    ) {
        val surf = MaterialTheme.colorScheme.surfaceColorAtElevation(6.dp)
        Surface(Modifier.glass(androidx.compose.ui.graphics.RectangleShape, surf.copy(alpha = 0.74f), surf),
            color = Color.Transparent, shadowElevation = 8.dp) {
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "${state.clip.size} " + if (state.clipMove) "zum Verschieben" else "zum Kopieren",
                    Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                )
                TextButton({ state.clip = emptyList() }) { Text("Abbrechen") }
                Button({
                    val files = state.clip; val move = state.clipMove
                    scope.launch {
                        val n = withContext(Dispatchers.IO) { pasteInto(target, files, move) }
                        if (move) state.clip = emptyList()
                        toast(ctx, "$n von ${files.size} " + if (move) "verschoben" else "kopiert")
                        state.refresh()
                    }
                }) { Text("Hier einfügen") }
            }
        }
    }
}

class FolderStat(val size: Long, val items: Int, val partial: Boolean, val ver: Int)

/** Folder sizes are measured in the background and kept here, so the rows can show them as soon as they are known. */
object FolderInfo { val map = androidx.compose.runtime.mutableStateMapOf<String, FolderStat>() }

suspend fun measureFolder(dir: File, ver: Int): FolderStat = withContext(Dispatchers.IO) {
    var size = 0L; var items = 0; var budget = 60_000
    val stack = ArrayDeque<File>(); stack.add(dir)
    while (stack.isNotEmpty() && budget > 0) {
        ensureActive()
        val d = stack.removeLast()
        val ch = d.listFiles() ?: continue
        if (d == dir) items = ch.size
        for (c in ch) {
            budget--
            if (c.isDirectory) { if (!java.nio.file.Files.isSymbolicLink(c.toPath())) stack.add(c) } else size += c.length()
        }
    }
    FolderStat(size, items, stack.isNotEmpty(), ver)
}

fun folderLine(s: FolderStat?, date: String): String =
    if (s == null) date else "${s.items} ${if (s.items == 1) "Element" else "Elemente"} · ${if (s.partial) "≥ " else ""}${formatSize(s.size)} · $date"

private fun hasThumbnail(f: File): Boolean = when (f.ext) {
    "avif" -> android.os.Build.VERSION.SDK_INT >= 31
    "heic", "heif" -> android.os.Build.VERSION.SDK_INT >= 28
    else -> f.ext in IMAGE_NATIVE_EXT
}

@Composable
fun FileIcon(f: File, size: Int = 44) {
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape(12.dp)).background(typeColor(f.colorFor()).copy(alpha = 0.15f)),
        contentAlignment = Alignment.Center,
    ) {
        if (f.isFile && hasThumbnail(f)) {
            val ctx = LocalContext.current
            val req = remember(f) {
                coil.request.ImageRequest.Builder(ctx).data(f).apply {
                    // list thumbnails stay static (animated GIF/WebP thumbnails make scrolling laggy)
                    if (f.ext == "gif" || f.ext == "webp") decoderFactory(coil.decode.BitmapFactoryDecoder.Factory())
                }.build()
            }
            AsyncImage(req, null, Modifier.size(size.dp), contentScale = ContentScale.Crop)
        } else if (f.isDirectory) {
            Icon(Icons.Filled.Folder, null, tint = typeColor(Color(0xFFFFB300), folder = true), modifier = Modifier.size((size * 0.6).dp))
        } else {
            Icon(f.iconFor(), null, tint = typeColor(f.colorFor()), modifier = Modifier.size((size * 0.55).dp))
        }
        // album art on top of the music note when the file has a cover (and the setting is on)
        if (f.isFile && f.ext in COVER_EXT && LocalSettings.current?.showCovers != false) {
            val ctx = LocalContext.current
            val req = remember(f) { coil.request.ImageRequest.Builder(ctx).data(AudioCover(f)).build() }
            AsyncImage(req, null, Modifier.size(size.dp), contentScale = ContentScale.Crop)
        }
    }
}

private fun toggle(state: AppState, f: File) {
    if (f in state.selected) state.selected.remove(f) else state.selected.add(f)
}

/**
 * A file row. Tap opens (or toggles while selecting), long-press starts a multi-selection,
 * the ⋮ button opens the single-file menu.
 */
/** Grid cell: big thumbnail, name below. Tap opens, long-press selects. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileTile(f: File, state: AppState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val selected = f in state.selected
    val selecting = state.selected.isNotEmpty()
    val bg by animateColorAsState(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent, tween(200), label = "tileBg")
    val stat = if (f.isDirectory && LocalSettings.current?.folderSizes != false) FolderInfo.map[f.path] else null
    Column(
        modifier.padding(3.dp).clip(RoundedCornerShape(14.dp)).background(bg)
            .combinedClickable(onClick = { if (selecting) toggle(state, f) else onClick() }, onLongClick = { toggle(state, f) })
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
            FileIcon(f, maxWidth.value.toInt())
            if (selected) Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(24.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Check, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onPrimary)
            }
        }
        Text(f.name, Modifier.padding(top = 4.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        val sub = if (f.isDirectory) stat?.let { (if (it.partial) "≥ " else "") + formatSize(it.size) } else formatSize(f.length())
        if (sub != null) Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileRow(
    f: File,
    state: AppState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitleOverride: String? = null,
    draggable: Boolean = false,
) {
    val ctx = LocalContext.current
    val coords = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    var menu by remember { mutableStateOf(false) }
    var shortcutDialog by remember { mutableStateOf(false) }
    if (shortcutDialog) ShortcutDialog(f) { shortcutDialog = false }
    var rename by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var imgPrint by remember { mutableStateOf(false) }
    val printScope = rememberCoroutineScope()
    if (imgPrint) ImagePrintDialog(f) { imgPrint = false }
    var details by remember { mutableStateOf(false) }
    val selected = f in state.selected
    val selecting = state.selected.isNotEmpty()
    val compact = LocalSettings.current?.listMode == 1
    val folderStat = if (f.isDirectory && LocalSettings.current?.folderSizes != false) FolderInfo.map[f.path] else null
    val nothingStyle = LocalNothing.current
    val bg by animateColorAsState(
        if (selected) (if (nothingStyle) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f) else MaterialTheme.colorScheme.primaryContainer) else Color.Transparent,
        tween(200), label = "rowBg",
    )

    Row(
        modifier.fillMaxWidth().background(bg)
            .onGloballyPositioned { coords[0] = it }
            .combinedClickable(onClick = { if (selecting) toggle(state, f) else onClick() },
                onLongClick = { toggle(state, f) })
            .pointerInput(f, draggable) {
                if (draggable) detectDragGesturesAfterLongPress(
                    onDragStart = { off ->
                        state.dragFiles = (state.selected.toList() + f).distinct()
                        state.dragPos = (coords[0]?.positionInWindow() ?: androidx.compose.ui.geometry.Offset.Zero) + off
                        state.dragFrom = state.activePane
                    },
                    onDrag = { change, amount -> change.consume(); state.dragPos += amount },
                    onDragEnd = {
                        val files = state.dragFiles
                        state.dragFiles = emptyList()
                        if (files.isNotEmpty()) state.pendingDrop = DropRequest(files, state.dragFrom)
                    },
                    onDragCancel = { state.dragFiles = emptyList() },
                )
            }
            .padding(horizontal = 16.dp, vertical = if (compact) 3.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Crossfade(selected, label = "rowIcon") { sel ->
            if (sel) {
                Box(Modifier.size(if (compact) 34.dp else 44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.onPrimary)
                }
            } else FileIcon(f, if (compact) 34 else 44)
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(f.name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge)
                if (state.isPinned(f)) Icon(Icons.Filled.PushPin, "Angepinnt",
                    Modifier.padding(start = 6.dp).size(14.dp), tint = MaterialTheme.colorScheme.primary)
            }
            // no listFiles() here: counting folder entries per row blocks the UI thread
            val sub = subtitleOverride ?: if (f.isDirectory) folderLine(folderStat, formatDate(f.lastModified()))
            else "${formatSize(f.length())} · ${formatDate(f.lastModified())}"
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        // fixed size, so the row keeps its height when the menu button hides during selection
        Box(Modifier.size(if (compact) 40.dp else 48.dp)) {
            if (!selecting) Box {
                IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "Menü") }
                AppMenu(menu, { menu = false }) {
                    if (f.isFile) {
                        DropdownMenuItem({ Text("Öffnen mit …") }, { menu = false; openExternally(ctx, f) })
                        DropdownMenuItem({ Text("Teilen") }, { menu = false; shareFile(ctx, f) })
                    }
                    DropdownMenuItem({ Text("Kopieren") }, {
                        menu = false; state.clip = listOf(f); state.clipMove = false
                        toast(ctx, "Kopiert – Ordner öffnen und einfügen")
                    })
                    DropdownMenuItem({ Text("Verschieben") }, {
                        menu = false; state.clip = listOf(f); state.clipMove = true
                        toast(ctx, "Zum Verschieben vorgemerkt")
                    })
                    DropdownMenuItem({ Text("Umbenennen") }, { menu = false; rename = true })
                    DropdownMenuItem({ Text("Löschen") }, { menu = false; delete = true })
                    MoreSection {
                        if (f.isFile && (f.ext == "apk" || f.ext in ARCHIVE_ALL_EXT))
                            DropdownMenuItem({ Text("Als Archiv öffnen") }, { menu = false; state.stack.add(Screen.ArchiveView(f)) })
                        if (f.isFile) DropdownMenuItem({ Text("Konvertieren …") }, { menu = false; state.sendToConvert(listOf(f)) })
                        if (f.isFile && isPrintable(f)) DropdownMenuItem({ Text("Drucken …") }, {
                            menu = false
                            if (kindOf(f) == Kind.Image) imgPrint = true else printScope.launch { printAnyFile(ctx, f) }
                        })
                        DropdownMenuItem({ Text("Per WLAN senden …") }, { menu = false; state.stack.add(Screen.Share(listOf(f), f.parentFile ?: state.dir)) })
                        DropdownMenuItem({ Text("Verknüpfung auf Startseite") }, { menu = false; shortcutDialog = true })
                        DropdownMenuItem({ Text(if (state.isPinned(f)) "Lösen" else "Anpinnen") }, { menu = false; state.togglePin(f) })
                        DropdownMenuItem({ Text("Details") }, { menu = false; details = true })
                    }
                }
            }
        }
    }

    if (rename) {
        var name by remember { mutableStateOf(f.name) }
        AlertDialog(
            onDismissRequest = { rename = false },
            title = { Text("Umbenennen") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = {
                TextButton({
                    rename = false
                    val ok = name.isNotBlank() && !name.contains('/') && f.renameTo(File(f.parentFile, name))
                    toast(ctx, if (ok) "Umbenannt" else "Umbenennen fehlgeschlagen")
                    state.refresh()
                }) { Text("OK") }
            },
            dismissButton = { TextButton({ rename = false }) { Text("Abbrechen") } },
        )
    }
    if (delete) {
        AlertDialog(
            onDismissRequest = { delete = false },
            title = { Text("Löschen?") },
            text = { Text("„${f.name}“ wird endgültig gelöscht.") },
            confirmButton = {
                TextButton({
                    delete = false
                    val ok = if (f.isDirectory) f.deleteRecursively() else f.delete()
                    toast(ctx, if (ok) "Gelöscht" else "Löschen fehlgeschlagen")
                    state.refresh()
                }) { Text("Löschen") }
            },
            dismissButton = { TextButton({ delete = false }) { Text("Abbrechen") } },
        )
    }
    if (details) {
        AlertDialog(
            onDismissRequest = { details = false },
            title = { Text(f.name) },
            text = {
                Text(
                    "Pfad: ${f.parent}\n" +
                        (if (f.isFile) "Größe: ${formatSize(f.length())}\nTyp: ${mimeOf(f)}\n" else "") +
                        "Geändert: ${formatDate(f.lastModified())}"
                )
            },
            confirmButton = { TextButton({ details = false }) { Text("OK") } },
        )
    }
}
