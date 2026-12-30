package com.wetube.tv

import com.wetube.app.data.Dailymotion
import com.wetube.app.data.Episodes
import com.wetube.app.data.Fallback
import com.wetube.app.data.LiveTv
import com.wetube.app.data.MoreSources
import com.wetube.app.data.SearchDate
import com.wetube.app.data.SearchFilter
import com.wetube.app.data.SearchLength
import com.wetube.app.data.SearchPage
import com.wetube.app.data.SearchSort
import com.wetube.app.data.Settings
import com.wetube.app.data.VideoItem
import com.wetube.app.data.YouTubeRepo
import com.wetube.app.data.dedupe
import com.wetube.app.data.t
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** What the TV's screens ask for. Searching and grouping is the Android app's own code; this only passes it on. */
class Api(private val media: Media, val library: Library, private val log: (String) -> Unit, private val keptFile: File? = null, showsFile: File? = null, val mine: Mine? = null, val movies: Movies? = null) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The saved series. A new episode also becomes the one to go on with, for whoever finished the one before. */
    val shows = Shows(showsFile, log, { seed, update -> Episodes.find(seed, rounds = 8, onUpdate = update) }, Episodes::findEpisode,
        { first, then -> library.change(JSONObject().put("op", "follows").put("url", first.url).put("item", then.toJson())) })

    /** Looks for new episodes while the program runs, one series after another so YouTube is not asked too much. */
    fun watchShows() { scope.launch {
        while (true) {
            for (s in shows.due()) if (!YouTubeRepo.saving) { shows.refresh(s); kotlinx.coroutines.delay(15_000) }
            kotlinx.coroutines.delay(5 * 60_000)
        }
    } }

    /** The viewer's own file [url], from the films or the videos folder. */
    fun own(url: String): File? = mine?.file(url) ?: movies?.file(url)
    private fun afterOwn(url: String) = mine?.after(url).orEmpty().ifEmpty { movies?.after(url).orEmpty() }

    private fun mine() = library.toJson().put("shows", shows.list())

    private fun changeShows(o: JSONObject) {
        when (o.getString("op")) {
            "showSave" -> VideoItem.fromJson(o.getJSONObject("item")).let { seed ->
                val h = hunts[seed.url]
                val s = shows.add(seed, o.optString("name"), h?.found.orEmpty())
                if (!s.complete) scope.launch {
                    // The search the TV started already goes on: its result is taken, not asked for twice.
                    if (h != null) { while (!h.done) kotlinx.coroutines.delay(300); if (h.found.size > 1) { s.asked = System.currentTimeMillis(); shows.put(s, h.found, over = true); return@launch } }
                    shows.refresh(s)
                }
            }
            "showDrop" -> shows.drop(o.getString("id"))
            "showSeen" -> shows.looked(o.getString("id"))
        }
    }

    /** More of a list the TV is showing: each part is read when the viewer gets near the end. */
    private class Part(val items: List<VideoItem>, val more: (suspend () -> Part)?)
    private val next = AtomicInteger()
    private val parts: MutableMap<String, suspend () -> Part> = Collections.synchronizedMap(object : LinkedHashMap<String, suspend () -> Part>() {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, suspend () -> Part>) = size > 200
    })

    private fun Part.put(o: JSONObject = JSONObject()): JSONObject {
        o.put("items", array(items))
        more?.let { val key = next.incrementAndGet().toString(); parts[key] = it; o.put("more", key) }
        return o
    }

    private fun array(items: List<VideoItem>) = JSONArray(items.map { it.toJson() })

    private class Kept(val at: Long, val value: JSONObject)
    private val kept = ConcurrentHashMap<String, Kept>().also { m ->
        runCatching { JSONObject(keptFile!!.readText()).let { o -> o.keySet().forEach { k -> m[k] = Kept(o.getJSONObject(k).getLong("at"), o.getJSONObject(k).getJSONObject("value")) } } }
    }
    private val loading: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /**
     * Keeps an answer that has videos. For an hour it is given as it is; for a day it is given at once too, and
     * a newer one is fetched behind it, so a screen never waits for YouTube when there is something to show.
     */
    private suspend fun keep(key: String, load: suspend () -> List<VideoItem>): JSONObject {
        suspend fun fresh() = JSONObject().put("items", array(load())).also { o ->
            if (o.getJSONArray("items").isEmpty) return@also
            kept[key] = Kept(System.currentTimeMillis(), o)
            keptFile?.let { f -> synchronized(kept) { runCatching {
                f.writeText(JSONObject(kept.filterValues { System.currentTimeMillis() - it.at < DAY }.mapValues { (_, v) -> JSONObject().put("at", v.at).put("value", v.value) }).toString())
            } } }
        }
        val old = kept[key]
        val age = System.currentTimeMillis() - (old?.at ?: 0)
        if (old == null || age > DAY && !YouTubeRepo.youTubeResting) return fresh()
        if (age > 60 * 60_000 && !YouTubeRepo.saving && loading.add(key)) scope.launch { try { fresh() } catch (e: Exception) { log("$key: $e") } finally { loading.remove(key) } }
        return old.value
    }

    /** Called when the program starts, so the first screen is ready before the TV asks. */
    fun getReady() { scope.launch { listOf("home", "foryou").forEach { runCatching { answer(it, emptyMap()) { JSONObject() } } } } }

    /** YouTube's mixes for the last videos watched, without those already seen. */
    private suspend fun forYou(): List<VideoItem> {
        val seen = library.watched()
        val from = seen.filter { "youtu" in it.url && Episodes.number(it.title) == null }.take(3).mapNotNull { Media.videoId(it.url) }
        val lists = from.map { id -> runCatching { YouTubeRepo.mix(id).take(15) }.getOrDefault(emptyList()) }
        val old = seen.map { it.url }.toSet()
        return dedupe((0 until 15).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }).filter { it.url !in old }.take(24)
    }

    /** Null for an unknown address. */
    fun answer(path: String, q: Map<String, String>, body: () -> JSONObject): JSONObject? = runBlocking(Dispatchers.IO) {
        fun arg(name: String) = q[name].orEmpty()
        when (path) {
            "library" -> mine()
            "change" -> body().let { o -> if (o.getString("op").startsWith("show")) changeShows(o) else library.change(o); mine() }
            "home" -> keep("home") { dedupe(YouTubeRepo.trending()) }
            "foryou" -> keep("foryou") { forYou() }
            "feed" -> library.subscriptions().let { subs -> if (subs.isEmpty()) JSONObject().put("items", JSONArray()) else keep("feed " + subs.map { it.url }) { YouTubeRepo.feed(subs) } }
            "suggest" -> JSONObject().put("items", JSONArray(YouTubeRepo.suggestions(arg("q")).take(6)))
            "search" -> search(arg("q").trim(), SearchFilter(
                SearchSort.entries.firstOrNull { it.name == arg("sort") } ?: SearchSort.RELEVANCE,
                SearchDate.entries.firstOrNull { it.name == arg("date") } ?: SearchDate.ANY,
                SearchLength.entries.firstOrNull { it.name == arg("length") } ?: SearchLength.ANY))
            "more" -> parts[arg("key")]?.let { it().put() } ?: JSONObject().put("items", JSONArray())
            "live" -> live(arg("i").toIntOrNull(), arg("force") == "1")
            "channel" -> channel(arg("url"))
            "shows" -> shows(arg("url"))
            "broadcasts" -> broadcasts(arg("url"))
            "playlist" -> JSONObject().put("items", array(YouTubeRepo.playlistVideos(arg("url"), all = true)))
            "series" -> series(VideoItem.fromJson(body()))
            "play" -> body().let { play(VideoItem.fromJson(it.getJSONObject("item")), it.optBoolean("again"), it.optBoolean("look")) }
            "next" -> body().let { b ->
                val skip = b.optJSONArray("skip")?.map { it.toString() }.orEmpty().toSet()
                following(VideoItem.fromJson(b.getJSONObject("item")), skip)
            }
            "details" -> body().let { b ->
                val item = VideoItem.fromJson(b.getJSONObject("item")); val p = media.details(checkNotNull(Media.videoId(item.url)))
                describe(full(p, item)).put("music", p.music).put("related", beside(p))
            }
            "movies" -> movies?.list(arg("dir"), arg("again") == "1") ?: JSONObject().put("items", JSONArray())
            "mine" -> mine?.list() ?: JSONObject().put("groups", JSONArray())
            "warm" -> { Media.videoId(arg("url"))?.takeIf { "youtu" in arg("url") }?.let { media.warm(it, sure = arg("sure") == "1") }; JSONObject() }
            "captions" -> if (Mine.owns(arg("url"))) JSONObject().put("items", Captions.list(own(arg("url"))?.let(Subtitles::of).orEmpty(), Settings.isEnglish)) else JSONObject().put("items", Media.videoId(arg("url"))?.takeIf { "youtu" in arg("url") }?.let { Captions.list(media.details(it).captions, Settings.isEnglish) } ?: JSONArray())
            "caption" -> JSONObject().put("cues", Captions.read((if (Mine.owns(arg("url"))) Subtitles.of(checkNotNull(own(arg("url"))) { "no file" }) else media.details(checkNotNull(Media.videoId(arg("url")))).captions)[arg("i").toInt()], arg("to"), log))
            else -> null
        }
    }

    private suspend fun search(query: String, filter: SearchFilter): JSONObject {
        require(query.isNotEmpty()) { "empty search" }
        val first = searchPart(query, filter, YouTubeRepo.search(query, filter))
        val groups = Episodes.groups(first.items)
        return first.put().put("series", JSONArray(groups.map { g ->
            JSONObject().put("name", g.name).put("count", g.count).put("thumb", g.thumbnail ?: "").put("seed", g.seed.toJson())
        }))
    }

    /** Reads up to four pages at once when filters left only a few videos. */
    private suspend fun searchPart(query: String, filter: SearchFilter, first: SearchPage): Part {
        var page = first; var read = 0
        val found = ArrayList(page.items)
        while (page.hasMore && read < 4 && filter.apply(found).size < 8) {
            page = runCatching { YouTubeRepo.searchMore(page) }.getOrNull() ?: break
            found += page.items; read++
        }
        var items = filter.apply(dedupe(found))
        if (filter.sort == SearchSort.RELEVANCE && (MOVIES.containsMatchIn(query) || items.count { Episodes.number(it.title) != null } >= 3)) items = byLength(items)
        val last = page
        return Part(items, if (!last.hasMore) null else { { searchPart(query, filter, YouTubeRepo.searchMore(last)) } })
    }

    private fun live(i: Int?, force: Boolean): JSONObject = runBlocking {
        val extra = LiveTv.sections
        if (i == null) return@runBlocking JSONObject().put("sections", JSONArray(
            listOf(t("القنوات التلفزيونية", "TV channels"), t("قنوات الأفلام والمسلسلات", "Movie and series channels")) + extra.map { t(it.ar, it.en) }))
        JSONObject().put("items", array(when (i) { 0 -> LiveTv.tv(force); 1 -> LiveTv.movies(force); else -> extra.getOrNull(i - 2)?.let { LiveTv.load(it, force) }.orEmpty() }))
    }

    private val channels = ConcurrentHashMap<String, Pair<Long, YouTubeRepo.ChannelPage>>()

    private suspend fun page(url: String): YouTubeRepo.ChannelPage {
        channels[url]?.let { (at, p) -> if (System.currentTimeMillis() - at < 10 * 60_000) return p }
        if (channels.size > 50) channels.clear()
        return YouTubeRepo.channel(url).also { channels[url] = System.currentTimeMillis() to it }
    }

    private suspend fun channel(url: String): JSONObject {
        val p = page(url)
        return Part(p.videos, channelMore(url, p, p.next, p.dmNext)).put().put("channel", p.channel.toJson()).put("handle", p.handle)
            .put("subscribers", p.subscribers).put("banner", p.banner ?: "").put("description", p.description.orEmpty().take(400)).put("live", p.liveTab != null)
    }

    private fun channelMore(url: String, p: YouTubeRepo.ChannelPage, next: org.schabi.newpipe.extractor.Page?, dmNext: Int): (suspend () -> Part)? {
        val user = Dailymotion.userOf(url); val tab = p.tab
        return when {
            dmNext > 0 && user != null -> { { Dailymotion.channelVideos(user, dmNext).let { (v, more) -> Part(v, channelMore(url, p, null, if (more) dmNext + 1 else 0)) } } }
            next != null && tab != null -> { { YouTubeRepo.channelMore(tab, next).let { (v, n) -> Part(v, channelMore(url, p, n, 0)) } } }
            else -> null
        }
    }

    /** The channel's playlists; without any, its videos grouped by series. */
    private suspend fun shows(url: String): JSONObject {
        val p = page(url)
        val lists = p.playlistsTab?.let { tab -> runCatching { YouTubeRepo.channelPlaylists(tab) }.getOrNull() }.orEmpty().filter { it.count != 0L }
        if (lists.isNotEmpty()) return JSONObject().put("shows", JSONArray(lists.map {
            JSONObject().put("name", it.name).put("url", it.url).put("thumb", it.thumbnail ?: "").put("count", it.count) }))
        val videos = ArrayList(p.videos)
        var more = channelMore(url, p, p.next, p.dmNext)
        for (i in 1..3) { val part = more?.let { m -> runCatching { m() }.getOrNull() } ?: break; videos += part.items; more = part.more }
        return JSONObject().put("shows", JSONArray(Episodes.sections(videos.distinctBy { it.url }).first.map { (name, eps) ->
            JSONObject().put("name", name).put("seed", eps.first().toJson()).put("thumb", eps.last().thumbnail ?: "").put("count", eps.size) }))
    }

    private suspend fun broadcasts(url: String): JSONObject {
        val tab = page(url).liveTab ?: return JSONObject().put("items", JSONArray())
        fun part(items: List<VideoItem>, n: org.schabi.newpipe.extractor.Page?): Part =
            Part(items, n?.let { { YouTubeRepo.channelMore(tab, it).let { (v, m) -> part(v, m) } } })
        return YouTubeRepo.channelTab(tab).let { (v, n) -> part(v, n) }.put()
    }

    /** A search for all episodes goes on for a while; the TV asks again and shows what was found so far. */
    private class Hunt(val at: Long) { @Volatile var found: List<Pair<Int, VideoItem>> = emptyList(); @Volatile var done = false }
    private val hunts = ConcurrentHashMap<String, Hunt>()

    private fun series(seed: VideoItem): JSONObject {
        shows.of(seed)?.let { s ->
            val h = hunts[s.seed.url]?.takeIf { !it.done }; h?.let { shows.put(s, it.found) }
            if (h == null && !YouTubeRepo.youTubeResting && shows.stale(s)) { scope.launch { shows.refresh(s) }; for (i in 1..20) if (!s.busy) Thread.sleep(5) }
            val done = !s.busy && h == null
            return JSONObject().put("name", s.name).put("saved", s.id).put("done", done).put("items", shows.episodes(s))
        }
        hunts.values.removeIf { it.done && System.currentTimeMillis() - it.at > 30 * 60_000 }
        val h = hunts.computeIfAbsent(seed.url) {
            Hunt(System.currentTimeMillis()).also { h ->
                h.found = listOf((Episodes.number(seed.title) ?: 1) to seed)
                scope.launch {
                    runCatching { Episodes.find(seed, rounds = 8) { h.found = it } }.onSuccess { if (it.isNotEmpty()) h.found = it }.onFailure { log("series: $it") }
                    h.done = true
                }
            }
        }
        val done = h.done // read before the list, so "done" never comes with an older list
        return JSONObject().put("name", Episodes.seriesName(seed.title)).put("done", done)
            .put("items", JSONArray(h.found.map { (n, v) -> v.toJson().put("ep", n) }))
    }

    private suspend fun play(item: VideoItem, again: Boolean, look: Boolean = false): JSONObject {
        if (Mine.owns(item.url)) {
            checkNotNull(own(item.url)) { t("الملف غير موجود. تأكد أن الهارد موصول بالكمبيوتر.", "the file is not there. Check that the disk is connected to the computer.") }
            return JSONObject().put("item", item.toJson()).put("episode", false).put("mp4", Mine.link(item.url)).put("source", "").put("related", array(afterOwn(item.url).take(20)))
        }
        val id = if (item.url.contains("youtu")) Media.videoId(item.url) else null
        if (id == null) return other(item, item)
        // A look is a guess; the picture stays as it is.
        if (look && YouTubeRepo.saving && !media.ready(id)) throw IllegalStateException("YouTube is resting")
        val p = try { media.resolve(id, again) } catch (e: Exception) {
            log("youtube $id: ${e.javaClass.simpleName}: ${e.message}")
            YouTubeRepo.noteError(e)
            if (look) throw e
            // YouTube refused it: play the same video from another source when one has it.
            val alt = runCatching { Fallback.find(item) }.getOrNull() ?: throw e
            log("playing ${alt.url} instead")
            return other(alt, item)
        }
        log("video $id: dash=${p.mpd != null} hls=${p.hls != null} mp4=${p.mp4 != null}")
        return describe(full(p, item)).put("short", p.short).put("music", p.music).put("mpd", p.mpd?.let { "/mpd/$id" }).put("hls", p.hls).put("mp4", p.mp4).put("live", p.live).put("source", "YouTube")
            .put("related", beside(p))
    }

    private fun full(p: Playable, item: VideoItem) = p.item?.let { it.copy(url = item.url, title = it.title.ifBlank { item.title }, thumbnail = item.thumbnail ?: it.thumbnail,
        uploader = it.uploader.ifBlank { item.uploader }, viewCount = if (it.viewCount > 0) it.viewCount else item.viewCount) } ?: item.copy(title = p.title.ifBlank { item.title })
    private fun beside(p: Playable) = array(p.related.filter { it.durationSec != 0L }.take(20))

    /** Another site's video [v]; [wanted] is the one the viewer picked. */
    private fun other(v: VideoItem, wanted: VideoItem): JSONObject {
        val (link, hls) = if (Dailymotion.isDm(v.url)) Dailymotion.hlsUrl(v.url) to true else MoreSources.playUrl(v.url)
        val known = if (wanted.title.isBlank() || wanted.title == "…") (if (MoreSources.isHls(v.url)) MoreSources.hlsDetails(v.url) else MoreSources.details(v.url)) ?: wanted else wanted
        return describe(known).put(if (hls) "hls" else "mp4", if (hls) media.playlist(link) else media.file(link)).put("source", MoreSources.label(v.url)).put("related", JSONArray())
    }

    private fun describe(v: VideoItem) = JSONObject().put("item", v.toJson()).put("episode", Episodes.number(v.title) != null)

    /**
     * What to play after [cur], in order: for an episode the next one first; otherwise YouTube's own mix, as its
     * "up next" does, or related videos when it gives none.
     */
    private suspend fun following(cur: VideoItem, skip: Set<String>): JSONObject {
        // The viewer's own file: the next one in its folder. Its name is never searched for anywhere.
        if (Mine.owns(cur.url)) return JSONObject().put("items", array(afterOwn(cur.url).take(30)))
        val id = if ("youtu" in cur.url) Media.videoId(cur.url) else null
        val ep = Episodes.number(cur.title)
        val episode = if (ep == null) null else {
            val found = Episodes.find(cur, rounds = 2, fillGaps = false); val later = found.firstOrNull { it.first > ep }
            // A gap in the list: look for the missing episode by its number before skipping it.
            if (later?.first == ep + 1) later.second else Episodes.findEpisode(cur, ep + 1, found.map { it.second }) ?: later?.second
        }
        val mix = if (episode != null || id == null || YouTubeRepo.youTubeResting) emptyList() else runCatching { YouTubeRepo.mix(id) }.onFailure { log("mix $id: ${it.message}") }.getOrDefault(emptyList())
        val list = mix.ifEmpty { id?.let { runCatching { media.details(it).related }.getOrNull() }.orEmpty() }.ifEmpty { if (episode != null) emptyList() else runCatching { YouTubeRepo.search(cur.title.take(60), skipYouTube = YouTubeRepo.youTubeResting).items }.getOrDefault(emptyList()) }
        val song = cur.durationSec in 1..600
        val fresh = list.filter { it.url.isNotBlank() && it.url != cur.url && it.url !in skip && it.durationSec > 0 }
        // After a song comes a song, not an hour-long video or a few seconds.
        val rest = if (song && mix.isEmpty()) fresh.sortedBy { if (it.durationSec in 60..900) 0 else 1 } else fresh
        val o = JSONObject().put("items", array((listOfNotNull(episode) + rest).distinctBy { it.url }.take(30)))
        // Which episode comes first in the list, or which one was looked for in vain.
        if (ep != null) if (episode != null) o.put("ep", Episodes.number(episode.title)) else o.put("missing", ep + 1)
        return o
    }

    companion object {
        private const val DAY = 24 * 3600_000L
        private val SERIES = Regex("مسلسل|حلقة|حلقه|دراما|series|episode|drama", RegexOption.IGNORE_CASE)
        private val MOVIES = Regex("فيلم|افلام|أفلام|مسلسل|حلقة|حلقه|سهرة|سهره|movie|film|series|episode|drama|season", RegexOption.IGNORE_CASE)

        /** Long videos first, clips under four minutes last. */
        private fun byLength(items: List<VideoItem>) = items.sortedBy { v -> when { v.durationSec >= 20 * 60 -> 0; v.durationSec in 1 until 4 * 60 -> 2; else -> 1 } }
    }
}
