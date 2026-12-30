package com.wetube.tv

import com.wetube.app.data.Streams
import com.wetube.app.data.VideoItem
import com.wetube.app.data.YouTubeRepo
import com.wetube.app.net.Http
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.buffer
import okio.source
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** A video ready for the TV: a DASH manifest (up to 1080p) or, for a broadcast, an HLS playlist, and a plain low quality MP4 when there is one. */
class Playable(val title: String, val mpd: String?, val hls: String?, val mp4: String?, val live: Boolean, val item: VideoItem?, val related: List<VideoItem>, val captions: List<Caption> = emptyList(),
    /** Only what playing needs is known; [Media.details] finds the rest. */
    val short: Boolean = false,
    /** YouTube files it under music. */
    val music: Boolean = false)

/** Finds a YouTube video's streams and passes their bytes on. The TV only ever sees addresses on this computer. */
class Media(
    private val load: (String) -> StreamInfo = { YouTubeRepo.streamInfoBlocking("https://www.youtube.com/watch?v=$it", forceRefresh = true) },
    private val producer: (String) -> Producer.Answer = Producer::ask,
    private val log: (String) -> Unit = {},
    /** The height the viewer chose; 0 for automatic. */
    private val wanted: () -> Int = { 0 },
    /** The viewer's own account, asked only while YouTube refuses to answer without one. */
    private val account: Account? = null,
) {
    private class Entry(val at: Long, val playable: Playable, val producerFirst: Boolean)

    /** One file of a video. Its link is replaced when YouTube stops accepting it; the bytes behind the new one are the same. */
    private class Stream(val video: String, @Volatile var url: String) { var renewals = 0; var renewedAt = 0L; @Volatile var head: Head? = null }

    private val streams = ConcurrentHashMap<String, Stream>()
    private val videos = ConcurrentHashMap<String, Entry>()
    /** Links of a video by the way they were asked for, newest first. */
    private val links = ConcurrentHashMap<String, List<String>>()
    private val next = AtomicInteger()

    /**
     * Blocking. Stream links last a few hours, so a video is looked up again after one.
     * [again]: the TV could not go on with the last answer, so the other set of streams comes first this time.
     */
    fun resolve(id: String, again: Boolean = false): Playable = synchronized(busy.computeIfAbsent(id) { Any() }) { look(id, again) }

    /** One lock for each video: the viewer opening a video that is being made ready waits for that, and YouTube is asked once. */
    private val busy = ConcurrentHashMap<String, Any>()

    private val warming = java.util.concurrent.ThreadPoolExecutor(1, 1, 0, java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.LinkedBlockingDeque(1),
        { r -> Thread(r).apply { isDaemon = true } }, java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy())
    private val warmed = ArrayDeque<Long>()
    private val guessed = ArrayDeque<Long>()
    /** Playing it asks YouTube nothing. */
    fun ready(id: String) = videos[id]?.let { System.currentTimeMillis() - it.at < KEEP } == true
    /** The last lookup took only one request. */
    @Volatile private var quick = true

    /**
     * Gets a video ready that will probably be played next, so it starts at once. One at a time and not many a minute,
     * because YouTube blocks a home that asks for too much. [sure]: it comes next by itself; otherwise the viewer only
     * rests on it, which happens far more often than playing it.
     */
    fun warm(id: String, sure: Boolean = true) {
        if (ready(id) || YouTubeRepo.youTubeResting && !(sure && account?.ready == true)) return
        if (!sure) synchronized(guessed) {
            val now = System.currentTimeMillis()
            while (guessed.isNotEmpty() && now - guessed.first() > 3600_000) guessed.removeFirst()
            if (!quick || YouTubeRepo.saving || guessed.size >= 40 || guessed.count { now - it < 60_000 } >= 5) return
            guessed += now
        }
        synchronized(warmed) {
            val now = System.currentTimeMillis()
            while (warmed.isNotEmpty() && now - warmed.first() > 60_000) warmed.removeFirst()
            if (warmed.size >= if (quick) 20 else 8) return
            warmed += now
        }
        warming.execute { runCatching { resolve(id) }.onFailure { log("not ready yet $id: ${it.message}") } }
    }

    /** YouTube refuses this home, and the viewer has signed in for that. */
    private fun signed() = YouTubeRepo.youTubeResting && account?.ready == true

    /**
     * The quick way, and the account's when that is refused. During a rest the account comes first, so the refused way is
     * left alone until the rest is over.
     */
    private fun ask(id: String): Producer.Answer {
        val a = account?.takeIf { it.signedIn } ?: return producer(id)
        if (!YouTubeRepo.youTubeResting) try { return producer(id) } catch (e: Exception) { if (!YouTubeRepo.isRefusal(e)) throw e; YouTubeRepo.noteError(e) }
        if (!a.ready) throw Account.SignedOut()
        return a.ask(id).also { log("streams $id: with the account") }
    }

    private fun broadcast(a: Producer.Answer) = if (!signed() || !a.live || a.hls == null) null
        else Playable(a.title, null, playlist(a.hls), null, true, null, emptyList(), a.captions, short = true)

    private fun look(id: String, more: Boolean): Playable {
        val old = videos[id]
        // Never answered before: trying again is a first try, with its one quick request.
        val again = more && old != null && !signed()
        if (!more && old != null && System.currentTimeMillis() - old.at < KEEP) return old.playable
        val producerFirst = if (again && old != null) !old.producerFirst else true
        val started = System.currentTimeMillis()
        val asked = if (again) null else runCatching { ask(id) }
        asked?.getOrNull()?.let { short(id, it) ?: broadcast(it) }.also { quick = again || it != null }?.let {
            log("streams $id: short, ${System.currentTimeMillis() - started} ms")
            keep(id, Entry(System.currentTimeMillis(), it, true)); return it
        }
        // The other way was refused lately too: one try is enough, more would only keep the block going.
        asked?.exceptionOrNull()?.let { if (YouTubeRepo.youTubeResting && (YouTubeRepo.isRefusal(it) || account?.signedIn == true)) throw it }
        // Both ways are asked together: the viewer waits for the slower one, not for the sum.
        val other = java.util.concurrent.CompletableFuture.supplyAsync({ asked ?: runCatching { ask(id) } }, { Thread(it).apply { isDaemon = true }.start() })
        val info = load(id)
        val own = urls(info)
        val second = other.get().onFailure { log("producer $id: ${it.message}") }.getOrNull()
        val formats = second?.formats.orEmpty()
        links[id] = formats.map { it.getString("url") } + own
        val live = info.streamType == StreamType.LIVE_STREAM || info.streamType == StreamType.AUDIO_LIVE_STREAM
        val mp4 = if (live) null else Streams.muxed(info).firstOrNull()?.let { register(id, it.content) }
        var used = "extractor"
        val hls = listOf("producer" to second?.hls, "extractor" to info.hlsUrl).let { if (producerFirst) it else it.reversed() }
            .firstOrNull { live && !it.second.isNullOrEmpty() }?.let { used = it.first; playlist(it.second!!) }
        if (!live && producerFirst && Producer.apply(info, formats)) used = "producer"
        val mpd = if (live) null else Streams.buildDashManifest(info)?.let { xml ->
            BASE_URL.replace(xml) { m -> "<BaseURL>${register(id, m.groupValues[1].replace("&amp;", "&"))}</BaseURL>" }
        }
        check(mpd != null || hls != null || mp4 != null) { "no playable streams" }
        log("streams $id: $used, ${formats.size} + ${own.size} links, ${System.currentTimeMillis() - started} ms")
        val p = Playable(info.name, mpd, hls, mp4, live, runCatching { YouTubeRepo.toItem(info) }.getOrNull(), runCatching { YouTubeRepo.related(info) }.getOrDefault(emptyList()),
            Captions.merge(second?.captions.orEmpty(), captions(info)), music = music(info))
        keep(id, Entry(System.currentTimeMillis(), p, producerFirst))
        return p
    }

    private fun keep(id: String, e: Entry) {
        if (videos.size > 300) videos.entries.removeIf { System.currentTimeMillis() - it.value.at > KEEP }
        videos[id] = e
    }

    /**
     * What playing needs from one quick request: the extractor takes several, one after another, and most of that time
     * goes to things shown beside the video. Null when the quick answer is not enough, as for a broadcast.
     */
    private fun short(id: String, a: Producer.Answer): Playable? {
        if (a.live || a.seconds <= 0) return null
        val info = StreamInfo(ServiceList.YouTube.serviceId, id, id, StreamType.VIDEO_STREAM, id, a.title, 0).apply { duration = a.seconds; videoStreams = emptyList() }
        if (!Producer.apply(info, a.formats)) return null
        links[id] = a.formats.map { it.getString("url") }
        val xml = Streams.buildDashManifest(info) ?: return null
        val keys = HashMap<String, String>()
        val mpd = BASE_URL.replace(xml) { m -> val u = m.groupValues[1].replace("&amp;", "&"); "<BaseURL>${register(id, u).also { keys[u] = it.substringAfterLast('/') }}</BaseURL>" }
        // The TV's player starts with this one, see player.js.
        val videos = Streams.avcVideoOnly(info); val top = minOf(START, wanted().takeIf { it > 0 } ?: START)
        (videos.firstOrNull { it.height <= top } ?: videos.lastOrNull())?.let { ahead(keys[it.content], 900_000) }
        Streams.bestM4aAudio(info)?.let { ahead(keys[it.content], 160_000) }
        return Playable(a.title, mpd, null, null, false, null, emptyList(), a.captions, short = true)
    }

    /** The videos' beginnings kept in memory, newest last. */
    private val heads = ArrayDeque<Stream>()

    private fun ahead(key: String?, most: Int) {
        val s = streams[key ?: return] ?: return
        val size = minOf(size(key) ?: return, most.toLong()).toInt()
        s.head = Head(size) { fetch(s, "bytes=0-${size - 1}").let { r -> if (r.isSuccessful) r.body.byteStream() else { r.close(); throw java.io.IOException("HTTP ${r.code}") } } }
        synchronized(heads) { heads += s; while (heads.size > 24) heads.removeFirst().head = null }
    }

    /** Blocking. The video with its related videos and captions, which take longer to find than its streams. */
    fun details(id: String): Playable {
        val p = resolve(id)
        if (!p.short || YouTubeRepo.youTubeResting) return p
        return synchronized(finding.computeIfAbsent(id) { Any() }) {
            val e = videos[id]
            if (e == null || !e.playable.short) return e?.playable ?: p
            val info = runCatching { load(id) }.onFailure { log("details $id: ${it.message}") }.getOrNull()
            val full = Playable(info?.name ?: p.title, p.mpd, null, null, false, info?.let { runCatching { YouTubeRepo.toItem(it) }.getOrNull() },
                info?.let { runCatching { YouTubeRepo.related(it) }.getOrNull() }.orEmpty(),
                Captions.merge(p.captions, info?.let(::captions).orEmpty()), music = info?.let(::music) == true)
            if (info != null) synchronized(links) { links.computeIfPresent(id) { _, l -> l + urls(info) } }
            // Unless the video was looked up anew in the meantime.
            videos.computeIfPresent(id) { _, now -> if (now === e) Entry(e.at, full, e.producerFirst) else now }
            full
        }
    }
    private val finding = ConcurrentHashMap<String, Any>()

    private fun music(info: StreamInfo) = runCatching { info.category }.getOrNull() == "Music"

    private fun captions(info: StreamInfo) = runCatching { info.subtitles.map { s ->
        val c = Caption(s.languageTag, s.isAutoGenerated, s.content)
        // The extractor's links belong to the client it asks as.
        Caption(c.lang, c.auto, c.url, org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper.getVisionOsUserAgent(null), c)
    } }.getOrDefault(emptyList())

    private fun urls(info: StreamInfo) = (info.videoOnlyStreams + info.audioStreams + info.videoStreams).filter { it.isUrl }.map { it.content }

    private fun register(video: String, url: String): String {
        val key = next.incrementAndGet().toString()
        streams[key] = Stream(video, url)
        return "/media/$key"
    }

    /** An address on this computer for another site's video file. */
    fun file(url: String) = register("", url)

    /**
     * Files and playlists named by HLS playlists, by link. A broadcast names new ones all the time,
     * so those not asked for lately are forgotten.
     */
    private val named = object : LinkedHashMap<String, String>(1024, .75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String>) = (size > 30_000).also { if (it) streams.remove(e.value) }
    }

    private fun name(url: String): String = synchronized(named) {
        named.getOrPut(url) { next.incrementAndGet().toString().also { streams[it] = Stream("", url) } }
    }

    /** An address on this computer for an HLS playlist. */
    fun playlist(url: String) = "/hls/${name(url)}.m3u8"

    /** The playlist behind [key] with every link in it leading through this computer; null for an unknown key. */
    fun hls(key: String): String? {
        val url = streams[key]?.url ?: return null
        val (base, text) = Http.media.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("playlist HTTP ${r.code}")
            r.request.url to r.body.string()
        }
        val master = "#EXT-X-STREAM-INF" in text
        fun local(ref: String): String {
            val u = base.resolve(ref.trim()) ?: return ref
            // The player tells the kind of a piece by its ending.
            return if (master) playlist(u.toString()) else "/media/${name(u.toString())}." + (ENDING.find(u.encodedPath)?.groupValues?.get(1) ?: "ts")
        }
        return text.lineSequence().joinToString("\n") { l ->
            if (l.isBlank()) l else if (l.startsWith("#")) URI.replace(l) { "URI=\"${local(it.groupValues[1])}\"" } else local(l)
        }
    }

    /**
     * Opens a stream registered by [resolve], or null for an unknown key. The caller closes it.
     * When YouTube refuses a link part-way through a video, the same bytes are asked for through another link,
     * so the TV does not notice.
     */
    fun open(key: String, range: String?): Response? {
        val s = streams[key] ?: return null
        val part = range?.let { PART.matchEntire(it) }; val head = s.head
        if (part != null && head != null) {
            val (from, to) = part.destructured.let { (a, b) -> a.toLong() to b.toLong() }
            if (from <= to && to < head.size && head.has(from)) return Response.Builder().request(Request.Builder().url(s.url).build()).protocol(Protocol.HTTP_1_1)
                .code(206).message("Partial Content").header("Content-Range", "bytes $from-$to/*")
                .body(head.read(from.toInt(), to.toInt()).source().buffer().asResponseBody(null, to - from + 1)).build()
        }
        return fetch(s, range)
    }

    private fun fetch(s: Stream, range: String?): Response {
        while (true) {
            val url = s.url
            // Without a range YouTube slows a video's download down, so always ask for one. A piece named by a playlist is asked for as it is.
            val whole = if (s.video.isEmpty()) null else "bytes=0-"
            val r = Http.media.newCall(Request.Builder().url(url).apply { (range ?: whole)?.let { header("Range", it) } }.build()).execute()
            if (!r.isSuccessful && s.video.isEmpty()) log("piece refused ${r.code} ${url.toHttpUrlOrNull()?.run { "$host ${encodedPath.take(60)}" }} range=$range")
            if ((r.code != 403 && r.code != 410) || s.video.isEmpty()) return r
            log("refused ${client(url)} ${r.code} itag=${param(url, "itag")} range=$range")
            if (!renew(s, url)) return r
            r.close()
        }
    }

    /** Gives [s] a link other than [refused]; false when there is none, or after too many in a short time. */
    private fun renew(s: Stream, refused: String): Boolean = synchronized(s) {
        if (s.url != refused) return true // another request already did
        val now = System.currentTimeMillis()
        if (now - s.renewedAt > 60_000) s.renewals = 0
        if (s.renewals >= 3) return false
        s.renewals++; s.renewedAt = now
        fun same(u: String) = u != refused && param(u, "itag") == param(refused, "itag") && param(u, "clen") != null && param(u, "clen") == param(refused, "clen")
        val ready = synchronized(links) {
            // Links this file already used up are dropped, so they are not tried twice.
            links.computeIfPresent(s.video) { _, l -> l - refused }
            links[s.video]?.firstOrNull(::same)
        }
        val url = ready ?: fresh(s.video).firstOrNull(::same)
        if (url == null) { log("no other link for ${s.video} itag=${param(refused, "itag")}"); return false }
        log("renewed ${s.video} itag=${param(url, "itag")} with ${client(url)}")
        s.url = url
        true
    }

    private val asked = ConcurrentHashMap<String, Long>()

    /** Asks YouTube again both ways. Picture and sound are refused together, so one answer serves both for a while. */
    private fun fresh(video: String): List<String> = synchronized(asked) {
        val now = System.currentTimeMillis()
        if (now - (asked[video] ?: 0) > 10_000) {
            asked[video] = now
            links[video] = runCatching { ask(video).formats }.getOrDefault(emptyList()).map { it.getString("url") } +
                (if (signed()) emptyList() else runCatching { urls(load(video)) }.getOrDefault(emptyList()))
        }
        links[video].orEmpty()
    }

    /** Whole size of a stream, which YouTube puts in its link. */
    fun size(key: String): Long? = streams[key]?.let { param(it.url, "clen")?.toLongOrNull() }

    private fun param(url: String, name: String) = url.toHttpUrlOrNull()?.queryParameter(name)
    private fun client(url: String) = param(url, "c") ?: "?"

    companion object {
        /** Height every video starts with, or less when the viewer chose less: few bytes, so the picture comes soon. The player goes up later. */
        private const val START = 480
        private val PART = Regex("bytes=(\\d+)-(\\d+)")
        private const val KEEP = 60 * 60 * 1000L
        private val BASE_URL = Regex("<BaseURL>(.*?)</BaseURL>")
        private val URI = Regex("URI=\"([^\"]*)\"")
        private val ENDING = Regex("\\.(ts|mp4|m4s|m4v|m4a|aac|cmfv|cmfa|key)$")
        private val LINK = Regex("(?:[?&]v=|youtu\\.be/|/shorts/|/embed/|/live/)([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])")

        fun videoId(text: String): String? {
            val s = text.trim()
            return if (Regex("[A-Za-z0-9_-]{11}").matches(s)) s else LINK.find(s)?.groupValues?.get(1)
        }
    }
}
