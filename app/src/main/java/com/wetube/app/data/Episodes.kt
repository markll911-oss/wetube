package com.wetube.app.data

import kotlinx.coroutines.async

/**
 * Finds the other episodes of a series ("الحلقة 14", "Episode 14", "Ep 14"…) and lists them in order.
 */
object Episodes {
    private val marker = Regex(
        "(?:الحلقة|الحلقه|حلقة|حلقه|episode|ep\\.?|epi|part|قسط|الجزء|(?<!\\p{L})ح\\.?(?=\\s*\\d))\\s*[#:\\-]?\\s*(\\d{1,4})",
        RegexOption.IGNORE_CASE,
    )
    private val generic = setOf(
        "مسلسل", "المسلسل", "مسلسلات", "للعربي", "بالعربي", "باكستانية", "تركية", "هندية", "كورية", "مترجمه", "مترجمة", "اردو", "urdu", "pakistani", "turkish", "indian", "مسلسلات", "drama", "dramas", "من", "مع", "دبلجة", "دبلجه", "مدبلجة", "عربية", "عربيه", "بالعربية", "dubbed", "dub", "series", "season", "الموسم", "باكستاني", "الباكستاني", "التركي", "الهندي", "الكوري", "للعرب", "مترجمه", "مدبلجه", "بجودة", "عالية", "تركي", "هندي", "كوري", "مترجم", "مترجمة", "مدبلج", "مدبلجة", "عربي", "العربية", "بالعربي", "باللغة",
        "كامل", "كاملة", "الحلقة", "الحلقه", "حلقة", "full", "episode", "ep", "hd", "official", "drama", "subtitles", "sub",
        "eng", "english", "arabic", "new", "promo", "teaser", "-", "|", "the",
    ).map(::normWord).toSet()

    fun number(title: String): Int? = marker.find(title)?.groupValues?.get(1)?.toIntOrNull()

    /** Name words in one spelling, so "الفرار", "فرار" and "الفرار" with other hamza/taa forms all match. */
    private fun words(s: String) = s.lowercase()
        .replace(Regex("[\\[\\](){}|،,:.!؟?\"'«»#\\-_/]"), " ")
        .split(Regex("\\s+")).map(::normWord).filter { it.length > 1 && it !in generic && it.none { c -> c.isDigit() } }

    /** The name as the uploader wrote it (with "ال"), for searching: sites match the written word, not our spelling. */
    private fun searchName(title: String): String {
        val n = seriesName(title).replace(Regex("^\\s*(?:مسلسل|المسلسل)\\s+"), "")
        val ws = n.split(Regex("[\\s|｜\\-–:،]+")).filter { w -> w.length > 1 && normWord(w) !in generic && w.none { it.isDigit() } }
        return ws.joinToString(" ").ifBlank { seriesKey(title).joinToString(" ") }
    }

    /** Ways to search one episode: as the uploader wrote the name, then our spelling, then with "مسلسل" and "حلقة". */
    private fun episodeQueries(title: String, arabic: Boolean, ep: Int): List<String> {
        val raw = searchName(title); val key = seriesKey(title).joinToString(" ")
        return if (arabic) listOf("$raw الحلقة $ep", "مسلسل $key الحلقة $ep", "$key حلقة $ep").distinct()
        else listOf("$raw episode $ep", "$key ep $ep").distinct()
    }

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

    fun sameSeries(a: String, b: String): Boolean = similar(seriesKey(a), seriesKey(b))

