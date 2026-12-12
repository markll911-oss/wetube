package com.wetube.app.data

import com.wetube.app.net.Http
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** A playable file of one quality (direct MP4 link). */
data class DirectFile(val height: Int, val url: String)

/**
 * Odysee and OK.ru, merged into the same search and player as YouTube and Dailymotion.
 * Both are played from their own video files, so no ads are shown.
 */
object MoreSources {
    fun isExtra(url: String?): Boolean = Odysee.isOd(url) || OkRu.isOk(url)

    /** Short source name shown next to results ("" for YouTube/Dailymotion). */
    fun label(url: String?): String = when {
        Dailymotion.isDm(url ?: "") -> "Dailymotion"
        Odysee.isOd(url) -> "Odysee"
        OkRu.isOk(url) -> "OK.ru"
        else -> ""
    }

    fun details(url: String): VideoItem? = when {
        Odysee.isOd(url) -> Odysee.details(url)
        OkRu.isOk(url) -> OkRu.details(url)
        else -> null
    }

    /** What the player should open: the link and whether it is an HLS playlist. */
    fun playUrl(url: String): Pair<String, Boolean> = when {
        Odysee.isOd(url) -> Odysee.streamUrl(url) to false
        OkRu.isOk(url) -> OkRu.meta(url).let { m -> m.hls?.let { it to true } ?: (m.files.firstOrNull()?.url ?: throw IOException(t("لا توجد روابط تشغيل", "No playable streams"))) to false }
        else -> throw IOException(t("رابط غير مدعوم", "Unsupported link"))
    }

    /** Downloadable qualities, best first. */
    fun files(url: String): List<DirectFile> = when {
        Odysee.isOd(url) -> listOf(DirectFile(Odysee.height(url), Odysee.streamUrl(url)))
        OkRu.isOk(url) -> OkRu.meta(url).files
        else -> emptyList()
    }

    fun normalize(link: String): String? = when {
        Odysee.isOd(link) -> Odysee.idOf(link)?.let { (n, c) -> Odysee.urlOf(n, c) }
        OkRu.isOk(link) -> OkRu.idOf(link)?.let { OkRu.urlOf(it) }
        else -> null
    }

    internal fun text(url: String, headers: Map<String, String> = emptyMap()): String {
        val b = Request.Builder().url(url).header("User-Agent", Http.DESKTOP_UA)
        headers.forEach { (k, v) -> b.header(k, v) }
        return Http.api.newCall(b.build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            r.body.string()
        }
    }

    internal fun unescapeHtml(s: String) = s.replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<")
        .replace("&gt;", ">").replace("&amp;", "&")
}

object Odysee {
    private const val PROXY = "https://api.na-backend.odysee.com/api/v1/proxy"

    fun isOd(url: String?): Boolean = url != null && url.contains("odysee.com/")

    /** (claim name, claim id) from links like odysee.com/@channel:x/name:id or odysee.com/name:id. */
    fun idOf(url: String): Pair<String, String>? {
        val path = java.net.URLDecoder.decode(url.substringAfter("odysee.com/").substringBefore('?').substringBefore('#'), "UTF-8")
        val last = path.trimEnd('/').substringAfterLast('/')
        if (last.startsWith("@")) return null
        val m = Regex("^(.+)[:#]([0-9a-fA-F]+)$").find(last) ?: return null
        return m.groupValues[1] to m.groupValues[2]
    }

    fun urlOf(name: String, claimId: String) = "https://odysee.com/" + java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20") + ":" + claimId

    private fun lbry(url: String): String = idOf(url)?.let { (n, c) -> "lbry://$n#$c" } ?: throw IOException(t("رابط Odysee غير صالح", "Invalid Odysee link"))

