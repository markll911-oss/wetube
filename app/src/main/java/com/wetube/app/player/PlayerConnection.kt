package com.wetube.app.player

import com.wetube.app.data.t
import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.wetube.app.data.VideoItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The app's handle on the player that lives in [PlaybackService]. */
object PlayerConnection {
    private val _controller = MutableStateFlow<MediaController?>(null)
    val controller: StateFlow<MediaController?> = _controller

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state

    private var connecting = false

    fun connect(context: Context) {
        if (_controller.value != null || connecting) return
        connecting = true
        val app = context.applicationContext
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val future = MediaController.Builder(app, token).buildAsync()
        future.addListener({
            connecting = false
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = refresh(player)
            })
            _controller.value = c
            refresh(c)
            applyDataSaver()
        }, ContextCompat.getMainExecutor(app))
    }

    /** Data saver: never pick more than 240p (the player still adapts below that on a weak connection). */
    fun applyDataSaver() {
        val c = _controller.value ?: return
        val on = com.wetube.app.data.Settings.dataSaver.value
        c.trackSelectionParameters = c.trackSelectionParameters.buildUpon()
            .setMaxVideoSize(if (on) 426 else Int.MAX_VALUE, if (on) 240 else Int.MAX_VALUE)
            .setMaxVideoBitrate(if (on) 400_000 else Int.MAX_VALUE)
            .build()
    }

    private fun refresh(p: Player) {
        val item = p.currentMediaItem
        _state.value = PlayerUiState(
            current = item?.toVideoItem(),
            mediaId = item?.mediaId,
            isPlaying = p.isPlaying,
            playWhenReady = p.playWhenReady,
            buffering = p.playbackState == Player.STATE_BUFFERING,
            hasItems = p.mediaItemCount > 0,
            audioOnly = item?.mediaId?.let {
                MediaIds.isAudioOnly(it) || (it.startsWith(MediaIds.LOCAL) && item.toVideoItem()?.localIsAudio == true)
            } ?: false,
            error = p.playerError?.let { e ->
                val msg = e.cause?.message ?: e.message ?: ""
                if (e.cause is java.net.UnknownHostException || msg.contains("host", true) || msg.contains("network", true))
                    t("ما فيه إنترنت. هذي الحلقة مش محملة بعد، حمّلها أو اتصل بالإنترنت.", "No internet. This video isn't downloaded yet; download it or connect.")
                else msg.ifBlank { t("خطأ في التشغيل", "Playback error") }
            },
            index = p.currentMediaItemIndex,
            count = p.mediaItemCount,
            repeatMode = p.repeatMode,
            shuffle = p.shuffleModeEnabled,
        )
    }

    /** Plays the downloaded copy when there is one, so saved episodes work without internet. */
    private fun offline(v: VideoItem, audioOnly: Boolean): VideoItem {
        if (v.isLocal || v.url.isBlank()) return v
        val files = com.wetube.app.data.LibraryStore.downloads.value.filter { it.sourceUrl == v.url }
        val f = files.firstOrNull { it.kind == com.wetube.app.data.DownloadKind.VIDEO && !audioOnly } ?: files.firstOrNull() ?: return v
        return f.toVideoItem()
    }

    fun play(items: List<VideoItem>, start: Int = 0, audioOnly: Boolean = false) {
        val c = _controller.value ?: return
        if (items.isEmpty()) return
        c.setMediaItems(items.map { offline(it, audioOnly).toMediaItem(audioOnly) }, start.coerceIn(0, items.lastIndex), C.TIME_UNSET)
        c.prepare()
        c.play()
    }

    fun enqueue(item: VideoItem, audioOnly: Boolean = false) {
        val c = _controller.value ?: return
        c.addMediaItem(offline(item, audioOnly).toMediaItem(audioOnly))
        if (c.mediaItemCount == 1) { c.prepare(); c.play() }
    }

    /**
     * A series episode was opened on its own: queue the episodes after it, so the next one plays when it ends.
     * Does nothing when the episode is no longer playing or other videos are already queued after it.
     */
    fun continueSeries(currentUrl: String, following: List<VideoItem>) {
        val c = _controller.value ?: return
        if (following.isEmpty()) return
        if (c.currentMediaItem?.toVideoItem()?.url != currentUrl) return
        if (c.currentMediaItemIndex != c.mediaItemCount - 1) return
        val audio = c.currentMediaItem?.mediaId?.let { MediaIds.isAudioOnly(it) } ?: false
        c.addMediaItems(following.map { offline(it, audio).toMediaItem(audio) })
    }

    fun playNext(item: VideoItem, audioOnly: Boolean = false) {
        val c = _controller.value ?: return
        if (c.mediaItemCount == 0) return enqueue(item, audioOnly)
        c.addMediaItem(c.currentMediaItemIndex + 1, offline(item, audioOnly).toMediaItem(audioOnly))
    }

    /** Switches the current item between video and audio-only, keeping the position. */
    fun setAudioOnly(audioOnly: Boolean) {
        val c = _controller.value ?: return
        val cur = c.currentMediaItem ?: return
        if (!MediaIds.isYouTube(cur.mediaId)) return
        val v = cur.toVideoItem() ?: return
        val idx = c.currentMediaItemIndex
        val pos = c.currentPosition
        c.replaceMediaItem(idx, v.toMediaItem(audioOnly))
        c.seekTo(idx, pos)
        c.prepare()
        c.play()
    }

    /** Stop downloading video frames while the app is not visible (audio keeps playing). */
    fun setVideoEnabled(enabled: Boolean) {
        val c = _controller.value ?: return
        c.trackSelectionParameters = c.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !enabled).build()
    }

    fun queue(): List<MediaItem> {
        val c = _controller.value ?: return emptyList()
        return (0 until c.mediaItemCount).map { c.getMediaItemAt(it) }
    }
}

data class PlayerUiState(
    val current: VideoItem? = null,
    val mediaId: String? = null,
    val isPlaying: Boolean = false,
    val playWhenReady: Boolean = false,
    val buffering: Boolean = false,
    val hasItems: Boolean = false,
    val audioOnly: Boolean = false,
    val error: String? = null,
    val index: Int = 0,
    val count: Int = 0,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val shuffle: Boolean = false,
)
