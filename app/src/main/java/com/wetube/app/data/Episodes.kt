package com.wetube.app.data

/**
 * Finds the other episodes of a series ("الحلقة 14", "Episode 14", "Ep 14"…) and lists them in order.
 */
object Episodes {
    private val marker = Regex(
        "(?:الحلقة|الحلقه|حلقة|حلقه|episode|ep\\.?|epi|part|قسط|الجزء)\\s*[#:\\-]?\\s*(\\d{1,4})",
        RegexOption.IGNORE_CASE,
    )
    private val generic = setOf(
        "مسلسل", "المسلسل", "باكستاني", "الباكستاني", "التركي", "الهندي", "الكوري", "للعرب", "مترجمه", "مدبلجه", "بجودة", "عالية", "تركي", "هندي", "كوري", "مترجم", "مترجمة", "مدبلج", "مدبلجة", "عربي", "العربية", "بالعربي", "باللغة",
        "كامل", "كاملة", "الحلقة", "الحلقه", "حلقة", "full", "episode", "ep", "hd", "official", "drama", "subtitles", "sub",
        "eng", "english", "arabic", "new", "promo", "teaser", "-", "|", "the",
    )

    fun number(title: String): Int? = marker.find(title)?.groupValues?.get(1)?.toIntOrNull()

    private fun words(s: String) = s.lowercase()
        .replace(Regex("[\\[\\](){}|،,:.!؟?\"'«»#\\-_/]"), " ")
        .split(Regex("\\s+")).filter { it.length > 1 && it !in generic && it.toIntOrNull() == null }

    /** The series name: the part of the title around the episode marker, without the generic words. */
    fun seriesKey(title: String): List<String> {
        val seg = title.split('|', '｜').firstOrNull { marker.containsMatchIn(it) } ?: title
        return words(marker.replace(seg, " ")).distinct()
    }

    private fun similar(a: List<String>, b: List<String>): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        val common = a.count { it in b }
        return common >= maxOf(1, kotlin.math.ceil(minOf(a.size, b.size) * 0.6).toInt())
    }

    /** Searches for the series and returns its episodes sorted 1, 2, 3… (empty if this is not an episode). */
    suspend fun find(current: VideoItem): List<Pair<Int, VideoItem>> {
        val n = number(current.title) ?: return emptyList()
        val key = seriesKey(current.title)
        if (key.isEmpty()) return emptyList()
        val arabic = Regex("[\\u0600-\\u06FF]").containsMatchIn(current.title)
        val query = key.joinToString(" ") + if (arabic) " الحلقة" else " episode"
        val found = LinkedHashMap<Int, VideoItem>()
        found[n] = current
        var page = runCatching { YouTubeRepo.search(query) }.getOrNull() ?: return emptyList()
        repeat(4) { round ->
            for (v in page.items) {
                val en = number(v.title) ?: continue
                val sameChannel = current.uploader.isNotBlank() && v.uploader == current.uploader
                if (!similar(key, seriesKey(v.title))) continue
                val prev = found[en]
                if (prev == null || (sameChannel && prev.uploader != current.uploader)) found[en] = v
            }
            if (round == 3 || !page.hasMore) return@repeat
            page = runCatching { YouTubeRepo.searchMore(page) }.getOrNull() ?: return@repeat
        }
        return if (found.size >= 2) found.entries.sortedBy { it.key }.map { it.key to it.value } else emptyList()
    }
}
