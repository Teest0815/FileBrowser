package com.teest.filebrowser

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface Screen {
    data class CategoryList(val category: Category) : Screen
    data class Search(val root: File) : Screen
    data class ImageView(val files: List<File>, val index: Int) : Screen
    data class TextView(val file: File) : Screen
    data class PdfView(val file: File) : Screen
    data class PdfPages(val file: File) : Screen
    data class MediaView(val file: File) : Screen
    data class ArchiveView(val file: File) : Screen
    data class DocView(val file: File) : Screen
    data class EpubView(val file: File) : Screen
    data class MailView(val file: File) : Screen
    data class WebFileView(val file: File) : Screen
    data class StlView(val file: File) : Screen
    data object Settings : Screen
    data object Plugins : Screen
    data class PluginView(val id: String) : Screen
    data class Share(val files: List<File>, val receiveDir: File) : Screen
    data class FilePicker(val tool: ConvertTool) : Screen
    data object FolderPicker : Screen
}

class DropRequest(val files: List<File>, val fromPane: Int)

/** Files dropped onto a folder row of the list. */
class FolderDrop(val files: List<File>, val target: File)

class PaneState(start: File) {
    var dir by mutableStateOf(start)
    var filterOpen by mutableStateOf(false)
    var filterQuery by mutableStateOf("")
    var filterType by mutableStateOf(FileFilter.All)
    var visible by mutableStateOf<List<File>>(emptyList())
}

class AppState(ctx: Context, val settings: SettingsStore) {
    val updater = Updater(ctx.applicationContext)
    var folderPickCallback: ((File) -> Unit)? = null
    var volumes by mutableStateOf(detectVolumes(ctx))
    val homeList = androidx.compose.foundation.lazy.LazyListState()
    var homeVolCount = -1
    // scroll positions survive leaving a list (e.g. opening a file) and coming back
    private val listStates = HashMap<String, androidx.compose.foundation.lazy.LazyListState>()
    fun listState(key: String) = listStates.getOrPut(key) { androidx.compose.foundation.lazy.LazyListState() }
    private val gridStates = HashMap<String, androidx.compose.foundation.lazy.grid.LazyGridState>()
    fun gridState(key: String) = gridStates.getOrPut(key) { androidx.compose.foundation.lazy.grid.LazyGridState() }
    /** last finished listing per folder (and sort), so re-entering a folder shows the same order at once - no re-sort animation */
    val dirCache = HashMap<String, List<File>>()
    var shortcutOpen by mutableStateOf(false)
    var tab by mutableIntStateOf(0)
    // two browser panes (swipe between them); `dir` always refers to the active pane
    val panes = listOf(
        PaneState(storageRoot),
        PaneState(volumes.getOrNull(1)?.root ?: File(storageRoot, "Download").takeIf { it.isDirectory } ?: storageRoot),
    )
    var activePane by mutableIntStateOf(0)
    var dir: File
        get() = panes[activePane].dir
        set(v) { panes[activePane].dir = v }
    // drag & drop between the panes
    var dragFiles by mutableStateOf<List<File>>(emptyList())
    var dragPos by mutableStateOf(androidx.compose.ui.geometry.Offset.Zero)
    var pendingDrop by mutableStateOf<DropRequest?>(null)
    var dragFrom = 0
    val folderRects = HashMap<String, androidx.compose.ui.geometry.Rect>() // window bounds of the folder rows on screen
    val rowRects = HashMap<String, androidx.compose.ui.geometry.Rect>()    // window bounds of all list rows of the visible pane
    var rangeSelecting by mutableStateOf(false)                            // long press + move over rows selects them
    var rangeAnchor: File? = null
    var rangeBase: Set<File> = emptySet()
    var dropTarget by mutableStateOf<File?>(null)                          // the folder under the finger while dragging
    var folderDrop by mutableStateOf<FolderDrop?>(null)
    var version by mutableIntStateOf(0)
    var showHidden by mutableStateOf(settings.showHidden)
    var sort by mutableStateOf(settings.sort)
    val stack = mutableStateListOf<Screen>()

