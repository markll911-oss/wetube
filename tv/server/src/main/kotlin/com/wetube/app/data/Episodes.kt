package com.wetube.app.data

import kotlinx.coroutines.async

/**
 * Finds the other episodes of a series ("الحلقة 14", "Episode 14", "Ep 14"…) and lists them in order.
 */
object Episodes {
    /** "الحلقة 7", "Episode 7", "S02E07". */
    private val episode = Regex(
        "(?:الحلقة|الحلقه|حلقة|حلقه|(?<!\\p{L})(?:episode|epi|ep\\.?|s\\d{1,2}\\s*e)|قسط|(?<!\\p{L})ح\\.?(?=\\s*\\d))\\s*[#:\\-]?\\s*(\\d{1,4})",
        RegexOption.IGNORE_CASE,
    )
    /** Counts as the episode only when the title names no other. */
    private val part = Regex("(?:(?<!\\p{L})part|الجزء)\\s*[#:\\-]?\\s*(\\d{1,4})", RegexOption.IGNORE_CASE)
    private val seasonMark = Regex("(?:الموسم|موسم|الجزء|جزء|(?<!\\p{L})(?:season|part))\\s*[#:\\-]?\\s*(\\d{1,2}|\\p{L}+)", RegexOption.IGNORE_CASE)
    private val ordinals = listOf("الاول", "الثاني", "الثالث", "الرابع", "الخامس", "السادس", "السابع", "الثامن", "التاسع", "العاشر").map(::normWord)
    private val clip = Regex("(?<!\\p{L})(?:اعلان|إعلان|الاعلان|الإعلان|برومو|promo|teaser|trailer|preview|recap|review|reaction|explained|ost|bts|best scenes?|ملخص|مراجعة|لقطات|مشهد)(?!\\p{L})", RegexOption.IGNORE_CASE)

    /** "٧" and "۷" as 7. */
    private fun digits(s: String) = s.map { if (it in '٠'..'٩') '0' + (it - '٠') else if (it in '۰'..'۹') '0' + (it - '۰') else it }.joinToString("")
    private fun mark(s: String): MatchResult? = episode.find(s) ?: part.find(s)
    /** The one of a title's [parts] that carries the episode's number. */
    private fun marked(parts: List<String>) = parts.firstOrNull { episode.containsMatchIn(it) } ?: parts.firstOrNull { part.containsMatchIn(it) }

    /** Season of an episode; 1 when the title says none. */
    fun season(title: String): Int {
        val t = digits(title)
        if (!episode.containsMatchIn(t)) return 1
        Regex("(?<!\\p{L})s(\\d{1,2})\\s*e\\d", RegexOption.IGNORE_CASE).find(t)?.let { return it.groupValues[1].toInt() }
        return seasonMark.findAll(t).firstNotNullOfOrNull { m -> m.groupValues[1].let { w -> w.toIntOrNull() ?: (ordinals.indexOf(normWord(w)) + 1).takeIf { it > 0 } } } ?: 1
    }

    /** Whether [v] can be episode [ep] after [current]: the same series and season, and not a clip or an advert for it. */
    private fun fits(current: VideoItem, v: VideoItem): Boolean = similar(seriesKey(current.title), seriesKey(v.title)) && season(current.title) == season(v.title) &&
        (clip.containsMatchIn(current.title) || !clip.containsMatchIn(v.title)) &&
        !(current.durationSec >= 600 && v.durationSec in 1 until current.durationSec / 3)
    fun sameShow(a: String, b: String): Boolean = number(a) != null && number(b) != null && similar(seriesKey(a), seriesKey(b)) && season(a) == season(b)

    private val generic = setOf(
        "مسلسل", "المسلسل", "مسلسلات", "للعربي", "بالعربي", "باكستانية", "تركية", "هندية", "كورية", "مترجمه", "مترجمة", "اردو", "urdu", "pakistani", "turkish", "indian", "مسلسلات", "drama", "dramas", "من", "مع", "دبلجة", "دبلجه", "مدبلجة", "عربية", "عربيه", "بالعربية", "dubbed", "dub", "series", "season", "الموسم", "باكستاني", "الباكستاني", "التركي", "الهندي", "الكوري", "للعرب", "مترجمه", "مدبلجه", "بجودة", "عالية", "تركي", "هندي", "كوري", "مترجم", "مترجمة", "مدبلج", "مدبلجة", "عربي", "العربية", "بالعربي", "باللغة",
        "كامل", "كاملة", "الحلقة", "الحلقه", "حلقة", "full", "episode", "ep", "hd", "official", "drama", "subtitles", "sub",
        "eng", "english", "arabic", "new", "promo", "teaser", "latest", "last", "final", "mega", "الجديد", "جديد", "الاخيرة", "الرومانسي", "حصري", "حصريا", "-", "|", "the",
    ).map(::normWord).toSet()

