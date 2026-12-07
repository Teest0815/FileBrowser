package com.teest.filebrowser.kit

import android.app.Service
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Resources
import android.os.Bundle
import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** What the plugin gets from the app. One per plugin (every plugin has its own copy of this class). */
object Kit {
    lateinit var app: Context
    lateinit var host: HostApi
    val imageLoader: ImageLoader by lazy { ImageLoader.Builder(app).crossfade(false).build() }
    val backHandlers = ArrayList<() -> Boolean>()
}

@Composable
fun KitBackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val cur by rememberUpdatedState(onBack)
    val en by rememberUpdatedState(enabled)
    DisposableEffect(Unit) {
        val h: () -> Boolean = { if (en) { cur(); true } else false }
        Kit.backHandlers.add(h)
        onDispose { Kit.backHandlers.remove(h) }
    }
}

@Composable fun topInset(): Dp = with(LocalDensity.current) { Kit.host.insets()[0].toDp() }
@Composable fun bottomInset(): Dp = with(LocalDensity.current) { Kit.host.insets()[1].toDp() }

/** A screen with a title bar (back arrow = [onBack], default: leave the plugin) that respects the system bars. */
@Composable
fun KitScreen(title: String, onBack: () -> Unit = { Kit.host.close() }, actions: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().padding(top = topInset(), bottom = bottomInset())) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") }
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            actions()
        }
        content()
    }
}

@Composable
fun KitTheme(colors: IntArray, content: @Composable () -> Unit) {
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

private class PluginContext(base: Context, private val res: Resources, private val cl: ClassLoader) : ContextWrapper(base) {
    override fun getResources(): Resources = res
    override fun getAssets() = res.assets
    override fun getClassLoader(): ClassLoader = cl
}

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

/** Base class for a plugin whose screen is written with Compose: only [Content] has to be implemented. */
abstract class ComposeEntry : PluginEntry {
    private val holders = HashMap<View, ViewHolder>()

    @Composable abstract fun Content()

    open fun onAttached() {}

    override fun attach(app: Context, host: HostApi) {
        Kit.app = app.applicationContext
        Kit.host = host
        onAttached()
    }

    @OptIn(InternalComposeUiApi::class)
    override fun createView(context: Context): View {
        val pctx = PluginContext(context, Kit.host.pluginResources(), this::class.java.classLoader!!)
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
        val colors = Kit.host.colors()
        cv.setContent { KitTheme(colors) { Content() } }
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
        for (h in Kit.backHandlers.reversed()) if (h()) return true
        return false
    }

    override fun onRequest(extras: Bundle) {}
    override fun nowPlaying(): Bundle? = null
    override fun control(command: String) {}
    override fun onServiceCommand(service: Service, intent: Intent?): Int { service.stopSelf(); return Service.START_NOT_STICKY }
    override fun onServiceDestroy(service: Service) {}
}