    // selection + clipboard
    val selected = mutableStateListOf<File>()
    var clip by mutableStateOf<List<File>>(emptyList())
    var clipMove by mutableStateOf(false)

    // converter
    var convertTool by mutableStateOf<ConvertTool?>(null)
    var convertInputs by mutableStateOf<List<File>>(emptyList())
    var convertResults by mutableStateOf<List<File>>(emptyList())
    var exportDir by mutableStateOf(settings.exportPath?.let { File(it) }?.takeIf { it.isDirectory } ?: defaultExportDir)
    var sortDesc by mutableStateOf(settings.sortDesc)

    // directory shown inside the in-app pickers
    var pickDir by mutableStateOf(storageRoot)

    fun volumeOf(f: File): Volume =
        volumes.filter { f.path.startsWith(it.root.path) }.maxByOrNull { it.root.path.length } ?: volumes[0]

    fun refresh() { version++ }

    // pins
    private val pinStore = PinStore(ctx)
    val pins = mutableStateListOf<File>().apply { addAll(pinStore.get()) }
    fun savePins() = pinStore.set(pins.map { it.path })
    fun isPinned(f: File) = pins.any { it.path == f.path }
    fun togglePin(f: File) {
        if (isPinned(f)) pins.removeAll { it.path == f.path } else pins.add(f)
        pinStore.set(pins.map { it.path })
    }

    // true while the top screen was opened from another app ("Open with"): back returns there
    var fromExternal = false
    var exit: () -> Unit = {}

    fun pop() {
        if (stack.size == 1 && fromExternal) { fromExternal = false; exit() }
        else if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
    }

    fun sendToConvert(files: List<File>) {
        val only = files.filter { it.isFile }
        if (only.isEmpty()) return
        convertTool = toolFor(only[0])
        convertInputs = only
        convertResults = emptyList()
        selected.clear(); stack.clear(); tab = 2
    }
}

open class MainActivity : ComponentActivity() {
    private var incoming by mutableStateOf<Intent?>(null)

    private var scanDone: ((String) -> Unit)? = null
    private val scanLauncher = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val cb = scanDone; scanDone = null
        if (cb == null) return@registerForActivityResult
        val res = if (r.resultCode == RESULT_OK) com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult.fromActivityResultIntent(r.data) else null
        if (res == null) { cb(""); return@registerForActivityResult }
        // copy out of the scanner's own storage, on a background thread
        Thread {
            val dir = runCatching {
                val d = File(cacheDir, "scan_" + System.currentTimeMillis()).apply { mkdirs() }
                res.pages?.forEachIndexed { i, p ->
                    contentResolver.openInputStream(p.imageUri)?.use { ins -> File(d, "page_${i + 1}.jpg").outputStream().use { ins.copyTo(it) } }
                }
                res.pdf?.uri?.let { u -> contentResolver.openInputStream(u)?.use { ins -> File(d, "scan.pdf").outputStream().use { ins.copyTo(it) } } }
                d.path
            }.getOrDefault("")
            runOnUiThread { cb(dir) }
        }.start()
    }

    /** Opens the Play services document scanner; [done] gets a folder with page_N.jpg + scan.pdf, or "" (cancelled/failed). */
    fun startScan(pageLimit: Int, done: (String) -> Unit) {
        val o = com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(pageLimit.coerceIn(1, 50))
            .setResultFormats(com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.RESULT_FORMAT_JPEG,
                com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
            .setScannerMode(com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
        scanDone = done
        com.google.mlkit.vision.documentscanner.GmsDocumentScanning.getClient(o).getStartScanIntent(this)
            .addOnSuccessListener { scanLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(it).build()) }
            .addOnFailureListener { scanDone = null; toast(this, "Der Scanner ist auf diesem Gerät nicht verfügbar"); done("") }
    }

    override fun onDestroy() {
        if (isFinishing) { PdfLock.clear(this); clearAppCache(this) } // unlocked PDF copies and temp files must not stay
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) PdfLock.clear(this) // leftovers of unlocked PDFs from an earlier run
        PluginManager.activity = this
        val settings = SettingsStore(this)
        enableEdgeToEdge()
        // handed over from the quick PDF window: start in the page colour instead of flashing the theme
        intent?.takeIf { it.hasExtra("quickBg") }?.let { window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(it.getIntExtra("quickBg", 0))) }
        if (intent?.action == Intent.ACTION_VIEW || intent?.action == ACTION_OPEN_SHORTCUT || intent?.action == ACTION_OPEN_GALLERY || intent?.action == ACTION_OPEN_PLUGIN || intent?.hasExtra("openPlugin") == true) incoming = intent
        setContent {
            val dark = when (settings.themeMode) {
                ThemeMode.System -> isSystemInDarkTheme()
                ThemeMode.Light -> false
                ThemeMode.Dark -> true
            }
            // status/navigation bar icons must follow the app theme, not only the system theme
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
                    navigationBarStyle = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
                )
                onDispose { }
            }
            FileBrowserTheme(dark, settings.style, settings.accent) {
                val backdrop = rememberGlassBackdrop()
                Surface(Modifier.fillMaxSize().glassSource(backdrop), color = MaterialTheme.colorScheme.background) {
                    androidx.compose.runtime.CompositionLocalProvider(LocalSettings provides settings, LocalGlassBackdrop provides backdrop) {
                        Root(settings, incoming) { incoming = null }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_VIEW || intent.action == ACTION_OPEN_SHORTCUT || intent.action == ACTION_OPEN_GALLERY || intent.action == ACTION_OPEN_PLUGIN || intent.hasExtra("openPlugin")) incoming = intent
    }
}

