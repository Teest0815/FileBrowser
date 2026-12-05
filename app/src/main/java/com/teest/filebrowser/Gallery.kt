package com.teest.filebrowser

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import android.graphics.RectF as AndroidRectF
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

val LocalSettings = staticCompositionLocalOf<SettingsStore?> { null }

const val ACTION_OPEN_GALLERY = "com.teest.filebrowser.OPEN_GALLERY"

enum class GalOrder(val label: String) { Name("Name"), Date("Datum (neueste zuerst)"), Random("Zufällig") }
enum class GalMode(val label: String) {
    Ring("Ring"), Helix("Spirale"), Coverflow("Coverflow"), Tunnel("Tunnel"),
    Fan("Fächer"), Stack("Stapel"), Rolodex("Rolodex"), Cube("Würfel"), Wave("Welle"),
}

/** All settings of the 3D gallery; every change is written to SharedPreferences right away. */
class GalleryPrefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("gallery", Context.MODE_PRIVATE)

    var folders by mutableStateOf(
        p.getString("folders", null)?.split("\n")?.filter { it.isNotBlank() } ?: listOf(File(storageRoot, "DCIM").path))
    var sub by mutableStateOf(p.getBoolean("sub", true))
    var order by mutableStateOf(GalOrder.entries.firstOrNull { it.name == p.getString("order", "Random") } ?: GalOrder.Random)
    var desc by mutableStateOf(p.getBoolean("desc", false))
    var mode by mutableStateOf(GalMode.entries.firstOrNull { it.name == p.getString("mode", "Ring") } ?: GalMode.Ring)
    var auto by mutableStateOf(p.getBoolean("auto", true))
    var speed by mutableStateOf(p.getFloat("speed", 0.25f))
    var max by mutableStateOf(p.getInt("max", 1000))
    var themeBg by mutableStateOf(p.getBoolean("themeBg", false))

    fun save() {
        p.edit().putString("folders", folders.joinToString("\n")).putBoolean("sub", sub).putString("order", order.name)
            .putBoolean("desc", desc).putString("mode", mode.name).putBoolean("auto", auto).putFloat("speed", speed)
            .putInt("max", max).putBoolean("themeBg", themeBg).apply()
    }
}

private fun collectGalleryImages(g: GalleryPrefs, seed: Long): List<File> {
    val out = ArrayList<File>()
    val ext = IMAGE_NATIVE_EXT - "svg" - "ico" - "wbmp"
    fun walk(d: File, depth: Int) {
        val list = d.listFiles() ?: return
        for (f in list) {
            if (f.name.startsWith(".")) continue
            if (f.isFile) { if (f.ext in ext) out.add(f) }
            else if (g.sub && f.isDirectory && depth < 6 && out.size < 20000) walk(f, depth + 1)
        }
    }
    g.folders.forEach { walk(File(it), 0) }
    val sorted = when (g.order) {
        GalOrder.Name -> out.sortedBy { it.path.lowercase() }
        GalOrder.Date -> out.sortedByDescending { it.lastModified() }
        GalOrder.Random -> out.shuffled(java.util.Random(seed))
    }
    return (if (g.desc && g.order != GalOrder.Random) sorted.reversed() else sorted).take(g.max)
}

private fun wrap(i: Int, p: Float, n: Int): Float {
    var d = ((i - p) % n + n) % n
    if (d > n / 2f) d -= n
    return d
}

/** The 3D scene: photos on a ring / spiral / cover-flow / tunnel. Only the cards near the front exist (windowing), so
 * thousands of photos cost no more than a few; positions are computed while placing, so scrolling never recomposes. */
