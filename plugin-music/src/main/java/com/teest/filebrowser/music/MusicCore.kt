package com.teest.filebrowser.music

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.audiofx.Equalizer
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.common.util.BitmapLoader
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** One track of the music library. */
class Song(
    val path: String, val title: String, val artist: String, val album: String,
    val albumId: Long, val durationMs: Long, val track: Int, val added: Long,
) {
    val file get() = File(path)
}

private fun clean(s: String?, fallback: String) = s?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: fallback

/** All music of the device, read from the media index (fast, with proper tags). */
suspend fun loadSongs(ctx: Context): List<Song> = withContext(Dispatchers.IO) {
    val out = ArrayList<Song>()
    val proj = arrayOf(
        MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID,
        MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.TRACK, MediaStore.Audio.Media.DATE_ADDED,
    )
    runCatching {
        ctx.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, proj,
            "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} >= 15000", null,
            "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                val path = c.getString(5) ?: continue
                val f = File(path)
                if (!f.exists() || f.extension.lowercase() in MIDI_EXT) continue
                out.add(Song(
                    path, clean(c.getString(0), f.nameWithoutExtension), clean(c.getString(1), "Unbekannter Interpret"),
                    clean(c.getString(2), "Unbekanntes Album"), c.getLong(3), c.getLong(4), c.getInt(6) % 1000, c.getLong(7),
                ))
            }
        }
    }
    out
}

/** Tags of a single file that is not (yet) in the media index. */
fun songFromFile(f: File): Song {
    var title = f.nameWithoutExtension; var artist = "Unbekannter Interpret"; var album = "Unbekanntes Album"; var dur = 0L
    runCatching {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(f.path)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }?.let { title = it }
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }?.let { artist = it }
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.takeIf { it.isNotBlank() }?.let { album = it }
            dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } finally { runCatching { r.release() } }
    }
    return Song(f.path, title, artist, album, 0L, dur, 0, f.lastModified() / 1000)
}

/** The library, kept in memory once loaded. */
object MusicLib {
    var songs by mutableStateOf<List<Song>?>(null)
        private set
    private var byPath: Map<String, Song> = emptyMap()
    private var loading = false

    suspend fun ensureLoaded(ctx: Context, force: Boolean = false) {
        if ((songs != null && !force) || loading) return
        loading = true
        try {
            val l = loadSongs(ctx)
            byPath = l.associateBy { it.path }
            songs = l
        } finally { loading = false }
    }

    fun find(path: String): Song? = byPath[path]
}

/** Favourites, play history and playlists. */
object MusicStore {
    var rev by mutableIntStateOf(0)   // bumped on every change so that screens refresh
        private set
    private fun p(ctx: Context) = ctx.getSharedPreferences("music", Context.MODE_PRIVATE)
    private fun bump() { rev++ }

    fun favorites(ctx: Context): Set<String> = p(ctx).getStringSet("fav", emptySet()) ?: emptySet()
    fun toggleFav(ctx: Context, path: String) {
        val s = favorites(ctx).toMutableSet()
        if (!s.add(path)) s.remove(path)
        p(ctx).edit().putStringSet("fav", s).apply(); bump()
    }

    fun recents(ctx: Context): List<String> = runCatching {
        val a = JSONArray(p(ctx).getString("recent", "[]")); (0 until a.length()).map { a.getString(it) }
    }.getOrDefault(emptyList())

    private fun counts(ctx: Context): JSONObject = runCatching { JSONObject(p(ctx).getString("counts", "{}")) }.getOrDefault(JSONObject())
    fun playCounts(ctx: Context): Map<String, Int> = counts(ctx).let { o -> o.keys().asSequence().associateWith { o.optInt(it) } }

    fun played(ctx: Context, path: String) {
        val r = recents(ctx).toMutableList(); r.remove(path); r.add(0, path)
        val c = counts(ctx); c.put(path, c.optInt(path) + 1)
        p(ctx).edit().putString("recent", JSONArray(r.take(60)).toString()).putString("counts", c.toString()).apply(); bump()
    }

    fun playlists(ctx: Context): Map<String, List<String>> = runCatching {
        val o = JSONObject(p(ctx).getString("lists", "{}"))
        val m = LinkedHashMap<String, List<String>>()
        for (k in o.keys()) { val a = o.getJSONArray(k); m[k] = (0 until a.length()).map { a.getString(it) } }
        m
    }.getOrDefault(LinkedHashMap())

    fun savePlaylists(ctx: Context, m: Map<String, List<String>>) {
        val o = JSONObject(); m.forEach { (k, v) -> o.put(k, JSONArray(v)) }
        p(ctx).edit().putString("lists", o.toString()).apply(); bump()
    }

    fun addToPlaylist(ctx: Context, name: String, paths: List<String>) {
        val m = LinkedHashMap(playlists(ctx))
        val l = (m[name] ?: emptyList()).toMutableList()
        paths.forEach { if (it !in l) l.add(it) }
        m[name] = l; savePlaylists(ctx, m)
    }

    fun removeFromPlaylist(ctx: Context, name: String, path: String) {
        val m = LinkedHashMap(playlists(ctx)); m[name] = (m[name] ?: emptyList()) - path; savePlaylists(ctx, m)
    }

    fun deletePlaylist(ctx: Context, name: String) { val m = LinkedHashMap(playlists(ctx)); m.remove(name); savePlaylists(ctx, m) }
}

