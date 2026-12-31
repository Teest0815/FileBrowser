package com.teest.filebrowser

import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

/**
 * PDFBox reads its resource files (font metrics, glyph lists, character tables) from ONE AssetManager. The app ships everything except the
 * Chinese/Japanese/Korean character tables (1.2 MB packed). The plugin "PDF-Schriften (Asien)" is a data package with a full copy including
 * them: if it is installed, PDFBox reads from there, otherwise from the app.
 */
object PdfFonts {
    /** a PDF needed a character table that is not there (the viewer then offers the plugin) */
    var missing by mutableStateOf(false)

    private var packAssets: AssetManager? = null
    private var packStamp = ""

    private fun assetsOfPack(app: Context): AssetManager? {
        val f = PluginManager.fileOf(app, "pdffonts")
        if (!f.exists()) { packAssets = null; packStamp = ""; return null }
        val stamp = f.length().toString() + ":" + f.lastModified()
        if (packAssets != null && stamp == packStamp) return packAssets
        return runCatching {
            @Suppress("DEPRECATION")
            val ai = app.packageManager.getPackageArchiveInfo(f.path, 0)!!.applicationInfo!!
            ai.sourceDir = f.path; ai.publicSourceDir = f.path
            app.packageManager.getResourcesForApplication(ai).assets
        }.getOrNull().also { packAssets = it; packStamp = if (it != null) stamp else "" }
    }

    /** Use instead of PDFBoxResourceLoader.init: points PDFBox at the plugin's files when it is installed. */
    fun init(ctx: Context) {
        val app = ctx.applicationContext
        val am = assetsOfPack(app)
        if (am == null) { PDFBoxResourceLoader.init(app); return }
        PDFBoxResourceLoader.init(object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getAssets(): AssetManager = am
        })
    }

    fun installed(ctx: Context) = PluginManager.installed(ctx, "pdffonts")

    /** Call with an exception from reading a PDF: remembers that a character table was missing. */
    fun note(e: Throwable) {
        var t: Throwable? = e
        while (t != null) {
            if (t.message?.contains("cmap", ignoreCase = true) == true) { missing = true; return }
            t = t.cause
        }
    }
}
