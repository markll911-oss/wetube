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

class SearchPage(
    val items: List<VideoItem>, val next: Page?, val handler: SearchQueryHandler?,
    /** Next Dailymotion page to load (0 = no more). */
    val dmNext: Int = 0, val query: String = "",
    /** Offset of the next Odysee page (-1 = no more). */
    val odNext: Int = -1,
    val filter: SearchFilter = SearchFilter(),
) { val hasMore get() = next != null || dmNext > 0 || odNext >= 0 }

/** Mixes two result lists evenly so both sources show up together. */
/**
 * The same video uploaded to several sites shows once: same title (letters and digits only) and nearly the same
 * length. The first copy is kept, so YouTube wins over the other sources.
 */
fun dedupe(items: List<VideoItem>): List<VideoItem> {
    val seen = HashMap<String, MutableList<Long>>()
    val urls = HashSet<String>()
    return items.filter { v ->
        if (!urls.add(v.url)) return@filter false
        val k = v.title.lowercase().filter { it.isLetterOrDigit() }
        if (k.length < 6 || v.durationSec <= 0) return@filter true
        val lens = seen.getOrPut(k) { mutableListOf() }
        val tol = maxOf(5L, v.durationSec / 50)
        if (lens.any { kotlin.math.abs(it - v.durationSec) <= tol }) false else { lens.add(v.durationSec); true }
    }
}

/** One spelling for Arabic words: أ/إ/آ → ا, ة → ه, ى → ي, no harakat, and no leading "ال" on longer words. */
fun normWord(w: String): String {
    var x = w.lowercase()
        .replace(Regex("[إأآٱ]"), "ا").replace('ة', 'ه').replace('ى', 'ي').replace('ؤ', 'و').replace('ئ', 'ي')
        .replace(Regex("[\\u064B-\\u0652\\u0640]"), "") // harakat and tatweel
    if (x.length > 4 && x.startsWith("ال")) x = x.substring(2)
    return x
}

private fun searchWords(s: String) = s.split(Regex("[^\\p{L}\\p{N}]+")).map(::normWord).filter { it.length > 1 }

/**
 * Other sites (VK, Odysee, OK.ru…) sometimes answer a search with unrelated popular videos. Their results are
 * kept only when the title or channel name has the searched words: the word for a one-word search, at least
 * half of them otherwise. YouTube results are left as they are.
 */
fun relevantTo(query: String, items: List<VideoItem>): List<VideoItem> {
    val want = searchWords(query).distinct()
    if (want.isEmpty()) return items
    val need = if (want.size == 1) 1 else (want.size + 1) / 2
    return items.filter { v ->
        if (!Dailymotion.isDm(v.url) && !MoreSources.isExtra(v.url)) return@filter true
        val have = (searchWords(v.title) + searchWords(v.uploader)).toSet()
        want.count { w -> have.any { it == w || (w.length >= 4 && (it.startsWith(w) || w.startsWith(it) && it.length >= 4)) } } >= need
    }
}

fun interleave(a: List<VideoItem>, b: List<VideoItem>): List<VideoItem> {
    if (b.isEmpty()) return a
    if (a.isEmpty()) return b
    val out = ArrayList<VideoItem>(a.size + b.size)
    val step = maxOf(1, a.size / b.size)
    var bi = 0
    a.forEachIndexed { i, v -> out.add(v); if ((i + 1) % step == 0 && bi < b.size) out.add(b[bi++]) }
    while (bi < b.size) out.add(b[bi++])
    return out
}

object YouTubeRepo {
    private val yt get() = ServiceList.YouTube

    /** Short-lived cache: stream URLs expire after a few hours, so we keep them ~1 hour. */
    private val infoCache = ConcurrentHashMap<String, Pair<Long, StreamInfo>>()

