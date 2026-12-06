package com.teest.filebrowser.music

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Player
import java.io.File

/** Media notification, lock-screen controls and Bluetooth buttons, driven from the app's foreground service. */
object MusicNotif {
    private const val CHANNEL = "music"
    private const val NOTIF_ID = 4711
    private val main = Handler(Looper.getMainLooper())
    private var service: Service? = null
    private var session: MediaSession? = null
    private var listener: Player.Listener? = null
    @Volatile var art: Bitmap? = null
        private set
    private var artPath: String? = null

    fun onCommand(svc: Service, intent: Intent?): Int {
        service = svc
        val p = MusicPlayer.get(svc)
        when (intent?.action) {
            "toggle" -> if (p.playWhenReady) p.pause() else p.play()
            "next" -> p.seekToNextMediaItem()
            "prev" -> p.seekToPreviousMediaItem()
            "stop" -> { MusicPlayer.stopAll(); return Service.START_NOT_STICKY }
        }
        if (session == null) {
            val s = MediaSession(svc, "FileBrowserMusic")
            s.setCallback(object : MediaSession.Callback() {
                override fun onPlay() { p.play() }
                override fun onPause() { p.pause() }
                override fun onSkipToNext() { p.seekToNextMediaItem() }
                override fun onSkipToPrevious() { p.seekToPreviousMediaItem() }
                override fun onSeekTo(pos: Long) { p.seekTo(pos) }
                override fun onStop() { MusicPlayer.stopAll() }
            })
            s.isActive = true
            session = s
            val l = object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) { update() }
            }
            listener = l
            p.addListener(l)
        }
        update()
        return Service.START_NOT_STICKY
    }

    private fun pi(svc: Service, cmd: String): PendingIntent = PendingIntent.getService(
        svc, cmd.hashCode(), Intent(PluginRuntime.host.serviceIntent()).setAction(cmd),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun action(svc: Service, res: Int, label: String, cmd: String) =
        Notification.Action.Builder(Icon.createWithResource("android", res), label, pi(svc, cmd)).build()

    private fun loadArt(path: String) {
        if (path == artPath) return
        artPath = path; art = null
        Thread {
            val b = runCatching {
                val bytes = loadAudioCoverBytes(File(path)) ?: return@runCatching null
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                var s = 1
                while (maxOf(o.outWidth, o.outHeight) / s > 768) s *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = s })
            }.getOrNull()
            main.post { if (artPath == path) { art = b; update() } }
        }.start()
    }

    private fun update() {
        val svc = service ?: return
        val s = session ?: return
        val p = MusicPlayer.get(svc)
        val item = p.currentMediaItem
        if (item == null || p.mediaItemCount == 0) { shutdown(); return }
        val title = item.mediaMetadata.title?.toString() ?: ""
        val artist = item.mediaMetadata.artist?.toString() ?: ""
        val album = item.mediaMetadata.albumTitle?.toString() ?: ""
        loadArt(item.mediaId)
        val playing = p.playWhenReady && p.playbackState != Player.STATE_ENDED
        val dur = p.duration.let { if (it < 0) 0L else it }
        s.setMetadata(
            android.media.MediaMetadata.Builder()
                .putString(android.media.MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(android.media.MediaMetadata.METADATA_KEY_ARTIST, artist)
                .putString(android.media.MediaMetadata.METADATA_KEY_ALBUM, album)
                .putLong(android.media.MediaMetadata.METADATA_KEY_DURATION, dur)
                .putBitmap(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART, art)
                .build(),
        )
        s.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_STOP,
                )
                .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, p.currentPosition, if (playing) 1f else 0f)
                .build(),
        )
        val nm = svc.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Musikwiedergabe", NotificationManager.IMPORTANCE_LOW))
        val open = svc.packageManager.getLaunchIntentForPackage(svc.packageName)?.apply {
            putExtra("openPlugin", "music"); addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val n = Notification.Builder(svc, CHANNEL)
            .setSmallIcon(Icon.createWithResource("android", android.R.drawable.ic_media_play))
            .setContentTitle(title).setContentText(artist)
            .setLargeIcon(art)
            .setOngoing(playing).setOnlyAlertOnce(true).setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(open?.let { PendingIntent.getActivity(svc, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) })
            .addAction(action(svc, android.R.drawable.ic_media_previous, "Zurück", "prev"))
            .addAction(
                if (playing) action(svc, android.R.drawable.ic_media_pause, "Pause", "toggle")
                else action(svc, android.R.drawable.ic_media_play, "Wiedergabe", "toggle"),
            )
            .addAction(action(svc, android.R.drawable.ic_media_next, "Weiter", "next"))
            .setStyle(Notification.MediaStyle().setMediaSession(s.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
        if (Build.VERSION.SDK_INT >= 29) svc.startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else svc.startForeground(NOTIF_ID, n)
    }

    fun shutdown() {
        listener?.let { l -> runCatching { MusicPlayer.get(PluginRuntime.app).removeListener(l) } }
        listener = null
        runCatching { session?.release() }
        session = null
        val svc = service
        service = null
        if (svc != null) {
            @Suppress("DEPRECATION") svc.stopForeground(true)
            svc.stopSelf()
        }
        art = null; artPath = null
    }

    fun onServiceDestroyed() {
        listener?.let { l -> runCatching { MusicPlayer.get(PluginRuntime.app).removeListener(l) } }
        listener = null
        runCatching { session?.release() }
        session = null; service = null
    }
}