@Composable
private fun Gallery3D(files: List<File>, mode: GalMode, pos: () -> Float, onTap: (Int) -> Unit, modifier: Modifier) {
    val ctx = LocalContext.current
    val shape = RoundedCornerShape(16.dp)
    val n = files.size
    val half = when (mode) {
        GalMode.Ring -> 7; GalMode.Helix -> 8; GalMode.Coverflow -> 7; GalMode.Tunnel -> 9
        GalMode.Fan -> 7; GalMode.Stack -> 6; GalMode.Rolodex -> 6; GalMode.Cube -> 2; GalMode.Wave -> 6
    }
    val lo = when (mode) { GalMode.Tunnel -> -2; GalMode.Stack -> -2; else -> -half }
    val hi = half
    val wrapMode = n < (hi - lo + 1)
    val base by remember(n) { androidx.compose.runtime.derivedStateOf { kotlin.math.floor(pos()).toInt() } }
    val ks = if (wrapMode) (0 until n).toList() else (base + lo..base + hi).toList()
    Layout(
        content = {
            for (k in ks) key(k) {
                val fi = ((k % n) + n) % n
                val f = files[fi]
                val req = remember(f) { ImageRequest.Builder(ctx).data(f).size(300).build() }
                Box(
                    Modifier.layoutId(k).shadow(18.dp, shape, ambientColor = Color.Black, spotColor = Color.Black).clip(shape)
                        .background(Color(0xFF222222))
                        .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.45f), Color.White.copy(alpha = 0.06f))), shape)
                        .clickable { onTap(fi) },
                ) {
                    AsyncImage(req, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                    // soft light from the top, a bit of shade at the bottom
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.10f), Color.Transparent, Color.Black.copy(alpha = 0.28f)))))
                }
            }
        },
        modifier = modifier,
    ) { measurables, c ->
        val w = c.maxWidth; val h = c.maxHeight
        var cw = min(w * 0.5f, h * 0.5f * 0.75f)
        var ch = cw / 0.75f
        if (mode == GalMode.Helix) { ch *= 0.8f; cw *= 0.8f }
        if (mode == GalMode.Rolodex) { cw = min(cw * 1.25f, w * 0.8f); ch = cw / 0.75f }
        if (mode == GalMode.Cube) { cw = min(w * 0.78f, h * 0.72f * 0.75f); ch = cw / 0.75f }
        val fixed = Constraints.fixed(cw.toInt().coerceAtLeast(1), ch.toInt().coerceAtLeast(1))
        val placeables = measurables.map { (it.layoutId as Int) to it.measure(fixed) }
        layout(w, h) {
            val p = pos()
            val dens = density
            for ((k, pl) in placeables) {
                var d = if (wrapMode) wrap(k, p, n) else k - p
                var x: Float; var y: Float; var s: Float; var rotY: Float; var rotX = 0f; var rotZ = 0f; var a: Float; var z: Float
                when (mode) {
                    GalMode.Ring, GalMode.Helix -> {
                        val slots = if (mode == GalMode.Ring) max(min(n, 12), 7) else min(max(n, 9), 14)
                        val step = (2 * PI / slots).toFloat()
                        val th = d * step
                        val r = w * 0.40f
                        val depth = (1f - cos(th)) / 2f
                        val persp = 1f / (1f + 0.95f * depth)           // real perspective: farther = smaller and closer to the centre
                        val pop = 1f + 0.14f * (1f - min(abs(d), 1f))     // the front card grows a little
                        x = r * sin(th) * persp * 1.08f
                        s = persp * pop
                        rotY = (-th * 180f / PI.toFloat() * 0.8f).coerceIn(-72f, 72f)
                        a = 0.18f + 0.82f * (1f - depth) * (1f - depth).let { it * 0.5f + 0.5f }
                        z = cos(th)
                        val bob = sin(p * 1.3f + k * 0.9f) * ch * 0.018f      // slow floating
                        y = if (mode == GalMode.Helix) d * ch * 0.30f + bob else -depth * ch * 0.12f + bob
                        rotX = if (mode == GalMode.Helix) 0f else 7f * depth
                        if (abs(y) > h) continue
                    }
                    GalMode.Coverflow -> {
                        val ad = abs(d)
                        if (ad > 6f) continue
                        val sg = if (d < 0) -1f else 1f
                        x = sg * (min(ad, 1f) * cw * 0.66f + max(ad - 1f, 0f) * cw * 0.30f)
                        rotY = -d.coerceIn(-1f, 1f) * 62f
                        s = (1f - 0.09f * min(ad, 3f)) * (1f + 0.10f * (1f - min(ad, 1f)))
                        a = 1f - 0.16f * min(ad, 4f)
                        z = -ad
                        y = -(1f - min(ad, 1f)) * ch * 0.03f
                    }
                    GalMode.Fan -> {
                        // a pile of cards at the bottom pivot: the front card lifts off the pile and joins the fan on the left
                        val ad = abs(d)
                        val rad = ch * 0.75f
                        if (d >= 0f) {
                            if (d > 3.5f) continue
                            val jit = (((k * 37) % 7) - 3) * 0.006f      // slightly untidy pile
                            val ang = jit
                            // cards further back slide in from the bottom right towards the pile
                            val e0 = ((d - 1f) / 2f).coerceIn(0f, 1f)
                            val e = e0 * e0 * (3f - 2f * e0)
                            x = rad * sin(ang) + e * w * 0.55f
                            y = rad * (1f - cos(ang)) + ch * 0.06f - min(d, 1f) * ch * 0.012f + e * ch * 0.9f
                            rotZ = ang * 180f / PI.toFloat() + e * 22f
                            s = 1f - 0.02f * min(d, 1f)
                            a = (1f - (d - 2.4f) / 0.8f).coerceIn(0f, 1f)
                            z = -d
                        } else {
                            if (d < -6f) continue
                            val t = -d
                            val ang = -(t * 0.21f).coerceAtMost(1.3f)
                            val lift = sin(PI.toFloat() * min(t, 1f)) * ch * 0.14f   // the card is pulled up and off the pile first
                            x = rad * sin(ang); y = rad * (1f - cos(ang)) + ch * 0.06f - lift
                            rotZ = ang * 180f / PI.toFloat()
                            s = 1f + 0.05f * sin(PI.toFloat() * min(t, 1f))
                            a = (1f - (t - 3.8f) / 2f).coerceIn(0f, 1f)
                            z = if (t < 1f) 5f - t else -t
                        }
                        rotY = 0f
                    }
                    GalMode.Stack -> {
                        if (d < -1f || d > 5.5f) continue
                        if (d < 0f) {
                            // the top card is flicked away to the side
                            x = d * w * 0.95f; y = d * ch * 0.10f; rotZ = d * -16f; rotY = 0f
                            s = 1f; a = (1f + d * 1.0f).coerceIn(0f, 1f); z = 10f
                        } else {
                            x = 0f; y = -d * ch * 0.055f; rotZ = (if (k % 2 == 0) 1f else -1f) * min(d, 1f) * 3.5f; rotY = 0f
                            s = 1f - 0.055f * d; a = 1f - 0.12f * d; z = -d
                        }
                    }
                    GalMode.Rolodex -> {
                        val th = d * 0.44f
                        if (abs(th) > 1.9f) continue
                        val depth = (1f - cos(th)) / 2f
                        y = ch * 1.0f * sin(th)
                        x = 0f; rotY = 0f
                        rotX = -th * 180f / PI.toFloat() * 0.85f
                        s = 1f - 0.18f * depth
                        a = 1f - 0.6f * depth
                        z = cos(th)
                    }
                    GalMode.Cube -> {
                        val th = (d * 90f).coerceIn(-100f, 100f)
                        if (abs(d) > 1.25f) continue
                        val r = Math.toRadians(th.toDouble())
                        x = (cw / 2f) * sin(r).toFloat() * 1.0f
                        y = 0f; rotY = -th
                        s = 1f - 0.12f * (1f - cos(r).toFloat())
                        a = 1f; z = -abs(d)
                    }
                    GalMode.Wave -> {
                        val ad = abs(d)
                        if (ad > 6f) continue
                        // every card has its own character (height, tilt, size) so the wave never looks the same twice
                        fun rnd(i: Int, m: Int): Float { val v = kotlin.math.sin((k * 12.9898f + m * 78.233f + i)) * 43758.547f; return v - kotlin.math.floor(v) }
                        val r1 = rnd(0, 1); val r2 = rnd(0, 2); val r3 = rnd(0, 3); val r4 = rnd(0, 4)
                        x = d * cw * (0.55f + 0.15f * r4)
                        y = sin(d * (0.6f + 0.5f * r1) + r2 * 6.28f) * ch * (0.10f + 0.28f * r3)
                        rotZ = (r3 - 0.5f) * 26f + cos(d * 0.8f) * 6f
                        rotY = -d.coerceIn(-1.5f, 1.5f) * (10f + 14f * r1)
                        s = (0.9f + 0.2f * r2) * (1f - 0.06f * min(ad, 4f))
                        a = (1f - (ad - 4.5f) / 1.5f).coerceIn(0f, 1f)
                        z = -ad
                    }
                    GalMode.Tunnel -> {
                        // photos fly towards the viewer along a gentle spiral
                        val dd = (if (wrapMode) ((k - p) % n + n) % n else k - p) - 1.2f
                        if (dd > 7f || dd < -1.2f) continue
                        val near = max(dd, 0f)
                        s = if (dd < 0) 1f + (-dd) * 0.55f else 1f / (1f + 0.55f * near)
                        a = if (dd < 0) (1f - (-dd) / 1.2f).coerceIn(0f, 1f) else (1f / (1f + 0.30f * near)).coerceIn(0.1f, 1f)
                        val ang = dd * 0.85f + p * 0.25f
                        x = sin(ang) * w * 0.20f * s
                        y = cos(ang * 1.1f) * h * 0.07f * s
                        rotY = -sin(ang) * 24f
                        rotX = cos(ang) * 6f
                        rotZ = sin(ang * 0.7f) * 4f
                        z = -dd
                        d = dd
                    }
                }
                val px = (w / 2f + x - cw / 2f).toInt(); val py = (h / 2f + y - ch / 2f).toInt()
                pl.placeWithLayer(px, py, zIndex = z) {
                    alpha = a.coerceIn(0f, 1f); scaleX = s; scaleY = s
                    rotationY = rotY; rotationX = rotX; rotationZ = rotZ
                    cameraDistance = 18f * dens
                }
            }
        }
    }
}