    fun bestThumb(images: List<Image>?): String? {
        if (images.isNullOrEmpty()) return null
        val sized = images.filter { it.height > 0 }
        if (Settings.dataSaver.value) return (sized.minByOrNull { it.height } ?: images.first()).url
        return (sized.filter { it.height in 180..480 }.maxByOrNull { it.height }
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
        /** Dailymotion channels: next page number (0 = no more). */
        val dmNext: Int = 0,
        /** The channel's Playlists tab (each series usually has its own playlist). */
        val playlistsTab: org.schabi.newpipe.extractor.linkhandler.ListLinkHandler? = null,
        val handle: String = "",
        /** The channel's Live tab (live now and past broadcasts). */
        val liveTab: org.schabi.newpipe.extractor.linkhandler.ListLinkHandler? = null,
    )

    /** Any channel tab's videos: first page plus the next-page token. */
    suspend fun channelTab(tab: org.schabi.newpipe.extractor.linkhandler.ListLinkHandler): Pair<List<VideoItem>, Page?> = withContext(Dispatchers.IO) {
        val info = org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo.getInfo(yt, tab)
        map(info.relatedItems) to info.nextPage
    }

    class PlaylistRef(val name: String, val url: String, val thumbnail: String?, val count: Long)

    /** The channel's playlists, in the order the channel shows them. */
    suspend fun channelPlaylists(tab: org.schabi.newpipe.extractor.linkhandler.ListLinkHandler): List<PlaylistRef> = withContext(Dispatchers.IO) {
        val out = ArrayList<PlaylistRef>()
        var info = org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo.getInfo(yt, tab)
        fun take(items: List<InfoItem>) = items.filterIsInstance<org.schabi.newpipe.extractor.playlist.PlaylistInfoItem>()
            .forEach { out.add(PlaylistRef(it.name, it.url, bestThumb(it.thumbnails), it.streamCount)) }
        take(info.relatedItems)
        var next = info.nextPage
        var rounds = 0
        while (next != null && rounds++ < 3) {
            val more = runCatching { org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo.getMoreItems(yt, tab, next) }.getOrNull() ?: break
            take(more.items); next = more.nextPage
        }
        out
    }

    /** A playlist's videos in its own order; [all] follows every page. */
    suspend fun playlistVideos(url: String, all: Boolean = false): List<VideoItem> = withContext(Dispatchers.IO) {
        val info = org.schabi.newpipe.extractor.playlist.PlaylistInfo.getInfo(yt, url)
        val out = ArrayList(map(info.relatedItems))
        var next = info.nextPage
        var rounds = 0
        while (all && next != null && rounds++ < 20) {
            val more = runCatching { org.schabi.newpipe.extractor.playlist.PlaylistInfo.getMoreItems(yt, url, next) }.getOrNull() ?: break
            out.addAll(map(more.items)); next = more.nextPage
        }
        out
    }

    suspend fun channel(url: String): ChannelPage = withContext(Dispatchers.IO) {
        if (Dailymotion.isDm(url)) return@withContext Dailymotion.channel(url)
        val info = org.schabi.newpipe.extractor.channel.ChannelInfo.getInfo(yt, url)
        val tab = info.tabs.firstOrNull { it.contentFilters.contains(org.schabi.newpipe.extractor.channel.tabs.ChannelTabs.VIDEOS) }
            ?: info.tabs.firstOrNull()
        val tabInfo = tab?.let { runCatching { org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo.getInfo(yt, it) }.getOrNull() }
        ChannelPage(
            Channel(info.url, info.name, bestThumb(info.avatars)),
            bestThumb(info.banners), info.subscriberCount, info.description,
            map(tabInfo?.relatedItems ?: emptyList()).map { it.copy(uploader = it.uploader.ifBlank { info.name }, uploaderUrl = it.uploaderUrl ?: info.url) },
            tab, tabInfo?.nextPage,
            playlistsTab = info.tabs.firstOrNull { it.contentFilters.contains(org.schabi.newpipe.extractor.channel.tabs.ChannelTabs.PLAYLISTS) },
            liveTab = info.tabs.firstOrNull { it.contentFilters.contains(org.schabi.newpipe.extractor.channel.tabs.ChannelTabs.LIVESTREAMS) },
            handle = runCatching { info.url.substringAfter("/@", "").substringBefore('/').let { if (it.isBlank()) "" else "@$it" } }.getOrDefault(""),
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

    /** One search over YouTube, Dailymotion, Odysee, OK.ru, VK and archive.org together, results mixed. */
    /**
     * The same search often comes from several places (series episodes, autoplay, related videos): it is kept
     * for 10 minutes, so YouTube is not asked again and again (too many requests get the internet blocked).
     */
    private val searchCache = ConcurrentHashMap<String, Pair<Long, SearchPage>>()

    /** YouTube refused us as a "bot": background lookups pause until then, so the block can wear off. */
    @Volatile var blockedUntil = 0L
    val youTubeResting get() = System.currentTimeMillis() < blockedUntil

    /**
     * Resting, or asked a lot within the hour: only what the viewer opens goes to YouTube then, nothing on a guess.
     * YouTube publishes no limit; this one is well above an evening of plain watching.
     */
    val saving get() = youTubeResting || com.wetube.app.net.Asked.lastHour() >= MANY
    private const val MANY = 200
    private const val REST = 30 * 60 * 1000L
    @Volatile private var rest = REST
    @Volatile var log: (String) -> Unit = {}

    fun isRefusal(e: Throwable?): Boolean {
        val m = (e?.message ?: "") + (e?.cause?.message ?: "")
        return m.contains("not a bot", true) || m.contains("LOGIN_REQUIRED") || m.contains("429") || m.contains("Too Many Requests", true)
    }

    /**
     * Called with any YouTube error: a "sign in / not a bot" refusal starts a rest of 30 minutes, and each further one
     * after it is twice as long, up to 4 hours. The viewer's own tries during a rest do not make it longer.
     */
    @Synchronized fun noteError(e: Throwable?) {
        if (!isRefusal(e) || youTubeResting) return
        blockedUntil = System.currentTimeMillis() + rest
        log("youtube refuses this home: background requests rest for ${rest / 60_000} min, ${com.wetube.app.net.Asked.lastHour()} requests in the last hour")
        rest = minOf(rest * 2, 8 * REST)
    }

    /** YouTube gave a video again. */
    @Synchronized fun noteWorks() { blockedUntil = 0; rest = REST }

    /** [skipYouTube]: search only the other sources (used for background lookups while YouTube is resting). */
    suspend fun search(query: String, filter: SearchFilter = SearchFilter(), skipYouTube: Boolean = false): SearchPage {
        val k = query.trim().lowercase() + "|" + filter.key + if (skipYouTube) "|noyt" else ""
        searchCache[k]?.let { (t, page) -> if (System.currentTimeMillis() - t < 10 * 60 * 1000) return page }
        return searchFresh(query, filter, skipYouTube).also { page ->
            if (page.items.isNotEmpty()) {
                if (searchCache.size > 200) searchCache.clear()
                searchCache[k] = System.currentTimeMillis() to page
            }
        }
    }

    private suspend fun searchFresh(query: String, filter: SearchFilter, skipYouTube: Boolean): SearchPage = kotlinx.coroutines.coroutineScope {
        // Sources stopped in the weekly check (or turned off online) are skipped, so search stays fast.
        val on = SourceStatus::ok
        val dm = async(Dispatchers.IO) { if (on("dailymotion")) runCatching { Dailymotion.search(query, 1, filter) }.getOrNull() else null }
        val od = async(Dispatchers.IO) { if (on("odysee")) runCatching { Odysee.search(query, 0) }.getOrNull() else null }
        val ok = async(Dispatchers.IO) { if (on("okru")) runCatching { OkRu.search(query) }.getOrNull() else null }
        val vk = async(Dispatchers.IO) { if (on("vk")) runCatching { Vk.search(query) }.getOrNull() else null }
        val ia = async(Dispatchers.IO) { if (on("archive")) runCatching { Archive.search(query) }.getOrNull() else null }
        val ytRes = withContext(Dispatchers.IO) {
            if (skipYouTube) return@withContext Result.failure<Triple<List<VideoItem>, Page?, SearchQueryHandler>>(Exception("YouTube resting"))
            runCatching {
                val handler = yt.searchQHFactory.fromQuery(query, listOf("videos"), "")
                // Filters chosen (sort, upload date, length): YouTube is asked with its own filter.
                val info = if (filter.isDefault) SearchInfo.getInfo(yt, handler)
                    else FilteredSearch.search(yt, handler, filter.youTubeParams())
                Triple(map(info.relatedItems), info.nextPage, handler)
            }
        }
        val d = dm.await(); val o = od.await(); val k = ok.await(); val v = vk.await(); val a = ia.await()
        ytRes.exceptionOrNull()?.let(::noteError)
        val y = ytRes.getOrNull()
        if (y == null && d == null && o == null && k == null && v == null && a == null) throw ytRes.exceptionOrNull() ?: Exception(t("تعذّر البحث", "Search failed"))
        val others = interleave(interleave(o?.first ?: emptyList(), k ?: emptyList()), interleave(v ?: emptyList(), a ?: emptyList()))
        SearchPage(relevantTo(query, interleave(interleave(y?.first ?: emptyList(), d?.first ?: emptyList()), others)), y?.second, y?.third,
            dmNext = if (d?.second == true) 2 else 0, query = query,
            odNext = if (o?.second == true) o.first.size.coerceAtLeast(12) else -1, filter = filter)
    }

    suspend fun searchMore(prev: SearchPage): SearchPage = kotlinx.coroutines.coroutineScope {
        val dm = async(Dispatchers.IO) {
            if (prev.dmNext > 0) runCatching { Dailymotion.search(prev.query, prev.dmNext, prev.filter) }.getOrNull() else null
        }
        val od = async(Dispatchers.IO) {
            if (prev.odNext >= 0) runCatching { Odysee.search(prev.query, prev.odNext) }.getOrNull() else null
        }
        val y = withContext(Dispatchers.IO) {
            val h = prev.handler; val p = prev.next
            if (h != null && p != null) runCatching { SearchInfo.getMoreItems(yt, h, p) }.getOrNull() else null
        }
        val d = dm.await(); val o = od.await()
        SearchPage(relevantTo(prev.query, interleave(interleave(y?.items?.let { map(it) } ?: emptyList(), d?.first ?: emptyList()), o?.first ?: emptyList())),
            y?.nextPage, prev.handler, dmNext = if (d?.second == true) prev.dmNext + 1 else 0, query = prev.query,
            odNext = if (o?.second == true) prev.odNext + 12 else -1, filter = prev.filter)
    }

    suspend fun suggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        runCatching { yt.suggestionExtractor.suggestionList(query) }.getOrDefault(emptyList())
    }

    /** YouTube's trending list with Dailymotion's trending videos mixed in. */
    suspend fun trending(): List<VideoItem> = kotlinx.coroutines.coroutineScope {
        val dm = async(Dispatchers.IO) { if (SourceStatus.ok("dailymotion")) runCatching { Dailymotion.trending() }.getOrDefault(emptyList()) else emptyList() }
        val y = runCatching { ytTrending() }.getOrDefault(emptyList())
        interleave(y, dm.await())
    }

    private suspend fun ytTrending(): List<VideoItem> = withContext(Dispatchers.IO) {
        val kiosks = yt.kioskList
        fun kiosk(id: String) = runCatching {
            val ex = kiosks.getExtractorById(id, null)
            ex.fetchPage()
            map(KioskInfo.getInfo(ex).relatedItems)
        }.getOrDefault(emptyList())
        // The extractor's own first list is live broadcasts, which have their own page here.
        val lists = listOf("trending_music", "trending_movies_and_shows").map { async { kiosk(it) } }.awaitAll()
        val mixed = interleave(lists[0].take(24), lists[1].take(24))
        if (mixed.size >= 12) return@withContext mixed
        // YouTube changes these lists often: a search for what is new fills the page without them.
        val week = SearchFilter(date = SearchDate.WEEK)
        val found = listOf(t("اغاني جديدة", "new songs"), t("مسلسل الحلقة", "new trailers"), t("الأكثر مشاهدة", "most viewed this week"))
            .map { q -> async { runCatching { search(q, week).items }.getOrDefault(emptyList()) } }.awaitAll()
        mixed + interleave(interleave(found[0].take(16), found[1].take(16)), found[2].take(16))
    }

    /** Blocking; call from a background thread. */
    fun streamInfoBlocking(url: String, forceRefresh: Boolean = false): StreamInfo {
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            infoCache[url]?.let { (t, info) -> if (now - t < 60 * 60 * 1000) return info }
        }
        val info = try { StreamInfo.getInfo(yt, url) } catch (e: Exception) { noteError(e); throw e }
        noteWorks()
        // Keep the cache small: drop expired entries, then the oldest ones past 30 videos.
        infoCache.entries.removeIf { now - it.value.first >= 60 * 60 * 1000 }
        while (infoCache.size >= 30) infoCache.entries.minByOrNull { it.value.first }?.let { infoCache.remove(it.key) } ?: break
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

    /** YouTube's own mix that starts with a video: what YouTube would play after it, one by one. */
    suspend fun mix(id: String): List<VideoItem> = playlistVideos("https://www.youtube.com/watch?v=$id&list=RD$id")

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
        if (SourceStatus.onlyYouTube && (Dailymotion.isDm(link) || MoreSources.isExtra(link))) return null
        if (Dailymotion.isDm(link)) return Dailymotion.idOf(link)?.let { Dailymotion.urlOf(it) }
        if (MoreSources.isExtra(link)) return MoreSources.normalize(link)
        return runCatching {
            val lh = yt.streamLHFactory
            if (lh.acceptUrl(link)) lh.fromUrl(link).url else null
        }.getOrNull()
    }
}
