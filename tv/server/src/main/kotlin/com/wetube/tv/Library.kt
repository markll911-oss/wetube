package com.wetube.tv

import com.wetube.app.data.Channel
import com.wetube.app.data.Episodes
import com.wetube.app.data.Playlist
import com.wetube.app.data.Settings
import com.wetube.app.data.VideoItem
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Subscriptions, lists, history, watched positions and settings, with the Android app's rules (LibraryStore).
 * Kept on this computer, not in the TV's browser, so they survive a new address or cleared browser data.
 */
class Library(private val file: File) {
    private var subs = listOf<Channel>()
    private var playlists = listOf<Playlist>()
    private var history = listOf<VideoItem>()
    /** Position in ms and watched fraction by link, the one watched longest ago first. */
    private val progress = LinkedHashMap<String, Pair<Long, Double>>()
    /** The episode after a watched one, by the watched one's link. */
    private val follows = LinkedHashMap<String, VideoItem>()
    private var english = false
    private var accent = 0
    private var autoplay = true
    /** Highest picture height; 0 leaves it to the player. */
    @Volatile var quality = 0; private set
    /** Language of the captions to show; empty for none. */
    private var captions = ""
    /** The look inside the frame: empty (or "sound", from version 25) for sound, "mute" or "off". */
    private var preview = ""
    private var light = false
    private var searches = listOf<String>()

    init {
        if (file.exists()) runCatching { read(JSONObject(file.readText())) }.onFailure {
            // Never overwrite a file that could not be read.
            file.renameTo(File(file.parentFile, "${file.name}.broken-${System.currentTimeMillis()}"))
        }
        Settings.isEnglish = english
    }

    private fun read(o: JSONObject) {
        fun objects(k: String) = o.optJSONArray(k)?.map { it as JSONObject }.orEmpty()
        subs = objects("subs").map(Channel::fromJson)
        playlists = objects("playlists").map(Playlist::fromJson)
        history = objects("history").map(VideoItem::fromJson)
        o.optJSONArray("progress")?.forEach { e -> e as JSONArray; progress[e.getString(0)] = e.getLong(1) to e.getDouble(2) }
        // Kept by versions before 22, which did not tell songs apart.
        val titles = history.associate { it.url to it.title }
        progress.entries.removeIf { (url, p) -> val title = titles[url]; val ms = if (p.first > 0) (p.first / p.second).toLong() else 0; if (Mine.owns(url)) false else if (title != null) Songs.isSong(title, ms) else ms in 1 until SHORT }
        o.optJSONArray("follows")?.forEach { e -> e as JSONArray; follows[e.getString(0)] = VideoItem.fromJson(e.getJSONObject(1)) }
        o.optJSONObject("settings")?.let { s -> english = s.optBoolean("english"); accent = s.optInt("accent"); autoplay = s.optBoolean("autoplay", true); quality = s.optInt("quality"); captions = s.optString("captions"); preview = s.optString("preview"); light = s.optBoolean("light") }
        searches = o.optJSONArray("searches")?.map { it.toString() }.orEmpty()
    }

    @Synchronized fun toJson(): JSONObject = JSONObject()
        .put("subs", JSONArray(subs.map { it.toJson() })).put("playlists", JSONArray(playlists.map { it.toJson() }))
        .put("history", JSONArray(history.map { it.toJson() }))
        .put("progress", JSONArray(progress.map { (k, v) -> JSONArray().put(k).put(v.first).put(v.second) }))
        .put("settings", JSONObject().put("english", english).put("accent", accent).put("autoplay", autoplay).put("quality", quality).put("captions", captions).put("preview", preview).put("light", light))
        .put("searches", JSONArray(searches))
        .put("follows", JSONArray(follows.map { (k, v) -> JSONArray().put(k).put(v.toJson()) }))
        .put("going", going())