    private fun rpc(method: String, params: JSONObject): JSONObject {
        val body = JSONObject().put("jsonrpc", "2.0").put("method", method).put("params", params).toString()
        val req = Request.Builder().url("$PROXY?m=$method").header("User-Agent", Http.DESKTOP_UA)
            .post(body.toRequestBody("application/json".toMediaType())).build()
        return Http.api.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Odysee HTTP ${r.code}")
            val o = JSONObject(r.body.string())
            o.optJSONObject("error")?.let { throw IOException(it.optString("message").ifBlank { "Odysee" }) }
            o.getJSONObject("result")
        }
    }

    private val claims = java.util.concurrent.ConcurrentHashMap<String, JSONObject>()

    private fun toItem(c: JSONObject): VideoItem? {
        val v = c.optJSONObject("value") ?: return null
        if (v.optJSONObject("fee") != null) return null // paid content
        if (!v.optJSONObject("source")?.optString("media_type").orEmpty().startsWith("video")) return null
        val name = c.optString("name"); val id = c.optString("claim_id")
        if (name.isBlank() || id.isBlank()) return null
        val ch = c.optJSONObject("signing_channel")
        val chName = ch?.optJSONObject("value")?.optString("title").orEmpty().ifBlank { ch?.optString("name").orEmpty().removePrefix("@") }
        return VideoItem(
            url = urlOf(name, id),
            title = v.optString("title").ifBlank { name },
            uploader = chName,
            durationSec = v.optJSONObject("video")?.optLong("duration", -1) ?: -1,
            thumbnail = v.optJSONObject("thumbnail")?.optString("url")?.ifBlank { null },
            uploadedAt = (v.optString("release_time").toLongOrNull() ?: c.optLong("timestamp", 0)).let { if (it > 0) it * 1000 else -1 },
            uploaderAvatar = ch?.optJSONObject("value")?.optJSONObject("thumbnail")?.optString("url")?.ifBlank { null },
        )
    }

    private fun resolve(uris: List<String>): Map<String, JSONObject> {
        if (uris.isEmpty()) return emptyMap()
        val r = rpc("resolve", JSONObject().put("urls", JSONArray(uris)))
        return uris.mapNotNull { u -> r.optJSONObject(u)?.takeIf { it.has("claim_id") }?.let { u to it } }.toMap()
    }

    /** One page of search results; [from] is the offset of the first result. Second value = more results exist. */
    fun search(query: String, from: Int, size: Int = 12): Pair<List<VideoItem>, Boolean> {
        val url = "https://lighthouse.odysee.tv/search".toHttpUrl().newBuilder()
            .addQueryParameter("s", query).addQueryParameter("size", size.toString()).addQueryParameter("from", from.toString())
            .addQueryParameter("claimType", "file").addQueryParameter("mediaType", "video").addQueryParameter("nsfw", "false").build()
        val arr = JSONArray(MoreSources.text(url.toString()))
        val uris = (0 until arr.length()).map { arr.getJSONObject(it) }.map { "lbry://${it.optString("name")}#${it.optString("claimId")}" }
        val res = resolve(uris)
        val items = uris.mapNotNull { u -> res[u]?.let { c -> toItem(c)?.also { claims[it.url] = c } } }
        return items to (arr.length() >= size)
    }

    private fun claim(url: String): JSONObject = claims[url] ?: run {
        val u = lbry(url)
        (resolve(listOf(u))[u] ?: throw IOException(t("الفيديو غير متاح", "Video unavailable"))).also { claims[url] = it }
    }

    fun details(url: String): VideoItem? = runCatching { toItem(claim(url)) }.getOrNull()

    fun height(url: String): Int = runCatching { claim(url).getJSONObject("value").optJSONObject("video")?.optInt("height", 0) ?: 0 }.getOrDefault(0)

    /** Direct MP4 link of the video. */
    fun streamUrl(url: String): String {
        val c = claim(url)
        val u = "lbry://${c.optString("name")}#${c.optString("claim_id")}"
        return rpc("get", JSONObject().put("uri", u)).optString("streaming_url").ifBlank { throw IOException(t("لا توجد روابط تشغيل", "No playable streams")) }
    }
}

object OkRu {
    fun isOk(url: String?): Boolean = url != null && Regex("(?:^|//|\\.)ok\\.ru/(?:video|videoembed|live)/\\d").containsMatchIn(url)

