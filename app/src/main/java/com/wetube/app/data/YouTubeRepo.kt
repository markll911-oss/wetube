package com.wetube.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.kiosk.KioskInfo
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.concurrent.ConcurrentHashMap

class SearchPage(val items: List<VideoItem>, val next: Page?, val handler: SearchQueryHandler?)

object YouTubeRepo {
    private val yt get() = ServiceList.YouTube

    /** Short-lived cache: stream URLs expire after a few hours, so we keep them ~1 hour. */
    private val infoCache = ConcurrentHashMap<String, Pair<Long, StreamInfo>>()

    fun bestThumb(images: List<Image>?): String? {
        if (images.isNullOrEmpty()) return null
        val sized = images.filter { it.height > 0 }
        return (sized.filter { it.height in 180..720 }.maxByOrNull { it.height }
            ?: sized.maxByOrNull { it.height } ?: images.last()).url
    }

    private fun map(items: List<InfoItem>): List<VideoItem> = items.filterIsInstance<StreamInfoItem>().map {
        VideoItem(
            url = it.url, title = it.name, uploader = it.uploaderName ?: "",
            durationSec = it.duration, thumbnail = bestThumb(it.thumbnails),
            uploaderUrl = it.uploaderUrl,
            uploadedAt = runCatching { it.uploadDate?.instant?.toEpochMilli() }.getOrNull() ?: -1,
            uploadedText = it.textualUploadDate,
            viewCount = it.viewCount,
            uploaderAvatar = runCatching { it.uploaderAvatars?.minByOrNull { a -> kotlin.math.abs(a.height - 88) }?.url }.getOrNull(),
        )
    }

    class ChannelPage(
        val channel: Channel, val banner: String?, val subscribers: Long, val description: String?,
        val videos: List<VideoItem>, val tab: org.schabi.newpipe.extractor.linkhandler.ListLinkHandler?, val next: Page?,
    )

    suspend fun channel(url: String): ChannelPage = withContext(Dispatchers.IO) {
        val info = org.schabi.newpipe.extractor.channel.ChannelInfo.getInfo(yt, url)
        val tab = info.tabs.firstOrNull { it.contentFilters.contains(org.schabi.newpipe.extractor.channel.tabs.ChannelTabs.VIDEOS) }
            ?: info.tabs.firstOrNull()
        val tabInfo = tab?.let { runCatching { org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo.getInfo(yt, it) }.getOrNull() }
        ChannelPage(
            Channel(info.url, info.name, bestThumb(info.avatars)),
            bestThumb(info.banners), info.subscriberCount, info.description,
            map(tabInfo?.relatedItems ?: emptyList()).map { it.copy(uploader = it.uploader.ifBlank { info.name }, uploaderUrl = it.uploaderUrl ?: info.url) },
            tab, tabInfo?.nextPage,
        )
    }

    suspend fun channelMore(tab: org.schabi.newpipe.extractor.linkhandler.ListLinkHandler, page: Page): Pair<List<VideoItem>, Page?> =
        withContext(Dispatchers.IO) {
            val more = org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo.getMoreItems(yt, tab, page)
            map(more.items) to more.nextPage
        }

    /** Latest videos from subscribed channels, newest first. */
    suspend fun feed(channels: List<Channel>): List<VideoItem> = kotlinx.coroutines.coroutineScope {
        val sem = kotlinx.coroutines.sync.Semaphore(4)
        channels.take(40).map { c ->
            async(Dispatchers.IO) {
                sem.acquire()
                try { runCatching { channel(c.url).videos.take(6) }.getOrDefault(emptyList()) } finally { sem.release() }
            }
        }.awaitAll().flatten().distinctBy { it.url }.sortedByDescending { it.uploadedAt }
    }

    suspend fun search(query: String): SearchPage = withContext(Dispatchers.IO) {
        val handler = yt.searchQHFactory.fromQuery(query, listOf("videos"), "")
        val info = SearchInfo.getInfo(yt, handler)
        SearchPage(map(info.relatedItems), info.nextPage, handler)
    }

    suspend fun searchMore(handler: SearchQueryHandler, page: Page): SearchPage = withContext(Dispatchers.IO) {
        val more = SearchInfo.getMoreItems(yt, handler, page)
        SearchPage(map(more.items), more.nextPage, handler)
    }

    suspend fun suggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        runCatching { yt.suggestionExtractor.suggestionList(query) }.getOrDefault(emptyList())
    }

    suspend fun trending(): List<VideoItem> = withContext(Dispatchers.IO) {
        val kiosks = yt.kioskList
        val ids = listOf(kiosks.defaultKioskId) + kiosks.availableKiosks.filter { it != kiosks.defaultKioskId }
        for (id in ids) {
            val r = runCatching {
                val ex = kiosks.getExtractorById(id, null)
                ex.fetchPage()
                map(KioskInfo.getInfo(ex).relatedItems)
            }.getOrNull()
            if (!r.isNullOrEmpty()) return@withContext r
        }
        emptyList()
    }

    /** Blocking; call from a background thread. */
    fun streamInfoBlocking(url: String, forceRefresh: Boolean = false): StreamInfo {
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            infoCache[url]?.let { (t, info) -> if (now - t < 60 * 60 * 1000) return info }
        }
        val info = StreamInfo.getInfo(yt, url)
        infoCache[url] = now to info
        return info
    }

    fun invalidate(url: String) { infoCache.remove(url) }

    /** "Update sources": forget everything learned from YouTube so the next request starts fresh. */
    fun resetSources() {
        infoCache.clear()
        runCatching { org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.resetClientVersion() }
        runCatching { org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager.clearAllCaches() }
    }

    suspend fun streamInfo(url: String): StreamInfo = withContext(Dispatchers.IO) { streamInfoBlocking(url) }

    fun related(info: StreamInfo): List<VideoItem> = map(info.relatedItems ?: emptyList())

    fun toItem(info: StreamInfo) = VideoItem(
        url = info.url, title = info.name, uploader = info.uploaderName ?: "",
        durationSec = info.duration, thumbnail = bestThumb(info.thumbnails), uploaderUrl = info.uploaderUrl,
        viewCount = info.viewCount,
        uploaderAvatar = runCatching { info.uploaderAvatars?.minByOrNull { a -> kotlin.math.abs(a.height - 88) }?.url }.getOrNull(),
        uploadedAt = runCatching { info.uploadDate?.instant?.toEpochMilli() }.getOrNull() ?: -1,
        uploadedText = info.textualUploadDate,
    )

    /** Accepts a pasted or shared link; returns a normalized video URL or null. */
    fun normalizeVideoUrl(text: String): String? {
        val link = Regex("https?://\\S+").find(text)?.value ?: return null
        return runCatching {
            val lh = yt.streamLHFactory
            if (lh.acceptUrl(link)) lh.fromUrl(link).url else null
        }.getOrNull()
    }
}
