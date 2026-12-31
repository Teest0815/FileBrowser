package com.teest.filebrowser.pluginapi

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.os.Bundle
import android.view.View

/*
 * The only contract between the app and a plugin. It uses nothing but Android / Java types, because the
 * plugin brings its own copy of Kotlin, Compose and the other libraries (it is loaded with its own class loader).
 */

/** What the app offers to a plugin. */
interface HostApi {
    /** Resources (strings, drawables of the plugin's libraries) from the plugin's own APK. */
    fun pluginResources(): Resources

    /** Colours of the app theme as ARGB ints: background, onBackground, surface, onSurface, surfaceVariant, onSurfaceVariant,
     *  primary, onPrimary, primaryContainer, onPrimaryContainer, secondary, onSecondary, secondaryContainer, onSecondaryContainer,
     *  error, outline, surfaceContainerHigh. */
    fun colors(): IntArray

    /** Leave the plugin screen. */
    fun close()

    /** Intent that starts the app's foreground service, which hands control to the plugin ([PluginEntry.onServiceCommand]). */
    fun serviceIntent(): Intent

    fun toast(message: String)

    /** Asks for the notification permission once (needed for playback controls). */
    fun requestNotificationPermission()
    /** System bar sizes in px: [top, bottom]. */
    fun insets(): IntArray
    /** Opens the app's image viewer. */
    fun openImages(paths: List<String>, index: Int)
    /** Opens a file in the app's matching viewer. */
    fun openFile(path: String)
    /** Opens the app's folder picker; the callback gets the chosen folder. */
    fun pickFolder(initial: String?, callback: PathCallback)
    /** Pins a home-screen shortcut that opens this plugin. */
    fun createShortcut(title: String, icon: android.graphics.Bitmap): Boolean
    /**
     * Pins a home-screen shortcut that opens this plugin and hands [request] to [PluginEntry.onRequest] (e.g. a link to open).
     * [adaptive]: the icon is a full-bleed square and the launcher cuts it to its own shape (keep the motif in the middle 60 %).
     */
    fun createShortcut(title: String, icon: android.graphics.Bitmap, request: Bundle?, adaptive: Boolean): Boolean

    /**
     * Plans a background job (it also runs while the app is closed). When it is due the app calls [PluginEntry.onRequest]
     * of this plugin on a background thread with the extras `job` = [jobId] and `background` = true, and keeps the job alive until that
     * call returns. A second call with `stop` = true asks the plugin to finish early.
     * One-shot: schedule the next run when the job has run. [jobId] must be below 1000.
     * [delayMs] earliest start, [deadlineMs] latest start (0 = none), [wifiOnly] needs an unmetered network, [chargingOnly] needs the charger.
     */
    fun scheduleJob(jobId: Int, delayMs: Long, deadlineMs: Long, wifiOnly: Boolean, chargingOnly: Boolean)
    fun cancelJob(jobId: Int)
    fun isJobScheduled(jobId: Int): Boolean

    /**
     * Opens the system document scanner (camera with edge detection and clean-up). The callback gets a folder with the scanned pages
     * (`page_1.jpg`, `page_2.jpg`, ...) and `scan.pdf` - or an empty string if the user cancelled or the scanner is not available.
     * The folder is temporary: move the files you want to keep.
     */
    fun scanDocument(pageLimit: Int, callback: PathCallback)

    /** Text layer of the first [maxPages] pages of a PDF (blocking, empty for scans or on errors). */
    fun pdfText(path: String, maxPages: Int): String
}

/** Implemented by the plugin; the app creates it through reflection. */
interface PluginEntry {
    fun attach(app: Context, host: HostApi)

    /** The plugin's screen. */
    fun createView(context: Context): View
    fun disposeView(view: View)

    /** Back button: true if the plugin handled it. */
    fun onBack(): Boolean

    /** A request from the app, e.g. `path` = an audio file to play, `now` = show the player. */
    fun onRequest(extras: Bundle)

    /** For the floating media bar of the app: title, artist, playing, art (Bitmap) - or null if nothing plays. */
    fun nowPlaying(): Bundle?

    /** "toggle", "next", "prev", "stop" from the floating media bar. */
    fun control(command: String)

    fun onServiceCommand(service: Service, intent: Intent?): Int
    fun onServiceDestroy(service: Service)
}

/** What the AI plugin offers to the app. The app reads it from [AiBridge.service]; null = the plugin is not installed/loaded. */
interface AiService {
    /** an API key is set */
    fun ready(): Boolean
    fun indexConsent(): Boolean
    fun setIndexConsent(v: Boolean)
    fun indexRunning(): Boolean
    /** [done, total] of the running or last run */
    fun indexProgress(): IntArray
    fun indexCurrent(): String
    fun indexError(): String?
    fun indexCount(): Int
    /** changes whenever the search results could have changed */
    fun indexTick(): Int
    fun startIndex(roots: List<String>)
    fun stopIndex()
    /** Empties the index and gives the space back. */
    fun clearIndex()
    /** files below [rootPath] whose text/keywords contain all words of [query] */
    fun search(query: String, rootPath: String): List<String>
    /** A suggested name (without extension) for a picture or scanned PDF from what the AI sees; "" if none. */
    fun suggestName(path: String, callback: TextCallback)
    /** A folder name for a picture by its content; "" if none. */
    fun contentFolder(path: String, callback: TextCallback)
}

object AiBridge { @Volatile var service: AiService? = null }

interface TextCallback { fun onText(text: String) }

/** Own callback type: Kotlin function types must not cross the plugin boundary. */
interface PathCallback { fun onPath(path: String) }
