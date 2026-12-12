package com.wetube.app.player

import com.wetube.app.data.t
import android.content.Context
import android.net.Uri
import android.os.Handler
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.CompositeMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ForwardingTimeline
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.SingleSampleMediaSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import java.io.ByteArrayInputStream
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.wetube.app.data.Streams
import com.wetube.app.data.YouTubeRepo
import com.wetube.app.net.Http
import org.schabi.newpipe.extractor.stream.StreamType
import java.io.IOException
import java.util.concurrent.Executors

/**
 * Creates media sources for our items. YouTube items are resolved lazily (on a background
 * thread, when the player gets to them), so long playlists start instantly.
 */
@UnstableApi
class WetubeMediaSourceFactory(context: Context) : MediaSource.Factory {
    val dataSourceFactory: DataSource.Factory =
        DefaultDataSource.Factory(context, OkHttpDataSource.Factory(Http.media))
    private val defaultFactory = DefaultMediaSourceFactory(dataSourceFactory)

    override fun setDrmSessionManagerProvider(p: DrmSessionManagerProvider): MediaSource.Factory {
        defaultFactory.setDrmSessionManagerProvider(p); return this
    }

    override fun setLoadErrorHandlingPolicy(p: LoadErrorHandlingPolicy): MediaSource.Factory {
        defaultFactory.setLoadErrorHandlingPolicy(p); return this
    }

    override fun getSupportedTypes(): IntArray = defaultFactory.supportedTypes

    override fun createMediaSource(mediaItem: MediaItem): MediaSource =
        if (MediaIds.isYouTube(mediaItem.mediaId)) YouTubeMediaSource(mediaItem, this)
        else if (mediaItem.mediaId.startsWith(MediaIds.LOCAL)) local(mediaItem)
        else defaultFactory.createMediaSource(mediaItem)

    /**
     * Downloaded file. Saved subtitles are added as optional tracks: none is turned on unless chosen
     * with the CC button, and a missing or broken subtitle file never stops the video.
     */
    private fun local(mediaItem: MediaItem): MediaSource {
        val main = defaultFactory.createMediaSource(mediaItem.buildUpon().setSubtitleConfigurations(emptyList()).build())
        val v = mediaItem.toVideoItem() ?: return main
        if (v.localIsAudio) return main
        val subs = runCatching { com.wetube.app.data.OfflineSubs.list(v.url) }.getOrDefault(emptyList())
        if (subs.isEmpty()) return main
        return runCatching {
            val f = SingleSampleMediaSource.Factory(dataSourceFactory).setTreatLoadErrorsAsEndOfStream(true)
            val sources = subs.mapIndexed { i, s ->
                f.createMediaSource(
                    MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(s.file))
                        .setMimeType(MimeTypes.TEXT_VTT).setLanguage(s.lang.takeIf { it != "und" })
                        .setLabel(s.label).setId("sub-offline-$i").build(),
                    C.TIME_UNSET,
                )
            }
            MergingMediaSource(main, *sources.toTypedArray()) as MediaSource
        }.getOrDefault(main)
    }

    /** Blocking: resolves the YouTube item to a playable source (with subtitles when available). */
    fun resolve(item: MediaItem, forceRefresh: Boolean): MediaSource {
        val url = MediaIds.youTubeUrl(item.mediaId)
        val audioOnly = MediaIds.isAudioOnly(item.mediaId)
        if (com.wetube.app.data.Dailymotion.isDm(url)) {
            // Dailymotion: play its own adaptive HLS stream directly (no ad layer).
            val hls = com.wetube.app.data.Dailymotion.hlsUrl(url)
            return defaultFactory.createMediaSource(item.buildUpon().setUri(hls).setMimeType(MimeTypes.APPLICATION_M3U8).build())
        }
        val info = YouTubeRepo.streamInfoBlocking(url, forceRefresh)
        val b = item.buildUpon()

        val live = info.streamType == StreamType.LIVE_STREAM || info.streamType == StreamType.AUDIO_LIVE_STREAM
        if (live && !info.hlsUrl.isNullOrEmpty()) {
            return defaultFactory.createMediaSource(b.setUri(info.hlsUrl).setMimeType(MimeTypes.APPLICATION_M3U8).build())
        }
        if (audioOnly) {
            val audio = Streams.bestAudio(info) ?: throw IOException(t("لا يوجد مسار صوتي لهذا الفيديو", "This video has no audio track"))
            return defaultFactory.createMediaSource(b.setUri(audio.content).setMimeType(null).build())
        }

        val mpd = Streams.buildDashManifest(info)
        if (mpd != null) {
            // Sideload the manifest (proven path): no manifest request, no data: URI.
            val base = Uri.parse("https://www.youtube.com/")
            val manifest = DashManifestParser().parse(base, ByteArrayInputStream(mpd.toByteArray()))
            val dash = DashMediaSource.Factory(dataSourceFactory)
                .createMediaSource(manifest, b.setUri(base).setMimeType(MimeTypes.APPLICATION_MPD).build())
            val subs = runCatching { subtitles(info) }.getOrDefault(emptyList())
            if (subs.isEmpty()) return dash
            // Subtitles never block or break playback: a failed load just means no captions.
            val subFactory = SingleSampleMediaSource.Factory(dataSourceFactory).setTreatLoadErrorsAsEndOfStream(true)
            val subSources = subs.map { subFactory.createMediaSource(it, C.TIME_UNSET) }
            return MergingMediaSource(dash, *subSources.toTypedArray())
        }
        val muxed = Streams.muxed(info).firstOrNull()
        if (muxed != null) return defaultFactory.createMediaSource(b.setUri(muxed.content).setMimeType(null).build())
        val audio = Streams.bestAudio(info) ?: throw IOException(t("تعذّر العثور على روابط تشغيل لهذا الفيديو", "No playable streams found for this video"))
        return defaultFactory.createMediaSource(b.setUri(audio.content).setMimeType(null).build())
    }

    /** Manual subtitles first, then auto-generated ones; WebVTT only. Off until picked with the CC button. */
    private fun subtitles(info: org.schabi.newpipe.extractor.stream.StreamInfo): List<MediaItem.SubtitleConfiguration> =
        (info.subtitles ?: emptyList())
            .filter { it.format == org.schabi.newpipe.extractor.MediaFormat.VTT && !it.content.isNullOrEmpty() }
            .sortedWith(compareBy({ it.isAutoGenerated }, { !it.languageTag.startsWith("ar") }))
            .distinctBy { it.languageTag + it.isAutoGenerated }
            .take(12)
            .map {
                MediaItem.SubtitleConfiguration.Builder(Uri.parse(it.content))
                    .setMimeType(MimeTypes.TEXT_VTT)
                    .setLanguage(it.languageTag)
                    .setLabel(it.displayLanguageName + if (it.isAutoGenerated) t(" (تلقائية)", " (auto)") else "")
                    .setId("sub-" + it.languageTag + it.isAutoGenerated)
                    .build()
            }

    companion object {
        val executor = Executors.newFixedThreadPool(2)
    }
}

