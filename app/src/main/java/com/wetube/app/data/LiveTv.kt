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

    suspend fun tv(): List<VideoItem> = coroutineScope {
        val sem = Semaphore(4)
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

    suspend fun movies(): List<VideoItem> = coroutineScope {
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
