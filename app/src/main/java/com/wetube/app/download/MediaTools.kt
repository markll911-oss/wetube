package com.wetube.app.download

import com.wetube.app.data.t
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import de.sciss.jump3r.lowlevel.LameEncoder
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.sound.sampled.AudioFormat

object MediaTools {

    /**
     * Turns a joined HLS stream (.ts or fragmented .mp4) into a normal MP4 that can be seeked,
     * without re-encoding. Uses Media3 (the same engine as the player), which marks every key
     * frame and writes a proper index, so the saved film plays from any point.
     * Falls back to the old remux if Media3 refuses the file.
     */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun toSeekableMp4(context: android.content.Context, input: File, out: File, isCancelled: () -> Boolean = { false }) {
        out.delete()
        val thread = android.os.HandlerThread("wetube-transmux").apply { start() }
        val handler = android.os.Handler(thread.looper)
        val done = java.util.concurrent.CountDownLatch(1)
        var failure: Exception? = null
        var transformer: androidx.media3.transformer.Transformer? = null
        try {
            handler.post {
                try {
                    val t = androidx.media3.transformer.Transformer.Builder(context)
                        .setLooper(thread.looper)
                        .addListener(object : androidx.media3.transformer.Transformer.Listener {
                            override fun onCompleted(
                                composition: androidx.media3.transformer.Composition,
                                exportResult: androidx.media3.transformer.ExportResult,
                            ) { done.countDown() }

                            override fun onError(
                                composition: androidx.media3.transformer.Composition,
                                exportResult: androidx.media3.transformer.ExportResult,
                                exportException: androidx.media3.transformer.ExportException,
                            ) { failure = exportException; done.countDown() }
                        })
                        .build()
                    transformer = t
                    t.start(androidx.media3.common.MediaItem.fromUri(android.net.Uri.fromFile(input)), out.absolutePath)
                } catch (e: Exception) { failure = e; done.countDown() }
            }
            while (!done.await(500, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                if (isCancelled() || Thread.currentThread().isInterrupted) {
                    handler.post { runCatching { transformer?.cancel() } }
                    throw InterruptedException()
                }
            }
        } finally {
            thread.quitSafely()
        }
        if (failure != null || !out.exists() || out.length() == 0L) {
            // Media3 could not do it: use the old way rather than lose the download.
            android.util.Log.w("WeTube", "Media3 transmux failed, using MediaMuxer", failure)
            out.delete()
            remux(input, out)
        }
    }

    /** Combines a video-only file and an audio-only file into one MP4 (no re-encoding). */
    fun mux(video: File, audio: File, out: File) {
        val vEx = MediaExtractor().apply { setDataSource(video.absolutePath) }
        val aEx = MediaExtractor().apply { setDataSource(audio.absolutePath) }
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            val vTrack = selectTrack(vEx, "video/") ?: throw IOException(t("لا يوجد مسار فيديو", "No video track"))
            val aTrack = selectTrack(aEx, "audio/") ?: throw IOException(t("لا يوجد مسار صوت", "No audio track"))
            val vFormat = vEx.getTrackFormat(vTrack)
            val aFormat = aEx.getTrackFormat(aTrack)
            val vOut = muxer.addTrack(vFormat)
            val aOut = muxer.addTrack(aFormat)
            muxer.start()

            val size = maxOf(
                if (vFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) vFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0,
                if (aFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) aFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0,
                4 * 1024 * 1024,
            )
            val buf = ByteBuffer.allocateDirect(size)
            val info = MediaCodec.BufferInfo()
            var vDone = false
            var aDone = false
            while (!vDone || !aDone) {
                // Pause or cancel pressed: stop joining now.
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                // Interleave by timestamp so the result plays smoothly everywhere.
                val useVideo = when {
                    vDone -> false
                    aDone -> true
                    else -> vEx.sampleTime <= aEx.sampleTime
                }
                val ex = if (useVideo) vEx else aEx
                buf.clear()
                val n = ex.readSampleData(buf, 0)
                if (n < 0) {
                    if (useVideo) vDone = true else aDone = true
                    continue
                }
                info.offset = 0
                info.size = n
                info.presentationTimeUs = ex.sampleTime
                info.flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                muxer.writeSampleData(if (useVideo) vOut else aOut, buf, info)
                ex.advance()
            }
            muxer.stop()
        } finally {
            runCatching { muxer.release() }
            vEx.release()
            aEx.release()
        }
    }

