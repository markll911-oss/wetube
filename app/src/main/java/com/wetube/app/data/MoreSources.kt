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
    fun isExtra(url: String?): Boolean = Odysee.isOd(url) || OkRu.isOk(url) || Vk.isVk(url) || Archive.isIa(url)

    /** Sources downloaded from an HLS playlist (like Dailymotion). */
    fun isHls(url: String?): Boolean = url != null && (Dailymotion.isDm(url) || Vk.isVk(url))

    /** Master HLS playlist for Dailymotion / VK links. */
    fun hlsMaster(url: String): String = if (Vk.isVk(url)) Vk.meta(url).hls else Dailymotion.hlsUrl(url)

    fun hlsDetails(url: String): VideoItem? = if (Vk.isVk(url)) Vk.details(url) else Dailymotion.details(url)

    /** Short source name shown next to every video ("" for downloaded files). */
    fun label(url: String?): String = when {
        Dailymotion.isDm(url ?: "") -> "Dailymotion"
        Odysee.isOd(url) -> "Odysee"
        OkRu.isOk(url) -> "OK.ru"
        Vk.isVk(url) -> "VK"
        Archive.isIa(url) -> "Archive.org"
        url != null && (url.contains("youtube.com/") || url.contains("youtu.be/")) -> "YouTube"
        else -> ""
    }

    fun details(url: String): VideoItem? = when {
        Odysee.isOd(url) -> Odysee.details(url)
        OkRu.isOk(url) -> OkRu.details(url)
        Vk.isVk(url) -> Vk.details(url)
        Archive.isIa(url) -> Archive.details(url)
        else -> null
    }

    /** What the player should open: the link and whether it is an HLS playlist. */
    fun playUrl(url: String): Pair<String, Boolean> = when {
        Odysee.isOd(url) -> Odysee.streamUrl(url) to false
        OkRu.isOk(url) -> OkRu.meta(url).let { m -> m.hls?.let { it to true } ?: (m.files.firstOrNull()?.url ?: throw IOException(t("لا توجد روابط تشغيل", "No playable streams"))) to false }
        Vk.isVk(url) -> Vk.meta(url).hls to true
        Archive.isIa(url) -> (Archive.files(url).firstOrNull()?.url ?: throw IOException(t("لا توجد روابط تشغيل", "No playable streams"))) to false
        else -> throw IOException(t("رابط غير مدعوم", "Unsupported link"))
    }

    /** Downloadable qualities, best first. */
    fun files(url: String): List<DirectFile> = when {
        Odysee.isOd(url) -> listOf(DirectFile(Odysee.height(url), Odysee.streamUrl(url)))
        OkRu.isOk(url) -> OkRu.meta(url).files
        Archive.isIa(url) -> Archive.files(url)
        else -> emptyList()
    }

    fun normalize(link: String): String? = when {
        Odysee.isOd(link) -> Odysee.idOf(link)?.let { (n, c) -> Odysee.urlOf(n, c) }
        OkRu.isOk(link) -> OkRu.idOf(link)?.let { OkRu.urlOf(it) }
        Vk.isVk(link) -> Vk.idOf(link)?.let { Vk.urlOf(it) }
        Archive.isIa(link) -> link.substringBefore('?').substringBefore('#')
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

    internal fun unescapeHtml(s: String) = Regex("&#(\\d+);").replace(s) { m -> m.groupValues[1].toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value }
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    internal fun post(url: String, form: Map<String, String>, headers: Map<String, String> = emptyMap()): String {
        val body = okhttp3.FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
        val b = Request.Builder().url(url).header("User-Agent", Http.DESKTOP_UA).post(body)
        headers.forEach { (k, v) -> b.header(k, v) }
        return Http.api.newCall(b.build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            r.body.string()
        }
    }
}

object Odysee {
    private val PROXY get() = SourceStatus.host("odysee.api", "https://api.na-backend.odysee.com/api/v1/proxy")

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
        val url = (SourceStatus.host("odysee.search", "https://lighthouse.odysee.tv") + "/search").toHttpUrl().newBuilder()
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
        val page = MoreSources.text(SourceStatus.host("okru.site", "https://ok.ru") + "/videoembed/$id")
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
"        val page = MoreSources.text(SourceStatus.host("okru.site", "https://ok.ru") + "/video/search/" + java.net.URLEncoder.encode(query, "UTF-8").replace("+", "%20"))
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

object Vk {
    private val SITE get() = SourceStatus.host("vk.site", "https://vkvideo.ru")
    private val XHR get() = mapOf("X-Requested-With" to "XMLHttpRequest", "Origin" to SITE, "Referer" to "$SITE/")

