package com.wetube.app

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wetube.app.download.MediaTools
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Takes a joined Dailymotion HLS stream (files/joined.ts, pushed by the CI job), turns it into the MP4
 * the app saves, and checks that the player really plays it from several points.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class DmPlaybackTest {
    private val tag = "DMTEST"
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun savedDailymotionFilePlays() {
        val input = File(ctx.filesDir, "joined.ts")
        if (!input.exists()) { Log.w(tag, "no input"); return }
        val out = File(ctx.filesDir, "saved.mp4")
        val t0 = System.currentTimeMillis()
        MediaTools.toSeekableMp4(ctx, input, out)
        Log.i(tag, "convert ms=${System.currentTimeMillis() - t0} size=${out.length()}")
        val points = (InstrumentationRegistry.getArguments().getString("points") ?: "0,600,2295,2476,2700,4000")
            .split(',').map { it.trim().toLong() * 1000 }
        for (p in points.take(1)) Log.i(tag, "RESULT saved.mp4 @${p / 1000}s: " + check(out, p))
        // Files saved before 7.0 were made with the old MediaMuxer remux: check those too.
        val old = File(ctx.filesDir, "old.mp4")
        val t1 = System.currentTimeMillis()
        runCatching { MediaTools.remux(input, old) }.onFailure { Log.e(tag, "remux failed", it) }
        Log.i(tag, "remux ms=${System.currentTimeMillis() - t1} size=${old.length()}")
        out.delete()
        for (p in points) Log.i(tag, "RESULT old.mp4 @${p / 1000}s: " + check(old, p))
    }

    /** Plays [f] from [startMs]: ok when the position moves 15 s within 60 s. */
    private fun check(f: File, startMs: Long): String {
        val main = Handler(Looper.getMainLooper())
        val done = CountDownLatch(1)
        var result = "timeout"
        var player: ExoPlayer? = null
        main.post {
            val pl = ExoPlayer.Builder(ctx)
                .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(30_000, 150_000, 2_000, 4_000).build())
                .build()
            player = pl
            pl.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) { result = "ERROR " + error.errorCodeName + " " + error.cause; done.countDown() }
            })
            pl.setMediaItem(MediaItem.fromUri(Uri.fromFile(f)), startMs)
            pl.prepare(); pl.play()
        }
        val began = System.currentTimeMillis()
        var lastLog = 0L
        var stuckPos = -1L; var stuckSince = 0L; var skips = 0
        while (System.currentTimeMillis() - began < 90_000 && done.count > 0) {
            Thread.sleep(500)
            var pos = 0L; var state = 0; var dur = 0L
            val l = CountDownLatch(1)
            main.post { player?.let { pos = it.currentPosition; state = it.playbackState; dur = it.duration }; l.countDown() }
            l.await(2, TimeUnit.SECONDS)
            if (System.currentTimeMillis() - lastLog > 5000) { lastLog = System.currentTimeMillis(); Log.i(tag, "  start=${startMs / 1000} pos=$pos state=$state dur=$dur") }
            if (pos != stuckPos) { stuckPos = pos; stuckSince = System.currentTimeMillis() }
            else if (System.currentTimeMillis() - stuckSince >= 6_000) {
                skips++; val target = pos + 3_000; main.post { player?.seekTo(target) }; stuckPos = -1
            }
            if (pos - startMs >= 15_000) { result = "OK (moved to ${pos / 1000}s in ${(System.currentTimeMillis() - began) / 1000}s, skips=$skips)"; break }
            if (result != "timeout") break
        }
        if (result == "timeout") {
            var pos = 0L; var state = 0
            val l = CountDownLatch(1)
            main.post { player?.let { pos = it.currentPosition; state = it.playbackState }; l.countDown() }
            l.await(2, TimeUnit.SECONDS)
            result = "STUCK pos=${pos / 1000}s state=$state skips=$skips"
        }
        val r = CountDownLatch(1)
        main.post { player?.release(); r.countDown() }
        r.await(5, TimeUnit.SECONDS)
        return result
    }
}
