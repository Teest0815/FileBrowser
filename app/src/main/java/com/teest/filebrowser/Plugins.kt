@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.teest.filebrowser

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Resources
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.teest.filebrowser.pluginapi.HostApi
import com.teest.filebrowser.pluginapi.PluginEntry
import dalvik.system.DexClassLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** A plugin is add-on code (an APK that is never installed) which the app loads into its own process. */
class PluginInfo(
    val id: String, val name: String, val description: String,
    val pkg: String, val asset: String, val entryClass: String, val icon: ImageVector, val inDrawer: Boolean = true,
    /** true: the plugin draws behind the system bars itself (gets sizes via HostApi.insets) */
    val fullscreen: Boolean = false,
    /** added by the user from an APK file (not signed by us) */
    val custom: Boolean = false,
    /** a package of data only (no code, nothing to open) */
    val data: Boolean = false,
)

val PLUGINS: List<PluginInfo> = listOf(
    PluginInfo(
        "music", "Musik-Player",
        "Bibliothek mit Alben, Ordnern und Playlists, Player im Pixel-Stil, Warteschlange, Songtext, Equalizer und Einschlaf-Timer. " +
            "Audiodateien aus dem Dateibrowser öffnen dann hier.",
        "com.teest.filebrowser.music", "Plugin-Musik.apk", "com.teest.filebrowser.music.Entry", Icons.Filled.MusicNote,
    ),
    PluginInfo(
        "gallery", "3D-Galerie",
        "Fotos als 3D-Szene durchblättern: Ring, Spirale, Coverflow, Tunnel und mehr. Ordner, Reihenfolge, Tempo und Hintergrund einstellbar, mit Verknüpfung für den Startbildschirm.",
        "com.teest.filebrowser.gallery", "Plugin-Galerie.apk", "com.teest.filebrowser.gallery.Entry", Icons.Filled.Collections, fullscreen = true,
    ),
    PluginInfo(
        "storage", "Speicher-Analyse",
        "Zeigt, was am meisten Platz belegt: Ordner und Dateien nach Größe sortiert mit Balken, zum Hineinklicken. Dateien lassen sich öffnen und löschen.",
        "com.teest.filebrowser.storage", "Plugin-Speicher.apk", "com.teest.filebrowser.storage.Entry", Icons.Filled.PieChart, fullscreen = true,
    ),
    PluginInfo(
        "cleaner", "Foto-Aufräumer",
        "Fotos eines Ordners einzeln durchgehen: nach links wischen zum Löschen, nach rechts zum Behalten. Gelöscht wird erst am Ende nach Bestätigung.",
        "com.teest.filebrowser.cleaner", "Plugin-Aufraeumer.apk", "com.teest.filebrowser.cleaner.Entry", Icons.Filled.CleaningServices, fullscreen = true,
    ),
    PluginInfo(
        "pdfmaker", "PDF-Ersteller",
        "PDFs selbst erstellen: Texte mit Titel und Überschriften, Tabellen, Bilder, Trennlinien und Seitenumbrüche, mit Seitenzahlen. Dokumente werden gespeichert und lassen sich später weiter bearbeiten.",
        "com.teest.filebrowser.pdfmaker", "Plugin-PDF.apk", "com.teest.filebrowser.pdfmaker.Entry", Icons.Filled.PictureAsPdf, fullscreen = true,
    ),
    PluginInfo(
        "links", "Links & Browser",
        "Einfacher Browser mit gespeicherten Links. Jede Seite lässt sich als Verknüpfung auf den Startbildschirm legen, im Nothing-Stil oder mit Favicon, und öffnet dann direkt hier.",
        "com.teest.filebrowser.links", "Plugin-Links.apk", "com.teest.filebrowser.links.Entry", Icons.Filled.Link, fullscreen = true,
    ),
    PluginInfo(
        "scan", "Dokumente scannen",
        "Dokumente mit der Kamera scannen: Kanten werden erkannt, die Seite begradigt und aufgeräumt. Mehrere Seiten werden zu einer PDF (und auf Wunsch auch als Bilder) gespeichert. Gescannte PDFs lassen sich danach in der Suche über ihren Text finden.",
        "com.teest.filebrowser.scan", "Plugin-Scan.apk", "com.teest.filebrowser.scan.Entry", Icons.Filled.DocumentScanner, fullscreen = true,
    ),
    PluginInfo(
        "pdffonts", "PDF-Schriften (Asien)",
        "Zeichentabellen für PDFs mit chinesischem, japanischem oder koreanischem Text. Ohne dieses Paket werden solche PDFs angezeigt, aber Suchen, Markieren und Kopieren von Text klappt dort nicht.",
        "com.teest.filebrowser.pdffonts", "Plugin-PdfFonts.apk", "", Icons.Filled.TextFields, inDrawer = false, data = true,
    ),
    PluginInfo(
        "ai", "KI-Funktionen",
        "Cloud-KI über deinen eigenen NVIDIA-API-Key: Suche nach Bildinhalt und Text in Bildern und gescannten PDFs, Übersetzen, sprechende Dateinamen und Ordner. Der Key wird in diesem Plugin eingetragen.",
        "com.teest.filebrowser.ai", "Plugin-KI.apk", "com.teest.filebrowser.ai.Entry", Icons.Filled.AutoAwesome, fullscreen = true,
    ),
    PluginInfo(
        "backup", "Auto-Backup",
        "Sichert Ordner automatisch als ZIP (wahlweise mit Passwort, AES-256): täglich zu einer festen Uhrzeit oder sobald du mit dem WLAN verbunden bist. Mit Aufbewahrung der letzten Sicherungen und Benachrichtigung.",
        "com.teest.filebrowser.backup", "Plugin-Backup.apk", "com.teest.filebrowser.backup.Entry", Icons.Filled.Backup, fullscreen = true,
    ),
    PluginInfo(
        "network", "Netzwerk-Zugriff",
        "Dateien auf FTP- und WebDAV-Servern (PC, NAS, Cloud) durchsuchen, öffnen und herunterladen. Verbindungen werden gespeichert.",
        "com.teest.filebrowser.network", "Plugin-Netzwerk.apk", "com.teest.filebrowser.network.Entry", Icons.Filled.Dns, fullscreen = true,
    ),
)

