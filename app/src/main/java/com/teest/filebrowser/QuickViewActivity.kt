package com.teest.filebrowser

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * PDFs that other apps (WhatsApp …) hand over: instead of the whole app a small sheet slides in from the bottom.
 * It shows only the pages and one "Öffnen" button that continues in [MainActivity].
 */
class QuickViewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = SettingsStore(this)
        // no system transition: the dimming fades in and the sheet slides in by itself
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else @Suppress("DEPRECATION") overridePendingTransition(0, 0)
        val uri = intent?.data
        if (!settings.quickPdf || uri == null) { openInApp(); return }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            val dark = when (settings.themeMode) {
                ThemeMode.System -> isSystemInDarkTheme()
                ThemeMode.Light -> false
                ThemeMode.Dark -> true
            }
            FileBrowserTheme(dark, settings.style, settings.accent) {
                QuickSheet(uri, intent?.type, settings.glass, onOpen = { openInApp() }, onClose = { finish(); overridePendingTransition(0, 0) })
            }
        }
    }

    /** hands the very same intent (and the read permission for its content:// uri) to the full app */
    private fun openInApp() {
        val i = Intent(intent).apply {
            setClass(this@QuickViewActivity, MainActivity::class.java)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(i) }
        finish()
        overridePendingTransition(0, 0)
    }
}

@Composable
private fun QuickSheet(uri: android.net.Uri, mime: String?, blur: Boolean, onOpen: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var file by remember { mutableStateOf<File?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(uri) {
        file = withContext(Dispatchers.IO) { resolveIncoming(ctx, uri, mime ?: "application/pdf") }
        if (file == null) failed = true
    }

    val enter = remember { Animatable(0f) }   // 0 = below the screen, 1 = shown
    val dim = remember { Animatable(0f) }     // the dimming fades, it does not travel with the sheet
    var docBg by remember { mutableStateOf<Color?>(null) }
    val sheetColor by androidx.compose.animation.animateColorAsState(docBg ?: MaterialTheme.colorScheme.surface, tween(250), label = "quickBg")
    val activity = ctx as? android.app.Activity
    val density = LocalDensity.current.density
    val drag = remember { Animatable(0f) }    // finger pull downwards, in px
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(320, easing = FastOutSlowInEasing)) }
    LaunchedEffect(Unit) { dim.animateTo(1f, tween(300)) }
    // blur whatever is behind this window (Android 12+), follows the dimming
    androidx.compose.runtime.SideEffect {
        if (blur && android.os.Build.VERSION.SDK_INT >= 31) runCatching {
            activity?.window?.setBackgroundBlurRadius((10 * dim.value * density).toInt())
        }
    }
    fun dismiss() {
        if (closing) return
        closing = true
        scope.launch {
            // carry on from where the finger let go: no jump back to the start
            launch { dim.animateTo(0f, tween(240)) }
            drag.animateTo(ctx.resources.displayMetrics.heightPixels.toFloat(), tween(240, easing = FastOutSlowInEasing))
            onClose()
        }
    }
    BackHandler { dismiss() }

    val sheetH = 0.85f
    Box(Modifier.fillMaxSize()) {
        // scrim
        Box(Modifier.fillMaxSize()
            .background(Color.Black.copy(alpha = 0.5f * dim.value * (1f - (drag.value / 1600f).coerceIn(0f, 1f))))
            .clickable(remember { MutableInteractionSource() }, null) { dismiss() })

        BoxWithConstraints(Modifier.fillMaxSize()) {
            val hPx = with(LocalDensity.current) { maxHeight.toPx() }
            Surface(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(sheetH)
                    .offset { IntOffset(0, (((1f - enter.value) * hPx * sheetH) + drag.value).roundToInt()) }
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)),
                color = sheetColor,
            ) {
                // the pages fill the whole sheet; handle and button float above them
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize()) {
                        val f = file
                        when {
                            failed -> Hint("Das PDF konnte hier nicht angezeigt werden (vielleicht ist es geschützt). Öffne es in der App.")
                            f == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { AppCircularProgress() }
                            else -> QuickPdfPages(f, Modifier.fillMaxSize(), onBg = { docBg = it }) { failed = true }
                        }
                    }
                    Box(Modifier.align(Alignment.TopCenter).padding(top = 10.dp).size(width = 36.dp, height = 4.dp)
                        .clip(RoundedCornerShape(50)).background((if (sheetColor.luminance() < 0.5f) Color.White else Color.Black).copy(alpha = 0.35f)))
                    Button(
                        onClick = onOpen,
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp).height(52.dp),
                        shape = RoundedCornerShape(16.dp),
                        elevation = androidx.compose.material3.ButtonDefaults.buttonElevation(defaultElevation = 6.dp),
                    ) { Text("Öffnen") }
                }
            }
            // The pull zone sits still at the sheet's resting top edge (a zone that moves with the sheet would make the
            // drag jitter, because the finger position is measured relative to the moving zone).
            Box(
                Modifier.align(Alignment.TopStart).fillMaxWidth().padding(end = 72.dp)
                    .offset(y = maxHeight * (1f - sheetH)).height(48.dp)
                    .draggable(
                        orientation = Orientation.Vertical,
                        state = rememberDraggableState { d -> scope.launch { drag.snapTo((drag.value + d).coerceAtLeast(0f)) } },
                        onDragStopped = { v ->
                            if (drag.value > hPx * 0.12f || v > 1400f) dismiss()
                            else scope.launch { drag.animateTo(0f, tween(200)) }
                        },
                    ),
            )
        }
    }
}

@Composable
private fun Hint(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), Alignment.Center) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
