package com.wetube.tv

import com.wetube.app.data.Episodes
import com.wetube.app.data.VideoItem
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.TreeMap
import java.util.UUID

/** All episodes found of a series so far, by number; called with what is there while it goes on. */
typealias FindAll = suspend (VideoItem, (List<Pair<Int, VideoItem>>) -> Unit) -> List<Pair<Int, VideoItem>>

/**
 * The series a viewer saved, each a folder with its episodes. New ones are looked for every few hours while the program
 * runs, and whenever a folder is opened. Kept in a file of its own, as the TV does not need every episode at once.
 */
class Shows(private val file: File?, private val log: (String) -> Unit, private val all: FindAll, private val one: suspend (VideoItem, Int, List<VideoItem>) -> VideoItem?,
            /** An episode came after [first] in a folder. */
            private val onNext: (first: VideoItem, then: VideoItem) -> Unit = { _, _ -> }) {
    class Show(val id: String, val name: String, val seed: VideoItem) {
        val eps = TreeMap<Int, VideoItem>()
        /** Not yet looked at. */
        val fresh = HashSet<Int>()
        /** When it was last searched, and when that last found an episode. */
        var asked = 0L; var grown = 0L
        /** The first search for every episode is over; what comes later is new. */
        var complete = false
        @Volatile var busy = false
    }
    private var shows = listOf<Show>()

    init {
        if (file?.exists() == true) runCatching {
            shows = JSONArray(file!!.readText()).map { o -> o as JSONObject
                Show(o.getString("id"), o.getString("name"), VideoItem.fromJson(o.getJSONObject("seed"))).apply {
                    o.getJSONArray("eps").forEach { e -> e as JSONArray; eps[e.getInt(0)] = VideoItem.fromJson(e.getJSONObject(1)) }
                    o.getJSONArray("fresh").forEach { fresh += (it as Number).toInt() }
                    asked = o.getLong("asked"); grown = o.getLong("grown"); complete = o.getBoolean("complete")
                    // Version 23 mixed series with similar names: those go, and the folder is gathered anew.
                    if (o.optInt("rules") < RULES) { tidy(this, emptyList()); fresh.clear(); complete = false; asked = 0 }
                }
            }
        }.onFailure { file!!.renameTo(File(file.parentFile, "${file.name}.broken-${System.currentTimeMillis()}")) }
    }

    private fun save() {
        val f = file?.absoluteFile ?: return
        f.parentFile.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(JSONArray(shows.map { s -> JSONObject().put("id", s.id).put("name", s.name).put("seed", s.seed.toJson()).put("asked", s.asked).put("grown", s.grown)
            .put("complete", s.complete).put("rules", RULES).put("fresh", JSONArray(s.fresh)).put("eps", JSONArray(s.eps.map { (n, v) -> JSONArray().put(n).put(v.toJson()) })) }).toString())
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    /** The folders without their episodes: those with something new first, then the last that grew. */
    @Synchronized fun list() = JSONArray(shows.sortedWith(compareBy({ it.fresh.isEmpty() }, { -it.grown })).map { s ->
        val last = s.eps.lastEntry()
        JSONObject().put("id", s.id).put("name", s.name).put("seed", s.seed.toJson()).put("count", s.eps.size).put("fresh", s.fresh.size)
            .put("whole", s.complete).put("last", last?.key ?: 0).put("at", last?.value?.uploadedAt ?: -1).put("thumb", (last?.value ?: s.seed).thumbnail ?: "")
    })

    /** The folder [v] belongs to. */
    @Synchronized fun of(v: VideoItem): Show? = shows.firstOrNull { s -> s.seed.url == v.url || s.eps.values.any { it.url == v.url } } ?: shows.firstOrNull { Episodes.sameShow(it.seed.title, v.title) }

    @Synchronized fun episodes(s: Show) = JSONArray(s.eps.map { (n, v) -> v.toJson().put("ep", n).put("fresh", n in s.fresh) })

    @Synchronized fun add(seed: VideoItem, name: String, known: List<Pair<Int, VideoItem>>): Show = of(seed) ?: Show(UUID.randomUUID().toString(), name.trim().take(80).ifBlank { Episodes.seriesName(seed.title) }, seed).also { s ->
        s.eps[Episodes.number(seed.title) ?: 1] = seed
        tidy(s, known.map { it.second })
        s.grown = System.currentTimeMillis()
        shows = listOf(s) + shows; save()
    }
    @Synchronized fun drop(id: String) { shows = shows.filterNot { it.id == id }; save() }
    @Synchronized fun looked(id: String) { shows.firstOrNull { it.id == id }?.fresh?.clear(); save() }

    /** Chooses anew among what is there and [more], so a copy gives way once the series' own channel is known. */
    private fun tidy(s: Show, more: List<VideoItem>) {
        val now = Episodes.choose(s.seed, s.eps.values + more)
        s.eps.clear(); s.eps.putAll(now); s.fresh.retainAll(now.keys)
    }

    /** Adds the episodes that [s] does not have yet. [over]: every episode has been searched for. */
    @Synchronized fun put(s: Show, found: List<Pair<Int, VideoItem>>, over: Boolean = false) {
        val before = s.eps.lastEntry()
        // Far shorter than the others: a clip that carries the episode's number.
        val usual = s.eps.values.map { it.durationSec }.filter { it > 0 }.sorted().let { if (it.size < 4) 0 else it[it.size / 2] }
        val had = s.eps.keys.toSet()
        tidy(s, found.map { it.second }.filter { it.durationSec <= 0 || it.durationSec >= usual / 2 })
        if (s.complete) for (n in s.eps.keys - had) { s.fresh += n; s.grown = System.currentTimeMillis(); log("new episode $n of ${s.name}") }
        if (s.complete && before != null) s.eps[before.key + 1]?.let { onNext(before.value, it) }
        if (over) s.complete = true
        if (shows.contains(s)) save()
    }

    /** Looks for episodes that came since, or for all of them the first time. */
    suspend fun refresh(s: Show) {
        synchronized(this) { if (s.busy) return; s.busy = true; s.asked = System.currentTimeMillis() }
        try {
            if (!s.complete) { val found = all(s.seed) { put(s, it) }; put(s, found, over = found.isNotEmpty()); return }
            var last = synchronized(this) { s.eps.lastKey() }
            // Two numbers on: channels sometimes skip one or put two into one video.
            for (i in 1..20) { val n = (last + 1..last + 2).firstOrNull { n -> one(s.seed, n, synchronized(this) { s.eps.values.toList() })?.also { put(s, listOf(n to it)) } != null && synchronized(this) { n in s.eps } } ?: break; last = n }
        } catch (e: Exception) { log("series ${s.name}: $e") } finally { synchronized(this) { s.busy = false; if (shows.contains(s)) save() } }
    }

    /** Those whose turn it is: a series that stopped growing a month ago is asked for once a day. */
    @Synchronized fun due(now: Long = System.currentTimeMillis()) = shows.filter { s ->
        now - s.asked > if (!s.complete) 60 * MINUTE else if (now - s.grown > 30 * 24 * 60 * MINUTE) 24 * 60 * MINUTE else 3 * 60 * MINUTE }

    /** For a folder that is being opened. */
    fun stale(s: Show) = !s.busy && System.currentTimeMillis() - s.asked > 10 * MINUTE

    private companion object { const val MINUTE = 60_000L; const val RULES = 2 }
}