/** Plugin classes first, except for the system and the shared API, which must be the app's. */
class PluginClassLoader(apk: String, optDir: String, parent: ClassLoader) : DexClassLoader(apk, optDir, null, parent) {
    private val shared = arrayOf("java.", "javax.", "android.", "dalvik.", "libcore.", "sun.", "com.teest.filebrowser.pluginapi.")

    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        if (shared.any { name.startsWith(it) }) return super.loadClass(name, resolve)
        synchronized(this) {
            findLoadedClass(name)?.let { return it }
            try { return findClass(name) } catch (_: ClassNotFoundException) { }
            return super.loadClass(name, resolve)
        }
    }
}

private class Loaded(val entry: PluginEntry, val res: Resources, val version: Int)

object PluginManager {
    /** Bumped when plugins are installed/removed, so lists update. */
    var rev by mutableIntStateOf(0)
    var restartNeeded by mutableStateOf(false)
    /** Colors of the app theme, handed to the plugin UI. */
    @Volatile var colors: IntArray = IntArray(0)
    var closeAction: (() -> Unit)? = null
    var activity: android.app.Activity? = null
    var state: AppState? = null
    var recents: RecentStore? = null
    @Volatile var insets = intArrayOf(0, 0)
    /** What the loaded plugins currently play (for the floating bar). */
    var now by mutableStateOf<Bundle?>(null)
    var nowId by mutableStateOf<String?>(null)

    private val loaded = HashMap<String, Loaded>()
    private val failed = HashSet<String>()

    private fun dir(ctx: Context) = File(ctx.filesDir, "plugins").apply { mkdirs() }
    fun fileOf(ctx: Context, id: String) = File(dir(ctx), "$id.apk")
    /** Plugins the user added from their own APK files. */
    val customList = mutableStateListOf<PluginInfo>()

    fun all(): List<PluginInfo> = PLUGINS + customList

    fun info(id: String) = all().firstOrNull { it.id == id }

    private const val SEP = "\u0001"
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("plugins", Context.MODE_PRIVATE)

