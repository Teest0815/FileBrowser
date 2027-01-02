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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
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
                QuickSheet(uri, intent?.type, settings.glass, onOpen = { f, bg -> openInApp(f, bg) }, onClose = { finish(); overridePendingTransition(0, 0) })
            }
        }
    }

    /** hands the very same intent (and the read permission for its content:// uri) to the full app */
    private var handedOver = false

    private fun openInApp(file: File? = null, bg: Color? = null) {
        val i = Intent(intent).apply {
            setClass(this@QuickViewActivity, MainActivity::class.java)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            file?.let { putExtra("quickFile", it.path) }
            bg?.let { putExtra("quickBg", it.toArgb()) }
        }
        handedOver = runCatching { startActivity(i) }.isSuccess
        overridePendingTransition(0, 0)
        // stay on screen until the app covers us, so nothing from the app underneath flashes in between
        if (!handedOver) finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!handedOver) PdfHandoff.clear()
    }

    override fun onStop() {
        super.onStop()
        if (handedOver) { finish(); overridePendingTransition(0, 0) }
    }
}

@Composable
private fun QuickSheet(uri: android.net.Uri, mime: String?, blur: Boolean, onOpen: (File?, Color?) -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var file by remember { mutableStateOf<File?>(null) }
    var failed by remember { mutableStateOf(false) }
    var docBg by remember { mutableStateOf<Color?>(null) }
    var pageReady by remember { mutableStateOf(false) }
    LaunchedEffect(uri) {
        val f = withContext(Dispatchers.IO) { resolveIncoming(ctx, uri, mime ?: "application/pdf") }
        // the page colour is known before anything is shown
        if (f != null) docBg = withContext(Dispatchers.IO) { pdfQuickBg(f) }
        file = f
        if (f == null) failed = true
    }

    val enter = remember { Animatable(0f) }   // 0 = below the screen, 1 = shown
    val dim = remember { Animatable(0f) }     // the dimming fades, it does not travel with the sheet
    val sheetColor = docBg ?: MaterialTheme.colorScheme.surface
    val activity = ctx as? android.app.Activity
    val density = LocalDensity.current.density
    val drag = remember { Animatable(0f) }    // finger pull in px: down > 0 dismisses, up < 0 grows the sheet into the full viewer
    var closing by remember { mutableStateOf(false) }
    // the sheet comes in once the file (and with it the page colour) is known
    // ... and only after its first page is rendered (still off screen), so the slide-in itself stays smooth
    LaunchedEffect(file, failed) {
        if (file == null && !failed) return@LaunchedEffect
        if (!failed) kotlinx.coroutines.withTimeoutOrNull(800) { androidx.compose.runtime.snapshotFlow { pageReady }.first { it } }
        enter.animateTo(1f, tween(320, easing = FastOutSlowInEasing))
    }
    LaunchedEffect(Unit) { dim.animateTo(1f, tween(300)) }
    // blur whatever is behind this window (Android 12+), follows the dimming
    // (only a few steps: changing the window blur every frame is what makes the opening stutter)
    val lastBlur = remember { intArrayOf(-1) }
    androidx.compose.runtime.SideEffect {
        val step = (dim.value * 5f).toInt()
        if (blur && android.os.Build.VERSION.SDK_INT >= 31 && step != lastBlur[0]) runCatching {
            lastBlur[0] = step
            activity?.window?.setBackgroundBlurRadius((step * 2 * density).toInt())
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
            .background(Color.Black.copy(alpha = 0.5f * dim.value * (1f - (drag.value.coerceAtLeast(0f) / 1600f).coerceIn(0f, 1f))))
            .clickable(remember { MutableInteractionSource() }, null) { dismiss() })

        BoxWithConstraints(Modifier.fillMaxSize()) {
            val dens = LocalDensity.current
            val hPx = with(dens) { maxHeight.toPx() }
            val maxUp = hPx * (1f - sheetH)
            val up = (-drag.value).coerceAtLeast(0f)
            val down = drag.value.coerceAtLeast(0f)
            val grow = (up / maxUp).coerceIn(0f, 1f)          // 0 = sheet, 1 = full screen
            // morph: the sheet grows to full height and loses its rounded corners, then the app takes over
            fun expand() {
                if (closing) return
                closing = true
                scope.launch {
                    drag.animateTo(-maxUp, tween(260, easing = FastOutSlowInEasing))
                    onOpen(file, docBg)
                }
            }
            Surface(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .height(with(dens) { (hPx * sheetH + up).toDp() })
                    .offset { IntOffset(0, (((1f - enter.value) * hPx * sheetH) + down).roundToInt()) }
                    .clip(RoundedCornerShape(topStart = (28f * (1f - grow)).dp, topEnd = (28f * (1f - grow)).dp)),
                color = sheetColor,
            ) {
                // the pages fill the whole sheet; handle and button float above them
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize()) {
                        val f = file
                        when {
                            failed -> Hint("Das PDF konnte hier nicht angezeigt werden (vielleicht ist es geschützt). Öffne es in der App.")
                            f == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { AppCircularProgress() }
                            else -> QuickPdfPages(f, Modifier.fillMaxSize(), onBg = { docBg = it; pageReady = true }) { failed = true }
                        }
                    }
                    Box(Modifier.align(Alignment.TopCenter).padding(top = 10.dp).size(width = 36.dp, height = 4.dp)
                        .graphicsLayer { alpha = 1f - grow }
                        .clip(RoundedCornerShape(50)).background((if (sheetColor.luminance() < 0.5f) Color.White else Color.Black).copy(alpha = 0.35f)))
                    Button(
                        onClick = { expand() },
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp).height(52.dp)
                            .graphicsLayer { alpha = 1f - grow },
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
                        state = rememberDraggableState { d -> scope.launch { drag.snapTo((drag.value + d).coerceIn(-maxUp, hPx)) } },
                        onDragStopped = { v ->
                            when {
                                drag.value > hPx * 0.12f || v > 1400f -> dismiss()
                                -drag.value > maxUp * 0.3f || v < -1400f -> expand()
                                else -> scope.launch { drag.animateTo(0f, tween(200)) }
                            }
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