/** The one player of the app: the notification / lock screen controls and the in-app screens share it. */
object MusicPlayer {
    private var exo: ExoPlayer? = null
    var started by mutableStateOf(false)
        private set
    private var eq: Equalizer? = null
    private val scope = CoroutineScope(Dispatchers.Main)
    private var sleepJob: Job? = null
    var sleepAt by mutableLongStateOf(0L)   // wall-clock end of the sleep timer, 0 = off
        private set
    var sleepAtEnd by mutableStateOf(false)
        private set

    fun get(ctx: Context): ExoPlayer = exo ?: ExoPlayer.Builder(ctx.applicationContext)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_LOCAL)
        .build().also { p ->
            val app = ctx.applicationContext
            p.addListener(object : Player.Listener {
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    mediaItem?.mediaId?.let { MusicStore.played(app, it) }
                    if (sleepAtEnd && reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) { p.pause(); cancelSleep() }
                }
                override fun onAudioSessionIdChanged(audioSessionId: Int) { setupEq(app, audioSessionId) }
            })
            exo = p
            started = true
            setupEq(app, p.audioSessionId)
        }

    fun stopAll() { exo?.let { it.stop(); it.clearMediaItems() } }

    fun item(s: Song): MediaItem = MediaItem.Builder()
        .setMediaId(s.path)
        .setUri(Uri.fromFile(s.file))
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle(s.title).setArtist(s.artist).setAlbumTitle(s.album)
                .setArtworkUri(Uri.Builder().scheme("audiocover").path(s.path).build()).build(),
        ).build()

    private fun ensureService(ctx: Context) {
        runCatching { ctx.applicationContext.startService(Intent(ctx.applicationContext, MusicService::class.java)) }
    }

    fun play(ctx: Context, songs: List<Song>, index: Int, shuffle: Boolean = false) {
        if (songs.isEmpty()) return
        val p = get(ctx)
        p.setMediaItems(songs.map { item(it) }, index.coerceIn(0, songs.size - 1), 0L)
        p.shuffleModeEnabled = shuffle
        p.prepare(); p.play()
        ensureService(ctx)
    }

    fun playNext(ctx: Context, s: Song) {
        val p = get(ctx)
        if (p.mediaItemCount == 0) { play(ctx, listOf(s), 0); return }
        p.addMediaItem(p.currentMediaItemIndex + 1, item(s))
    }

    fun enqueue(ctx: Context, s: Song) {
        val p = get(ctx)
        if (p.mediaItemCount == 0) { play(ctx, listOf(s), 0); return }
        p.addMediaItem(item(s))
    }

    // ── sleep timer ──
    fun setSleep(minutes: Int) {
        cancelSleep()
        sleepAt = System.currentTimeMillis() + minutes * 60_000L
        sleepJob = scope.launch { delay(minutes * 60_000L); exo?.pause(); sleepAt = 0L }
    }

    fun sleepAfterTrack() { cancelSleep(); sleepAtEnd = true }

    fun cancelSleep() { sleepJob?.cancel(); sleepJob = null; sleepAt = 0L; sleepAtEnd = false }

    // ── equalizer ──
    private fun setupEq(ctx: Context, session: Int) {
        runCatching { eq?.release() }
        eq = null
        if (session == C.AUDIO_SESSION_ID_UNSET || session == 0) return
        runCatching {
            val e = Equalizer(0, session)
            val sp = ctx.getSharedPreferences("music", Context.MODE_PRIVATE)
            val levels = sp.getString("eqLevels", null)?.split(",")?.mapNotNull { it.toShortOrNull() }
            if (levels != null && levels.size == e.numberOfBands.toInt()) levels.forEachIndexed { i, l -> e.setBandLevel(i.toShort(), l) }
            e.enabled = sp.getBoolean("eqOn", false)
            eq = e
        }
    }

    fun equalizer(): Equalizer? = eq

    fun saveEq(ctx: Context) {
        val e = eq ?: return
        runCatching {
            val lv = (0 until e.numberOfBands.toInt()).joinToString(",") { e.getBandLevel(it.toShort()).toString() }
            ctx.getSharedPreferences("music", Context.MODE_PRIVATE).edit().putString("eqLevels", lv).putBoolean("eqOn", e.enabled).apply()
        }
    }
}

/** Loads cover art for the media notification / lock screen. */
class CoverBitmapLoader : BitmapLoader {
    private val exec = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor())
    override fun supportsMimeType(mimeType: String) = true
    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
        exec.submit<Bitmap> { BitmapFactory.decodeByteArray(data, 0, data.size) ?: throw IllegalStateException("no image") }
    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = exec.submit<Bitmap> {
        val bytes = loadAudioCoverBytes(File(uri.path ?: throw IllegalStateException())) ?: throw IllegalStateException("no cover")
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var s = 1
        while (maxOf(o.outWidth, o.outHeight) / s > 768) s *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s }) ?: throw IllegalStateException("no image")
    }
}

class MusicService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MusicActivity::class.java).setAction(ACTION_OPEN_MUSIC).putExtra("now", true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, MusicPlayer.get(this)).setBitmapLoader(CoverBitmapLoader()).setSessionActivity(open).build()
        session?.let { addSession(it) }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        session?.release(); session = null
        super.onDestroy()
    }
}

const val ACTION_OPEN_MUSIC = "com.teest.filebrowser.music.OPEN_NOW"