    fun loadCustom(ctx: Context) {
        customList.clear()
        for (line in prefs(ctx).getStringSet("custom", emptySet()).orEmpty().sorted()) {
            val f = line.split(SEP)
            if (f.size < 4) continue
            if (!File(ctx.filesDir, "plugins/${f[0]}.apk").exists()) continue
            customList.add(PluginInfo(f[0], f[1], f[2], f[0], "", f[3], androidx.compose.material.icons.Icons.Filled.Extension, custom = true))
        }
    }

    private fun saveCustom(ctx: Context) {
        prefs(ctx).edit().putStringSet("custom", customList.map { listOf(it.id, it.name, it.description, it.entryClass).joinToString(SEP) }.toSet()).apply()
    }

    const val META_ENTRY = "filebrowser.plugin.entry"
    const val META_NAME = "filebrowser.plugin.name"
    const val META_DESC = "filebrowser.plugin.description"

    /** Adds a plugin from an APK file the user picked. Returns null on success, otherwise the reason. */
    @Suppress("DEPRECATION")
    fun installCustom(ctx: Context, src: File): String? {
        val pm = ctx.packageManager
        val pi = pm.getPackageArchiveInfo(src.path, PackageManager.GET_META_DATA) ?: return "Das ist keine gültige APK-Datei."
        val pkg = pi.packageName
        if (pkg == ctx.packageName || PLUGINS.any { it.pkg == pkg }) return "Dieser Paketname ist reserviert."
        val ai = pi.applicationInfo ?: return "Die APK enthält keine Anwendungsdaten."
        val entry = ai.metaData?.getString(META_ENTRY) ?: return "In der APK fehlt der Eintrag $META_ENTRY im Manifest."
        ai.sourceDir = src.path; ai.publicSourceDir = src.path
        val name = ai.metaData?.getString(META_NAME) ?: runCatching { ai.loadLabel(pm).toString() }.getOrNull() ?: pkg
        val desc = ai.metaData?.getString(META_DESC) ?: "Eigenes Plugin ($pkg)"
        val target = fileOf(ctx, pkg)
        if (target.exists()) { target.setWritable(true); target.delete() }
        src.copyTo(target, overwrite = true)
        target.setReadOnly()
        val info = PluginInfo(pkg, name, desc, pkg, "", entry, androidx.compose.material.icons.Icons.Filled.Extension, custom = true)
        customList.removeAll { it.id == pkg }
        customList.add(info)
        saveCustom(ctx)
        if (isLoaded(pkg)) restartNeeded = true else failed.remove(pkg)
        rev++
        return null
    }

    @Suppress("DEPRECATION")
    private fun signers(pi: android.content.pm.PackageInfo) = pi.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()

    /** Version of a valid plugin APK, or null if the file is missing or not signed with the app's key / wrong package. */
    @Suppress("DEPRECATION")
    fun verify(ctx: Context, f: File, p: PluginInfo): Int? = runCatching {
        val pm = ctx.packageManager
        val pi = pm.getPackageArchiveInfo(f.path, PackageManager.GET_SIGNING_CERTIFICATES) ?: return null
        if (pi.packageName != p.pkg) return null
        if (p.custom) return pi.longVersionCode.toInt()
        val own = pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val a = signers(pi); val b = signers(own)
        if (a.isEmpty() || a != b) return null
        pi.longVersionCode.toInt()
    }.getOrNull()

    fun versionOf(ctx: Context, id: String): Int? {
        val p = info(id) ?: return null
        val f = fileOf(ctx, id)
        if (!f.exists()) return null
        loaded[id]?.let { if (it.version > 0) return it.version }
        return verify(ctx, f, p)
    }

    fun installed(ctx: Context, id: String) = fileOf(ctx, id).exists()

    fun isLoaded(id: String) = loaded.containsKey(id)

