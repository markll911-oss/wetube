package com.wetube.app.data

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * When YouTube refuses a video (blocked, removed, sign-in required), look for the same video on the other
 * sources: Dailymotion, Odysee, OK.ru and VK. A series episode must have the same series and episode number;
 * anything else must have nearly the same title. When both lengths are known they must be close too.
 */
object Fallback {
    private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 }.toSet()

    private fun matches(want: VideoItem, c: VideoItem): Boolean {
        if (want.durationSec > 0 && c.durationSec > 0) {
            val diff = kotlin.math.abs(want.durationSec - c.durationSec)
            if (diff > maxOf(90L, want.durationSec * 15 / 100)) return false
        }
        val n = Episodes.number(want.title)
        if (n != null) return Episodes.number(c.title) == n && Episodes.sameSeries(want.title, c.title)
        val a = words(want.title); val b = words(c.title)
        if (a.isEmpty() || b.isEmpty()) return false
        return a.intersect(b).size.toDouble() / a.union(b).size >= 0.5
    }

    /** The search words: the series name and episode number for an episode, otherwise the title. */
    private fun query(v: VideoItem): String {
        val n = Episodes.number(v.title)
        if (n != null) {
            val name = Episodes.seriesName(v.title)
            val arabic = Regex("[\\u0600-\\u06FF]").containsMatchIn(v.title)
            return name + (if (arabic) " الحلقة " else " episode ") + n
        }
        return v.title.replace(Regex("[|｜#\\[\\]()]"), " ").replace(Regex("\\s+"), " ").trim().take(80)
    }

    /** Blocking: the best match from the other sources, or null. */
    fun find(v: VideoItem): VideoItem? {
        if (SourceStatus.onlyYouTube || v.title.isBlank() || v.title == "…") return null
        val q = query(v)
        val searches = listOf<Pair<String, () -> List<VideoItem>>>(
            "dailymotion" to { Dailymotion.search(q, 1).first },
            "okru" to { OkRu.search(q) },
            "vk" to { Vk.search(q) },
            "odysee" to { Odysee.search(q, 0).first },
        ).filter { SourceStatus.ok(it.first) }
        val pool = Executors.newFixedThreadPool(searches.size.coerceAtLeast(1))
        try {
            val found = searches.map { (_, fn) -> pool.submit(Callable { runCatching { fn() }.getOrDefault(emptyList()) }) }
                .flatMap { f -> runCatching { f.get(25, TimeUnit.SECONDS) }.getOrDefault(emptyList()) }
            return found.filter { it.url != v.url && matches(v, it) }
                .minByOrNull { if (v.durationSec > 0 && it.durationSec > 0) kotlin.math.abs(v.durationSec - it.durationSec) else 1_000_000 }
                ?.let { it.copy(thumbnail = it.thumbnail ?: v.thumbnail) }
        } finally { pool.shutdownNow() }
    }
}
