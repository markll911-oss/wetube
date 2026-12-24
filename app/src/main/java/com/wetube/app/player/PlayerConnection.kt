package com.wetube.app.player

import com.wetube.app.data.t
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.wetube.app.data.VideoItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow

/** The app's handle on the player that lives in [PlaybackService]. */
object PlayerConnection {
    private val _controller = MutableStateFlow<MediaController?>(null)
    val controller: StateFlow<MediaController?> = _controller

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state

    private var connecting = false

    /** Used to find saved files in folders the app may read. */
    private var appContext: Context? = null
    /** The playback error the folder question was already asked for (asked once per error). */
    private var askedFor: Throwable? = null

    fun connect(context: Context) {
        appContext = context.applicationContext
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
            // A video tapped before the player was ready: play it now.
            pendingPlay?.let { pendingPlay = null; it() }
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

    private val autoScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)
    /** The queue entry autoplay already looked for a next video for (its key and place in the queue). */
    @Volatile private var autoFor: String? = null
    /** The video playing at the last player event (a new video clears [autoFor], so a song played again looks again). */
    private var lastKey: String? = null
    /** The video autoplay put at the end of the queue (replaced when the full episode list arrives). */
    @Volatile private var autoAdded: String? = null
    /** Videos played in this session, so autoplay does not go back to them. */
    private val played = java.util.Collections.synchronizedSet(LinkedHashSet<String>())

