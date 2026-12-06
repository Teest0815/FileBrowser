package com.teest.filebrowser.music

import android.app.Service
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Resources
import android.os.Bundle
import android.view.View
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.Modifier
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import coil.ImageLoader
import com.teest.filebrowser.pluginapi.HostApi
import com.teest.filebrowser.pluginapi.PluginEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

object PluginRuntime {
    lateinit var app: Context
    lateinit var host: HostApi
    val loader: ImageLoader by lazy {
        ImageLoader.Builder(app)
            .components { add(AudioCoverKeyer()); add(AudioCoverFetcher.Factory()) }
            .crossfade(false).diskCache(null).build()
    }
}

/** Navigation inside the plugin screen (one instance, so a "show player" request can arrive before the screen exists). */
class MusicNav(val exit: () -> Unit) {
    var showNow by mutableStateOf(false)
    fun closeNow() { showNow = false }
}

val NAV = MusicNav { PluginRuntime.host.close() }

/** Back button handling without the activity library (the plugin does not live in its own activity). */
object Back { val handlers = ArrayList<() -> Boolean>() }

@Composable
fun PluginBackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val cur by rememberUpdatedState(onBack)
    val en by rememberUpdatedState(enabled)
    DisposableEffect(Unit) {
        val h: () -> Boolean = { if (en) { cur(); true } else false }
        Back.handlers.add(h)
        onDispose { Back.handlers.remove(h) }
    }
}

@Composable
fun MusicTheme(colors: IntArray, content: @Composable () -> Unit) {
    fun c(i: Int) = Color(colors[i])
    val dark = c(0).luminance() < 0.5f
    val base: ColorScheme = if (dark) darkColorScheme() else lightColorScheme()
    val scheme = if (colors.size >= 17) base.copy(
        background = c(0), onBackground = c(1), surface = c(2), onSurface = c(3), surfaceVariant = c(4), onSurfaceVariant = c(5),
        primary = c(6), onPrimary = c(7), primaryContainer = c(8), onPrimaryContainer = c(9),
        secondary = c(10), onSecondary = c(11), secondaryContainer = c(12), onSecondaryContainer = c(13),
        error = c(14), outline = c(15), surfaceContainerHigh = c(16),
    ) else base
    MaterialTheme(colorScheme = scheme) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
    }
}

@Composable
private fun PluginRoot() {
    if (NAV.showNow) NowPlayingScreen(NAV) else MusicScreen(NAV)
}

/** Context that serves the plugin's own resources (strings of the libraries) and class loader. */
private class PluginContext(base: Context, private val res: Resources, private val cl: ClassLoader) : ContextWrapper(base) {
    override fun getResources(): Resources = res
    override fun getAssets() = res.assets
    override fun getClassLoader(): ClassLoader = cl
}

/** Own lifecycle for the plugin's Compose copy (it cannot see the app's lifecycle classes). */
private class ViewOwner : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    private val registry = LifecycleRegistry(this)
    private val controller = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()

    init {
        controller.performAttach()
        controller.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
    }

    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = controller.savedStateRegistry
    override val viewModelStore: ViewModelStore get() = store

    fun destroy() {
        registry.currentState = Lifecycle.State.DESTROYED
        store.clear()
    }
}

private class ViewHolder(val owner: ViewOwner, val recomposer: Recomposer, val scope: CoroutineScope)

class Entry : PluginEntry {
    private val holders = HashMap<View, ViewHolder>()

    override fun attach(app: Context, host: HostApi) {
        PluginRuntime.app = app.applicationContext
        PluginRuntime.host = host
    }

    @OptIn(InternalComposeUiApi::class)
    override fun createView(context: Context): View {
        val pctx = PluginContext(context, PluginRuntime.host.pluginResources(), Entry::class.java.classLoader!!)
        val owner = ViewOwner()
        val cv = ComposeView(pctx)
        cv.setViewTreeLifecycleOwner(owner)
        cv.setViewTreeSavedStateRegistryOwner(owner)
        cv.setViewTreeViewModelStoreOwner(owner)
        val dispatcher = AndroidUiDispatcher.CurrentThread
        val scope = CoroutineScope(dispatcher)
        val recomposer = Recomposer(dispatcher)
        cv.setParentCompositionContext(recomposer)
        scope.launch(start = CoroutineStart.UNDISPATCHED) { recomposer.runRecomposeAndApplyChanges() }
        holders[cv] = ViewHolder(owner, recomposer, scope)
        val colors = PluginRuntime.host.colors()
        cv.setContent { MusicTheme(colors) { PluginRoot() } }
        return cv
    }

    override fun disposeView(view: View) {
        (view as? ComposeView)?.disposeComposition()
        holders.remove(view)?.let { h ->
            h.recomposer.cancel()
            h.scope.cancel()
            h.owner.destroy()
        }
    }

    override fun onBack(): Boolean {
        for (h in Back.handlers.reversed()) if (h()) return true
        return false
    }

    override fun onRequest(extras: Bundle) {
        if (extras.getBoolean("now", false)) NAV.showNow = true
        val path = extras.getString("path") ?: return
        val app = PluginRuntime.app
        MainScope().launch {
            playAudioFile(app, File(path))
            NAV.showNow = true
        }
    }

    override fun nowPlaying(): Bundle? {
        if (!MusicPlayer.started) return null
        val p = MusicPlayer.get(PluginRuntime.app)
        val item = p.currentMediaItem ?: return null
        return Bundle().apply {
            putString("title", item.mediaMetadata.title?.toString() ?: "")
            putString("artist", item.mediaMetadata.artist?.toString() ?: "")
            putBoolean("playing", p.playWhenReady && p.playbackState != androidx.media3.common.Player.STATE_ENDED)
            putParcelable("art", MusicNotif.art)
        }
    }

    override fun control(command: String) {
        if (!MusicPlayer.started) return
        val p = MusicPlayer.get(PluginRuntime.app)
        when (command) {
            "toggle" -> if (p.playWhenReady) p.pause() else p.play()
            "next" -> p.seekToNextMediaItem()
            "prev" -> p.seekToPreviousMediaItem()
            "stop" -> MusicPlayer.stopAll()
        }
    }

    override fun onServiceCommand(service: Service, intent: Intent?): Int = MusicNotif.onCommand(service, intent)

    override fun onServiceDestroy(service: Service) { MusicNotif.onServiceDestroyed() }
}
