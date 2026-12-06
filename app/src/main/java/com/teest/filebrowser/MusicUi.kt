@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.teest.filebrowser

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private fun fmtMs(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

// ───────────────────────── player state for Compose ─────────────────────────

class PlayerUi(val p: ExoPlayer) {
    var mediaId by mutableStateOf<String?>(null)
    var title by mutableStateOf("")
    var artist by mutableStateOf("")
    var album by mutableStateOf("")
    var playing by mutableStateOf(false)
    var shuffle by mutableStateOf(false)
    var repeat by mutableIntStateOf(Player.REPEAT_MODE_OFF)
    var speed by mutableFloatStateOf(1f)
    var count by mutableIntStateOf(0)
    var index by mutableIntStateOf(0)
    var rev by mutableIntStateOf(0)

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.contains(Player.EVENT_TIMELINE_CHANGED)) rev++
            sync()
        }
    }

    fun sync() {
        val m = p.currentMediaItem
        mediaId = m?.mediaId
        title = m?.mediaMetadata?.title?.toString() ?: ""
        artist = m?.mediaMetadata?.artist?.toString() ?: ""
        album = m?.mediaMetadata?.albumTitle?.toString() ?: ""
        playing = p.playWhenReady && p.playbackState != Player.STATE_ENDED && p.playbackState != Player.STATE_IDLE
        shuffle = p.shuffleModeEnabled
        repeat = p.repeatMode
        speed = p.playbackParameters.speed
        count = p.mediaItemCount
        index = p.currentMediaItemIndex
    }

    fun attach() { p.addListener(listener); sync() }
    fun detach() { p.removeListener(listener) }

    fun toggle() {
        if (playing) p.pause()
        else {
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
            if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
            p.play()
        }
    }

    fun cycleRepeat() {
        p.repeatMode = when (p.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }
}

@Composable
fun rememberPlayerUi(): PlayerUi {
    val ctx = LocalContext.current
    val ui = remember { PlayerUi(MusicPlayer.get(ctx)) }
    DisposableEffect(ui) { ui.attach(); onDispose { ui.detach() } }
    return ui
}

@Composable
fun rememberPosition(ui: PlayerUi): State<Pair<Long, Long>> =
    produceState(0L to 0L, ui.mediaId, ui.playing) {
        while (true) {
            val d = ui.p.duration
            value = ui.p.currentPosition to (if (d == C.TIME_UNSET || d < 0) 0L else d)
            delay(if (ui.playing) 200L else 500L)
        }
    }

private var notifAsked = false

@Composable
fun AskNotifPermission() {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (!notifAsked && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) { notifAsked = true; launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }
}

/** Opens an audio file from the file browser: the folder's audio files become the queue. */
fun playAudioFile(ctx: Context, state: AppState, f: File) {
    MainScope().launch {
        MusicLib.ensureLoaded(ctx)
        val exts = AUDIO_EXT - MIDI_EXT
        val songs = withContext(Dispatchers.IO) {
            val sibs = (f.parentFile?.listFiles()?.toList() ?: emptyList())
                .filter { it.isFile && it.extension.lowercase() in exts }
                .sortedBy { it.name.lowercase() }
            val files = if (sibs.any { it.path == f.path }) sibs else listOf(f)
            files.map { x ->
                MusicLib.find(x.path) ?: if (x.path == f.path) songFromFile(x)
                else Song(x.path, x.nameWithoutExtension, "Unbekannter Interpret", "Unbekanntes Album", 0L, 0L, 0, 0L)
            }
        }
        val idx = songs.indexOfFirst { it.path == f.path }.coerceAtLeast(0)
        MusicPlayer.play(ctx, songs, idx)
        state.stack.add(Screen.NowPlaying)
    }
}

// ───────────────────────── cover + colours ─────────────────────────

