package com.wetube.app.data

import com.wetube.app.net.Http
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException

/**
 * Dailymotion, merged into the same search, feed and player as YouTube.
 * Videos are played from Dailymotion's own HLS stream, so no ads are shown.
 */
object Dailymotion {
    private const val API = "https://api.dailymotion.com"
    private const val FIELDS = "id,title,thumbnail_480_url,thumbnail_720_url,duration,owner.screenname,owner.username,owner.avatar_80_url,views_total,created_time"

    fun isDm(url: String?): Boolean = url != null && (url.contains("dailymotion.com/") || url.contains("dai.ly/"))

    fun idOf(url: String): String? =
        Regex("(?:dailymotion\\.com/(?:video|embed/video)/|dai\\.ly/)([A-Za-z0-9]+)").find(url)?.groupValues?.get(1)

    fun urlOf(id: String) = "https://www.dailymotion.com/video/$id"

    private fun get(url: okhttp3.HttpUrl): JSONObject =
        Http.api.newCall(Request.Builder().url(url).header("User-Agent", Http.DESKTOP_UA).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Dailymotion HTTP ${r.code}")
            JSONObject(r.body.string())
        }

    private fun toItem(o: JSONObject) = VideoItem(
        url = urlOf(o.getString("id")),
        title = o.optString("title"),
        uploader = o.optString("owner.screenname"),
        durationSec = o.optLong("duration", -1),
        thumbnail = o.optString("thumbnail_720_url").ifBlank { o.optString("thumbnail_480_url") }.ifBlank { null },
        uploadedAt = o.optLong("created_time", 0).let { if (it > 0) it * 1000 else -1 },
        viewCount = o.optLong("views_total", -1),
        uploaderAvatar = o.optString("owner.avatar_80_url").ifBlank { null },
        uploaderUrl = o.optString("owner.username").ifBlank { null }?.let { channelUrl(it) },
    )

    fun channelUrl(username: String) = "https://www.dailymotion.com/$username"

    /** Channel (user) name from a channel link like dailymotion.com/<username>. */
    fun userOf(url: String): String? {
        if (idOf(url) != null) return null
        return Regex("dailymotion\\.com/([A-Za-z0-9_.-]+)/?$").find(url.substringBefore('?'))?.groupValues?.get(1)
    }

    fun isChannel(url: String?): Boolean = url != null && isDm(url) && userOf(url) != null

    /** Channel page: info plus its newest videos (first page). */
    fun channel(url: String): YouTubeRepo.ChannelPage {
        val user = userOf(url) ?: throw IOException(t("رابط قناة غير صالح", "Invalid channel link"))
        val info = get("$API/user/$user".toHttpUrl().newBuilder()
            .addQueryParameter("fields", "username,screenname,avatar_240_url,cover_url,followers_total,description").build())
        val name = info.optString("screenname").ifBlank { user }
        val (videos, more) = channelVideos(user, 1)
        return YouTubeRepo.ChannelPage(
            Channel(channelUrl(user), name, info.optString("avatar_240_url").ifBlank { null }),
            info.optString("cover_url").ifBlank { null }, info.optLong("followers_total", 0), info.optString("description"),
            videos.map { it.copy(uploader = it.uploader.ifBlank { name }) }, null, null,
            dmNext = if (more) 2 else 0,
        )
    }

    fun channelVideos(user: String, page: Int): Pair<List<VideoItem>, Boolean> =
        list("/user/$user/videos", mapOf("sort" to "recent", "page" to page.toString(), "limit" to "20"))

    private fun list(path: String, params: Map<String, String>): Pair<List<VideoItem>, Boolean> {
        val b = "$API$path".toHttpUrl().newBuilder().addQueryParameter("fields", FIELDS)
        params.forEach { (k, v) -> b.addQueryParameter(k, v) }
        val o = get(b.build())
        val arr = o.optJSONArray("list") ?: return emptyList<VideoItem>() to false
        return (0 until arr.length()).map { toItem(arr.getJSONObject(it)) } to o.optBoolean("has_more")
    }

