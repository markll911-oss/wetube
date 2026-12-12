package com.wetube.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Arabic TV channels that broadcast live on YouTube, plus live movie streams found by search. */
object LiveTv {
    /** Official channels (YouTube handles). A handle that no longer works is simply skipped. */
    private val tvChannels = listOf(
        "@aljazeera", "@AlArabiya", "@skynewsarabia", "@AsharqNews", "@BBCNewsArabic", "@France24_ar",
        "@RTarabic", "@dwarabic", "@AlHadath", "@AlMayadeenNews", "@trtarabi", "@AlGhadTV", "@AlMamlakaTV",
        "@alekhbariyatv", "@dubaitv", "@AbuDhabiTV", "@mbcmasr", "@MBC1", "@CBCEgypt", "@alqaheranews",
        "@SaudiQuranTv", "@SaudiSunnahTv", "@KuwaitTV", "@QatarTV", "@OmanTV", "@BahrainTV", "@AlRayyanTV",
    )

    private fun isLiveNow(v: VideoItem) = v.durationSec <= 0 && !v.isLocal

    /**
     * Extra sections of the Live page (Hindi, Urdu and Bengali): official YouTube channels, either live now
     * ("live") or their latest full-length videos ("videos"). The list is kept online in sources.json, so channels
     * can be added or changed without a new version; the copy below is used until it loads.
     */
    class Section(val ar: String, val en: String, val type: String, val minMinutes: Int, val channels: List<String>)

    @Volatile var sections: List<Section> = listOf(
        Section("قنوات بنغالية مباشر", "Bengali TV live", "live", 0, listOf(
            "@ChanneliLive24", "@NTVDigitalLive", "@atnnewsltd", "@RtvLiveBD", "@somoynews360", "@JamunaTVbd",
            "@EkattorTelevision", "@IndependentTelevision", "@BangladeshTelevision-BTV", "@GTVNewsupdate")),
        Section("أفلام هندية مجانية", "Free Hindi movies", "videos", 60, listOf(
            "@Rajshri", "@UltraMovieParlour", "@UltraBollywood", "@shemaroomovies", "@shemaroo", "@GoldminesTelefilms",
            "@zeecinemachannel", "@ZeeMoviesHindi")),
        Section("أفلام ودراما أردية مجانية", "Free Urdu movies and dramas", "videos", 20, listOf(
            "@ARYFilms", "@HUMTV", "@HarPalGeoOfficial", "@ARYDigitalasia", "@PTVHomeEntertainment", "@tapmadofficial")),
        Section("أفلام بنغالية مجانية", "Free Bengali movies", "videos", 60, listOf(
            "@Bongo-BD", "@BongoBDMovies", "@ChanneliMovies", "@UltraBengali", "@BengaliMoviesAngelDigital", "@hoichoi_Bangladesh")),
    )
        private set

    fun setSections(a: org.json.JSONArray) {
        val list = (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val ch = o.optJSONArray("channels") ?: return@mapNotNull null
            Section(o.optString("title_ar"), o.optString("title_en"), o.optString("type", "live"), o.optInt("min_minutes", 0),
                (0 until ch.length()).map { ch.getString(it) }.filter { it.isNotBlank() })
        }.filter { it.channels.isNotEmpty() && it.ar.isNotBlank() }
        if (list.isNotEmpty()) sections = list
    }

    /** Results kept for 10 minutes, so opening the Live page again doesn't ask YouTube for every channel again. */
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<VideoItem>>>()

    private suspend fun cached(key: String, force: Boolean, load: suspend () -> List<VideoItem>): List<VideoItem> {
        if (!force) cache[key]?.let { (t, v) -> if (System.currentTimeMillis() - t < 10 * 60 * 1000) return v }
        return load().also { if (it.isNotEmpty()) cache[key] = System.currentTimeMillis() to it }
    }

    suspend fun load(s: Section, force: Boolean = false): List<VideoItem> = cached("s:" + s.ar + s.channels.hashCode(), force) { loadFresh(s) }

    /** One section's videos: live streams now, or each channel's latest long videos (newest first). */
    private suspend fun loadFresh(s: Section): List<VideoItem> = coroutineScope {
        val sem = Semaphore(3)
        s.channels.map { h ->
            async(Dispatchers.IO) {
                sem.withPermit {
                    runCatching {
                        val page = YouTubeRepo.channel(if (h.startsWith("http")) h else "https://www.youtube.com/$h")
                        val fix = { v: VideoItem -> v.copy(uploader = v.uploader.ifBlank { page.channel.name }, uploaderAvatar = v.uploaderAvatar ?: page.channel.avatar) }
                        if (s.type == "live") {
                            val lt = page.liveTab ?: return@runCatching emptyList()
                            YouTubeRepo.channelTab(lt).first.filter(::isLiveNow).take(2).map(fix)
                        } else page.videos.filter { it.durationSec >= s.minMinutes * 60L }.take(6).map(fix)
                    }.getOrDefault(emptyList())
                }
            }
        }.awaitAll().let { lists ->
            // Mix the channels (one from each in turn) so no single channel fills the section.
            val out = ArrayList<VideoItem>()
            var i = 0
            while (lists.any { it.size > i }) { lists.forEach { l -> l.getOrNull(i)?.let(out::add) }; i++ }
            out.distinctBy { it.url }
        }
    }

    suspend fun tv(force: Boolean = false): List<VideoItem> = cached("tv", force) { tvFresh() }

    private suspend fun tvFresh(): List<VideoItem> = coroutineScope {
        val sem = Semaphore(3)
        val fromChannels = tvChannels.map { h ->
            async(Dispatchers.IO) {
                sem.withPermit {
                    runCatching {
                        val page = YouTubeRepo.channel("https://www.youtube.com/$h")
                        val lt = page.liveTab ?: return@runCatching emptyList()
                        YouTubeRepo.channelTab(lt).first.filter(::isLiveNow).take(3)
                            .map { it.copy(uploader = it.uploader.ifBlank { page.channel.name }, uploaderAvatar = it.uploaderAvatar ?: page.channel.avatar) }
                    }.getOrDefault(emptyList())
                }
            }
        }
        val fromSearch = listOf("بث مباشر قناة", "البث المباشر الآن قناة", "قناة مباشر 24 ساعة").map { q ->
            async(Dispatchers.IO) { searchLive(q) }
        }
        (fromChannels.awaitAll().flatten() + fromSearch.awaitAll().flatten()).distinctBy { it.url }
    }

    suspend fun movies(force: Boolean = false): List<VideoItem> = cached("movies", force) { moviesFresh() }

    private suspend fun moviesFresh(): List<VideoItem> = coroutineScope {
        listOf("افلام بث مباشر", "قناة افلام مباشر 24 ساعة", "مسلسلات بث مباشر", "كرتون بث مباشر")
            .map { q -> async(Dispatchers.IO) { searchLive(q) } }.awaitAll().flatten().distinctBy { it.url }
    }

    private suspend fun searchLive(q: String): List<VideoItem> = runCatching {
        var page = YouTubeRepo.search(q)
        val out = page.items.filter(::isLiveNow).toMutableList()
        if (page.hasMore) runCatching { YouTubeRepo.searchMore(page) }.getOrNull()?.let { out += it.items.filter(::isLiveNow) }
        out.filterNot { Dailymotion.isDm(it.url) || MoreSources.isExtra(it.url) }
    }.getOrDefault(emptyList())
}