@Composable
fun Cover(path: String?, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(12.dp), iconSize: Dp = 24.dp) {
    Box(modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.MusicNote, null, Modifier.size(iconSize), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f))
        if (path != null) {
            AsyncImage(
                model = AudioCover(File(path)), contentDescription = null,
                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

class Tint(val bg: Color, val container: Color, val accent: Color, val onAccent: Color)

private fun dominantHs(b: Bitmap): Pair<Float, Float> {
    val s = Bitmap.createScaledBitmap(b, 16, 16, true)
    var wsum = 0f; var x = 0f; var y = 0f; var sat = 0f
    val hsv = FloatArray(3)
    for (i in 0 until 256) {
        android.graphics.Color.colorToHSV(s.getPixel(i % 16, i / 16), hsv)
        val w = hsv[1] * hsv[2] + 0.02f
        val r = Math.toRadians(hsv[0].toDouble())
        x += (cos(r) * w).toFloat(); y += (sin(r) * w).toFloat()
        sat += hsv[1] * w; wsum += w
    }
    val h = (Math.toDegrees(atan2(y.toDouble(), x.toDouble())).toFloat() + 360f) % 360f
    return h to (sat / wsum)
}

/** Colours derived from the cover of the current song (Pixel-style "Material You" player). */
@Composable
fun rememberTint(path: String?): Tint {
    val ctx = LocalContext.current
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val primary = MaterialTheme.colorScheme.primary
    val found by produceState<Pair<Float, Float>?>(null, path) {
        value = null
        if (path != null) {
            val r = ctx.imageLoader.execute(
                ImageRequest.Builder(ctx).data(AudioCover(File(path))).size(64).allowHardware(false).build(),
            )
            val bmp = ((r as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
            if (bmp != null) value = withContext(Dispatchers.Default) { dominantHs(bmp) }
        }
    }
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(primary.toArgb(), hsv)
    val h = found?.first ?: hsv[0]
    val sat = (found?.second ?: hsv[1]).coerceIn(0.25f, 0.7f)
    val bg = if (dark) Color.hsv(h, sat * 0.8f, 0.22f) else Color.hsv(h, sat * 0.28f, 0.96f)
    val container = if (dark) Color.hsv(h, sat * 0.6f, 0.38f) else Color.hsv(h, sat * 0.4f, 0.88f)
    val accent = if (dark) Color.hsv(h, sat * 0.5f, 0.92f) else Color.hsv(h, sat, 0.38f)
    val onAccent = if (dark) Color.hsv(h, 0.6f, 0.18f) else Color.White
    val spec = tween<Color>(600)
    return Tint(
        animateColorAsState(bg, spec, label = "bg").value,
        animateColorAsState(container, spec, label = "ct").value,
        animateColorAsState(accent, spec, label = "ac").value,
        animateColorAsState(onAccent, spec, label = "oa").value,
    )
}

// ───────────────────────── wavy seek bar ─────────────────────────

@Composable
fun WavySeek(
    frac: Float, playing: Boolean, color: Color, track: Color,
    onChange: (Float) -> Unit, onCommit: (Float) -> Unit, modifier: Modifier = Modifier,
) {
    val t by rememberInfiniteTransition(label = "wave").animateFloat(
        0f, (2 * PI).toFloat(), infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart), label = "phase",
    )
    val ampDp by animateDpAsState(if (playing) 4.dp else 0.dp, tween(400), label = "amp")
    var dragging by remember { mutableStateOf(false) }
    var width by remember { mutableFloatStateOf(1f) }
    Canvas2(
        modifier.height(40.dp)
            .pointerInput(Unit) {
                detectTapGestures { o -> val f = (o.x / size.width).coerceIn(0f, 1f); onChange(f); onCommit(f) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> dragging = true; onChange((o.x / size.width).coerceIn(0f, 1f)) },
                    onHorizontalDrag = { c, _ -> c.consume(); onChange((c.position.x / size.width).coerceIn(0f, 1f)) },
                    onDragEnd = { dragging = false; onCommit(-1f) },
                    onDragCancel = { dragging = false; onCommit(-1f) },
                )
            },
    ) { w, h ->
        width = w
        val cy = h / 2
        val xe = w * frac.coerceIn(0f, 1f)
        val sw = 4.dp.toPx()
        val amp = ampDp.toPx()
        val wl = 26.dp.toPx()
        val path = Path()
        var x = 0f
        path.moveTo(0f, cy + amp * sin(t.toDouble()).toFloat())
        while (x < xe) {
            x = minOf(x + 3f, xe)
            path.lineTo(x, cy + amp * sin((x / wl * 2 * PI + t).toDouble()).toFloat())
        }
        drawPath(path, color, style = Stroke(sw, cap = StrokeCap.Round))
        if (xe < w - sw) drawLine(track, Offset(xe + 6.dp.toPx(), cy), Offset(w, cy), sw, StrokeCap.Round)
        val thumbH = if (dragging) 28.dp.toPx() else 22.dp.toPx()
        drawLine(color, Offset(xe, cy - thumbH / 2), Offset(xe, cy + thumbH / 2), 5.dp.toPx(), StrokeCap.Round)
    }
}

@Composable
private fun Canvas2(modifier: Modifier, draw: androidx.compose.ui.graphics.drawscope.DrawScope.(Float, Float) -> Unit) {
    androidx.compose.foundation.Canvas(modifier.fillMaxWidth()) { draw(size.width, size.height) }
}

// ───────────────────────── lyrics ─────────────────────────

class Lyrics(val lines: List<Pair<Long, String>>, val synced: Boolean)

fun loadLyrics(path: String): Lyrics? {
    val f = File(path)
    val base = f.nameWithoutExtension
    val cand = listOf("lrc", "LRC", "txt", "TXT").map { File(f.parentFile, "$base.$it") }
        .firstOrNull { it.isFile && it.length() < 1_000_000 } ?: return null
    val text = runCatching { cand.readText() }.getOrNull() ?: return null
    val rx = Regex("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?]")
    val out = ArrayList<Pair<Long, String>>()
    var synced = false
    for (raw in text.lines()) {
        val tags = rx.findAll(raw).toList()
        val body = rx.replace(raw, "").trim()
        if (tags.isEmpty()) {
            if (raw.isNotBlank() && !raw.trim().startsWith("[")) out.add(-1L to raw.trim())
            continue
        }
        synced = true
        for (t in tags) {
            val m = t.groupValues[1].toLong(); val s = t.groupValues[2].toLong()
            val fr = t.groupValues[3]
            val ms = if (fr.isEmpty()) 0L else fr.padEnd(3, '0').take(3).toLong()
            out.add(((m * 60 + s) * 1000 + ms) to body)
        }
    }
    if (out.isEmpty()) return null
    if (synced) { out.removeAll { it.first < 0 }; out.sortBy { it.first } }
    return Lyrics(out, synced)
}

@Composable
private fun LyricsSheet(ui: PlayerUi, onDismiss: () -> Unit) {
    val id = ui.mediaId
    val lyrics by produceState<Lyrics?>(null, id) { value = if (id == null) null else withContext(Dispatchers.IO) { loadLyrics(id) } }
    val pos by rememberPosition(ui)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text(ui.title, Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(ui.artist, Modifier.padding(horizontal = 24.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        val l = lyrics
        if (l == null) {
            Text(
                "Kein Songtext gefunden. Lege eine .lrc- (mit Zeitstempeln) oder .txt-Datei mit dem gleichen Namen neben den Titel.",
                Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            val cur = if (l.synced) l.lines.indexOfLast { it.first <= pos.first }.coerceAtLeast(0) else -1
            val ls = rememberLazyListState()
            LaunchedEffect(cur) { if (cur >= 0) ls.animateScrollToItem((cur - 2).coerceAtLeast(0)) }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp), ls, contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)) {
                itemsIndexed(l.lines) { i, line ->
                    val active = i == cur
                    Text(
                        line.second.ifEmpty { "♪" },
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = l.synced) { ui.p.seekTo(line.first) }.padding(vertical = 8.dp),
                        style = if (active) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        color = if (active || !l.synced) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ───────────────────────── queue ─────────────────────────

@Composable
private fun QueueSheet(ui: PlayerUi, onDismiss: () -> Unit) {
    val p = ui.p
    val items = remember(ui.rev) { (0 until p.mediaItemCount).map { p.getMediaItemAt(it) } }
    val ls = rememberLazyListState((ui.index - 2).coerceAtLeast(0))
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(Modifier.padding(horizontal = 24.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Warteschlange · ${items.size}", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton({ p.shuffleModeEnabled = !p.shuffleModeEnabled }) { Text(if (ui.shuffle) "Mischen: an" else "Mischen: aus") }
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp), ls) {
            itemsIndexed(items) { i, m ->
                var menu by remember { mutableStateOf(false) }
                val cur = i == ui.index
                Row(
                    Modifier.fillMaxWidth().clickable { p.seekTo(i, 0L); p.play() }
                        .background(if (cur) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f) else Color.Transparent)
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Cover(m.mediaId, Modifier.size(44.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(m.mediaMetadata.title?.toString() ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = if (cur) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            fontWeight = if (cur) FontWeight.Bold else FontWeight.Normal)
                        Text(m.mediaMetadata.artist?.toString() ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "Mehr") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Nach oben") }, { menu = false; if (i > 0) p.moveMediaItem(i, i - 1) })
                            DropdownMenuItem({ Text("Nach unten") }, { menu = false; if (i < items.size - 1) p.moveMediaItem(i, i + 1) })
                            DropdownMenuItem({ Text("Als Nächstes spielen") }, { menu = false; if (i != ui.index) p.moveMediaItem(i, (ui.index + if (i < ui.index) 0 else 1).coerceAtMost(items.size - 1)) })
                            DropdownMenuItem({ Text("Entfernen") }, { menu = false; p.removeMediaItem(i) })
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ───────────────────────── dialogs ─────────────────────────

@Composable
private fun SleepDialog(onDismiss: () -> Unit) {
    val active = MusicPlayer.sleepAt > 0L || MusicPlayer.sleepAtEnd
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onDismiss) { Text("Schließen") } },
        title = { Text("Einschlaf-Timer") },
        text = {
            Column {
                if (active) {
                    val left = if (MusicPlayer.sleepAtEnd) "Nach diesem Titel"
                    else "Noch ${((MusicPlayer.sleepAt - System.currentTimeMillis()) / 60000 + 1).coerceAtLeast(1)} Min."
                    Text("Aktiv: $left", color = MaterialTheme.colorScheme.primary)
                    TextButton({ MusicPlayer.cancelSleep(); onDismiss() }) { Text("Timer ausschalten") }
                    HorizontalDivider()
                }
                listOf(5, 10, 15, 30, 45, 60, 90).forEach { m ->
                    Text("$m Minuten", Modifier.fillMaxWidth().clickable { MusicPlayer.setSleep(m); onDismiss() }.padding(vertical = 12.dp))
                }
                Text("Nach diesem Titel", Modifier.fillMaxWidth().clickable { MusicPlayer.sleepAfterTrack(); onDismiss() }.padding(vertical = 12.dp))
            }
        },
    )
}

@Composable
private fun SpeedDialog(ui: PlayerUi, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onDismiss) { Text("Fertig") } },
        dismissButton = { TextButton({ ui.p.setPlaybackSpeed(1f) }) { Text("Zurücksetzen") } },
        title = { Text("Geschwindigkeit: %.2fx".format(ui.speed)) },
        text = {
            Column {
                Slider(ui.speed, { ui.p.setPlaybackSpeed((Math.round(it * 20) / 20f).coerceIn(0.5f, 2f)) }, valueRange = 0.5f..2f)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0.75f, 1f, 1.25f, 1.5f, 2f).forEach { v ->
                        FilterChip(abs(ui.speed - v) < 0.01f, { ui.p.setPlaybackSpeed(v) }, { Text("${v}x") })
                    }
                }
            }
        },
    )
}

@Composable
private fun EqDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val e = remember { MusicPlayer.equalizer() }
    if (e == null) {
        AlertDialog(onDismiss, { TextButton(onDismiss) { Text("OK") } }, title = { Text("Equalizer") },
            text = { Text("Der Equalizer ist auf diesem Gerät nicht verfügbar. Starte zuerst die Wiedergabe.") })
        return
    }
    var on by remember { mutableStateOf(e.enabled) }
    val range = e.bandLevelRange
    val lo = range[0].toInt(); val hi = range[1].toInt()
    val nb = e.numberOfBands.toInt()
    val levels = remember { mutableStateListOf<Int>().apply { for (i in 0 until nb) add(e.getBandLevel(i.toShort()).toInt()) } }
    val close = { MusicPlayer.saveEq(ctx); onDismiss() }
    AlertDialog(
        onDismissRequest = close,
        confirmButton = { TextButton(close) { Text("Fertig") } },
        dismissButton = {
            TextButton({ for (i in 0 until nb) { e.setBandLevel(i.toShort(), 0); levels[i] = 0 } }) { Text("Zurücksetzen") }
        },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Equalizer", Modifier.weight(1f))
                Switch(on, { on = it; e.enabled = it })
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val np = e.numberOfPresets.toInt()
                if (np > 0) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (i in 0 until np) AssistChip({
                        e.usePreset(i.toShort())
                        for (b in 0 until nb) levels[b] = e.getBandLevel(b.toShort()).toInt()
                        on = true; e.enabled = true
                    }, { Text(e.getPresetName(i.toShort())) })
                }
                for (b in 0 until nb) {
                    val hz = e.getCenterFreq(b.toShort()) / 1000
                    Text(if (hz >= 1000) "%.1f kHz".format(hz / 1000f) else "$hz Hz", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelMedium)
                    Slider(
                        levels[b].toFloat(), { v -> levels[b] = v.toInt(); e.setBandLevel(b.toShort(), v.toInt().toShort()) },
                        valueRange = lo.toFloat()..hi.toFloat(), enabled = on,
                    )
                }
            }
        },
    )
}

