@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.teest.filebrowser

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** A plugin is a small separate APK (same signing key) that the file browser starts through an intent. */
class PluginInfo(
    val id: String, val name: String, val description: String,
    val pkg: String, val asset: String, val icon: ImageVector, val inDrawer: Boolean = true,
)

val PLUGINS: List<PluginInfo> = listOf(
    PluginInfo(
        "music", "Musik-Player",
        "Bibliothek mit Alben, Ordnern und Playlists, Player im Pixel-Stil, Warteschlange, Songtext, Equalizer und Einschlaf-Timer. " +
            "Audiodateien aus dem Dateibrowser öffnen dann hier.",
        "com.teest.filebrowser.music", "Plugin-Musik.apk", androidx.compose.material.icons.Icons.Filled.MusicNote,
    ),
)

const val PLUGIN_ACTION = "com.teest.filebrowser.plugin.OPEN"

object PluginHost {
    /** Bumped whenever the app comes back to the front, so installed/removed plugins show up. */
    var rev by mutableIntStateOf(0)

    fun versionOf(ctx: Context, pkg: String): Int? = runCatching {
        @Suppress("DEPRECATION") ctx.packageManager.getPackageInfo(pkg, 0).longVersionCode.toInt()
    }.getOrNull()

    fun installed(ctx: Context, pkg: String) = versionOf(ctx, pkg) != null

    fun open(ctx: Context, p: PluginInfo, extras: Intent.() -> Unit = {}): Boolean {
        val i = Intent(PLUGIN_ACTION).setPackage(p.pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply(extras)
        return runCatching { ctx.startActivity(i); true }.getOrDefault(false)
    }

    /** Hands an audio file to the music plugin; false if it is not installed. */
    fun playAudio(ctx: Context, f: File): Boolean {
        val p = PLUGINS.first { it.id == "music" }
        if (!installed(ctx, p.pkg)) return false
        return open(ctx, p) { putExtra("path", f.path) }
    }
}

private class StoreRelease(val version: Int, val assets: Map<String, Pair<String, Long>>)

private fun fetchStoreRelease(): StoreRelease {
    val c = URL("https://api.github.com/repos/$UPDATE_REPO/releases/latest").openConnection() as HttpURLConnection
    c.setRequestProperty("Accept", "application/vnd.github+json")
    c.connectTimeout = 8000; c.readTimeout = 10000
    if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
    val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
    val ver = j.getString("tag_name").substringAfterLast('.').toIntOrNull() ?: 0
    val arr = j.getJSONArray("assets")
    val map = HashMap<String, Pair<String, Long>>()
    for (i in 0 until arr.length()) {
        val a = arr.getJSONObject(i)
        map[a.getString("name")] = a.getString("browser_download_url") to a.optLong("size")
    }
    return StoreRelease(ver, map)
}

private fun downloadApk(ctx: Context, url: String, name: String, size: Long, onProgress: (Float) -> Unit): File {
    val dir = File(ctx.cacheDir, "update").apply { mkdirs() }
    val out = File(dir, name)
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 10000; c.readTimeout = 20000
    val total = (if (c.contentLengthLong > 0) c.contentLengthLong else size).coerceAtLeast(1)
    c.inputStream.use { inp ->
        out.outputStream().use { o ->
            val buf = ByteArray(65536); var done = 0L
            while (true) {
                val r = inp.read(buf); if (r < 0) break
                o.write(buf, 0, r); done += r
                onProgress((done.toFloat() / total).coerceIn(0f, 1f))
            }
        }
    }
    return out
}

@Composable
fun PluginsScreen(state: AppState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var release by remember { mutableStateOf<StoreRelease?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(0f) }
    val rev = PluginHost.rev

    fun load() {
        scope.launch {
            loading = true; error = null
            runCatching { withContext(Dispatchers.IO) { fetchStoreRelease() } }
                .onSuccess { release = it }
                .onFailure { error = "Der Store konnte nicht geladen werden (keine Verbindung?)." }
            loading = false
        }
    }
    LaunchedEffect(Unit) { load() }

    fun install(p: PluginInfo) {
        val a = release?.assets?.get(p.asset) ?: return
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            toast(ctx, "Bitte erlaube dieser App, Apps zu installieren, und tippe dann erneut.")
            runCatching {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            return
        }
        scope.launch {
            busy = p.id; progress = 0f
            val f = runCatching { withContext(Dispatchers.IO) { downloadApk(ctx, a.first, p.asset, a.second) { progress = it } } }.getOrNull()
            busy = null
            if (f == null) { toast(ctx, "Download fehlgeschlagen."); return@launch }
            val i = Intent(Intent.ACTION_VIEW).setDataAndType(uriFor(ctx, f), "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { ctx.startActivity(i) }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            BackTopBar("Plugin-Store", { state.pop() }, actions = {
                IconButton({ load() }) { Icon(Icons.Filled.Refresh, "Neu laden") }
            })
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text(
                    "Plugins sind kleine Zusatz-Apps. Sie werden hier geladen, installiert und aktualisiert und öffnen sich aus diesem Dateibrowser.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
                error?.let { Text(it, Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.error) }
            }
            items(PLUGINS) { p ->
                val ver = remember(rev) { PluginHost.versionOf(ctx, p.pkg) }
                val avail = release?.assets?.get(p.asset)
                val latest = release?.version
                val update = ver != null && latest != null && ver < latest && avail != null
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(p.icon, null, Modifier.size(32.dp))
                            Column(Modifier.padding(start = 14.dp)) {
                                Text(p.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    when {
                                        ver == null -> "Nicht installiert"
                                        update -> "Installiert · Update verfügbar"
                                        else -> "Installiert · aktuell"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (update) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Text(p.description, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyMedium)
                        if (avail != null) Text(
                            "%.1f MB".format(avail.second / 1_000_000f), Modifier.padding(top = 4.dp),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (busy == p.id) LinearProgressIndicator({ progress }, Modifier.fillMaxWidth().padding(top = 12.dp))
                        FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (ver == null) {
                                Button({ install(p) }, enabled = avail != null && busy == null) { Text("Installieren") }
                            } else {
                                if (update) Button({ install(p) }, enabled = busy == null) { Text("Aktualisieren") }
                                OutlinedButton({ PluginHost.open(ctx, p) }) { Text("Öffnen") }
                                TextButton({
                                    runCatching {
                                        ctx.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${p.pkg}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                    }
                                }) { Text("Entfernen") }
                            }
                        }
                        if (avail == null && !loading && error == null && ver == null)
                            Text("In der neuesten Version ist dieses Plugin nicht enthalten.", Modifier.padding(top = 8.dp),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}