    /** Rewrites a file that has both audio and video (e.g. an HLS .ts) into a normal MP4, no re-encoding. */
    fun remux(input: File, out: File) {
        val ex = MediaExtractor().apply { setDataSource(input.absolutePath) }
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            val map = HashMap<Int, Int>()
            var size = 4 * 1024 * 1024
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue
                ex.selectTrack(i)
                map[i] = muxer.addTrack(f)
                if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) size = maxOf(size, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
            }
            if (map.isEmpty()) throw IOException(t("الملف لا يحتوي صوت أو صورة", "The file has no audio or video"))
            muxer.start()
            val buf = ByteBuffer.allocateDirect(size)
            val info = MediaCodec.BufferInfo()
            var firstUs = -1L
            while (true) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                buf.clear()
                val n = ex.readSampleData(buf, 0)
                if (n < 0) break
                val track = map[ex.sampleTrackIndex]
                if (track != null) {
                    if (firstUs < 0) firstUs = ex.sampleTime
                    info.offset = 0; info.size = n
                    info.presentationTimeUs = (ex.sampleTime - firstUs).coerceAtLeast(0)
                    info.flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    muxer.writeSampleData(track, buf, info)
                }
                ex.advance()
            }
            muxer.stop()
        } finally {
            runCatching { muxer.release() }
            ex.release()
        }
    }

    private fun selectTrack(ex: MediaExtractor, prefix: String): Int? {
        for (i in 0 until ex.trackCount) {
            val mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(prefix)) { ex.selectTrack(i); return i }
        }
        return null
    }

    /**
     * Decodes any audio file Android can read (M4A/AAC, WebM/Opus...) and encodes it to MP3
     * with the bundled LAME encoder. [onProgress] gets 0..1.
     */
    fun toMp3(input: File, out: File, bitrateKbps: Int = 192, knownDurationUs: Long = 0L, isCancelled: () -> Boolean = { false }, onProgress: (Float) -> Unit) {
        val ex = MediaExtractor().apply { setDataSource(input.absolutePath) }
        val track = selectTrack(ex, "audio/") ?: run { ex.release(); throw IOException(t("لا يوجد صوت في الملف", "No audio in the file")) }
        val format = ex.getTrackFormat(track)
        // YouTube's DASH audio files often carry no duration, so fall back to the video's length.
        val fileDurationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
        val durationUs = if (fileDurationUs > 0) fileDurationUs else knownDurationUs
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(format, null, null, 0)
        codec.start()

        var encoder: LameEncoder? = null
        var mp3Buf = ByteArray(0)
        var pcmChunk = 0
        val output = BufferedOutputStream(FileOutputStream(out), 256 * 1024)
        var pcmBytes = ByteArray(0)
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var isFloat = false

        fun ensureEncoder() {
            if (encoder != null) return
            val ch = channels.coerceIn(1, 2)
            val src = AudioFormat(sampleRate.toFloat(), 16, ch, true, false)
            encoder = LameEncoder(src, bitrateKbps, LameEncoder.CHANNEL_MODE_AUTO, LameEncoder.QUALITY_LOW, false).also {
                pcmChunk = it.getPCMBufferSize()
                mp3Buf = ByteArray(it.getMP3BufferSize())
            }
        }

        fun encode(data: ByteArray, len: Int) {
            ensureEncoder()
            val enc = encoder!!
            var off = 0
            while (off < len) {
                val n = minOf(pcmChunk, len - off)
                val w = enc.encodeBuffer(data, off, n, mp3Buf)
                if (w > 0) output.write(mp3Buf, 0, w)
                off += n
            }
        }

        try {
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            while (!outputDone) {
                if (isCancelled()) throw InterruptedException()
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val n = ex.readSampleData(inBuf, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = codec.outputFormat
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        isFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_FLOAT
                    }
                    outIdx >= 0 -> {
                        if (info.size > 0) {
                            val ob = codec.getOutputBuffer(outIdx)!!
                            ob.position(info.offset)
                            ob.limit(info.offset + info.size)
                            val pcm = toPcm16(ob, info.size, isFloat, channels)
                            if (pcmBytes.size < pcm.second) pcmBytes = ByteArray(pcm.second)
                            System.arraycopy(pcm.first, 0, pcmBytes, 0, pcm.second)
                            encode(pcmBytes, pcm.second)
                            if (durationUs > 0) onProgress((info.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 1f))
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            encoder?.let {
                val w = it.encodeFinish(mp3Buf)
                if (w > 0) output.write(mp3Buf, 0, w)
            }
            onProgress(1f)
        } finally {
            runCatching { output.close() }
            runCatching { encoder?.close() }
            runCatching { codec.stop() }
            codec.release()
            ex.release()
        }
    }

    /** Returns 16-bit little-endian PCM, downmixed to stereo if needed. */
    private fun toPcm16(buf: ByteBuffer, size: Int, isFloat: Boolean, channels: Int): Pair<ByteArray, Int> {
        buf.order(ByteOrder.LITTLE_ENDIAN)
        val samples: ShortArray = if (isFloat) {
            val fb = buf.asFloatBuffer()
            ShortArray(size / 4) { (fb.get(it).coerceIn(-1f, 1f) * 32767f).toInt().toShort() }
        } else {
            val sb = buf.asShortBuffer()
            ShortArray(size / 2) { sb.get(it) }
        }
        val outCh = channels.coerceIn(1, 2)
        val frames = samples.size / channels
        val out = ByteArray(frames * outCh * 2)
        var o = 0
        for (f in 0 until frames) {
            for (c in 0 until outCh) {
                val s = samples[f * channels + c].toInt()
                out[o++] = (s and 0xff).toByte()
                out[o++] = ((s shr 8) and 0xff).toByte()
            }
        }
        return out to out.size
    }
}