    @Suppress("DEPRECATION")
    fun entry(ctx: Context, id: String): PluginEntry? {
        loaded[id]?.let { return it.entry }
        if (id in failed) return null
        val p = info(id) ?: return null
        if (p.data) return null
        val f = fileOf(ctx, id)
        val v = verify(ctx, f, p)
        if (v == null) { failed.add(id); return null }
        return runCatching {
            val app = ctx.applicationContext
            val pm = app.packageManager
            val ai = pm.getPackageArchiveInfo(f.path, 0)!!.applicationInfo!!
            ai.sourceDir = f.path; ai.publicSourceDir = f.path
            val res = pm.getResourcesForApplication(ai)
            res.updateConfiguration(app.resources.configuration, app.resources.displayMetrics)
            val opt = File(app.codeCacheDir, "plugin-$id").apply { mkdirs() }
            val cl = PluginClassLoader(f.path, opt.path, PluginManager::class.java.classLoader!!)
            val e = cl.loadClass(p.entryClass).getDeclaredConstructor().newInstance() as PluginEntry
            e.attach(app, HostImpl(app, id, res))
            loaded[id] = Loaded(e, res, v)
            e
        }.onFailure { failed.add(id) }.getOrNull()
    }

    /** Called when the app starts: bring plugins that keep running (music) up so the bar knows about them. */
    fun poll(ctx: Context) {
        var best: Bundle? = null; var bid: String? = null
        for ((id, l) in loaded) {
            val n = runCatching { l.entry.nowPlaying() }.getOrNull() ?: continue
            if (n.getString("title").isNullOrEmpty()) continue
            if (best == null || n.getBoolean("playing")) { best = n; bid = id }
        }
        now = best; nowId = bid
    }

    fun request(ctx: Context, id: String, extras: Bundle): Boolean {
        val e = entry(ctx, id) ?: return false
        return runCatching { e.onRequest(extras); true }.getOrDefault(false)
    }

    fun control(id: String, cmd: String) { loaded[id]?.let { runCatching { it.entry.control(cmd) } } }

    fun service(id: String) = loaded[id]?.entry

    fun install(ctx: Context, id: String, downloaded: File): Boolean {
        val p = info(id) ?: return false
        if (verify(ctx, downloaded, p) == null) return false
        val target = fileOf(ctx, id)
        if (target.exists()) { target.setWritable(true); target.delete() }
        downloaded.copyTo(target, overwrite = true)
        target.setReadOnly()   // Android 14+ refuses to load writable code files
        if (isLoaded(id)) restartNeeded = true else failed.remove(id)
        rev++
        return true
    }

    fun remove(ctx: Context, id: String) {
        val f = fileOf(ctx, id)
        f.setWritable(true); f.delete()
        File(ctx.codeCacheDir, "plugin-$id").deleteRecursively()
        if (id == "ai") ctx.databaseList().filter { it.startsWith("ai_index") }.forEach { ctx.deleteDatabase(it) }
        if (isLoaded(id)) restartNeeded = true
        failed.remove(id)
        if (customList.removeAll { it.id == id }) saveCustom(ctx)
        rev++
    }

    fun restart(ctx: Context) {
        val i = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        if (i != null) {
            val pi = android.app.PendingIntent.getActivity(ctx, 0, i, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_CANCEL_CURRENT)
            ctx.getSystemService(android.app.AlarmManager::class.java).set(android.app.AlarmManager.RTC, System.currentTimeMillis() + 300, pi)
        }
        Runtime.getRuntime().exit(0)
    }
}