    fun number(title: String): Int? = mark(digits(title))?.groupValues?.get(1)?.toIntOrNull()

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
        // A later season is part of the name; the first is usually not written.
        val season = season(title).let { if (it < 2) "" else if (arabic) " الموسم $it" else " season $it" }
        val raw = searchName(title) + season; val key = seriesKey(title).joinToString(" ") + season
        return if (arabic) listOf("$raw الحلقة $ep", "مسلسل $key الحلقة $ep", "$key حلقة $ep").distinct()
        else listOf("$raw episode $ep", "$key ep $ep").distinct()
    }

    /**
     * The series name, as words: the words just before the episode marker ("مسلسل باكستاني غير الحلقة 6 مترجم" → [غير]).
     * Text after the marker is usually tags ("مترجم للعربي مسلسلات باكستانية"), so it is ignored. When the marker sits
     * in its own part ("خيانة الزوج | دبلجة عربية | الحلقة 1"), the first other part is used.
     */
    fun seriesKey(name: String): List<String> {
        val written = digits(name)
        val title = if (episode.containsMatchIn(written)) seasonMark.replace(written) { m -> if (m.groupValues[1].toIntOrNull() != null || normWord(m.groupValues[1]) in ordinals) " " else m.value } else written
        val parts = title.split('|', '｜', '-', '–').map { it.trim() }.filter { it.isNotEmpty() }
        val seg = marked(parts) ?: title
        val m = mark(seg)
        if (m != null) {
            val before = words(seg.substring(0, m.range.first)).distinct()
            if (before.isNotEmpty()) return before
        }
        parts.firstOrNull { mark(it) == null && words(it).isNotEmpty() }?.let { return words(it).distinct() }
        return if (m != null) words(seg.substring(m.range.last + 1)).distinct() else words(title).distinct()
    }

    fun sameSeries(a: String, b: String): Boolean = similar(seriesKey(a), seriesKey(b))

    /**
     * Same series only when the names have the same words: "Mohabbat", "Meem Se Mohabbat" and "Mohabbat Tujhe Alvida"
     * are three series. A name of three words or more may carry one word that is a tag.
     */
    private fun similar(a: List<String>, b: List<String>): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        val (small, big) = if (a.size <= b.size) a to b else b to a
        return small.all { it in big } && big.size - small.size <= if (small.size >= 3) 1 else 0
    }

    /** "HAR PAL GEO" also stands for "HAR PAL GEO and Mohabbat_Official", as YouTube writes a video two channels share. */
    private fun channels(v: VideoItem) = v.uploader.lowercase().split(" and ", " و ", " & ").map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    /**
     * One video for each episode out of [pool], where every site's copies are mixed. The channel that publishes the series
     * comes first: the one of [current] when it has several episodes, or the one with most. Others only fill the gaps
     * before its last episode, because "the next episode" on another channel is usually an old one with a new number.
     */
    fun choose(current: VideoItem, pool: List<VideoItem>): Map<Int, VideoItem> {
        val all = (if (current.url.isEmpty()) pool else pool + current).distinctBy { it.url }.filter { it.url == current.url || fits(current, it) }.mapNotNull { v -> number(v.title)?.let { it to v } }
        val counts = HashMap<String, MutableSet<Int>>()
        for ((n, v) in all) for (c in channels(v)) counts.getOrPut(c) { HashSet() } += n
        val most = counts.maxByOrNull { it.value.size }
        val own = channels(current).mapNotNull { c -> counts[c]?.let { c to it } }.maxByOrNull { it.second.size }
        val owner = if (own != null && own.second.size >= 3 && own.second.size * 5 >= (most?.value?.size ?: 0) * 2) own.first else most?.key
        val has = counts[owner].orEmpty()
        val last = if (has.size >= 3 && has.size * 2 >= all.map { it.first }.distinct().size) has.max() else Int.MAX_VALUE
        fun rank(v: VideoItem) = (if (v.url == current.url) -8 else 0) + (if (owner in channels(v)) 0 else 4) + (if (channels(v).any { it in channels(current) }) 0 else 2) + if (Dailymotion.isDm(v.url)) 1 else 0
        return all.groupBy({ it.first }, { it.second }).mapValues { (_, vs) -> vs.minBy(::rank) }
            .filter { (n, v) -> n <= last || owner in channels(v) || v.url == current.url }.toSortedMap()
    }

    /** Searches for the series and returns its episodes sorted 1, 2, 3… (empty if this is not an episode). */
    suspend fun find(
        current: VideoItem, rounds: Int = 4, fillGaps: Boolean = true,
        onUpdate: ((List<Pair<Int, VideoItem>>) -> Unit)? = null,
    ): List<Pair<Int, VideoItem>> = kotlinx.coroutines.coroutineScope {
        number(current.title) ?: return@coroutineScope emptyList()
        val key = seriesKey(current.title)
        if (key.isEmpty()) return@coroutineScope emptyList()
        val arabic = Regex("[\\u0600-\\u06FF]").containsMatchIn(current.title)
        val query = (if (arabic) "مسلسل " else "") + searchName(current.title) + if (arabic) " الحلقة" else " episode"
        val pool = LinkedHashMap<String, VideoItem>()
        fun consider(v: VideoItem, only: Int? = null) {
            val en = number(v.title) ?: return
            if (only != null && en != only || !fits(current, v)) return
            synchronized(pool) { pool.putIfAbsent(v.url, v) }
        }
        fun found() = choose(current, synchronized(pool) { pool.values.toList() })
        // Episodes far shorter or longer than the others (a clip, or another series sharing a word) are left out.
        fun sorted(): List<Pair<Int, VideoItem>> {
            val all = found().map { it.key to it.value }
            val lens = all.map { it.second.durationSec }.filter { it > 0 }.sorted()
            if (lens.size < 4) return all
            val med = lens[lens.size / 2]
            if (med < 600) return all
            return all.filter { (_, v) -> v.url == current.url || v.durationSec <= 0 || v.durationSec in (med / 2)..(med * 2) }
        }
        fun emit() { if (found().size >= 2) onUpdate?.invoke(sorted()) }

        val first = runCatching { YouTubeRepo.search(query, skipYouTube = YouTubeRepo.youTubeResting) }.getOrNull()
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
        current.uploaderUrl?.takeIf { it.isNotBlank() && !YouTubeRepo.youTubeResting }?.let { ch ->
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
        // is resting after a block or was asked a lot, only the other sources are searched, so the extra searches don't keep it blocked.
        suspend fun lookFor(ep: Int) {
            for ((i, q) in episodeQueries(current.title, arabic, ep).withIndex()) {
                // YouTube understands other spellings by itself, so only the first query goes to it.
                runCatching { YouTubeRepo.search(q, skipYouTube = i > 0 || YouTubeRepo.saving) }.getOrNull()?.items?.forEach { consider(it, ep) }
                if (ep in found()) break
            }
        }
        if (fillGaps) {
            val had = found(); val max = had.keys.max()
            val missing = (1..max).filter { it !in had }.take(60)
            val sem = kotlinx.coroutines.sync.Semaphore(4)
            missing.map { ep ->
                this@coroutineScope.async(kotlinx.coroutines.Dispatchers.IO) {
                    sem.acquire()
                    try { lookFor(ep); emit() } finally { sem.release() }
                }
            }.forEach { it.await() }
            // Episodes after the last one found (YouTube may stop part-way): keep searching every source,
            // a few numbers at a time, until two rounds in a row find nothing.
            var next = found().keys.max() + 1
            var empty = 0
            val stopAt = next + 30 // at most 30 episodes beyond the last one found, to keep the searches few
            while (empty < 2 && next <= stopAt) {
                val batch = (next until next + 3).toList()
                batch.map { ep -> this@coroutineScope.async(kotlinx.coroutines.Dispatchers.IO) { lookFor(ep) } }.forEach { it.await() }
                if (found().keys.max() < next) { empty++; next += 3 } else { empty = 0; next = found().keys.max() + 1 }
                emit()
            }
        }
        if (found().size >= 2) sorted() else emptyList()
    }

    /** One episode of the same series by its number (null when none matches). [known]: episodes already found. */
    suspend fun findEpisode(current: VideoItem, ep: Int, known: List<VideoItem> = emptyList()): VideoItem? {
        val key = seriesKey(current.title)
        if (key.isEmpty()) return null
        val arabic = Regex("[\\u0600-\\u06FF]").containsMatchIn(current.title)
        // Everything the searches bring counts, as it shows which channel publishes the series.
        val pool = ArrayList<VideoItem>()
        for ((i, q) in episodeQueries(current.title, arabic, ep).withIndex()) {
            pool += runCatching { YouTubeRepo.search(q, skipYouTube = i > 0 || YouTubeRepo.youTubeResting) }.getOrNull()?.items ?: continue
            choose(current, pool)[ep]?.let { v -> if (current.uploader.isBlank() || channels(v).any { it in channels(current) }) return v }
        }
        // Not on its channel's name in the search: the channel itself knows best.
        if (!YouTubeRepo.youTubeResting) current.uploaderUrl?.takeIf { it.isNotBlank() }?.let { c -> runCatching { pool += YouTubeRepo.channel(c).videos } }
        return choose(current, pool + known)[ep]
    }

    /** A readable series name from an episode title ("مسلسل X الحلقة 5 مترجمة" → "مسلسل X"). */
    fun seriesName(name: String): String {
        val title = digits(name)
        val seg = marked(title.split('|', '｜')) ?: title
        val m = mark(seg) ?: return seg.trim()
        val before = seg.substring(0, m.range.first).trim(' ', '-', '–', ':', '|', '.', '،')
        if (before.isNotBlank() && words(before).isNotEmpty()) return before
        return title.split('|', '｜').map { it.trim() }.firstOrNull { mark(it) == null && words(it).isNotEmpty() }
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
                // From the channel that has most of them.
                val first = vs.minBy { number(it.title) ?: 0 }; val seed = choose(first.copy(url = "", uploader = ""), vs).values.first { it.url.isNotEmpty() }
                Group(seriesName(seed.title), seed, vs.map { number(it.title) }.distinct().size, seed.thumbnail ?: vs.firstNotNullOfOrNull { it.thumbnail })
            }
    }
}