@Composable
fun PlaylistPickerDialog(paths: List<String>, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var lists by remember { mutableStateOf(MusicStore.playlists(ctx)) }
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onDismiss) { Text("Abbrechen") } },
        title = { Text("Zur Playlist hinzufügen") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (creating) {
                    OutlinedTextField(name, { name = it }, label = { Text("Name der Playlist") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = {
                            if (name.isNotBlank()) { MusicStore.addToPlaylist(ctx, name.trim(), paths); toast(ctx, "Hinzugefügt"); onDismiss() }
                        }))
                    TextButton({
                        if (name.isNotBlank()) { MusicStore.addToPlaylist(ctx, name.trim(), paths); toast(ctx, "Hinzugefügt"); onDismiss() }
                    }) { Text("Erstellen und hinzufügen") }
                } else {
                    Row(Modifier.fillMaxWidth().clickable { creating = true }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Add, null); Spacer(Modifier.width(12.dp)); Text("Neue Playlist …")
                    }
                    lists.keys.forEach { n ->
                        Row(Modifier.fillMaxWidth().clickable { MusicStore.addToPlaylist(ctx, n, paths); toast(ctx, "Hinzugefügt"); onDismiss() }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.QueueMusic, null); Spacer(Modifier.width(12.dp))
                            Text(n, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${lists[n]?.size ?: 0}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
    )
}

// ───────────────────────── Now Playing ─────────────────────────

@Composable
fun NowPlayingScreen(state: AppState) {
    val ctx = LocalContext.current
    val ui = rememberPlayerUi()
    val p = ui.p
    val scope = rememberCoroutineScope()
    val tint = rememberTint(ui.mediaId)
    AskNotifPermission()
    var dialog by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    val pos by rememberPosition(ui)
    var seekFrac by remember { mutableStateOf<Float?>(null) }
    val rev = MusicStore.rev
    val fav = remember(rev, ui.mediaId) { ui.mediaId?.let { it in MusicStore.favorites(ctx) } ?: false }
    val dur = pos.second
    val frac = seekFrac ?: if (dur > 0) (pos.first.toFloat() / dur).coerceIn(0f, 1f) else 0f
    val sleepOn = MusicPlayer.sleepAt > 0L || MusicPlayer.sleepAtEnd
    val onBg = MaterialTheme.colorScheme.onBackground

    // the sleep timer label counts down, so refresh it while the dialog is not open
    BackHandler { state.pop() }

    if (ui.count == 0) {
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text("Keine Wiedergabe", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(12.dp))
            Button({ state.pop(); state.stack.add(Screen.Music) }) { Text("Musik öffnen") }
        }
        return
    }

    val art: @Composable () -> Unit = {
        val off = remember { Animatable(0f) }
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val side = minOf(maxWidth, maxHeight)
            Box(
                Modifier.size(side)
                    .graphicsLayer {
                        translationX = off.value
                        rotationZ = off.value / 80f
                        alpha = 1f - (abs(off.value) / size.width * 0.8f).coerceIn(0f, 0.8f)
                    }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragEnd = {
                                val d = off.value
                                scope.launch {
                                    if (abs(d) > 140f) { if (d < 0) p.seekToNextMediaItem() else p.seekToPreviousMediaItem() }
                                    off.animateTo(0f, spring())
                                }
                            },
                            onDragCancel = { scope.launch { off.animateTo(0f, spring()) } },
                            onHorizontalDrag = { c, dx -> c.consume(); scope.launch { off.snapTo(off.value + dx) } },
                        )
                    },
            ) {
                Crossfade(ui.mediaId, Modifier.fillMaxSize(), tween(400), label = "art") { id ->
                    Cover(id, Modifier.fillMaxSize(), RoundedCornerShape(32.dp), 72.dp)
                }
            }
        }
    }

    val controls: @Composable ColumnScope.() -> Unit = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(ui.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(ui.artist, style = MaterialTheme.typography.titleMedium, color = onBg.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton({ ui.mediaId?.let { MusicStore.toggleFav(ctx, it) } }) {
                Icon(if (fav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, "Favorit", tint = if (fav) tint.accent else onBg, modifier = Modifier.size(28.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        WavySeek(
            frac, ui.playing, tint.accent, onBg.copy(alpha = 0.18f),
            onChange = { if (it >= 0f) seekFrac = it },
            onCommit = { f ->
                val target = if (f >= 0f) f else seekFrac
                if (target != null && dur > 0) p.seekTo((target * dur).toLong())
                seekFrac = null
            },
        )
        Row(Modifier.fillMaxWidth()) {
            Text(fmtMs(((seekFrac ?: 0f).let { if (seekFrac != null) (it * dur).toLong() else pos.first })), style = MaterialTheme.typography.labelMedium, color = onBg.copy(alpha = 0.7f))
            Spacer(Modifier.weight(1f))
            Text(fmtMs(dur), style = MaterialTheme.typography.labelMedium, color = onBg.copy(alpha = 0.7f))
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            IconButton({ p.shuffleModeEnabled = !p.shuffleModeEnabled }) {
                Icon(Icons.Filled.Shuffle, "Zufall", tint = if (ui.shuffle) tint.accent else onBg.copy(alpha = 0.6f))
            }
            Box(
                Modifier.size(64.dp, 56.dp).clip(RoundedCornerShape(28.dp)).background(tint.container).clickable { p.seekToPrevious() },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.SkipPrevious, "Zurück", Modifier.size(30.dp), tint = onBg) }
            val corner by animateDpAsState(if (ui.playing) 36.dp else 20.dp, tween(300), label = "corner")
            Box(
                Modifier.size(92.dp, 72.dp).clip(RoundedCornerShape(corner)).background(tint.accent).clickable { ui.toggle() },
                contentAlignment = Alignment.Center,
            ) { Icon(if (ui.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Wiedergabe", Modifier.size(38.dp), tint = tint.onAccent) }
            Box(
                Modifier.size(64.dp, 56.dp).clip(RoundedCornerShape(28.dp)).background(tint.container).clickable { p.seekToNextMediaItem() },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.SkipNext, "Weiter", Modifier.size(30.dp), tint = onBg) }
            IconButton({ ui.cycleRepeat() }) {
                Icon(
                    if (ui.repeat == Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat, "Wiederholen",
                    tint = if (ui.repeat != Player.REPEAT_MODE_OFF) tint.accent else onBg.copy(alpha = 0.6f),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(tint.container.copy(alpha = 0.6f)).padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            IconButton({ dialog = "lyrics" }) { Icon(Icons.Filled.Notes, "Songtext", tint = onBg) }
            IconButton({ dialog = "sleep" }) { Icon(Icons.Filled.Bedtime, "Einschlaf-Timer", tint = if (sleepOn) tint.accent else onBg) }
            IconButton({ dialog = "eq" }) { Icon(Icons.Filled.Equalizer, "Equalizer", tint = onBg) }
            IconButton({ dialog = "queue" }) { Icon(Icons.Filled.QueueMusic, "Warteschlange", tint = onBg) }
        }
        Spacer(Modifier.height(12.dp))
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(tint.bg, MaterialTheme.colorScheme.background)))
            .statusBarsPadding().navigationBarsPadding(),
    ) {
        val wide = maxWidth > maxHeight
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ state.pop() }) { Icon(Icons.Filled.KeyboardArrowDown, "Schließen", Modifier.size(32.dp)) }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Wiedergabe", style = MaterialTheme.typography.labelLarge, color = onBg.copy(alpha = 0.7f))
                    if (ui.album.isNotEmpty()) Text(ui.album, style = MaterialTheme.typography.bodySmall, color = onBg.copy(alpha = 0.7f), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
                Box {
                    IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "Mehr") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Geschwindigkeit (%.2fx)".format(ui.speed)) }, { menu = false; dialog = "speed" },
                            leadingIcon = { Icon(Icons.Filled.Speed, null) })
                        DropdownMenuItem({ Text("Zur Playlist hinzufügen") }, { menu = false; dialog = "addlist" },
                            leadingIcon = { Icon(Icons.Filled.PlaylistAdd, null) })
                        DropdownMenuItem({ Text("Musikbibliothek") }, { menu = false; state.stack.add(Screen.Music) },
                            leadingIcon = { Icon(Icons.Filled.MusicNote, null) })
                        DropdownMenuItem({ Text("Wiedergabe beenden") }, {
                            menu = false; p.stop(); p.clearMediaItems(); state.pop()
                        }, leadingIcon = { Icon(Icons.Filled.Close, null) })
                    }
                }
            }
            if (wide) {
                Row(Modifier.weight(1f).padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Box(Modifier.weight(1f).fillMaxHeight().padding(vertical = 8.dp)) { art() }
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Center) { controls() }
                }
            } else {
                Column(Modifier.weight(1f).padding(horizontal = 24.dp)) {
                    Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp)) { art() }
                    controls()
                }
            }
        }
    }

    when (dialog) {
        "queue" -> QueueSheet(ui) { dialog = "" }
        "lyrics" -> LyricsSheet(ui) { dialog = "" }
        "sleep" -> SleepDialog { dialog = "" }
        "speed" -> SpeedDialog(ui) { dialog = "" }
        "eq" -> EqDialog { dialog = "" }
        "addlist" -> ui.mediaId?.let { id -> PlaylistPickerDialog(listOf(id)) { dialog = "" } }
    }
}