    fun isVk(url: String?): Boolean = url != null && Regex("(?:^|//|\\.)(?:vk\\.com|vk\\.ru|vkvideo\\.ru)/").containsMatchIn(url) && idOf(url) != null

    /** "ownerId_videoId" from links like vkvideo.ru/video-123_456 or vk.com/video?z=video-123_456. */
    fun idOf(url: String): String? = Regex("video(-?\\d+_\\d+)").find(url)?.groupValues?.get(1)

    fun urlOf(id: String) = "$SITE/video$id"

    class Meta(val item: VideoItem, val hls: String)

    private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Meta>>()

    private fun str(b: String, key: String): String? =
        Regex("\"" + key + "\":\"((?:[^\"\\\\]|\\\\.)*)\"").find(b)?.groupValues?.get(1)?.let { runCatching { JSONObject("{\"v\":\"$it\"}").getString("v") }.getOrNull() }

    private fun num(b: String, key: String): Long? = Regex("\"" + key + "\":(\\d+)").find(b)?.groupValues?.get(1)?.toLongOrNull()

    /** Video info and its HLS playlist (all qualities); links last a few hours. */
    fun meta(url: String): Meta {
        val id = idOf(url) ?: throw IOException(t("رابط VK غير صالح", "Invalid VK link"))
        cache[id]?.let { (time, m) -> if (System.currentTimeMillis() - time < 30 * 60 * 1000) return m }
        val b = MoreSources.post("$SITE/al_video.php?act=show", mapOf("al" to "1", "video" to id), XHR)
        val hls = str(b, "hls_ondemand") ?: str(b, "hls") ?: throw IOException(t("الفيديو غير متاح", "Video unavailable"))
        val item = VideoItem(
            url = urlOf(id),
            title = MoreSources.unescapeHtml(str(b, "md_title").orEmpty()),
            durationSec = num(b, "duration") ?: -1,
            thumbnail = str(b, "thumb"),
            uploadedAt = num(b, "date")?.let { it * 1000 } ?: -1,
            uploaderUrl = null,
        )
        return Meta(item, hls).also { cache[id] = System.currentTimeMillis() to it }
    }

    fun details(url: String): VideoItem? = runCatching { meta(url).item }.getOrNull()

    private fun seconds(d: String): Long =
        d.split(':').mapNotNull { it.trim().toLongOrNull() }.fold(0L) { acc, n -> acc * 60 + n }.takeIf { d.contains(':') } ?: -1

    /** First page of search results (VK shows about 30). */
    fun search(query: String): List<VideoItem> {
        val b = MoreSources.post("$SITE/al_video.php?act=search_video", mapOf("al" to "1", "q" to query, "offset" to "0"), XHR)
        val payload = JSONObject(b).optJSONArray("payload")?.optJSONArray(1) ?: return emptyList()
        val data = (0 until payload.length()).map { payload.opt(it) }.firstOrNull { it is JSONObject && it.has("list") } as? JSONObject ?: return emptyList()
        val list = data.optJSONArray("list") ?: return emptyList()
        return (0 until list.length()).mapNotNull { i ->
            val e = list.optJSONArray(i) ?: return@mapNotNull null
            val oid = e.optLong(0); val vid = e.optLong(1)
            if (vid == 0L) return@mapNotNull null
            val owner = e.optString(8)
            VideoItem(
                url = urlOf("${oid}_$vid"),
                title = MoreSources.unescapeHtml(e.optString(3)),
                uploader = MoreSources.unescapeHtml(owner.replace(Regex("<[^>]+>"), "")).trim(),
                durationSec = seconds(e.optString(5)),
                thumbnail = e.optString(2).ifBlank { null },
                uploadedAt = e.optLong(9, 0).let { if (it > 0) it * 1000 else -1 },
            )
        }
    }
}

/**
 * Internet Archive (archive.org). One archive item can hold many episodes, so every video file in an
 * item is its own result; its link is archive.org/details/<item>/<file>.
 */
object Archive {
    fun isIa(url: String?): Boolean = url != null && Regex("(?:^|//|\\.)archive\\.org/(?:details|download|embed)/[^/?#]+").containsMatchIn(url)

    /** (item id, file name or null). */
    private fun parts(url: String): Pair<String, String?>? {
        val m = Regex("archive\\.org/(?:details|download|embed)/([^/?#]+)(?:/([^?#]+))?").find(url) ?: return null
        val file = m.groupValues[2].ifBlank { null }?.let { java.net.URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }
        return m.groupValues[1] to file
    }

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun urlOf(id: String, file: String?) = "https://archive.org/details/$id" + (file?.let { "/" + it.split('/').joinToString("/") { p -> enc(p) } } ?: "")