private class HostImpl(private val app: Context, private val id: String, private val res: Resources) : HostApi {
    override fun pluginResources(): Resources = res
    override fun colors(): IntArray = PluginManager.colors
    override fun close() { PluginManager.closeAction?.invoke() }
    override fun serviceIntent(): Intent = Intent(app, PluginService::class.java).putExtra("id", id)
    override fun toast(message: String) { toast(app, message) }
    override fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return
        if (app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val a = PluginManager.activity ?: return
        a.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 77)
    }
    override fun insets(): IntArray = PluginManager.insets
    override fun openImages(paths: List<String>, index: Int) {
        val st = PluginManager.state ?: return
        val files = paths.map { File(it) }
        st.stack.add(Screen.ImageView(files, index.coerceIn(0, (files.size - 1).coerceAtLeast(0))))
    }
    override fun openFile(path: String) {
        val st = PluginManager.state ?: return
        val rec = PluginManager.recents ?: return
        openFile(app, st, rec, File(path))
    }
    override fun pickFolder(initial: String?, callback: com.teest.filebrowser.pluginapi.PathCallback) {
        val st = PluginManager.state ?: return
        st.folderPickCallback = { dir -> callback.onPath(dir.path) }
        st.pickDir = initial?.let { File(it) }?.takeIf { it.isDirectory } ?: storageRoot
        st.stack.add(Screen.FolderPicker)
    }
    private fun jobKey(jobId: Int) = 1_000_000 + (id.hashCode() and 0x7fffffff) % 1000 * 1000 + (jobId % 1000)
    override fun scheduleJob(jobId: Int, delayMs: Long, deadlineMs: Long, wifiOnly: Boolean, chargingOnly: Boolean) {
        val js = app.getSystemService(android.app.job.JobScheduler::class.java) ?: return
        val extras = android.os.PersistableBundle().apply { putString("plugin", id); putInt("job", jobId) }
        val b = android.app.job.JobInfo.Builder(jobKey(jobId), android.content.ComponentName(app, PluginJobService::class.java))
            .setExtras(extras).setPersisted(true).setRequiresCharging(chargingOnly)
            .setRequiredNetworkType(if (wifiOnly) android.app.job.JobInfo.NETWORK_TYPE_UNMETERED else android.app.job.JobInfo.NETWORK_TYPE_NONE)
            .setMinimumLatency(delayMs.coerceAtLeast(0L))
        if (deadlineMs > 0) b.setOverrideDeadline(maxOf(deadlineMs, delayMs + 1000L))
        runCatching { js.schedule(b.build()) }
    }
    override fun scanDocument(pageLimit: Int, callback: com.teest.filebrowser.pluginapi.PathCallback) {
        val a = PluginManager.activity as? MainActivity
        if (a == null) { callback.onPath(""); return }
        a.startScan(pageLimit) { dir -> callback.onPath(dir) }
    }
    override fun pdfText(path: String, maxPages: Int): String = runCatching {
        PdfFonts.init(app)
        com.tom_roush.pdfbox.pdmodel.PDDocument.load(File(path)).use { doc ->
            val st = com.tom_roush.pdfbox.text.PDFTextStripper()
            st.startPage = 1; st.endPage = minOf(maxPages.coerceAtLeast(1), doc.numberOfPages)
            st.getText(doc)
        }
    }.getOrDefault("")
    override fun cancelJob(jobId: Int) { app.getSystemService(android.app.job.JobScheduler::class.java)?.cancel(jobKey(jobId)) }
    override fun isJobScheduled(jobId: Int): Boolean =
        app.getSystemService(android.app.job.JobScheduler::class.java)?.getPendingJob(jobKey(jobId)) != null

    override fun createShortcut(title: String, icon: Bitmap): Boolean {
        if (!androidx.core.content.pm.ShortcutManagerCompat.isRequestPinShortcutSupported(app)) return false
        val intent = Intent(app, ShortcutActivity::class.java).setAction(ACTION_OPEN_PLUGIN).putExtra("openPlugin", id).putExtra("title", title)
        val info = androidx.core.content.pm.ShortcutInfoCompat.Builder(app, "plugin-$id")
            .setShortLabel(title).setLongLabel(title)
            .setIcon(androidx.core.graphics.drawable.IconCompat.createWithBitmap(icon))
            .setIntent(intent).build()
        return androidx.core.content.pm.ShortcutManagerCompat.requestPinShortcut(app, info, null)
    }
    override fun createShortcut(title: String, icon: Bitmap, request: android.os.Bundle?, adaptive: Boolean): Boolean {
        if (!androidx.core.content.pm.ShortcutManagerCompat.isRequestPinShortcutSupported(app)) return false
        // "viewUrl": the shortcut opens the address directly in the default app (browser) without going through this app
        val view = request?.getString("viewUrl")
        val intent = if (view != null) Intent(Intent.ACTION_VIEW, android.net.Uri.parse(view)).addCategory(Intent.CATEGORY_BROWSABLE)
        else Intent(app, ShortcutActivity::class.java).setAction(ACTION_OPEN_PLUGIN).putExtra("openPlugin", id).putExtra("title", title).also {
            if (request != null) it.putExtra("pluginRequest", android.os.Bundle(request))
        }
        val info = androidx.core.content.pm.ShortcutInfoCompat.Builder(app, "plugin-$id-${System.currentTimeMillis()}")
            .setShortLabel(title.take(24)).setLongLabel(title)
            .setIcon(if (adaptive) androidx.core.graphics.drawable.IconCompat.createWithAdaptiveBitmap(icon) else androidx.core.graphics.drawable.IconCompat.createWithBitmap(icon))
            .setIntent(intent).build()
        return androidx.core.content.pm.ShortcutManagerCompat.requestPinShortcut(app, info, null)
    }
}