// ───────────────────────── library ─────────────────────────

class MusicDetail(val title: String, val subtitle: String, val playlist: String? = null, val load: () -> List<Song>)

private fun List<String>.toSongs(): List<Song> = mapNotNull { MusicLib.find(it) }

@Composable
private fun SongRow(
    s: Song, current: Boolean, playing: Boolean, fav: Boolean, playlist: String?,
    onAdd: (List<String>) -> Unit, onClick: () -> Unit,
) {
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Cover(s.path, Modifier.size(52.dp), RoundedCornerShape(14.dp))
            if (current) Box(Modifier.matchParentSize().clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                Icon(if (playing) Icons.Filled.GraphicEq else Icons.Filled.Pause, null, tint = Color.White)
            }
        }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge,
                color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (current) FontWeight.Bold else FontWeight.Normal)
            Text(s.artist + " · " + s.album, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (fav) Icon(Icons.Filled.Favorite, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
        Text(fmtMs(s.durationMs), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box {
            IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "Mehr") }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Als Nächstes spielen") }, { menu = false; MusicPlayer.playNext(ctx, s); toast(ctx, "Als Nächstes") })
                DropdownMenuItem({ Text("Zur Warteschlange") }, { menu = false; MusicPlayer.enqueue(ctx, s); toast(ctx, "Zur Warteschlange hinzugefügt") })
                DropdownMenuItem({ Text("Zur Playlist hinzufügen …") }, { menu = false; onAdd(listOf(s.path)) })
                DropdownMenuItem({ Text(if (fav) "Aus Favoriten entfernen" else "Zu Favoriten") }, { menu = false; MusicStore.toggleFav(ctx, s.path) })
                if (playlist != null) DropdownMenuItem({ Text("Aus Playlist entfernen") }, { menu = false; MusicStore.removeFromPlaylist(ctx, playlist, s.path) })
            }
        }
    }
}

