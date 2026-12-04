package com.teest.filebrowser

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.naman14.androidlame.AndroidLame
import com.naman14.androidlame.LameBuilder
import java.io.File
import java.nio.ByteOrder

/** Decodes the first audio track of [src] (video or audio file) with MediaCodec and encodes it as MP3 with LAME. */
fun audioToMp3(ctx: Context, src: File, out: File, kbit: Int): List<File> {
    val ex = MediaExtractor()
    ex.setDataSource(src.path)
    var track = -1
    var fmt: MediaFormat? = null
    for (i in 0 until ex.trackCount) {
        val f = ex.getTrackFormat(i)
        if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { track = i; fmt = f; break }
    }
    if (track < 0 || fmt == null) { ex.release(); return emptyList() }
    ex.selectTrack(track)
    val mime = fmt.getString(MediaFormat.KEY_MIME)!!
    val dec = MediaCodec.createDecoderByType(mime)
    dec.configure(fmt, null, null, 0)
    dec.start()

    val target = uniqueFile(out, src.nameWithoutExtension + ".mp3")
    var lame: AndroidLame? = null
    var channels = 2
    val info = MediaCodec.BufferInfo()
    var inputDone = false; var outputDone = false
    var ok = false
    try {
        target.outputStream().buffered(1 shl 16).use { os ->
            var mp3buf = ByteArray(0)
            fun ensureEncoder(f: MediaFormat) {
                if (lame != null) return
                val rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
                lame = LameBuilder()
                    .setInSampleRate(rate).setOutSampleRate(rate)
                    .setOutChannels(channels).setOutBitrate(kbit)
                    .setMode(if (channels == 1) LameBuilder.Mode.MONO else LameBuilder.Mode.STEREO)
                    .setQuality(2)
                    .build()
            }
            ensureEncoder(dec.outputFormat.takeIf { it.containsKey(MediaFormat.KEY_SAMPLE_RATE) } ?: fmt)
            while (!outputDone) {
                if (!inputDone) {
                    val ii = dec.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val buf = dec.getInputBuffer(ii)!!
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0) { dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                        else { dec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val oi = dec.dequeueOutputBuffer(info, 10_000)
                if (oi >= 0) {
                    if (info.size > 0) {
                        val ob = dec.getOutputBuffer(oi)!!.order(ByteOrder.LITTLE_ENDIAN)
                        ob.position(info.offset); ob.limit(info.offset + info.size)
                        val shorts = ShortArray(info.size / 2)
                        ob.asShortBuffer().get(shorts)
                        val l = lame!!
                        val frames = shorts.size / channels
                        val need = (frames * 1.25 + 7200).toInt()
                        if (mp3buf.size < need) mp3buf = ByteArray(need)
                        val bytes = if (channels == 2) l.encodeBufferInterLeaved(shorts, frames, mp3buf)
                                    else l.encodeBuffer(shorts, shorts, frames, mp3buf)
                        if (bytes > 0) os.write(mp3buf, 0, bytes)
                    }
                    dec.releaseOutputBuffer(oi, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    // the real PCM format may differ from the container (e.g. HE-AAC)
                    if (lame == null) ensureEncoder(dec.outputFormat)
                }
            }
            lame?.let { l ->
                if (mp3buf.size < 7200) mp3buf = ByteArray(7200)
                val rest = l.flush(mp3buf)
                if (rest > 0) os.write(mp3buf, 0, rest)
                l.close()
            }
            ok = true
        }
    } finally {
        runCatching { dec.stop() }; runCatching { dec.release() }; ex.release()
        if (!ok) target.delete()
    }
    return if (ok) listOf(target) else emptyList()
}
