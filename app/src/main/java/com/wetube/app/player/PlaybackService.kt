package com.wetube.app.player

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.wetube.app.data.YouTubeRepo
import com.wetube.app.data.t
import com.wetube.app.ui.MainActivity

/**
 * Hosts the player in a foreground media service, so audio keeps playing with the app in the
 * background or the screen off, with controls in the notification and on the lock screen.
 */
@UnstableApi
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private var retriedIndex = -1
    /** Where to go on when a deleted file is swapped for its online video (it was saved under the file's address). */
    private var swapPosition = 0L
    private var localErrorSkips = 0

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(WetubeMediaSourceFactory(this))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setLoadControl(
                DefaultLoadControl.Builder().setBufferDurationsMs(30_000, 150_000, 2_000, 4_000).build()
            )
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        // No subtitles anywhere in the app.
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()

        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // Stream links expire after some hours: fetch fresh links once and retry.
                val idx = player.currentMediaItemIndex
                val item = player.currentMediaItem ?: return
                if (item.mediaId.startsWith(MediaIds.LOCAL) && com.wetube.app.data.FolderAccess.isMissingFile(error)) {
                    // The saved file was deleted from the device: play the same video from the internet.
                    val v = item.toVideoItem()?.takeIf { it.url.isNotBlank() } ?: return
                    swapPosition = player.currentPosition
                    player.replaceMediaItem(idx, v.copy(localUri = null, localIsAudio = false).toMediaItem(v.localIsAudio))
                    player.prepare()
                    android.widget.Toast.makeText(this@PlaybackService,
                        t("الملف محذوف من الجهاز، يشتغل الآن من الإنترنت", "The file was deleted from the device. Playing from the internet."),
                        android.widget.Toast.LENGTH_LONG).show()
                    return
                }
                if (item.mediaId.startsWith(MediaIds.LOCAL) && localErrorSkips < 5 &&
                    error.errorCode != PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND &&
                    error.errorCode != PlaybackException.ERROR_CODE_IO_NO_PERMISSION &&
                    !com.wetube.app.data.FolderAccess.isPermissionError(error)) {
                    // A damaged spot in a saved film (a piece the site sent broken): skip past it.
                    localErrorSkips++
                    val pos = player.currentPosition
                    val dur = player.duration
                    player.seekTo(idx, if (dur > 0) minOf(pos + SKIP_MS, dur - 1000) else pos + SKIP_MS)
                    player.prepare()
                    player.play()
                    return
                }
                if (MediaIds.isYouTube(item.mediaId) && retriedIndex != idx) {
                    retriedIndex = idx
                    YouTubeRepo.invalidate(MediaIds.youTubeUrl(item.mediaId))
                    val pos = player.currentPosition
                    player.replaceMediaItem(idx, item)
                    player.seekTo(idx, pos)
                    player.prepare()
                    player.play()
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                retriedIndex = -1
                val swapped = swapPosition
                swapPosition = 0L
                localErrorSkips = 0
                val v = mediaItem?.toVideoItem() ?: return
                com.wetube.app.data.LibraryStore.addHistory(v)
                // Continue where you left off.
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                    val saved = swapped.takeIf { it > 0 } ?: com.wetube.app.data.LibraryStore.resume.value[v.key]
                    if (saved != null && saved > 5_000) player.seekTo(saved)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying) saveResume(player, force = true)
            }
        })

        // SponsorBlock: load the marked segments for each video and jump over them while playing.
        var sbSegments: List<SponsorBlock.Segment> = emptyList()
        var sbFor: String? = null
        val sbSkipped = mutableSetOf<Long>()
        val sbHandler = android.os.Handler(mainLooper)
        sbHandler.post(object : Runnable {
            override fun run() {
                val item = player.currentMediaItem
                val id = item?.mediaId
                if (id != null && MediaIds.isYouTube(id) && com.wetube.app.data.Settings.sponsorBlock.value) {
                    if (sbFor != id) {
                        sbFor = id; sbSegments = emptyList(); sbSkipped.clear()
                        val vid = SponsorBlock.videoId(MediaIds.youTubeUrl(id))
                        if (vid != null) WetubeMediaSourceFactory.executor.execute {
                            val segs = SponsorBlock.segments(vid)
                            sbHandler.post { if (sbFor == id) sbSegments = segs }
                        }
                    }
                    if (player.isPlaying && sbSegments.isNotEmpty()) {
                        val pos = player.currentPosition
                        sbSegments.firstOrNull { pos >= it.startMs && pos < it.endMs - 500 && it.startMs !in sbSkipped }?.let { seg ->
                            sbSkipped.add(seg.startMs)
                            val dur = player.duration
                            if (dur > 0 && seg.endMs >= dur - 1000) player.seekToNextMediaItem() else player.seekTo(seg.endMs)
                            android.widget.Toast.makeText(this@PlaybackService, SponsorBlock.label(seg.category), android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                sbHandler.postDelayed(this, 400)
            }
        })

        // Saved films: if playback stops moving at one spot (a broken piece in the file), jump over it
        // instead of spinning forever.
        var stuckAt = -1L
        var stuckSince = 0L
        var skipMs = SKIP_MS
        var lastSkipTo = Long.MIN_VALUE / 2
        val watchdog = android.os.Handler(mainLooper)
        watchdog.post(object : Runnable {
            override fun run() {
                val item = player.currentMediaItem
                val waiting = player.playWhenReady &&
                    player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
                    (player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_READY)
                val pos = player.currentPosition
                if (item != null && item.mediaId.startsWith(MediaIds.LOCAL) && waiting) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (pos != stuckAt) {
                        // Playing well again for a while: next broken spot starts with a small jump.
                        if (pos - lastSkipTo > 10_000) skipMs = SKIP_MS
                        stuckAt = pos; stuckSince = now
                    } else if (now - stuckSince >= STALL_MS) {
                        val dur = player.duration
                        val target = pos + skipMs
                        if (dur <= 0 || target < dur - 1000) player.seekTo(target) else player.seekToNextMediaItem()
                        lastSkipTo = target
                        skipMs = minOf(skipMs * 2, 30_000L) // a longer broken stretch: jump further each time
                        stuckAt = -1L
                    }
                } else stuckAt = -1L
                watchdog.postDelayed(this, 1_000)
            }
        })

        // Save the position every few seconds while playing.
        val handler = android.os.Handler(mainLooper)
        handler.post(object : Runnable {
            override fun run() {
                if (player.isPlaying) saveResume(player)
                handler.postDelayed(this, 5_000)
            }
        })

        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(openApp)
            .setCallback(object : MediaSession.Callback {
                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: MutableList<MediaItem>,
                ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
                    mediaItems.map { mi ->
                        // Downloaded files: rebuild from the saved item.
                        if (mi.mediaId.startsWith(MediaIds.LOCAL)) mi.toVideoItem()?.toMediaItem(false)?.let { return@map it }
                        val uri = mi.requestMetadata.mediaUri ?: android.net.Uri.parse("wetube://stream")
                        mi.buildUpon().setUri(uri).build()
                    }.toMutableList()
                )
            })
            .build()
    }

    private fun saveResume(p: Player, force: Boolean = false) {
        val v = p.currentMediaItem?.toVideoItem() ?: return
        val dur = p.duration
        if (dur <= 0 || p.isCurrentMediaItemLive) return
        com.wetube.app.data.LibraryStore.saveResume(v.key, p.currentPosition, dur, force)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    private companion object {
        /** How long a saved film may sit at one spot before we jump over it. */
        const val STALL_MS = 5_000L
        /** How far to jump over a broken spot (Dailymotion pieces are 3 s long). */
        const val SKIP_MS = 3_000L
    }
}