@Composable
private fun SongsList(
    list: List<Song>, ui: PlayerUi, playlist: String?, onAdd: (List<String>) -> Unit,
    header: (@Composable () -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val favs = remember(MusicStore.rev) { MusicStore.favorites(ctx) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        if (header != null) item { header() }
        if (list.isEmpty()) item { Text("Keine Titel", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        itemsIndexed(list) { i, s ->
            SongRow(s, s.path == ui.mediaId, ui.playing, s.path in favs, playlist, onAdd) { MusicPlayer.play(ctx, list, i) }
        }
    }
}

@Composable
private fun PlayHeader(list: List<Song>, extra: (@Composable () -> Unit)? = null) {
    val ctx = LocalContext.current
    Column {
        extra?.invoke()
        if (list.isNotEmpty()) Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ MusicPlayer.play(ctx, list, 0) }) { Icon(Icons.Filled.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Abspielen") }
            FilledTonalButton({ MusicPlayer.play(ctx, list, Random.nextInt(list.size), true) }) { Icon(Icons.Filled.Shuffle, null); Spacer(Modifier.width(6.dp)); Text("Mischen") }
        }
    }
}

@Composable
private fun SongCards(title: String, list: List<Song>) {
    val ctx = LocalContext.current
    if (list.isEmpty()) return
    Text(title, Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        itemsIndexed(list) { i, s ->
            Column(Modifier.width(140.dp).clip(RoundedCornerShape(16.dp)).clickable { MusicPlayer.play(ctx, list, i) }) {
                Cover(s.path, Modifier.size(140.dp), RoundedCornerShape(20.dp), 40.dp)
                Text(s.title, Modifier.padding(top = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                Text(s.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Lets a floating bar be pushed down to get rid of it. */
@Composable
fun SwipeDownDismiss(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val off = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Box(
        Modifier.graphicsLayer { translationY = off.value; alpha = 1f - (off.value / 260f).coerceIn(0f, 1f) }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        scope.launch {
                            if (off.value > 80f) { off.animateTo(500f, tween(140)); onDismiss(); off.snapTo(0f) }
                            else off.animateTo(0f, spring())
                        }
                    },
                    onDragCancel = { scope.launch { off.animateTo(0f, spring()) } },
                    onVerticalDrag = { c, dy -> c.consume(); scope.launch { off.snapTo((off.value + dy).coerceAtLeast(0f)) } },
                )
            },
    ) { content() }
}

@Composable
fun MiniPlayer(ui: PlayerUi, onOpen: () -> Unit) {
    val tint = rememberTint(ui.mediaId)
    val pos by rememberPosition(ui)
    val frac = if (pos.second > 0) (pos.first.toFloat() / pos.second).coerceIn(0f, 1f) else 0f
    Surface(
        onClick = onOpen, shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Column {
            Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(ui.mediaId, Modifier.size(44.dp), RoundedCornerShape(12.dp))
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(ui.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                    Text(ui.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
                Box(Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary).clickable { ui.toggle() }, contentAlignment = Alignment.Center) {
                    Icon(if (ui.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Wiedergabe", tint = MaterialTheme.colorScheme.onPrimary)
                }
                IconButton({ ui.p.seekToNextMediaItem() }) { Icon(Icons.Filled.SkipNext, "Weiter") }
            }
            LinearProgressIndicator({ frac }, Modifier.fillMaxWidth().height(3.dp), color = MaterialTheme.colorScheme.primary, trackColor = Color.Transparent)
        }
    }
}

@Composable
private fun PlCard(icon: androidx.compose.ui.graphics.vector.ImageVector, name: String, sub: String, onClick: () -> Unit) {
    Column(Modifier.width(120.dp).clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick)) {
        Box(Modifier.size(120.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Text(name, Modifier.padding(top = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
        if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun MusicScreen(state: AppState) {
    val ctx = LocalContext.current
    val ui = rememberPlayerUi()
    val scope = rememberCoroutineScope()
    AskNotifPermission()
    LaunchedEffect(Unit) { MusicLib.ensureLoaded(ctx) }
    val songs = MusicLib.songs
    val rev = MusicStore.rev
    var tab by remember { mutableIntStateOf(0) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var detail by remember { mutableStateOf<MusicDetail?>(null) }
    var pick by remember { mutableStateOf<List<String>?>(null) }
    var newList by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }

    BackHandler(detail != null || searching) {
        if (searching) { searching = false; query = "" } else detail = null
    }

    val all = songs.orEmpty()
    val filtered = remember(all, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) all else all.filter { it.title.lowercase().contains(q) || it.artist.lowercase().contains(q) || it.album.lowercase().contains(q) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    if (searching) {
                        val fr = remember { androidx.compose.ui.focus.FocusRequester() }
                        TextField(query, { query = it }, Modifier.fillMaxWidth().focusRequester(fr), singleLine = true,
                            placeholder = { Text("Titel, Interpret, Album …") },
                            colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
                        LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
                    } else Text(detail?.title ?: "Musik", maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    IconButton({
                        if (searching) { searching = false; query = "" } else if (detail != null) detail = null else state.pop()
                    }) { Icon(Icons.Filled.ArrowBack, "Zurück") }
                },
                actions = {
                    if (!searching) IconButton({ searching = true }) { Icon(Icons.Filled.Search, "Suchen") }
                    if (detail?.playlist != null && !searching) IconButton({ confirmDelete = true }) { Icon(Icons.Filled.Delete, "Playlist löschen") }
                    if (detail == null && !searching) Box {
                        IconButton({ moreMenu = true }) { Icon(Icons.Filled.MoreVert, "Mehr") }
                        DropdownMenu(moreMenu, { moreMenu = false }) {
                            DropdownMenuItem({ Text("Ordner") }, { moreMenu = false; tab = 5 }, leadingIcon = { Icon(Icons.Filled.Folder, null) })
                            if (!ExternalMedia.enabled(ctx)) DropdownMenuItem({ Text("Medien anderer Apps anzeigen …") }, {
                                moreMenu = false
                                runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            }, leadingIcon = { Icon(Icons.Filled.MusicNote, null) })
                            DropdownMenuItem({ Text("Neue Playlist") }, { moreMenu = false; newList = true }, leadingIcon = { Icon(Icons.Filled.Add, null) })
                            DropdownMenuItem({ Text("Bibliothek neu laden") }, {
                                moreMenu = false
                                scope.launch { MusicLib.ensureLoaded(ctx, force = true); toast(ctx, "Bibliothek aktualisiert") }
                            }, leadingIcon = { Icon(Icons.Filled.Refresh, null) })
                        }
                    }
                },
            )
        },
        bottomBar = {
            Column {
                Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when {
                songs == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                searching -> SongsList(filtered, ui, null, { pick = it })
                detail != null -> {
                    val d = detail!!
                    val ds = remember(d, rev, songs) { d.load() }
                    SongsList(ds, ui, d.playlist, { pick = it }, header = {
                        PlayHeader(ds) {
                            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Cover(ds.firstOrNull()?.path, Modifier.size(96.dp), RoundedCornerShape(24.dp), 36.dp)
                                Column(Modifier.padding(start = 16.dp)) {
                                    Text(d.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(d.subtitle + (if (d.subtitle.isNotEmpty()) " · " else "") + "${ds.size} Titel · ${fmtMs(ds.sumOf { it.durationMs })}",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    })
                }
                all.isEmpty() -> Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(Icons.Filled.MusicNote, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    Text("Keine Musik gefunden", style = MaterialTheme.typography.titleMedium)
                    Text("Titel unter 15 Sekunden werden ignoriert. Neu hinzugefügte Dateien erscheinen nach dem Medien-Scan des Systems.",
                        Modifier.padding(top = 8.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button({ scope.launch { MusicLib.ensureLoaded(ctx, force = true) } }, Modifier.padding(top = 16.dp)) { Text("Neu laden") }
                }
                else -> Column(Modifier.fillMaxSize()) {
                    TabRow(tab.coerceIn(0, 3), containerColor = Color.Transparent, divider = {}) {
                        listOf("Start", "Titel", "Alben", "Interpreten").forEachIndexed { i, n ->
                            Tab(tab == i, { tab = i }, text = { Text(n) })
                        }
                    }
                    when (tab) {
                        0 -> {
                            val byPath = remember(all) { all.associateBy { it.path } }
                            val recents = remember(rev, all) { MusicStore.recents(ctx).mapNotNull { byPath[it] }.take(20) }
                            val most = remember(rev, all) {
                                MusicStore.playCounts(ctx).entries.sortedByDescending { it.value }.mapNotNull { byPath[it.key] }.take(20)
                            }
                            val favs = remember(rev, all) { MusicStore.favorites(ctx).mapNotNull { byPath[it] } }
                            val newest = remember(all) { all.sortedByDescending { it.added }.take(20) }
                            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                                item {
                                    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button({ MusicPlayer.play(ctx, all, Random.nextInt(all.size), true) }) {
                                            Icon(Icons.Filled.Shuffle, null); Spacer(Modifier.width(8.dp)); Text("Alles mischen")
                                        }
                                        if (favs.isNotEmpty()) FilledTonalButton({ MusicPlayer.play(ctx, favs, Random.nextInt(favs.size), true) }) {
                                            Icon(Icons.Filled.Favorite, null); Spacer(Modifier.width(8.dp)); Text("Favoriten")
                                        }
                                    }
                                }
                                item {
                                    val lists = MusicStore.playlists(ctx)
                                    Text("Playlists", Modifier.padding(start = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        item { PlCard(Icons.Filled.Favorite, "Favoriten", "${favs.size} Titel") {
                                            detail = MusicDetail("Favoriten", "") { MusicStore.favorites(ctx).toList().toSongs().sortedBy { it.title.lowercase() } }
                                        } }
                                        item { PlCard(Icons.Filled.History, "Zuletzt gehört", "") {
                                            detail = MusicDetail("Zuletzt gehört", "") { MusicStore.recents(ctx).toSongs() }
                                        } }
                                        item { PlCard(Icons.Filled.TrendingUp, "Meistgespielt", "") {
                                            detail = MusicDetail("Meistgespielt", "") {
                                                MusicStore.playCounts(ctx).entries.sortedByDescending { it.value }.map { it.key }.toSongs().take(100)
                                            }
                                        } }
                                        items(lists.keys.toList()) { n ->
                                            PlCard(Icons.Filled.QueueMusic, n, "${lists[n]?.size ?: 0} Titel") {
                                                detail = MusicDetail(n, "Playlist", playlist = n) { (MusicStore.playlists(ctx)[n] ?: emptyList()).toSongs() }
                                            }
                                        }
                                        item { PlCard(Icons.Filled.Add, "Neue Playlist", "") { newList = true } }
                                    }
                                }
                                item { SongCards("Zuletzt gehört", recents) }
                                item { SongCards("Meistgespielt", most) }
                                item { SongCards("Favoriten", favs) }
                                item { SongCards("Neu hinzugefügt", newest) }
                                item { Text("${all.size} Titel auf dem Gerät", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                        1 -> SongsList(all, ui, null, { pick = it }, header = { PlayHeader(all) })
                        2 -> {
                            val albums = remember(all) { all.groupBy { it.album }.entries.sortedBy { it.key.lowercase() } }
                            LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(albums) { (name, list) ->
                                    val artists = list.map { it.artist }.distinct()
                                    val artist = if (artists.size == 1) artists[0] else "Verschiedene Interpreten"
                                    Column(Modifier.clip(RoundedCornerShape(16.dp)).clickable {
                                        detail = MusicDetail(name, artist) { all.filter { it.album == name }.sortedWith(compareBy({ it.track }, { it.title.lowercase() })) }
                                    }) {
                                        Cover(list.first().path, Modifier.fillMaxWidth().aspectRatio(1f), RoundedCornerShape(20.dp), 40.dp)
                                        Text(name, Modifier.padding(top = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                                        Text(artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                        3 -> {
                            val artists = remember(all) { all.groupBy { it.artist }.entries.sortedBy { it.key.lowercase() } }
                            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                                items(artists) { (name, list) ->
                                    Row(Modifier.fillMaxWidth().clickable {
                                        detail = MusicDetail(name, "") { all.filter { it.artist == name } }
                                    }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Cover(list.first().path, Modifier.size(52.dp), CircleShape)
                                        Column(Modifier.padding(start = 14.dp)) {
                                            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                                            Text("${list.size} Titel · ${list.map { it.album }.distinct().size} Alben", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                        else -> {
                            val folders = remember(all) { all.groupBy { File(it.path).parent ?: "" }.entries.sortedBy { it.key.lowercase() } }
                            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                                items(folders) { (dir, list) ->
                                    Row(Modifier.fillMaxWidth().clickable {
                                        detail = MusicDetail(File(dir).name, "") { all.filter { File(it.path).parent == dir }.sortedBy { File(it.path).name.lowercase() } }
                                    }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
                                            Icon(Icons.Filled.Folder, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                                        }
                                        Column(Modifier.padding(start = 14.dp)) {
                                            Text(File(dir).name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                                            Text("${list.size} Titel · $dir", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    pick?.let { PlaylistPickerDialog(it) { pick = null } }
    if (newList) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { newList = false },
            confirmButton = {
                TextButton({
                    if (name.isNotBlank()) { MusicStore.addToPlaylist(ctx, name.trim(), emptyList()); newList = false }
                }) { Text("Erstellen") }
            },
            dismissButton = { TextButton({ newList = false }) { Text("Abbrechen") } },
            title = { Text("Neue Playlist") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") }) },
        )
    }
    if (confirmDelete) {
        val pl = detail?.playlist
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            confirmButton = {
                TextButton({ if (pl != null) MusicStore.deletePlaylist(ctx, pl); confirmDelete = false; detail = null }) { Text("Löschen") }
            },
            dismissButton = { TextButton({ confirmDelete = false }) { Text("Abbrechen") } },
            title = { Text("Playlist löschen?") },
            text = { Text("\"${pl ?: ""}\" wird gelöscht. Die Musikdateien bleiben erhalten.") },
        )
    }
}