/** Wraps a YouTube item; finds its stream URLs when prepared, then plays the real source. */
@UnstableApi
class YouTubeMediaSource(
    private val item: MediaItem,
    private val factory: WetubeMediaSourceFactory,
) : CompositeMediaSource<Int>() {
    private var child: MediaSource? = null
    private var error: IOException? = null
    private var handler: Handler? = null
    private var generation = 0

    override fun getMediaItem(): MediaItem = item

    override fun prepareSourceInternal(mediaTransferListener: TransferListener?) {
        super.prepareSourceInternal(mediaTransferListener)
        handler = Util.createHandlerForCurrentLooper()
        startResolve(false)
    }

    private fun startResolve(force: Boolean) {
        val gen = ++generation
        val h = handler ?: return
        WetubeMediaSourceFactory.executor.execute {
            val result = runCatching { factory.resolve(item, force) }
            h.post {
                if (gen != generation) return@post
                result.onSuccess {
                    child = it
                    prepareChildSource(0, it)
                }.onFailure {
                    error = it as? IOException ?: IOException(it.message ?: it.toString(), it)
                }
            }
        }
    }

    override fun maybeThrowSourceInfoRefreshError() {
        error?.let { throw it }
        super.maybeThrowSourceInfoRefreshError()
    }

    override fun onChildSourceInfoRefreshed(childSourceId: Int?, mediaSource: MediaSource, newTimeline: Timeline) {
        refreshSourceInfo(object : ForwardingTimeline(newTimeline) {
            override fun getWindow(windowIndex: Int, window: Window, defaultPositionProjectionUs: Long): Window {
                super.getWindow(windowIndex, window, defaultPositionProjectionUs)
                window.mediaItem = item
                return window
            }
        })
    }

    override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod =
        child!!.createPeriod(id, allocator, startPositionUs)

    override fun releasePeriod(mediaPeriod: MediaPeriod) {
        child?.releasePeriod(mediaPeriod)
    }

    override fun releaseSourceInternal() {
        generation++
        child = null
        error = null
        handler = null
        super.releaseSourceInternal()
    }
}