    /**
     * What to go on with, the last watched first. A series is there once: with the episode left part-way, or with
     * the next one when the last was watched to its end.
     */
    private fun going(): JSONArray {
        val shown = ArrayList<VideoItem>(); val out = JSONArray()
        fun part(v: VideoItem) = progress[v.url]?.second ?: 0.0
        for (v in history) {
            if (out.length() >= 15) break
            val ep = Episodes.number(v.title)
            if (ep == null) { if (part(v) > .01 && part(v) < DONE) out.put(v.toJson()); continue }
            if (shown.any { Episodes.sameShow(it.title, v.title) }) continue
            shown += v
            var now: VideoItem? = v
            for (i in 1..50) { if (now == null || part(now) < DONE) break; now = follows[now.url] }
            if (now != null && part(now) < DONE) out.put(now.toJson().put("ep", Episodes.number(now.title) ?: ep).put("after", now.url != v.url))
        }
        return out
    }

    @Synchronized fun subscriptions() = subs
    @Synchronized fun watched() = history

    private fun save() {
        file.absoluteFile.parentFile.mkdirs()
        val tmp = File(file.absoluteFile.parentFile, file.name + ".tmp")
        tmp.writeText(toJson().toString())
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    /** One change asked for by the TV. */
    @Synchronized fun change(o: JSONObject) {
        fun item() = VideoItem.fromJson(o.getJSONObject("item"))
        fun edit(f: (Playlist) -> Playlist) { playlists = playlists.map { if (it.id == o.getString("id")) f(it) else it } }
        when (val op = o.getString("op")) {
            "subscribe" -> Channel.fromJson(o.getJSONObject("channel")).let { c ->
                subs = if (subs.any { it.url == c.url }) subs.filterNot { it.url == c.url } else subs + c
            }
            "watched" -> item().let { v -> history = (listOf(v) + history.filterNot { it.url == v.url }).take(100) }
            "progress" -> o.getString("url").let { url ->
                val title = o.optString("title").ifEmpty { history.firstOrNull { it.url == url }?.title }
                if (title != null && !Mine.owns(url) && Songs.isSong(title, o.getLong("dur"), o.optBoolean("music"))) progress.remove(url) else watched(url, o.getLong("pos"), o.getLong("dur"))
            }
            "follows" -> { follows.remove(o.getString("url")); follows[o.getString("url")] = item(); while (follows.size > 40) follows.remove(follows.keys.first()) }
            // Out of "continue watching": the video, or all watched episodes of its series.
            "leave" -> item().let { v -> history = history.filterNot { it.url == v.url || Episodes.sameShow(it.title, v.title) } }
            "clearHistory" -> { history = emptyList(); progress.clear(); follows.clear() }
            "searched" -> o.getString("text").trim().take(100).let { t -> if (t.isNotEmpty()) searches = (listOf(t) + searches.filterNot { it.equals(t, true) }).take(20) }
            "forget" -> searches = if (o.has("text")) searches - o.getString("text") else emptyList()
            "createList" -> playlists = playlists + Playlist(UUID.randomUUID().toString(), o.getString("name").trim().take(80).ifBlank { "—" },
                o.optJSONObject("item")?.let { listOf(VideoItem.fromJson(it)) }.orEmpty())
            "deleteList" -> playlists = playlists.filterNot { it.id == o.getString("id") }
            "add" -> item().let { v -> edit { p -> if (p.items.any { it.url == v.url }) p else p.copy(items = p.items + v) } }
            "remove" -> edit { p -> p.copy(items = p.items.filterNot { it.url == o.getString("url") }) }
            "settings" -> {
                english = o.optBoolean("english", english); accent = o.optInt("accent", accent); autoplay = o.optBoolean("autoplay", autoplay)
                quality = o.optInt("quality", quality); captions = o.optString("captions", captions); preview = o.optString("preview", preview); light = o.optBoolean("light", light)
                Settings.isEnglish = english
            }
            else -> throw IllegalArgumentException("unknown change: $op")
        }
        save()
    }

    /** Remembers the position; a finished video keeps only its "watched" mark. */
    private fun watched(url: String, pos: Long, dur: Long) {
        if (dur < 60_000) return
        progress.remove(url)
        if (pos > dur - 15_000) progress[url] = 0L to 1.0
        else if (pos >= 5_000) progress[url] = pos to pos.toDouble() / dur
        while (progress.size > 300) progress.remove(progress.keys.first())
    }

    private companion object {
        /** The rest is the closing titles. */
        const val DONE = .97
        /** Of an unknown video: probably a song. */
        const val SHORT = 600_000L
    }
}