@Composable
fun GalleryScreen(state: AppState) {
    val ctx = LocalContext.current
    val g = state.gallery
    val scope = rememberCoroutineScope()
    var seed by remember { mutableStateOf(System.nanoTime()) }
    val files by produceState<List<File>?>(null, g.folders.toList(), g.sub, g.order, g.desc, g.max, seed) {
        value = withContext(Dispatchers.IO) { collectGalleryImages(g, seed) }
    }
    var pos by remember { mutableFloatStateOf(0f) }
    var interacting by remember { mutableStateOf(false) }
    var fling by remember { mutableStateOf<Job?>(null) }
    val list = files.orEmpty()
    val n = list.size

    // slow automatic rotation while nobody touches the scene
    LaunchedEffect(g.auto, g.speed, n, interacting) {
        if (g.auto && !interacting && n > 1) {
            var last = withFrameNanos { it }
            while (true) {
                val t = withFrameNanos { it }
                pos += g.speed * (t - last) / 1e9f
                last = t
            }
        }
    }

    fun settle(target: Float) {
        fling?.cancel()
        fling = scope.launch {
            interacting = true
            animate(pos, target) { v, _ -> pos = v }
            interacting = false
        }
    }

    BoxWithBackground(g) {
        if (files == null) AppCircularProgress(Modifier.align(Alignment.Center))
        else if (n == 0) {
            Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Keine Fotos gefunden", color = Color.White, style = MaterialTheme.typography.titleMedium)
                Text("Wähle in den Einstellungen die Ordner mit deinen Fotos.", color = Color.White.copy(alpha = 0.7f),
                    modifier = Modifier.padding(top = 8.dp, bottom = 16.dp))
                Button({ state.stack.add(Screen.GallerySettings) }) { Text("Einstellungen öffnen") }
            }
        } else {
            val stepDivisor = when (g.mode) {
                GalMode.Coverflow -> 0.30f; GalMode.Fan -> 0.25f; GalMode.Stack -> 0.55f
                GalMode.Rolodex -> 0.20f; GalMode.Cube -> 0.60f; GalMode.Wave -> 0.30f; else -> 0.17f
            }
            var viewW by remember { mutableFloatStateOf(1080f) }
            val front by remember(n) { androidx.compose.runtime.derivedStateOf { ((pos.roundToInt() % n) + n) % n } }
            Gallery3D(
                list, g.mode, { pos },
                onTap = { i ->
                    val d = wrap(i, pos, n)
                    if (abs(d) < 0.5f) state.stack.add(Screen.ImageView(list, i)) else settle(pos + d)
                },
                modifier = Modifier.fillMaxSize()
                    .layout { m, c -> val pl = m.measure(c); viewW = pl.width.toFloat(); layout(pl.width, pl.height) { pl.place(0, 0) } }
                    .pointerInput(g.mode) {
                        val tracker = androidx.compose.ui.input.pointer.util.VelocityTracker()
                        val helix = g.mode == GalMode.Helix || g.mode == GalMode.Rolodex
                        detectDragGestures(
                            onDragStart = { fling?.cancel(); interacting = true; tracker.resetTracking() },
                            onDragCancel = { interacting = false },
                            onDragEnd = {
                                val vv = tracker.calculateVelocity()
                                val v = if (helix && abs(vv.y) > abs(vv.x)) vv.y else vv.x
                                val step = viewW * stepDivisor
                                val v0 = -v / step
                                fling = scope.launch {
                                    animateDecay(pos, v0, androidx.compose.animation.core.FloatExponentialDecaySpec(frictionMultiplier = 1.6f)) { value, _ -> pos = value }
                                    animate(pos, pos.roundToInt().toFloat()) { value, _ -> pos = value }
                                    interacting = false
                                }
                            },
                        ) { change, drag ->
                            change.consume()
                            tracker.addPosition(change.uptimeMillis, change.position)
                            val dd = if (helix && abs(drag.y) > abs(drag.x)) drag.y else drag.x
                            pos -= dd / (viewW * stepDivisor)
                        }
                    },
            )
            Text("${front + 1} / $n", Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp), color = Color.White.copy(alpha = 0.75f),
                style = MaterialTheme.typography.labelLarge)
        }
        // top buttons
        Row(Modifier.align(Alignment.TopStart).fillMaxWidth().statusBarsPadding().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            GalButton({ state.pop() }) { Icon(Icons.Filled.ArrowBack, "Zurück", tint = Color.White) }
            Box(Modifier.weight(1f))
            if (g.order == GalOrder.Random) GalButton({ seed = System.nanoTime(); pos = 0f }) { Icon(Icons.Filled.Shuffle, "Neu mischen", tint = Color.White) }
            GalButton({
                toast(ctx, if (createGalleryShortcut(ctx)) "Verknüpfung wird angelegt" else "Verknüpfungen werden hier nicht unterstützt")
            }) { Icon(Icons.Filled.PushPin, "Verknüpfung auf Startseite", tint = Color.White) }
            GalButton({ state.stack.add(Screen.GallerySettings) }) { Icon(Icons.Filled.Settings, "Einstellungen", tint = Color.White) }
        }
    }
}