    private class Vid(val name: String, val height: Int, val seconds: Long, val size: Long)

    private class Item(val title: String, val creator: String, val date: Long, val videos: List<Vid>)

    private val cache = java.util.concurrent.ConcurrentHashMap<String, Item>()

    private fun item(id: String): Item = cache[id] ?: run {
        val o = JSONObject(MoreSources.text(SourceStatus.host("archive.site", "https://archive.org") + "/metadata/" + enc(id)))
        val md = o.optJSONObject("metadata") ?: throw IOException(t("الفيديو غير متاح", "Video unavailable"))
        val files = o.optJSONArray("files") ?: JSONArray()
        val all = (0 until files.length()).map { files.getJSONObject(it) }
            .filter { it.optString("name").lowercase().let { n -> n.endsWith(".mp4") || n.endsWith(".m4v") } }
            .map { Vid(it.optString("name"), it.optString("height").toIntOrNull() ?: 0,
                it.optString("length").toDoubleOrNull()?.toLong() ?: -1, it.optString("size").toLongOrNull() ?: 0) }
        // The same episode can come in several MP4 copies (e.g. "x.mp4" and "x_512kb.mp4"): keep the best.
        val videos = all.groupBy { it.name.substringBeforeLast('.').removeSuffix("_512kb").removeSuffix(".ia") }
            .map { (_, v) -> v.maxWith(compareBy<Vid>({ it.height }, { it.size })) }
            .sortedWith(compareBy(naturalOrder()) { v: Vid -> v.name.replace(Regex("\\d+")) { it.value.padStart(6, '0') } })
        fun field(k: String) = md.opt(k).let { if (it is JSONArray) it.optString(0) else it?.toString().orEmpty() }
        Item(field("title").ifBlank { id }, field("creator"), runCatching {
            java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(field("publicdate").ifBlank { field("date") }.take(10))?.time
        }.getOrNull() ?: -1, videos).also { cache[id] = it }
    }

    private fun toItems(id: String, it: Item): List<VideoItem> = it.videos.map { v ->
        VideoItem(
            url = urlOf(id, if (it.videos.size == 1) null else v.name),
            title = if (it.videos.size == 1) it.title else v.name.substringAfterLast('/').substringBeforeLast('.').replace('_', ' '),
            uploader = it.creator.ifBlank { it.title.takeIf { _ -> it.videos.size > 1 }.orEmpty() },
            durationSec = v.seconds,
            thumbnail = "https://archive.org/services/img/" + enc(id),
            uploadedAt = it.date,
        )
    }

    private fun video(url: String): Pair<String, Vid> {
        val (id, file) = parts(url) ?: throw IOException(t("رابط archive.org غير صالح", "Invalid archive.org link"))
        val it = item(id)
        val v = (if (file != null) it.videos.firstOrNull { v -> v.name == file } else null) ?: it.videos.firstOrNull()
            ?: throw IOException(t("لا يوجد فيديو قابل للتشغيل هنا", "No playable video here"))
        return id to v
    }

    fun details(url: String): VideoItem? = runCatching {
        val (id, v) = video(url)
        toItems(id, item(id)).firstOrNull { it.title.isNotBlank() && (item(id).videos.size == 1 || it.url.endsWith(enc(v.name.substringAfterLast('/')))) }
    }.getOrNull()

    fun files(url: String): List<DirectFile> {
        val (id, v) = video(url)
        return listOf(DirectFile(v.height, "https://archive.org/download/" + enc(id) + "/" + v.name.split('/').joinToString("/") { enc(it) }))
    }

    /** First page of results; items with several episodes give one result per episode (up to 40 results). */
    fun search(query: String): List<VideoItem> {
        val url = (SourceStatus.host("archive.site", "https://archive.org") + "/advancedsearch.php").toHttpUrl().newBuilder()
            .addQueryParameter("q", "($query) AND mediatype:(movies)")
            .addQueryParameter("fl[]", "identifier").addQueryParameter("sort[]", "downloads desc")
            .addQueryParameter("rows", "10").addQueryParameter("page", "1").addQueryParameter("output", "json").build()
        val docs = JSONObject(MoreSources.text(url.toString())).optJSONObject("response")?.optJSONArray("docs") ?: return emptyList()
        val ids = (0 until docs.length()).map { docs.getJSONObject(it).optString("identifier") }.filter { it.isNotBlank() }
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        try {
            return ids.map { id -> pool.submit<List<VideoItem>> { runCatching { toItems(id, item(id)).take(15) }.getOrDefault(emptyList()) } }
                .flatMap { it.get() }.take(40)
        } finally { pool.shutdown() }
    }
}
