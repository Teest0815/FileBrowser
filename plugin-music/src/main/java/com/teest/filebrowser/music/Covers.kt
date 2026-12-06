package com.teest.filebrowser.music

import android.media.MediaMetadataRetriever
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.key.Keyer
import coil.request.Options
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Buffer
import java.io.File

/** Coil data type: the cover picture of an audio file (embedded picture, or cover.jpg / folder.jpg next to it). */
class AudioCover(val file: File)

val COVER_EXT: Set<String> get() = AUDIO_EXT - MIDI_EXT

private val SIBLING_NAMES = listOf("cover", "folder", "front", "album", "albumart")

class AudioCoverKeyer : Keyer<AudioCover> {
    override fun key(data: AudioCover, options: Options): String = "cover:" + data.file.path + ":" + data.file.lastModified()
}

class AudioCoverFetcher(private val data: AudioCover, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult? {
        val bytes = withContext(Dispatchers.IO) { loadAudioCoverBytes(data.file) } ?: return null
        return SourceResult(ImageSource(Buffer().write(bytes), options.context), null, DataSource.DISK)
    }

    class Factory : Fetcher.Factory<AudioCover> {
        override fun create(data: AudioCover, options: Options, imageLoader: ImageLoader): Fetcher = AudioCoverFetcher(data, options)
    }
}

/** Embedded picture of an audio file, or cover.jpg / folder.jpg next to it. */
fun loadAudioCoverBytes(f: File): ByteArray? {
    run {
        val embedded = runCatching {
            val r = MediaMetadataRetriever()
            try { r.setDataSource(f.path); r.embeddedPicture } finally { runCatching { r.release() } }
        }.getOrNull()
        if (embedded != null) return embedded
        val dir = f.parentFile ?: return null
        for (n in SIBLING_NAMES) for (e in listOf("jpg", "jpeg", "png", "webp")) {
            val c = File(dir, "$n.$e")
            if (c.isFile && c.length() < 8 * 1024 * 1024) return runCatching { c.readBytes() }.getOrNull()
        }
        return null
    }
}