/** Resolves a file handed over via "Open with": file:// directly, content:// copied into the cache. */
fun resolveIncoming(ctx: Context, uri: Uri, mime: String?): File? = runCatching {
    if (uri.scheme == "file") {
        // other apps must not be able to make us open this app's private data
        val f = File(uri.path!!)
        val data = File(ctx.applicationInfo.dataDir).canonicalPath
        val cache = ctx.cacheDir.canonicalPath
        val cp = f.canonicalPath
        if (cp.startsWith(data) && !cp.startsWith(cache)) return null
        return f.takeIf { it.exists() }
    }
    val dir = File(ctx.cacheDir, "incoming").also { it.deleteRecursively(); it.mkdirs() }
    var name = safeFileName(displayName(ctx, uri))
    if (File(name).extension.isEmpty()) {
        android.webkit.MimeTypeMap.getSingleton()
            .getExtensionFromMimeType(mime ?: ctx.contentResolver.getType(uri))?.let { name += ".$it" }
    }
    val out = File(dir, name)
    ctx.contentResolver.openInputStream(uri)?.use { i -> out.outputStream().use { i.copyTo(it) } } ?: return null
    out
}.getOrNull()

@Composable
fun Root(settings: SettingsStore, incoming: Intent?, onConsumed: () -> Unit) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(hasAllFilesAccess()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) granted = hasAllFilesAccess()
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    if (!granted) {
        PermissionScreen(onRequest = {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val i = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:${ctx.packageName}"))
                runCatching { ctx.startActivity(i) }.onFailure {
                    ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }
            }
        })
        if (android.os.Build.VERSION.SDK_INT < 30) {
            val launcher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions()
            ) { granted = true }
            LaunchedEffect(Unit) {
                launcher.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
            }
        }
        return
    }
    App(settings, incoming, onConsumed)
}

@Composable
fun PermissionScreen(onRequest: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Zugriff auf alle Dateien", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Damit Files deinen Speicher durchsuchen, anzeigen und konvertieren kann, " +
                "braucht die App Zugriff auf alle Dateien.",
            Modifier.padding(vertical = 16.dp), textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onRequest) { Text("Zugriff erlauben") }
    }
}

private data class Dest(val depth: Int, val screen: Screen?, val tab: Int)