/** Runs the background jobs of plugins (see [HostApi.scheduleJob]): loads the plugin and hands it the work. */
class PluginJobService : android.app.job.JobService() {
    private val running = java.util.concurrent.ConcurrentHashMap<Int, Pair<String, Int>>()

    override fun onStartJob(p: android.app.job.JobParameters): Boolean {
        val pid = p.extras.getString("plugin") ?: return false
        val job = p.extras.getInt("job")
        val e = PluginManager.entry(this, pid) ?: return false
        running[p.jobId] = pid to job
        Thread {
            runCatching { e.onRequest(Bundle().apply { putInt("job", job); putBoolean("background", true) }) }
            running.remove(p.jobId)
            jobFinished(p, false)
        }.start()
        return true
    }

    override fun onStopJob(p: android.app.job.JobParameters): Boolean {
        val (pid, job) = running[p.jobId] ?: return false
        PluginManager.service(pid)?.let { e -> runCatching { e.onRequest(Bundle().apply { putInt("job", job); putBoolean("stop", true) }) } }
        return true // the system plans it again
    }
}

/** Generic foreground service: runs for the plugin that asked for it (music playback, notification). */
class PluginService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("plugin", "Plugins", NotificationManager.IMPORTANCE_LOW))
        // must call startForeground quickly, even if the plugin then fails
        val n = Notification.Builder(this, "plugin").setSmallIcon(android.R.drawable.ic_media_play).setContentTitle(getString(R.string.app_name)).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(4711, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(4711, n)
        val e = intent?.getStringExtra("id")?.let { PluginManager.entry(this, it) }
        if (e == null) { stopSelf(); return START_NOT_STICKY }
        return runCatching { e.onServiceCommand(this, intent) }.getOrElse { stopSelf(); START_NOT_STICKY }
    }

    override fun onDestroy() {
        PluginManager.all().forEach { PluginManager.service(it.id)?.let { e -> runCatching { e.onServiceDestroy(this) } } }
        super.onDestroy()
    }
}

/** Shows a plugin's own UI inside the app. */
@Composable
fun PluginScreen(state: AppState, recents: RecentStore, id: String) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    PluginManager.colors = remember(cs) {
        listOf(
            cs.background, cs.onBackground, cs.surface, cs.onSurface, cs.surfaceVariant, cs.onSurfaceVariant,
            cs.primary, cs.onPrimary, cs.primaryContainer, cs.onPrimaryContainer, cs.secondary, cs.onSecondary,
            cs.secondaryContainer, cs.onSecondaryContainer, cs.error, cs.outline, cs.surfaceContainerHigh,
        ).map { it.toArgb() }.toIntArray()
    }
    val dens = androidx.compose.ui.platform.LocalDensity.current
    PluginManager.insets = intArrayOf(WindowInsets.statusBars.getTop(dens), WindowInsets.navigationBars.getBottom(dens))
    PluginManager.state = state
    PluginManager.recents = recents
    val entry = remember(id) { PluginManager.entry(ctx, id) }
    val full = PluginManager.info(id)?.fullscreen == true
    if (entry == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                Text("Das Plugin konnte nicht geladen werden.", style = MaterialTheme.typography.titleMedium)
                Text("Installiere es im Plugin-Store neu.", Modifier.padding(top = 8.dp))
                Button({ state.pop() }, Modifier.padding(top = 16.dp)) { Text("Zurück") }
            }
        }
        return
    }
    DisposableEffect(id) {
        PluginManager.closeAction = { state.pop() }
        onDispose { PluginManager.closeAction = null }
    }
    BackHandler { if (!entry.onBack()) state.pop() }
    AndroidView(
        factory = { c -> entry.createView(c) },
        onRelease = { v -> runCatching { entry.disposeView(v) } },
        modifier = if (full) Modifier.fillMaxSize() else Modifier.fillMaxSize().systemBarsPadding(),
    )
}

