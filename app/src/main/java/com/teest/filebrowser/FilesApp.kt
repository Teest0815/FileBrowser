package com.teest.filebrowser

import android.app.Application
import android.os.Build
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.decode.SvgDecoder

/** Coil with SVG and animated GIF/WebP support; every AsyncImage in the app uses this loader. */
class FilesApp : Application(), ImageLoaderFactory {
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .components {
            add(SvgDecoder.Factory())
            add(AudioCoverKeyer())
            add(AudioCoverFetcher.Factory())
            if (Build.VERSION.SDK_INT >= 28) add(ImageDecoderDecoder.Factory()) else add(GifDecoder.Factory())
        }
        .memoryCache { coil.memory.MemoryCache.Builder(this).maxSizePercent(0.2).build() }
        .crossfade(false)
        .diskCache(null) // thumbnails of local files do not need a disk cache
        .build()

    override fun onCreate() {
        super.onCreate()
        clearAppCache(this)
        PluginManager.loadCustom(this)
        // the picture/PDF index used to keep up to 30 000 characters per file: cut it down once and give the space back
        Thread {
            runCatching {
                val prefs = getSharedPreferences("housekeeping", MODE_PRIVATE)
                // models of the removed on-device AI (translator, language detection, image labels) that older versions downloaded: nothing uses them now
                noBackupFilesDir.listFiles()?.filter { it.name.startsWith("com.google.mlkit") }?.forEach { it.deleteRecursively() }
                // the index belongs to the AI plugin: without the plugin it has no business on the phone (older versions built it in the app)
                if (!PluginManager.installed(this, "ai")) databaseList().filter { it.startsWith("ai_index") }.forEach { deleteDatabase(it) }
                if (!prefs.getBoolean("index6k", false) && "ai_index.db" in databaseList()) {
                    val d = openOrCreateDatabase("ai_index.db", MODE_PRIVATE, null)
                    try {
                        d.execSQL("UPDATE docs SET text = substr(text, 1, 6000), labels = substr(labels, 1, 1200) WHERE length(text) > 6000 OR length(labels) > 1200")
                        d.execSQL("VACUUM")
                    } finally { d.close() }
                }
                prefs.edit().putBoolean("index6k", true).apply()
            }
        }.start()
        // leftovers of plugins that are not installed any more (compiled code, old APKs)
        runCatching {
            codeCacheDir.listFiles()?.forEach { d ->
                if (d.name.startsWith("plugin-") && !PluginManager.installed(this, d.name.removePrefix("plugin-"))) d.deleteRecursively()
            }
        }
        // plugins with background jobs (auto backup) plan their next run when they are loaded
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            runCatching { if (PluginManager.installed(this, "backup")) PluginManager.entry(this, "backup") }
            // the AI plugin registers its service for search, translating and naming
            runCatching { if (PluginManager.installed(this, "ai")) PluginManager.entry(this, "ai") }
        }
        // WebView leaves a lot behind after every document/mail/e-book; only what HTML pages saved themselves
        // (localStorage, IndexedDB, databases, cookies) stays
        runCatching {
            val keep = setOf("Local Storage", "IndexedDB", "databases", "File System", "Cookies", "Cookies-journal", "Session Storage")
            java.io.File(dataDir, "app_webview").listFiles()?.forEach { top ->
                if (top.name != "Default") top.deleteRecursively()
                else top.listFiles()?.forEach { if (it.name !in keep) it.deleteRecursively() }
            }
            listOf("app_textures", "app_hws_webview").forEach { java.io.File(dataDir, it).deleteRecursively() }
            // Chromium keeps downloaded helper data here (it comes back, smaller, when a page needs it); start is the safe moment
            java.io.File(noBackupFilesDir, ".webview").deleteRecursively()
        }
    }
}
