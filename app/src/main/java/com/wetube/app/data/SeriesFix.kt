package com.wetube.app.data

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Finds episodes in a series list that belong to another series (a title that only shares a word, like
 * "خطأ شهرزاد" in the series "خطأ", or a short clip), and looks for the right episode elsewhere.
 */
object SeriesFix {
    class Suspect(val index: Int, val number: Int, val wrong: VideoItem)
    class Fix(val suspect: Suspect, val replacement: VideoItem?)

    /** What most episodes share: series name words, length and uploader. */
    class Profile(val key: List<String>, val medianSec: Long, val uploader: String, val name: String)

    fun profile(items: List<VideoItem>): Profile? {
        val eps = items.filter { Episodes.number(it.title) != null }
        if (eps.size < 3) return null
        val key = eps.map { Episodes.seriesKey(it.title) }.filter { it.isNotEmpty() }
            .groupingBy { it.sorted() }.eachCount().maxByOrNull { it.value }?.key ?: return null
        val lens = eps.map { it.durationSec }.filter { it > 0 }.sorted()
        val median = if (lens.isEmpty()) -1 else lens[lens.size / 2]
        val up = eps.map { it.uploader }.filter { it.isNotBlank() }.groupingBy { it }.eachCount().maxByOrNull { it.value }
        val name = eps.first { Episodes.seriesKey(it.title).sorted() == key }.let { Episodes.seriesName(it.title) }
        return Profile(key, median, if (up != null && up.value * 2 > eps.size) up.key else "", name)
    }

    private fun lengthOk(p: Profile, sec: Long) =
        p.medianSec < 600 || sec <= 0 || (sec >= p.medianSec / 2 && sec <= p.medianSec * 2)

    /** Episodes that do not fit: another series name together with another uploader, or a very different length. */
    fun suspects(items: List<VideoItem>): Pair<Profile, List<Suspect>>? {
        val p = profile(items) ?: return null
        val list = items.mapIndexedNotNull { i, v ->
            val n = Episodes.number(v.title) ?: return@mapIndexedNotNull null
            val otherName = Episodes.seriesKey(v.title).sorted() != p.key
            val otherUploader = p.uploader.isNotBlank() && v.uploader.isNotBlank() && v.uploader != p.uploader
            if ((otherName && otherUploader) || !lengthOk(p, v.durationSec)) Suspect(i, n, v) else null
        }
        return p to list
    }

    /** Blocking: the right episode from Dailymotion, OK.ru, VK, Odysee, or the series' own YouTube channel. */
    fun replacement(p: Profile, s: Suspect, avoid: Set<String>): VideoItem? {
        val arabic = Regex("[\\u0600-\\u06FF]").containsMatchIn(p.name)
        val q = p.name + (if (arabic) " الحلقة " else " episode ") + s.number
        val searches = listOf<Pair<String, () -> List<VideoItem>>>(
            "dailymotion" to { Dailymotion.search(q, 1).first },
            "okru" to { OkRu.search(q) },
            "vk" to { Vk.search(q) },
            "odysee" to { Odysee.search(q, 0).first },
            // YouTube only from the channel the other episodes came from (never from the wrong one's uploader).
            "youtube" to { if (p.uploader.isBlank()) emptyList() else kotlinx.coroutines.runBlocking { YouTubeRepo.search(q) }.items.filter { it.uploader == p.uploader } },
        ).filter { it.first == "youtube" || SourceStatus.ok(it.first) }
        val pool = Executors.newFixedThreadPool(searches.size)
        try {
            val found = searches.map { (_, fn) -> pool.submit(Callable { runCatching { fn() }.getOrDefault(emptyList()) }) }
                .flatMap { runCatching { it.get(30, TimeUnit.SECONDS) }.getOrDefault(emptyList()) }
            return found.filter { c ->
                c.url !in avoid && c.url != s.wrong.url && Episodes.number(c.title) == s.number &&
                    (s.wrong.uploader.isBlank() || c.uploader != s.wrong.uploader) &&
                    Episodes.seriesKey(c.title).sorted() == p.key && lengthOk(p, c.durationSec)
            }.minByOrNull { c ->
                // Same uploader as the series first, then the closest length.
                (if (p.uploader.isNotBlank() && c.uploader == p.uploader) 0L else 1_000_000L) +
                    (if (p.medianSec > 0 && c.durationSec > 0) kotlin.math.abs(c.durationSec - p.medianSec) else 50_000L)
            }
        } finally { pool.shutdownNow() }
    }

    /** Blocking: every suspect with its replacement (null when none was found). */
    fun check(items: List<VideoItem>): List<Fix> {
        val (p, list) = suspects(items) ?: return emptyList()
        val avoid = items.map { it.url }.toSet()
        return list.map { Fix(it, replacement(p, it, avoid)) }
    }
}
