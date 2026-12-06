package com.teest.filebrowser

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat

/** Only needed so that Android lets us read the active media sessions of other apps (no notifications are read). */
class MediaListener : NotificationListenerService()

/** Media that plays in other apps (Spotify, YouTube, …), mirrored from the system media sessions. */
object ExternalMedia {
    var title by mutableStateOf("")
    var artist by mutableStateOf("")
    var art by mutableStateOf<Bitmap?>(null)
    var playing by mutableStateOf(false)
    var active by mutableStateOf(false)
    private var dismissed = false
    private var ctrl: MediaController? = null
    private var started = false

    fun enabled(ctx: Context) = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

    private val cb = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) { refresh() }
        override fun onMetadataChanged(metadata: MediaMetadata?) { refresh() }
    }

    fun start(ctx: Context) {
        val app = ctx.applicationContext
        if (started || !enabled(app)) return
        runCatching {
            val msm = app.getSystemService(MediaSessionManager::class.java)
            val cn = ComponentName(app, MediaListener::class.java)
            msm.addOnActiveSessionsChangedListener({ l -> pick(app, l.orEmpty()) }, cn, Handler(Looper.getMainLooper()))
            pick(app, msm.getActiveSessions(cn))
            started = true
        }
    }

    private fun pick(ctx: Context, list: List<MediaController>) {
        val l = list.filter { it.packageName != ctx.packageName && it.metadata != null }
        val c = l.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: l.firstOrNull()
        if (c?.sessionToken != ctrl?.sessionToken) {
            ctrl?.unregisterCallback(cb)
            ctrl = c
            c?.registerCallback(cb, Handler(Looper.getMainLooper()))
        }
        refresh()
    }

    private fun refresh() {
        val c = ctrl
        if (c == null) { active = false; playing = false; return }
        val m = c.metadata
        val st = c.playbackState?.state
        title = m?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
        artist = m?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: ""
        art = m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        playing = st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING
        if (playing) dismissed = false
        active = !dismissed && title.isNotEmpty() && st != null && st != PlaybackState.STATE_STOPPED && st != PlaybackState.STATE_NONE
    }

    fun dismiss() { dismissed = true; active = false; ctrl?.transportControls?.pause() }

    fun toggle() { ctrl?.transportControls?.let { if (playing) it.pause() else it.play() } }
    fun next() { ctrl?.transportControls?.skipToNext() }
    fun prev() { ctrl?.transportControls?.skipToPrevious() }
    fun open() { runCatching { ctrl?.sessionActivity?.send() } }
}

@Composable
fun ExternalMiniPlayer() = MiniBar(
    ExternalMedia.title, ExternalMedia.artist, ExternalMedia.art, ExternalMedia.playing,
    { ExternalMedia.open() }, { ExternalMedia.prev() }, { ExternalMedia.toggle() }, { ExternalMedia.next() },
)

@Composable
fun MiniBar(
    title: String, artist: String, art: Bitmap?, playing: Boolean,
    onOpen: () -> Unit, onPrev: () -> Unit, onToggle: () -> Unit, onNext: () -> Unit,
) {
    Surface(
        onClick = onOpen, shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                if (art != null) Image(art.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else Icon(Icons.Filled.MusicNote, null)
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                Text(artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            }
            IconButton(onPrev) { Icon(Icons.Filled.SkipPrevious, "Zurück") }
            Box(Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary).clickable { onToggle() }, contentAlignment = Alignment.Center) {
                Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Wiedergabe", tint = MaterialTheme.colorScheme.onPrimary)
            }
            IconButton(onNext) { Icon(Icons.Filled.SkipNext, "Weiter") }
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
