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
import com.wetube.app.ui.MainActivity

/**
 * Hosts the player in a foreground media service, so audio keeps playing with the app in the
 * background or the screen off, with controls in the notification and on the lock screen.
 */
@UnstableApi
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private var retriedIndex = -1

    override fun onCreate() {
        super.onCreate()
        // Our subtitles come as plain WebVTT side files (not parsed during extraction).
        val renderers = object : androidx.media3.exoplayer.DefaultRenderersFactory(this) {
            override fun buildTextRenderers(
                context: android.content.Context, output: androidx.media3.exoplayer.text.TextOutput,
                outputLooper: android.os.Looper, extensionRendererMode: Int,
                out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>,
            ) {
                out.add(androidx.media3.exoplayer.text.TextRenderer(output, outputLooper).also {
                    it.experimentalSetLegacyDecodingEnabled(true)
                })
            }
        }
        val player = ExoPlayer.Builder(this, renderers)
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
        // Subtitles stay off unless chosen with the CC button; the last language picked is remembered.
        val savedSub = com.wetube.app.data.Settings.subLang(this)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setPreferredTextLanguages(*(if (savedSub.isNotBlank()) arrayOf(savedSub) else emptyArray()))
            .setSelectUndeterminedTextLanguage(false)
            .build()
        var subChoiceChanged = false
        var ownParams: androidx.media3.common.TrackSelectionParameters? = null

        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // Stream links expire after some hours: fetch fresh links once and retry.
                val idx = player.currentMediaItemIndex
                val item = player.currentMediaItem ?: return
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
                val v = mediaItem?.toVideoItem() ?: return
                com.wetube.app.data.LibraryStore.addHistory(v)
                // Continue where you left off.
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                    val saved = com.wetube.app.data.LibraryStore.resume.value[v.key]
                    if (saved != null && saved > 5_000) player.seekTo(saved)
                }
            }

            override fun onTrackSelectionParametersChanged(parameters: androidx.media3.common.TrackSelectionParameters) {
                if (parameters == ownParams) return // our own update, not the user's choice
                subChoiceChanged = true
            }

            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                // After the user picks a subtitle (or Off) with the CC button, remember it for the next videos.
                if (!subChoiceChanged) return
                val text = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
                if (text.isEmpty()) return
                subChoiceChanged = false
                val chosen = text.firstOrNull { it.isSelected }?.let { g ->
                    (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it).language }
                }
                val lang = chosen?.substringBefore('-') ?: ""
                com.wetube.app.data.Settings.setSubLang(this@PlaybackService, lang)
                val p = player.trackSelectionParameters.buildUpon()
                    .setPreferredTextLanguages(*(if (lang.isNotBlank()) arrayOf(lang) else emptyArray())).build()
                if (p != player.trackSelectionParameters) { ownParams = p; player.trackSelectionParameters = p }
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
                        // Downloaded files: rebuild from the saved item (subtitles are added by the source factory).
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
}