@Composable
fun App(settings: SettingsStore, incoming: Intent?, onConsumed: () -> Unit) {
    val ctx = LocalContext.current
    val state = remember { AppState(ctx, settings).also { st -> st.exit = { ctx.findActivity()?.finish() } } }
    var opening by remember { mutableStateOf(incoming != null) }
    val handoffBg = remember { incoming?.takeIf { it.hasExtra("quickBg") }?.let { Color(it.getIntExtra("quickBg", 0)) } }
    val recents = remember { RecentStore(ctx) }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val top = state.stack.lastOrNull()
    LaunchedEffect(Unit) { if (settings.autoUpdate) state.updater.check(silent = true) }
    UpdateDialog(state.updater)

    LaunchedEffect(incoming) {
        val i = incoming ?: return@LaunchedEffect
        opening = true
        val uri = i.data
        val shortcutPath = if (i.action == ACTION_OPEN_SHORTCUT) i.getStringExtra("path") else null
        val pid0 = i.getStringExtra("openPlugin") ?: if (i.action == ACTION_OPEN_GALLERY) "gallery" else null
        if (pid0 != null) {
            val pid = pid0
            state.stack.clear(); state.selected.clear(); state.tab = 0
            if (PluginManager.entry(ctx, pid) != null) {
                PluginManager.request(ctx, pid, android.os.Bundle().apply { i.getBundleExtra("pluginRequest")?.let { putAll(it) }; putBoolean("now", true) })
                state.stack.add(Screen.PluginView(pid))
            }
            state.shortcutOpen = false; state.fromExternal = false
        } else if (shortcutPath != null) {
            val f = File(shortcutPath)
            if (f.exists()) {
                state.stack.clear(); state.selected.clear(); state.tab = 0
                if (f.isDirectory) { state.dir = f; state.tab = 1 }
                else { openFile(ctx, state, recents, f); state.fromExternal = true; state.shortcutOpen = true }
            } else toast(ctx, "Datei nicht mehr vorhanden")
        } else if (uri != null) {
            // the quick PDF window already copied the file: only accept that from our own cache
            val quick = i.getStringExtra("quickFile")?.let { File(it) }?.takeIf {
                runCatching { it.exists() && it.canonicalPath.startsWith(File(ctx.cacheDir, "incoming").canonicalPath + File.separator) }.getOrDefault(false)
            }
            val f = quick ?: withContext(Dispatchers.IO) { resolveIncoming(ctx, uri, i.type) }
            val supported = f != null && kindOf(f) != Kind.Unknown
            if (f != null && supported) {
                state.stack.clear(); state.selected.clear(); state.tab = 0
                state.shortcutOpen = false
                openFile(ctx, state, recents, f)
                state.fromExternal = true
            } else toast(ctx, "Dateityp wird nicht unterstützt")
        }
        opening = false
        onConsumed()
    }
    LaunchedEffect(drawerState.currentValue) {
        if (drawerState.currentValue == DrawerValue.Open) state.volumes = detectVolumes(ctx)
    }
    LaunchedEffect(state.tab, state.stack.size) { state.selected.clear() }
    LaunchedEffect(state.showHidden) { settings.showHidden = state.showHidden }
    LaunchedEffect(state.sort) { settings.sort = state.sort }
    LaunchedEffect(state.sortDesc) { settings.sortDesc = state.sortDesc }
    LaunchedEffect(state.exportDir) { settings.exportPath = state.exportDir.path }

    BackHandler(
        enabled = drawerState.isOpen || state.selected.isNotEmpty() || state.stack.isNotEmpty() || state.tab != 0
    ) {
        when {
            drawerState.isOpen -> scope.launch { drawerState.close() }
            state.selected.isNotEmpty() -> state.selected.clear()
            top is Screen.FilePicker || top is Screen.FolderPicker -> {
                val root = state.volumeOf(state.pickDir).root
                if (state.pickDir.path != root.path && state.pickDir.parentFile != null)
                    state.pickDir = state.pickDir.parentFile!!
                else { if (top is Screen.FolderPicker) state.folderPickCallback = null; state.pop() }
            }
            state.stack.isNotEmpty() -> state.pop()
            state.tab == 1 && state.dir.path != state.volumeOf(state.dir).root.path &&
                state.dir.parentFile != null -> state.dir = state.dir.parentFile!!
            state.tab == 2 && state.convertTool != null -> {
                state.convertTool = null; state.convertInputs = emptyList(); state.convertResults = emptyList()
            }
            else -> state.tab = 0
        }
    }

    fun go(tab: Int, dir: File? = null) {
        state.stack.clear(); state.selected.clear()
        state.tab = tab
        if (dir != null) state.dir = dir
        scope.launch { drawerState.close() }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = top == null,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = MaterialTheme.colorScheme.background, drawerContentColor = MaterialTheme.colorScheme.onBackground, drawerTonalElevation = 0.dp) {
                Text("Files", Modifier.padding(horizontal = 28.dp, vertical = 24.dp),
                    style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                NavigationDrawerItem({ Text("Start") }, top == null && state.tab == 0, { go(0) },
                    Modifier.padding(horizontal = 12.dp), icon = { Icon(Icons.Filled.Home, null) })
                NavigationDrawerItem({ Text("Konverter") }, top == null && state.tab == 2, { go(2) },
                    Modifier.padding(horizontal = 12.dp), icon = { Icon(Icons.Filled.SwapHoriz, null) })
                HorizontalDivider(Modifier.padding(vertical = 12.dp, horizontal = 28.dp))
                Text("Speicher", Modifier.padding(horizontal = 28.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                state.volumes.forEachIndexed { i, v ->
                    NavigationDrawerItem(
                        { Text(v.name) },
                        top == null && state.tab == 1 && state.volumeOf(state.dir).root.path == v.root.path,
                        { go(1, v.root) },
                        Modifier.padding(horizontal = 12.dp),
                        icon = { Icon(if (i == 0) Icons.Filled.PhoneAndroid else Icons.Filled.SdCard, null) },
                    )
                }
                val pinnedDirs = state.pins.filter { it.isDirectory && it.exists() }
                if (pinnedDirs.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(vertical = 12.dp, horizontal = 28.dp))
                    Text("Angepinnt", Modifier.padding(horizontal = 28.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    pinnedDirs.forEach { d ->
                        NavigationDrawerItem({ Text(d.name) }, false, { go(1, d) },
                            Modifier.padding(horizontal = 12.dp), icon = { Icon(Icons.Filled.PushPin, null) })
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 12.dp, horizontal = 28.dp))
                PluginManager.rev
                PluginManager.all().filter { it.inDrawer && PluginManager.installed(ctx, it.id) }.forEach { p ->
                    NavigationDrawerItem({ Text(p.name) }, top == Screen.PluginView(p.id), {
                        state.selected.clear(); state.stack.clear(); state.stack.add(Screen.PluginView(p.id))
                        scope.launch { drawerState.close() }
                    }, Modifier.padding(horizontal = 12.dp), icon = { Icon(p.icon, null) })
                }
                NavigationDrawerItem({ Text("Per WLAN senden / empfangen") }, top is Screen.Share, {
                    state.selected.clear(); state.stack.clear()
                    state.stack.add(Screen.Share(emptyList(), android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)))
                    scope.launch { drawerState.close() }
                }, Modifier.padding(horizontal = 12.dp), icon = { Icon(androidx.compose.material.icons.Icons.Filled.Wifi, null) })
                NavigationDrawerItem({ Text("Einstellungen") }, top == Screen.Settings, {
                    state.selected.clear(); state.stack.clear(); state.stack.add(Screen.Settings)
                    scope.launch { drawerState.close() }
                }, Modifier.padding(horizontal = 12.dp), icon = { Icon(Icons.Filled.Settings, null) })
            }
        },
    ) {
        val dest = Dest(state.stack.size, top, state.tab)
        val onMenu: () -> Unit = { scope.launch { drawerState.open() } }
        if (opening && top == null) {
            Box(Modifier.fillMaxSize().background(handoffBg ?: Color.Transparent), contentAlignment = Alignment.Center) { if (handoffBg == null) AppCircularProgress() }
            return@ModalNavigationDrawer
        }
        DisposableEffect(Unit) {
            val lc = (ctx.findActivity() as? androidx.activity.ComponentActivity)?.lifecycle
            val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
                if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                }
            }
            lc?.addObserver(obs)
            onDispose { lc?.removeObserver(obs) }
        }
        val pluginNow = PluginManager.now
        PluginPolling()
        val showMini = settings.mediaBar && top !is Screen.MediaView && top !is Screen.PluginView && pluginNow != null
        Box(Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = dest,
            transitionSpec = {
                val isViewer = { d: Dest -> d.screen.let { it is Screen.ImageView || it is Screen.TextView || it is Screen.PdfView ||
                    it is Screen.PdfPages || it is Screen.MediaView || it is Screen.ArchiveView || it is Screen.DocView ||
                    it is Screen.EpubView || it is Screen.MailView || it is Screen.WebFileView || it is Screen.StlView } }
                val ease = androidx.compose.animation.core.FastOutSlowInEasing
                when {
                    // a file opens: the viewer grows out of the list and fades in
                    targetState.depth > initialState.depth && isViewer(targetState) ->
                        (fadeIn(tween(220)) + androidx.compose.animation.scaleIn(tween(300, easing = ease), initialScale = 0.9f)) togetherWith
                            fadeOut(tween(200))
                    // and back: the viewer shrinks away over the list
                    targetState.depth < initialState.depth && isViewer(initialState) ->
                        (fadeIn(tween(220)) togetherWith
                            (fadeOut(tween(220)) + androidx.compose.animation.scaleOut(tween(260, easing = ease), targetScale = 0.92f)))
                            .also { it.targetContentZIndex = -1f }
                    targetState.depth > initialState.depth ->
                        (slideInHorizontally(tween(220)) { it / 4 } + fadeIn(tween(220))) togetherWith
                            (slideOutHorizontally(tween(220)) { -it / 6 } + fadeOut(tween(150)))
                    targetState.depth < initialState.depth ->
                        (slideInHorizontally(tween(220)) { -it / 6 } + fadeIn(tween(220))) togetherWith
                            (slideOutHorizontally(tween(220)) { it / 4 } + fadeOut(tween(150)))
                    else -> fadeIn(tween(260)) togetherWith fadeOut(tween(160))
                }
            },
            label = "nav",
        ) { d ->
            androidx.compose.runtime.CompositionLocalProvider(LocalChromeless provides (state.shortcutOpen && state.stack.size <= 1)) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                when (val s = d.screen) {
                    null -> when (d.tab) {
                        0 -> HomeScreen(state, recents, onMenu)
                        1 -> BrowserScreen(state, recents, onMenu)
                        else -> ConvertScreen(state, onMenu)
                    }
                    is Screen.CategoryList -> CategoryScreen(state, recents, s.category)
                    is Screen.Search -> SearchScreen(state, recents, s.root)
                    is Screen.ImageView -> ImageViewer(state, s.files, s.index)
                    is Screen.TextView -> TextViewer(state, s.file)
                    is Screen.PdfView -> PdfViewer(state, s.file)
                    is Screen.PdfPages -> PdfPagesScreen(state, s.file)
                    is Screen.MediaView -> MediaViewer(state, s.file)
                    is Screen.ArchiveView -> ArchiveViewer(state, recents, s.file)
                    is Screen.DocView -> DocViewer(state, s.file)
                    is Screen.EpubView -> EpubViewer(state, s.file)
                    is Screen.MailView -> MailViewer(state, recents, s.file)
                    is Screen.WebFileView -> WebFileViewer(state, s.file)
                    Screen.Settings -> SettingsScreen(state, recents)
                    Screen.Plugins -> PluginsScreen(state)
                    is Screen.PluginView -> PluginScreen(state, recents, s.id)
                    is Screen.Share -> ShareScreen(state, s.files, s.receiveDir)
                    is Screen.StlView -> StlViewer(state, s.file)
                    is Screen.FilePicker -> FilePickerScreen(state, s.tool)
                    Screen.FolderPicker -> FolderPickerScreen(state)
                }
            }
            }
        }
        if (showMini) Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (top == null && state.tab == 1) 88.dp else 8.dp)) {
            if (pluginNow != null) {
                val pid = PluginManager.nowId ?: ""
                SwipeDownDismiss({ PluginManager.control(pid, "stop"); PluginManager.now = null }) {
                    @Suppress("DEPRECATION")
                    MiniBar(
                        pluginNow.getString("title") ?: "", pluginNow.getString("artist") ?: "",
                        pluginNow.getParcelable<android.graphics.Bitmap>("art"), pluginNow.getBoolean("playing"),
                        {
                            PluginManager.request(ctx, pid, android.os.Bundle().apply { putBoolean("now", true) })
                            state.selected.clear(); state.stack.add(Screen.PluginView(pid))
                        },
                        { PluginManager.control(pid, "prev") }, { PluginManager.control(pid, "toggle") }, { PluginManager.control(pid, "next") },
                    )
                }
            }
        }
        }
    }
}