    /** One page of search results (pages start at 1); second value = more pages exist. */
    fun search(query: String, page: Int, filter: SearchFilter = SearchFilter()): Pair<List<VideoItem>, Boolean> {
        val p = mutableMapOf("search" to query, "page" to page.toString(), "limit" to "15", "family_filter" to "true")
        // The search filters, asked from Dailymotion too; WeTube filters and sorts the mixed list again anyway.
        when (filter.sort) {
            SearchSort.NEWEST -> p["sort"] = "recent"
            SearchSort.VIEWS -> p["sort"] = "visited"
            else -> {}
        }
        if (filter.date != SearchDate.ANY)
            p["created_after"] = (System.currentTimeMillis() / 1000 - filter.date.days * 24L * 3600).toString()
        when (filter.length) {
            SearchLength.SHORT -> p["shorter_than"] = "4"
            SearchLength.MEDIUM -> { p["longer_than"] = "4"; p["shorter_than"] = "20" }
            SearchLength.LONG -> p["longer_than"] = "20"
            SearchLength.ANY -> {}
        }
        return list("/videos", p)
    }

    fun trending(): List<VideoItem> =
        list("/videos", mapOf("sort" to "trending", "limit" to "15", "family_filter" to "true")).first

    fun related(url: String): List<VideoItem> {
        val id = idOf(url) ?: return emptyList()
        return runCatching { list("/video/$id/related", mapOf("limit" to "20")).first }.getOrDefault(emptyList())
    }

    fun details(url: String): VideoItem? {
        val id = idOf(url) ?: return null
        return runCatching {
            val b = "$API/video/$id".toHttpUrl().newBuilder().addQueryParameter("fields", FIELDS)
            toItem(get(b.build()))
        }.getOrNull()
    }

    /** The adaptive HLS playlist (all qualities) for a video. */
    fun hlsUrl(url: String): String {
        val id = idOf(url) ?: throw IOException(t("رابط Dailymotion غير صالح", "Invalid Dailymotion link"))
        val o = get("https://www.dailymotion.com/player/metadata/video/$id".toHttpUrl())
        o.optJSONObject("error")?.let { throw IOException(it.optString("title").ifBlank { t("الفيديو غير متاح", "Video unavailable") }) }
        val q = o.optJSONObject("qualities") ?: throw IOException(t("لا توجد روابط تشغيل", "No playable streams"))
        val auto = q.optJSONArray("auto")
        for (i in 0 until (auto?.length() ?: 0)) {
            val e = auto!!.getJSONObject(i)
            if (e.optString("type").contains("mpegURL", ignoreCase = true) || e.optString("url").contains(".m3u8")) return e.getString("url")
        }
        // Fall back to any quality entry.
        q.keys().forEach { k ->
            val a = q.optJSONArray(k) ?: return@forEach
            if (a.length() > 0) return a.getJSONObject(0).getString("url")
        }
        throw IOException(t("لا توجد روابط تشغيل", "No playable streams"))
    }

    // ---- HLS helpers for downloads ----
    data class Variant(val height: Int, val bandwidth: Long, val url: String)

    private fun text(url: String): String =
        Http.api.newCall(Request.Builder().url(url).header("User-Agent", Http.DESKTOP_UA).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            r.body.string()
        }

    private fun resolve(base: String, ref: String): String = base.toHttpUrl().resolve(ref.trim())?.toString() ?: ref

    /** Qualities in the master playlist, best first. */
    fun variants(master: String): List<Variant> {
        val lines = text(master).lines()
        val out = mutableListOf<Variant>()
        for (i in lines.indices) {
            val l = lines[i]
            if (!l.startsWith("#EXT-X-STREAM-INF")) continue
            val h = Regex("RESOLUTION=\\d+x(\\d+)").find(l)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val bw = Regex("[^-]BANDWIDTH=(\\d+)").find(l)?.groupValues?.get(1)?.toLongOrNull()
                ?: Regex("BANDWIDTH=(\\d+)").find(l)?.groupValues?.get(1)?.toLongOrNull() ?: 0
            val uri = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") } ?: continue
            out.add(Variant(h, bw, resolve(master, uri.substringBefore("#cell"))))
        }
        return out.groupBy { it.height }.map { (_, v) -> v.maxBy { it.bandwidth } }.sortedByDescending { it.height }
    }

    /** Segment URLs of a media playlist; first value is the init segment (fMP4) when present. */
    fun segments(media: String): Pair<String?, List<String>> {
        val lines = text(media).lines()
        var init: String? = null
        val segs = mutableListOf<String>()
        for (l in lines) {
            if (l.startsWith("#EXT-X-MAP")) Regex("URI=\"([^\"]+)\"").find(l)?.groupValues?.get(1)?.let { init = resolve(media, it) }
            else if (l.isNotBlank() && !l.startsWith("#")) segs.add(resolve(media, l))
        }
        return init to segs
    }
}