    /**
     * Autoplay (like YouTube): while the last video in the queue plays, line up what comes next, so it starts by
     * itself when this one ends. A series episode gets the next episode; anything else (a song, a video) gets the
     * first related video not played yet. Saved songs and videos continue too: with internet from the related
     * videos of the original, without internet with another saved file.
     */
    private fun autoNext(p: Player) {
        val item = p.currentMediaItem ?: return
        val cur = item.toVideoItem() ?: return
        if (cur.key != lastKey) { lastKey = cur.key; autoFor = null }
        played.add(cur.key)
        if (cur.url.isNotBlank()) played.add(cur.url)
        if (!com.wetube.app.data.Settings.autoplay.value) return
        if (p.mediaItemCount == 0 || p.currentMediaItemIndex != p.mediaItemCount - 1) return
        if (p.repeatMode != Player.REPEAT_MODE_OFF) return
        val token = cur.key
        if (autoFor == token) return
        autoFor = token
        val audio = MediaIds.isAudioOnly(item.mediaId) || (cur.isLocal && cur.localIsAudio)
        // The player may only be used on the main thread, so read the queue here, not in the background.
        val queued = (0 until p.mediaItemCount).mapNotNull { p.getMediaItemAt(it).toVideoItem() }
            .flatMap { listOf(it.key, it.url) }.filter { it.isNotBlank() }.toSet()
        autoScope.launch {
            val next = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { pickNext(cur, queued) }.getOrNull()
            }
            val c = _controller.value ?: return@launch
            val still = c.currentMediaItem?.toVideoItem()?.key == cur.key && c.currentMediaItemIndex == c.mediaItemCount - 1
            if (next == null) {
                // Nothing found (e.g. no internet): try again in a little while.
                kotlinx.coroutines.delay(20_000)
                if (autoFor == token) autoFor = null
                _controller.value?.let { refresh(it) }
                return@launch
            }
            // Still on the same video and still the last one? Then queue the next.
            if (!still) return@launch
            val ended = c.playbackState == Player.STATE_ENDED
            c.addMediaItem(offline(next, audio).toMediaItem(audio))
            autoAdded = next.url.ifBlank { next.key }
            // The video already ended while the next one was being found: start it now.
            if (ended) { c.seekToNextMediaItem(); c.prepare(); c.play() }
        }
    }

    private suspend fun pickNext(cur: VideoItem, queued: Set<String>): VideoItem? {
        val seen = { v: VideoItem -> v.key in played || v.key in queued || (v.url.isNotBlank() && (v.url in played || v.url in queued)) }
        if (cur.url.isNotBlank()) {
            val online = runCatching { pickOnline(cur) { it.url == cur.url || seen(it) } }.getOrNull()
            if (online != null) return online
        }
        // No internet (or a saved file without its link): play another saved file of the same kind.
        if (!cur.isLocal) return null
        return com.wetube.app.data.LibraryStore.downloads.value
            .map { it.toVideoItem() }
            .filter { it.localIsAudio == cur.localIsAudio && it.key != cur.key && !seen(it) }
            .let { all -> all.firstOrNull { it.uploader.isNotBlank() && it.uploader == cur.uploader } ?: all.firstOrNull() }
    }

    private suspend fun pickOnline(cur: VideoItem, skip: (VideoItem) -> Boolean): VideoItem? {
        val ep = com.wetube.app.data.Episodes.number(cur.title)
        if (ep != null) {
            val eps = com.wetube.app.data.Episodes.find(cur, rounds = 2, fillGaps = false)
            eps.firstOrNull { it.first > ep }?.second?.let { return it }
            // Not in the list yet: look for the next episode by its number on every source.
            com.wetube.app.data.Episodes.findEpisode(cur, ep + 1)?.let { return it }
        }
        val byTitle = suspend { com.wetube.app.data.YouTubeRepo.search(cur.title.take(60)).items }
        val related = if (com.wetube.app.data.MoreSources.isExtra(cur.url) || com.wetube.app.data.Dailymotion.isDm(cur.url)) byTitle()
        else runCatching { com.wetube.app.data.YouTubeRepo.related(com.wetube.app.data.YouTubeRepo.streamInfo(cur.url)) }
            .getOrDefault(emptyList())
            // YouTube sent no related videos (or the page failed): search for the same song instead.
            .ifEmpty { byTitle() }
        val fresh = related.filter { it.url.isNotBlank() && !skip(it) }
        // Shorts and live streams have no length (-1 or 0): skip them. A song (up to 10 minutes) is followed by a
        // song-length video, so a 3-hour compilation does not start after a 4-minute song.
        val song = cur.durationSec in 1..600
        return fresh.firstOrNull { it.durationSec > 0 && (!song || it.durationSec in 60..900) }
            ?: fresh.firstOrNull { it.durationSec > 0 }
            ?: fresh.firstOrNull { it.durationSec != 0L }
    }

    private fun refresh(p: Player) {
        autoNext(p)
        val item = p.currentMediaItem
        val fileGone = item?.mediaId?.startsWith(MediaIds.LOCAL) == true && com.wetube.app.data.FolderAccess.isMissingFile(p.playerError)
        // PlaybackService is already swapping the deleted file for its online video: show loading, not an error.
        val swapping = fileGone && !item?.toVideoItem()?.url.isNullOrBlank()
        _state.value = PlayerUiState(
            current = item?.toVideoItem(),
            mediaId = item?.mediaId,
            isPlaying = p.isPlaying,
            playWhenReady = p.playWhenReady,
            buffering = p.playbackState == Player.STATE_BUFFERING || swapping,
            hasItems = p.mediaItemCount > 0,
            audioOnly = item?.mediaId?.let {
                MediaIds.isAudioOnly(it) || (it.startsWith(MediaIds.LOCAL) && item.toVideoItem()?.localIsAudio == true)
            } ?: false,
            folderError = com.wetube.app.data.FolderAccess.isPermissionError(p.playerError),
            error = p.playerError?.takeUnless { swapping }?.let { e ->
                val msg = e.cause?.message ?: e.message ?: ""
                if (com.wetube.app.data.FolderAccess.isPermissionError(e)) {
                    // Android no longer lets the app read the downloads folder: ask for it again (once per error).
                    if (askedFor !== e) { askedFor = e; com.wetube.app.data.FolderAccess.request() }
                    t("البرنامج ما يقدر يوصل لمجلد التحميلات. اختر المجلد من جديد عشان تشتغل الحلقة.",
                        "The app can no longer open the downloads folder. Choose the folder again to play this video.")
                } else if (fileGone)
                    t("الملف محذوف من الجهاز، وما له رابط عشان يشتغل من الإنترنت.", "The file was deleted from the device, and it has no link to play from the internet.")
                else if (e.cause is java.net.UnknownHostException || msg.contains("host", true) || msg.contains("network", true))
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
        val all = com.wetube.app.data.LibraryStore.downloads.value
        if (v.isLocal) {
            // Read it through a folder the app may open (the saved address can change, see FolderAccess).
            val ctx = appContext
            val now = if (ctx != null) com.wetube.app.data.FolderAccess.resolve(ctx, v.localUri!!) else Uri.parse(v.localUri)
            if (now == null) {
                // The folder's permission is lost: ask the user to choose it again (retryLocal plays it then).
                com.wetube.app.data.FolderAccess.request()
                return v
            }
            val here = v.copy(localUri = now.toString())
            // Still where it was saved: play it.
            if (all.any { it.uri == v.localUri || it.uri == here.localUri }) return here
            // The file was moved (e.g. a new save folder in Settings): play it from where it is now,
            // or from the internet when the download is gone.
            if (v.url.isBlank()) return v
            val moved = all.filter { it.sourceUrl == v.url }
            val f = moved.firstOrNull { it.kind == com.wetube.app.data.DownloadKind.VIDEO && !v.localIsAudio } ?: moved.firstOrNull()
            return f?.toVideoItem() ?: v.copy(localUri = null, localIsAudio = false)
        }
        if (v.url.isBlank()) return v
        val files = all.filter { it.sourceUrl == v.url }
        val f = files.firstOrNull { it.kind == com.wetube.app.data.DownloadKind.VIDEO && !audioOnly } ?: files.firstOrNull() ?: return v
        return f.toVideoItem()
    }

    /** The last play request made while the player was still starting. */
    private var pendingPlay: (() -> Unit)? = null

    fun play(items: List<VideoItem>, start: Int = 0, audioOnly: Boolean = false) {
        if (items.isEmpty()) return
        val c = _controller.value ?: run {
            pendingPlay = { play(items, start, audioOnly) }
            appContext?.let { connect(it) }
            return
        }
        autoFor = null; lastKey = null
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
        // Autoplay may already have queued one video after this episode: swap it for the episode list.
        if (c.currentMediaItemIndex == c.mediaItemCount - 2 && autoAdded != null &&
            c.getMediaItemAt(c.mediaItemCount - 1).toVideoItem()?.url == autoAdded) c.removeMediaItem(c.mediaItemCount - 1)
        if (c.currentMediaItemIndex != c.mediaItemCount - 1) return
        val audio = c.currentMediaItem?.mediaId?.let { MediaIds.isAudioOnly(it) } ?: false
        c.addMediaItems(following.map { offline(it, audio).toMediaItem(audio) })
    }

    fun playNext(item: VideoItem, audioOnly: Boolean = false) {
        val c = _controller.value ?: return
        if (c.mediaItemCount == 0) return enqueue(item, audioOnly)
        c.addMediaItem(c.currentMediaItemIndex + 1, offline(item, audioOnly).toMediaItem(audioOnly))
    }

    /** After the downloads folder was chosen again: reload the saved files in the queue and play on. */
    fun retryLocal() {
        val c = _controller.value ?: return
        val idx = c.currentMediaItemIndex
        val pos = c.currentPosition
        var changed = false
        for (i in 0 until c.mediaItemCount) {
            val item = c.getMediaItemAt(i)
            if (!item.mediaId.startsWith(MediaIds.LOCAL)) continue
            val v = item.toVideoItem() ?: continue
            val fixed = offline(v, v.localIsAudio)
            if (fixed.localUri != v.localUri || i == idx) { c.replaceMediaItem(i, fixed.toMediaItem(false)); changed = true }
        }
        if (!changed) return
        askedFor = null
        c.seekTo(idx, pos.coerceAtLeast(0))
        c.prepare()
        c.play()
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
    /** The error is a lost folder permission (the user can choose the folder again). */
    val folderError: Boolean = false,
    val index: Int = 0,
    val count: Int = 0,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val shuffle: Boolean = false,
)
