package com.teest.filebrowser

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.runtime.DisposableEffect
import java.io.File

sealed interface Screen {
    data class CategoryList(val category: Category) : Screen
    data class Search(val root: File) : Screen
    data class ImageView(val files: List<File>, val index: Int) : Screen
    data class TextView(val file: File) : Screen
    data class PdfView(val file: File) : Screen
    data class MediaView(val file: File) : Screen
    data class ZipView(val file: File) : Screen
}

class AppState {
    var tab by mutableIntStateOf(0)
    var dir by mutableStateOf(storageRoot)
    var version by mutableIntStateOf(0)
    var showHidden by mutableStateOf(false)
    var sort by mutableStateOf(SortMode.Name)
    var convertPreset by mutableStateOf<Uri?>(null)
    val stack = mutableStateListOf<Screen>()
    fun refresh() { version++ }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { FileBrowserTheme { Root() } }
    }
}

@Composable
fun Root() {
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
            val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
            ) { granted = true }
            LaunchedEffect(Unit) {
                launcher.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
            }
        }
        return
    }
    App()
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

@Composable
fun App() {
    val ctx = LocalContext.current
    val state = remember { AppState() }
    val recents = remember { RecentStore(ctx) }

    BackHandler(enabled = state.stack.isNotEmpty() || state.tab != 0) {
        when {
            state.stack.isNotEmpty() -> state.stack.removeAt(state.stack.lastIndex)
            state.tab == 1 && state.dir != storageRoot && state.dir.parentFile != null ->
                state.dir = state.dir.parentFile!!
            else -> state.tab = 0
        }
    }

    val top = state.stack.lastOrNull()
    if (top != null) {
        when (top) {
            is Screen.CategoryList -> CategoryScreen(state, recents, top.category)
            is Screen.Search -> SearchScreen(state, recents, top.root)
            is Screen.ImageView -> ImageViewer(state, top.files, top.index)
            is Screen.TextView -> TextViewer(state, top.file)
            is Screen.PdfView -> PdfViewer(state, top.file)
            is Screen.MediaView -> MediaViewer(state, top.file)
            is Screen.ZipView -> ZipViewer(state, top.file)
        }
        return
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(state.tab == 0, { state.tab = 0 },
                    { Icon(Icons.Filled.Home, null) }, label = { Text("Start") })
                NavigationBarItem(state.tab == 1, { state.tab = 1 },
                    { Icon(Icons.Filled.FolderOpen, null) }, label = { Text("Dateien") })
                NavigationBarItem(state.tab == 2, { state.tab = 2 },
                    { Icon(Icons.Filled.SwapHoriz, null) }, label = { Text("Konverter") })
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            when (state.tab) {
                0 -> HomeScreen(state, recents)
                1 -> BrowserScreen(state, recents)
                else -> ConvertScreen(state)
            }
        }
    }
}

/** Opens a file in the matching built-in viewer. */
fun openFile(ctx: android.content.Context, state: AppState, recents: RecentStore, f: File, siblings: List<File> = listOf(f)) {
    recents.add(f)
    when {
        f.ext in IMAGE_EXT -> {
            val imgs = siblings.filter { it.isFile && it.ext in IMAGE_EXT }.ifEmpty { listOf(f) }
            state.stack.add(Screen.ImageView(imgs, imgs.indexOf(f).coerceAtLeast(0)))
        }
        f.ext == "pdf" -> state.stack.add(Screen.PdfView(f))
        f.ext in TEXT_EXT -> state.stack.add(Screen.TextView(f))
        f.ext in VIDEO_EXT || f.ext in AUDIO_EXT -> state.stack.add(Screen.MediaView(f))
        f.ext in ARCHIVE_EXT -> state.stack.add(Screen.ZipView(f))
        else -> openExternally(ctx, f)
    }
}