/** Keeps the floating bar's data fresh. */
@Composable
fun PluginPolling() {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) {
        while (true) { PluginManager.poll(ctx); delay(700) }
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
    val rev = PluginManager.rev
    var pendingApk by remember { mutableStateOf<File?>(null) }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val f = withContext(Dispatchers.IO) {
                runCatching {
                    val out = File(ctx.cacheDir, "custom-plugin.apk")
                    ctx.contentResolver.openInputStream(uri)!!.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
                    out
                }.getOrNull()
            }
            if (f == null) toast(ctx, "Datei konnte nicht gelesen werden.") else pendingApk = f
        }
    }
    pendingApk?.let { apk ->
        AlertDialog(
            onDismissRequest = { apk.delete(); pendingApk = null },
            title = { Text("Eigenes Plugin hinzufügen?") },
            text = {
                Text("Ein Plugin läuft innerhalb dieser App und hat Zugriff auf alles, worauf die App Zugriff hat (alle Dateien, Internet). " +
                    "Füge nur Plugins aus Quellen hinzu, denen du vertraust.")
            },
            confirmButton = {
                TextButton({
                    pendingApk = null
                    scope.launch {
                        val err = withContext(Dispatchers.IO) { PluginManager.installCustom(ctx, apk).also { apk.delete() } }
                        toast(ctx, err ?: "Plugin hinzugefügt")
                    }
                }) { Text("Hinzufügen") }
            },
            dismissButton = { TextButton({ apk.delete(); pendingApk = null }) { Text("Abbrechen") } },
        )
    }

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
        scope.launch {
            busy = p.id; progress = 0f
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val f = downloadApk(ctx, a.first, p.asset, a.second) { progress = it }
                    try { PluginManager.install(ctx, p.id, f) } finally { f.delete() }
                }.getOrDefault(false)
            }
            busy = null
            if (!ok) toast(ctx, "Installation fehlgeschlagen.")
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
                    "Plugins sind Zusatzfunktionen der App. Sie werden hier geladen und direkt in den Dateibrowser eingebunden – es wird keine zweite App installiert.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
                error?.let { Text(it, Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.error) }
                if (PluginManager.restartNeeded) Card(Modifier.fillMaxWidth().padding(top = 12.dp), shape = RoundedCornerShape(20.dp)) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Neustart nötig, damit die Änderung wirkt.", Modifier.weight(1f))
                        Button({ PluginManager.restart(ctx) }) { Text("Neu starten") }
                    }
                }
            }
            items(PluginManager.all()) { p ->
                val ver = remember(rev) { PluginManager.versionOf(ctx, p.id) }
                val isInstalled = remember(rev) { PluginManager.installed(ctx, p.id) }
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
                                        p.custom -> "Eigenes Plugin · installiert"
                                        !isInstalled -> "Nicht installiert"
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
                            if (!isInstalled) {
                                Button({ install(p) }, enabled = avail != null && busy == null) { Text("Installieren") }
                            } else {
                                if (update) Button({ install(p) }, enabled = busy == null) { Text("Aktualisieren") }
                                if (!p.data) OutlinedButton({ state.selected.clear(); state.stack.add(Screen.PluginView(p.id)) }) { Text("Öffnen") }
                                TextButton({ PluginManager.remove(ctx, p.id) }) { Text("Entfernen") }
                            }
                        }
                        if (avail == null && !loading && error == null && !isInstalled && !p.custom)
                            Text("In der neuesten Version ist dieses Plugin nicht enthalten.", Modifier.padding(top = 8.dp),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            item {
                OutlinedButton({ picker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream", "*/*")) },
                    Modifier.fillMaxWidth()) { Text("Eigenes Plugin hinzufügen (APK) …") }
                Text("Wie du selbst ein Plugin schreibst, steht in der Anleitung PLUGINS.md im Repository.",
                    Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