    fun idOf(url: String): String? = Regex("ok\\.ru/(?:video|videoembed|live)/(\\d+)").find(url)?.groupValues?.get(1)

    fun urlOf(id: String) = "https://ok.ru/video/$id"

    class Meta(val item: VideoItem, val hls: String?, val files: List<DirectFile>)

    private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Meta>>()

    private fun heightOf(name: String) = when (name) {
        "mobile" -> 144; "lowest" -> 240; "low" -> 360; "sd" -> 480; "hd" -> 720; "full" -> 1080
        "quad" -> 1440; "ultra" -> 2160; else -> 0
    }

    /** Video info and play links from the embed page (links last a few hours). */
    fun meta(url: String): Meta {
        val id = idOf(url) ?: throw IOException(t("رابط OK.ru غير صالح", "Invalid OK.ru link"))
        cache[id]?.let { (time, m) -> if (System.currentTimeMillis() - time < 30 * 60 * 1000) return m }
        val page = MoreSources.text("https://ok.ru/videoembed/$id")
        val opts = Regex("data-options=\"([^\"]+)\"").find(page)?.groupValues?.get(1)
            ?: throw IOException(t("الفيديو غير متاح", "Video unavailable"))
        val fv = JSONObject(MoreSources.unescapeHtml(opts)).getJSONObject("flashvars")
        val md = fv.opt("metadata").let { if (it is JSONObject) it else JSONObject(it.toString()) }
        md.optString("error").takeIf { it.isNotBlank() }?.let { throw IOException(t("الفيديو غير متاح", "Video unavailable")) }
        val movie = md.optJSONObject("movie") ?: JSONObject()
        val vids = md.optJSONArray("videos") ?: JSONArray()
        val files = (0 until vids.length()).map { vids.getJSONObject(it) }
            .filter { !it.optBoolean("disallowed") && it.optString("url").isNotBlank() }
            .map { DirectFile(heightOf(it.optString("name")), it.getString("url")) }
            .sortedByDescending { it.height }
        val item = VideoItem(
            url = urlOf(id), title = movie.optString("title"),
            uploader = md.optJSONObject("author")?.optString("name").orEmpty(),
            durationSec = movie.optString("duration").toLongOrNull() ?: -1,
            thumbnail = movie.optString("poster").ifBlank { null },
        )
        val hls = md.optString("hlsManifestUrl").ifBlank { md.optString("ondemandHls") }.ifBlank { null }
        if (hls == null && files.isEmpty()) throw IOException(t("لا توجد روابط تشغيل", "No playable streams"))
        return Meta(item, hls, files).also { cache[id] = System.currentTimeMillis() to it }
    }

    fun details(url: String): VideoItem? = runCatching { meta(url).item }.getOrNull()

    /** First page of search results (OK.ru shows about 20). */
    fun search(query: String): List<VideoItem> {
        val page = MoreSources.text("https://ok.ru/video/search/" + java.net.URLEncoder.encode(query, "UTF-8").replace("+", "%20"))
        val props = Regex("<video-search-result[^>]*data-props=\"([^\"]+)\"").find(page)?.groupValues?.get(1) ?: return emptyList()
        val list = JSONObject(MoreSources.unescapeHtml(props)).optJSONObject("videos")?.optJSONArray("list") ?: return emptyList()
        return (0 until list.length()).mapNotNull { i ->
            val m = list.getJSONObject(i).optJSONObject("movie") ?: return@mapNotNull null
            if (m.optBoolean("blocked") || m.optString("id").isBlank()) return@mapNotNull null
            VideoItem(
                url = urlOf(m.getString("id")),
                title = m.optString("title"),
                durationSec = m.optLong("duration", -1).let { if (it > 0) it / 1000 else -1 },
                thumbnail = m.optJSONObject("thumbnail")?.let { it.optString("big").ifBlank { it.optString("small") } }?.ifBlank { null },
                uploadedAt = m.optString("createdMs").toLongOrNull() ?: -1,
                viewCount = m.optLong("totalViews", -1),
            )
        }
    }
}
