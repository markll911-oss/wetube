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
        "مسلسل", "المسلسل", "مسلسلات", "للعربي", "بالعربي", "باكستانية", "تركية", "هندية", "كورية", "مترجمه", "مترجمة", "اردو", "urdu", "pakistani", "turkish", "indian", "مسلسلات", "drama", "dramas", "من", "مع", "دبلجة", "دبلجه", "مدبلجة", "عربية", "عربيه", "بالعربية", "dubbed", "dub", "series", "season", "الموسم", "باكستاني", "الباكستاني", "التركي", "الهندي", "الكوري", "للعرب", "مترجمه", "مدبلجه", "بجودة", "عالية", "تركي", "هندي", "كوري", "مترجم", "مترجمة", "مدبلج", "مدبلجة", "عربي", "العربية", "بالعربي", "باللغة",
        "كامل", "كاملة", "الحلقة", "الحلقه", "حلقة", "full", "episode", "ep", "hd", "official", "drama", "subtitles", "sub",
        "eng", "english", "arabic", "new", "promo", "teaser", "-", "|", "the",
    )

    fun number(title: String): Int? = marker.find(title)?.groupValues?.get(1)?.toIntOrNull()

    private fun words(s: String) = s.lowercase()
        .replace(Regex("[\\[\\](){}|،,:.!؟?\"'«»#\\-_/]"), " ")
        .split(Regex("\\s+")).filter { it.length > 1 && it !in generic && it.none { c -> c.isDigit() } }

    /**
     * The series name, as words: the words just before the episode marker ("مسلسل باكستاني غير الحلقة 6 مترجم" → [غير]).
     * Text after the marker is usually tags ("مترجم للعربي مسلسلات باكستانية"), so it is ignored. When the marker sits
     * in its own part ("خيانة الزوج | دبلجة عربية | الحلقة 1"), the first other part is used.
     */
    fun seriesKey(title: String): List<String> {
        val parts = title.split('|', '｜', '-', '–').map { it.trim() }.filter { it.isNotEmpty() }
        val seg = parts.firstOrNull { marker.containsMatchIn(it) } ?: title
        val m = marker.find(seg)
        if (m != null) {
            val before = words(seg.substring(0, m.range.first)).distinct()
            if (before.isNotEmpty()) return before
        }
        parts.firstOrNull { !marker.containsMatchIn(it) && words(it).isNotEmpty() }?.let { return words(it).distinct() }
        return if (m != null) words(seg.substring(m.range.last + 1)).distinct() else words(title).distinct()
    }

    /** Same series only when one name is fully contained in the other ("غير" ≠ "ذلك الزيدي"). */
    private fun similar(a: List<String>, b: List<String>): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        val (small, big) = if (a.size <= b.size) a to b else b to a
        return small.all { it in big } && big.size - small.size <= 2
    }

    /** Searches for the series and returns its episodes sorted 1, 2, 3… (empty if this is not an episode). */
    suspend fun find(current: VideoItem, rounds: Int = 4): List<Pair<Int, VideoItem>> {
        val n = number(current.title) ?: return emptyList()
        val key = seriesKey(current.title)
        if (key.isEmpty()) return emptyList()
        val arabic = Regex("[\\u0600-\\u06FF]").containsMatchIn(current.title)
        val query = (if (arabic) "مسلسل " else "") + key.joinToString(" ") + if (arabic) " الحلقة" else " episode"
        val found = LinkedHashMap<Int, VideoItem>()
        found[n] = current
        var page = runCatching { YouTubeRepo.search(query) }.getOrNull() ?: return emptyList()
        repeat(rounds) { round ->
            for (v in page.items) {
                val en = number(v.title) ?: continue
                val sameChannel = current.uploader.isNotBlank() && v.uploader == current.uploader
                if (!similar(key, seriesKey(v.title))) continue
                val prev = found[en]
                if (prev == null || (sameChannel && prev.uploader != current.uploader)) found[en] = v
            }
            if (round == rounds - 1 || !page.hasMore) return@repeat
            page = runCatching { YouTubeRepo.searchMore(page) }.getOrNull() ?: return@repeat
        }
        // The uploader's channel usually has every episode, so look there too.
        current.uploaderUrl?.takeIf { it.isNotBlank() }?.let { ch ->
            runCatching {
                val cp = YouTubeRepo.channel(ch)
                var vids = cp.videos; var nx = cp.next
                repeat(rounds * 2) {
                    for (v in vids) {
                        val en = number(v.title) ?: continue
                        if (en !in found && similar(key, seriesKey(v.title))) found[en] = v
                    }
                    val tab = cp.tab; val p = nx
                    if (tab == null || p == null) return@repeat
                    val more = YouTubeRepo.channelMore(tab, p); vids = more.first; nx = more.second
                }
            }
        }
        return if (found.size >= 2) found.entries.sortedBy { it.key }.map { it.key to it.value } else emptyList()
    }

    /** A readable series name from an episode title ("مسلسل X الحلقة 5 مترجمة" → "مسلسل X"). */
    fun seriesName(title: String): String {
        val seg = title.split('|', '｜').firstOrNull { marker.containsMatchIn(it) } ?: title
        val m = marker.find(seg) ?: return seg.trim()
        val before = seg.substring(0, m.range.first).trim(' ', '-', '–', ':', '|', '.', '،')
        if (before.isNotBlank() && words(before).isNotEmpty()) return before
        return title.split('|', '｜').map { it.trim() }.firstOrNull { !marker.containsMatchIn(it) && words(it).isNotEmpty() }
            ?: seriesKey(title).joinToString(" ")
    }

    class Group(val name: String, val seed: VideoItem, val count: Int, val thumbnail: String?)

    /** Groups search results that are episodes of the same series (two or more episodes). */
    fun groups(items: List<VideoItem>): List<Group> {
        val buckets = ArrayList<Pair<List<String>, MutableList<VideoItem>>>()
        for (v in items) {
            if (number(v.title) == null) continue
            val k = seriesKey(v.title)
            if (k.isEmpty()) continue
            val b = buckets.firstOrNull { similar(it.first, k) }
            if (b != null) b.second.add(v) else buckets.add(k to mutableListOf(v))
        }
        return buckets.filter { it.second.map { v -> number(v.title) }.distinct().size >= 2 }
            .sortedByDescending { it.second.size }.take(3)
            .map { (_, vs) ->
                val seed = vs.minBy { number(it.title) ?: 0 }
                Group(seriesName(seed.title), seed, vs.size, seed.thumbnail ?: vs.firstNotNullOfOrNull { it.thumbnail })
            }
    }
}