@Composable
private fun BoxWithBackground(g: GalleryPrefs, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    val bg = if (g.themeBg) Brush.verticalGradient(listOf(MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.background))
    else Brush.verticalGradient(listOf(Color(0xFF111827), Color(0xFF000000)))
    Box(Modifier.fillMaxSize().background(bg), content = content)
}

@Composable
private fun GalButton(onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.35f))) { IconButton(onClick) { content() } }
}

// ───────────── settings ─────────────

@Composable
private fun GalRadio(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick); Text(label, Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun GalSwitch(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!value) }.padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, Modifier.weight(1f)); Switch(value, onChange)
    }
}

@Composable
private fun GalSection(t: String) = Text(t, Modifier.padding(start = 20.dp, top = 20.dp, bottom = 4.dp),
    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

@Composable
fun GallerySettingsScreen(state: AppState) {
    val g = state.gallery
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { BackTopBar("3D-Galerie", { state.pop() }) },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            GalSection("Fotoordner")
            if (g.folders.isEmpty()) Text("Noch kein Ordner gewählt", Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            g.folders.forEach { f ->
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(f, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    IconButton({ g.folders = g.folders - f; g.save() }) { Icon(Icons.Filled.Close, "Entfernen") }
                }
            }
            androidx.compose.material3.TextButton({
                state.folderPickCallback = { dir -> if (dir.path !in g.folders) { g.folders = g.folders + dir.path; g.save() } }
                state.pickDir = g.folders.lastOrNull()?.let { File(it) }?.takeIf { it.isDirectory } ?: storageRoot
                state.stack.add(Screen.FolderPicker)
            }, Modifier.padding(horizontal = 8.dp)) { Text("Ordner hinzufügen") }
            GalSwitch("Unterordner einbeziehen", g.sub) { g.sub = it; g.save() }

            GalSection("Reihenfolge")
            GalOrder.entries.forEach { o -> GalRadio(o.label, g.order == o) { g.order = o; g.save() } }
            if (g.order != GalOrder.Random) GalSwitch("Umgekehrte Reihenfolge", g.desc) { g.desc = it; g.save() }

            GalSection("Ansicht")
            GalMode.entries.forEach { m -> GalRadio(m.label, g.mode == m) { g.mode = m; g.save() } }

            GalSection("Bewegung")
            GalSwitch("Automatisch drehen", g.auto) { g.auto = it; g.save() }
            if (g.auto) {
                Text("Geschwindigkeit", Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Slider(g.speed, { g.speed = it }, Modifier.padding(horizontal = 16.dp), valueRange = 0.05f..1f, onValueChangeFinished = { g.save() })
            }

            GalSection("Anzahl Bilder")
            listOf(40, 150, 500, 1000, 5000).forEach { m -> GalRadio("$m", g.max == m) { g.max = m; g.save() } }
            Text("Es werden immer nur die Bilder in der Nähe geladen.", Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)

            GalSection("Hintergrund")
            GalRadio("Dunkel", !g.themeBg) { g.themeBg = false; g.save() }
            GalRadio("Wie die App", g.themeBg) { g.themeBg = true; g.save() }
        }
    }
}

// ───────────── home-screen shortcut ─────────────

private fun galleryIcon(): Bitmap {
    val s = 256
    val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val c = AndroidCanvas(bmp)
    val p = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG)
    p.shader = android.graphics.LinearGradient(0f, 0f, s.toFloat(), s.toFloat(), 0xFF3B2F8F.toInt(), 0xFF0E1530.toInt(), android.graphics.Shader.TileMode.CLAMP)
    c.drawRoundRect(AndroidRectF(0f, 0f, s.toFloat(), s.toFloat()), 56f, 56f, p)
    p.shader = null
    val cols = intArrayOf(0xFF7C4DFF.toInt(), 0xFF26C6DA.toInt(), 0xFFFFB74D.toInt())
    val xs = floatArrayOf(40f, 100f, 160f); val hs = floatArrayOf(110f, 150f, 110f)
    for (i in 0..2) {
        p.color = cols[i]; p.alpha = if (i == 1) 255 else 200
        val top = 128f - hs[i] / 2f
        c.drawRoundRect(AndroidRectF(xs[i], top, xs[i] + 56f, top + hs[i]), 14f, 14f, p)
    }
    return bmp
}

fun createGalleryShortcut(ctx: Context): Boolean {
    if (!ShortcutManagerCompat.isRequestPinShortcutSupported(ctx)) return false
    val intent = Intent(ctx, ShortcutActivity::class.java).setAction(ACTION_OPEN_GALLERY).putExtra("title", "3D-Galerie")
    val info = ShortcutInfoCompat.Builder(ctx, "gallery3d")
        .setShortLabel("3D-Galerie").setLongLabel("3D-Galerie")
        .setIcon(IconCompat.createWithBitmap(galleryIcon()))
        .setIntent(intent).build()
    return ShortcutManagerCompat.requestPinShortcut(ctx, info, null)
}
