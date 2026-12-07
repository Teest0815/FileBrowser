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
        .crossfade(false)
        .diskCache(null) // thumbnails of local files do not need a disk cache
        .build()

    override fun onCreate() {
        super.onCreate()
        clearAppCache(this)
        PluginManager.loadCustom(this)
        // WebView leaves its profile folders behind after every document/mail/e-book; nothing in them is needed
        runCatching { listOf("app_webview", "app_textures", "app_hws_webview").forEach { java.io.File(dataDir, it).deleteRecursively() } }
    }
}