/** Opens a file in the matching built-in viewer. */
fun openFile(
    ctx: Context, state: AppState, recents: RecentStore, f: File,
    siblings: List<File> = listOf(f), addRecent: Boolean = true,
) {
    if (addRecent) recents.add(f)
    when (kindOf(f)) {
        Kind.Image -> {
            val pool = if (siblings.size <= 1) {
                f.parentFile?.listFiles()?.toList()?.let { sortFiles(it.filter { x -> x.isFile }, SortMode.Name, false) } ?: siblings
            } else siblings
            val imgs = pool.filter { it.isFile && kindOf(it) == Kind.Image }.let { l -> if (f in l) l else listOf(f) }
            state.stack.add(Screen.ImageView(imgs, imgs.indexOf(f).coerceAtLeast(0)))
        }
        Kind.Pdf -> state.stack.add(Screen.PdfView(f))
        Kind.Text -> state.stack.add(Screen.TextView(f))
        Kind.Media -> if (f.ext in (AUDIO_EXT - MIDI_EXT) && PluginManager.request(ctx, "music", android.os.Bundle().apply { putString("path", f.path) })) state.stack.add(Screen.PluginView("music")) else state.stack.add(Screen.MediaView(f))
        Kind.Archive -> state.stack.add(Screen.ArchiveView(f))
        Kind.Stl -> state.stack.add(Screen.StlView(f))
        Kind.Apk -> installApk(ctx, f)
        Kind.Doc -> state.stack.add(Screen.DocView(f))
        Kind.Epub -> state.stack.add(Screen.EpubView(f))
        Kind.Mail -> state.stack.add(Screen.MailView(f))
        Kind.Web -> state.stack.add(Screen.WebFileView(f))
        Kind.Unknown -> openExternally(ctx, f)
    }
}

fun Context.findActivity(): android.app.Activity? {
    var c: Context = this
    while (c is android.content.ContextWrapper) {
        if (c is android.app.Activity) return c
        c = c.baseContext
    }
    return null
}

const val ACTION_OPEN_GALLERY = "com.teest.filebrowser.OPEN_GALLERY"
const val ACTION_OPEN_PLUGIN = "com.teest.filebrowser.OPEN_PLUGIN"
val LocalSettings = androidx.compose.runtime.staticCompositionLocalOf<SettingsStore?> { null }

/** Hosts a file opened from a home-screen shortcut in its own task (own entry in the recents, own title and icon). */
class ShortcutActivity : MainActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val title = intent?.getStringExtra("title")
        if (title != null) runCatching {
            val icon = intent.getStringExtra("icon")?.let { android.graphics.BitmapFactory.decodeFile(it) }
            @Suppress("DEPRECATION")
            setTaskDescription(android.app.ActivityManager.TaskDescription(title, icon))
        }
    }
}