    /** Same series only when one name is fully contained in the other ("غير" ≠ "ذلك الزيدي"). */
    private fun similar(a: List<String>, b: List<String>): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        val (small, big) = if (a.size <= b.size) a to b else b to a
        return small.all { it in big } && big.size - small.size <= 2
    }

    /** Searches for the series and returns its episodes sorted 1, 2, 3… (empty if this is not an episode). */
    suspend fun find(
        current: VideoItem, rounds: Int = 4, fillGaps: Boolean = true,
        onUpdate: ((List<Pair<Int, VideoItem>>) -> Unit)? = null,
    ): List<Pair<Int, VideoItem>> = kotlinx.coroutines.coroutineScope {
        val n = number(current.title) ?: return@coroutineScope emptyList()
        val key = seriesKey(current.title)
        if (key.isEmpty()) return@coroutineScope emptyList()
        val arabic = Regex("[\\u0600-\\u06FF]").containsMatchIn(current.title)
        val query = (if (arabic) "مسلسل " else "") + searchName(current.title) + if (arabic) " الحلقة" else " episode"
        val found = java.util.concurrent.ConcurrentHashMap<Int, VideoItem>()
        found[n] = current
        // One entry per episode: same uploader first, then YouTube, then Dailymotion.
        fun rank(v: VideoItem) = (if (current.uploader.isNotBlank() && v.uploader == current.uploader) 0 else 2) +
            (if (Dailymotion.isDm(v.url)) 1 else 0)
        fun consider(v: VideoItem, only: Int? = null) {
            val en = number(v.title) ?: return
            if (only != null && en != only) return
            if (!similar(key, seriesKey(v.title))) return
            synchronized(found) {
                val prev = found[en]
                if (prev == null || (prev.url != current.url && rank(v) < rank(prev))) found[en] = v
            }
        }
        // Episodes far shorter or longer than the others (a clip, or another series sharing a word) are left out.
        fun sorted(): List<Pair<Int, VideoItem>> {
            val all = found.entries.sortedBy { it.key }.map { it.key to it.value }
            val lens = all.map { it.second.durationSec }.filter { it > 0 }.sorted()
            if (lens.size < 4) return all
            val med = lens[lens.size / 2]
            if (med < 600) return all
            return all.filter { (_, v) -> v.url == current.url || v.durationSec <= 0 || v.durationSec in (med / 2)..(med * 2) }
        }
        fun emit() { if (found.size >= 2) onUpdate?.invoke(sorted()) }

        val first = runCatching { YouTubeRepo.search(query) }.getOrNull()
        if (first != null) {
            var page: SearchPage = first
            for (round in 0 until rounds) {
                page.items.forEach { consider(it) }
                if (round == rounds - 1 || !page.hasMore) break
                page = runCatching { YouTubeRepo.searchMore(page) }.getOrNull() ?: break
            }
            emit()
        }
        // The uploader's channel usually has every episode, so look there too.
        current.uploaderUrl?.takeIf { it.isNotBlank() }?.let { ch ->
            runCatching {
                val cp = YouTubeRepo.channel(ch)
                var vids = cp.videos; var nx = cp.next
                for (i in 0 until rounds * 2) {
                    vids.forEach { consider(it) }
                    val tab = cp.tab; val p = nx
                    if (tab == null || p == null) break
                    val more = YouTubeRepo.channelMore(tab, p); vids = more.first; nx = more.second
                }
            }
            emit()
        }
        // Missing episodes: search each one by its number, in every source together (YouTube, Dailymotion, OK.ru,
        // VK, Odysee, archive.org). When one way of writing the name finds nothing, the next is tried. While YouTube
        // is resting after a block, only the other sources are searched, so the extra searches don't keep it blocked.
        suspend fun lookFor(ep: Int) {
            for ((i, q) in episodeQueries(current.title, arabic, ep).withIndex()) {
                // YouTube understands other spellings by itself, so only the first query goes to it.
                runCatching { YouTubeRepo.search(q, skipYouTube = i > 0 || YouTubeRepo.youTubeResting) }.getOrNull()?.items?.forEach { consider(it, ep) }
                if (found.containsKey(ep)) break
            }
        }
        if (fillGaps) {
            val max = found.keys.maxOrNull() ?: n
            val missing = (1..max).filter { !found.containsKey(it) }.take(60)
            val sem = kotlinx.coroutines.sync.Semaphore(4)
            missing.map { ep ->
                this@coroutineScope.async(kotlinx.coroutines.Dispatchers.IO) {
                    sem.acquire()
                    try { lookFor(ep); emit() } finally { sem.release() }
                }
            }.forEach { it.await() }
            // Episodes after the last one found (YouTube may stop part-way): keep searching every source,
            // a few numbers at a time, until two rounds in a row find nothing.
            var next = (found.keys.maxOrNull() ?: n) + 1
            var empty = 0
            val stopAt = next + 30 // at most 30 episodes beyond the last one found, to keep the searches few
            while (empty < 2 && next <= stopAt) {
                val batch = (next until next + 3).toList()
                batch.map { ep -> this@coroutineScope.async(kotlinx.coroutines.Dispatchers.IO) { lookFor(ep) } }.forEach { it.await() }
                if (batch.none { found.containsKey(it) }) { empty++; next += 3 } else { empty = 0; next = found.keys.max() + 1 }
                emit()
            }
        }
        if (found.size >= 2) sorted() else emptyList()
    }

    /** One episode of the same series by its number, from any source (null when none matches). */
    suspend fun findEpisode(current: VideoItem, ep: Int): VideoItem? {
        val key = seriesKey(current.title)
        if (key.isEmpty()) return null
        val arabic = Regex("[\\u0600-\\u06FF]").containsMatchIn(current.title)
        for ((i, q) in episodeQueries(current.title, arabic, ep).withIndex()) {
            val items = runCatching { YouTubeRepo.search(q, skipYouTube = i > 0 || YouTubeRepo.youTubeResting) }.getOrNull()?.items ?: continue
            items.filter { number(it.title) == ep && similar(key, seriesKey(it.title)) }
                .minByOrNull { (if (current.uploader.isNotBlank() && it.uploader == current.uploader) 0 else 1) }
                ?.let { return it }
        }
        return null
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

    /** Groups search results by series (every series with at least one episode in the results). */
    /** Series in a list of videos, in the order they first appear, each with its episodes in order (1, 2, 3…). */
    fun sections(items: List<VideoItem>): Pair<List<Pair<String, List<VideoItem>>>, List<VideoItem>> {
        val buckets = ArrayList<Pair<List<String>, MutableList<VideoItem>>>()
        val other = ArrayList<VideoItem>()
        for (v in items) {
            val k = if (number(v.title) == null) emptyList() else seriesKey(v.title)
            if (k.isEmpty()) { other.add(v); continue }
            val b = buckets.firstOrNull { similar(it.first, k) }
            if (b != null) b.second.add(v) else buckets.add(k to mutableListOf(v))
        }
        val series = buckets.map { (_, vs) ->
            val sorted = vs.distinctBy { number(it.title) }.sortedBy { number(it.title) ?: 0 }
            seriesName(sorted.first().title) to sorted
        }
        return series to other
    }

    fun groups(items: List<VideoItem>): List<Group> {
        val buckets = ArrayList<Pair<List<String>, MutableList<VideoItem>>>()
        for (v in items) {
            if (number(v.title) == null) continue
            val k = seriesKey(v.title)
            if (k.isEmpty()) continue
            val b = buckets.firstOrNull { similar(it.first, k) }
            if (b != null) b.second.add(v) else buckets.add(k to mutableListOf(v))
        }
        return buckets.sortedByDescending { it.second.map { v -> number(v.title) }.distinct().size }.take(30)
            .map { (_, vs) ->
                val seed = vs.minBy { number(it.title) ?: 0 }
                Group(seriesName(seed.title), seed, vs.size, seed.thumbnail ?: vs.firstNotNullOfOrNull { it.thumbnail })
            }
    }
}
