package com.teest.filebrowser.gallery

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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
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

object PluginRuntime {
    lateinit var app: Context
    lateinit var host: HostApi
    val prefs: GalleryPrefs by lazy { GalleryPrefs(app) }
    val loader: ImageLoader by lazy { ImageLoader.Builder(app).crossfade(false).build() }
}

/** Gallery state that survives leaving the screen (e.g. to look at a photo). */
object GalState {
    var pos = 0f
    var seed = System.nanoTime()
}

class GalNav { var settings by mutableStateOf(false) }

val NAV = GalNav()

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

@Composable fun topInset(): Dp = with(LocalDensity.current) { PluginRuntime.host.insets()[0].toDp() }
@Composable fun bottomInset(): Dp = with(LocalDensity.current) { PluginRuntime.host.insets()[1].toDp() }

@Composable
fun GalleryTheme(colors: IntArray, content: @Composable () -> Unit) {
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
    if (NAV.settings) { PluginBackHandler { NAV.settings = false }; GallerySettingsScreen(NAV) } else GalleryScreen(NAV)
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
        cv.setContent { GalleryTheme(colors) { PluginRoot() } }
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

    override fun onRequest(extras: Bundle) { }

    override fun nowPlaying(): Bundle? = null

    override fun control(command: String) { }

    override fun onServiceCommand(service: Service, intent: Intent?): Int { service.stopSelf(); return Service.START_NOT_STICKY }

    override fun onServiceDestroy(service: Service) { }
}
