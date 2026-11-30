package com.wetube.app.player

import com.wetube.app.net.Http
import okhttp3.Request
import org.json.JSONArray
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * SponsorBlock (sponsor.ajay.app): community-marked sponsor, intro and outro segments.
 * Uses the privacy-preserving lookup: only the first 4 hex chars of the video id's SHA-256
 * are sent, and the matching video is picked locally.
 */
object SponsorBlock {
    data class Segment(val startMs: Long, val endMs: Long, val category: String)

    private val categories = listOf("sponsor", "selfpromo", "interaction", "intro", "outro", "preview", "music_offtopic")
    private val cache = ConcurrentHashMap<String, List<Segment>>()

    fun videoId(url: String): String? =
        Regex("(?:v=|youtu\\.be/|/shorts/|/embed/|/live/)([A-Za-z0-9_-]{11})").find(url)?.groupValues?.get(1)

    /** Blocking; returns an empty list when nothing is marked or the service can't be reached. */
    fun segments(videoId: String): List<Segment> {
        cache[videoId]?.let { return it }
        val result = runCatching {
            val hash = MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray())
                .joinToString("") { "%02x".format(it) }.take(4)
            val cats = JSONArray(categories).toString()
            val url = okhttp3.HttpUrl.Builder().scheme("https").host("sponsor.ajay.app")
                .addPathSegments("api/skipSegments/$hash").addQueryParameter("categories", cats).build()
            Http.api.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) return@use emptyList<Segment>()
                val arr = JSONArray(r.body.string())
                (0 until arr.length()).map { arr.getJSONObject(it) }
                    .firstOrNull { it.optString("videoID") == videoId }
                    ?.optJSONArray("segments")
                    ?.let { segs ->
                        (0 until segs.length()).mapNotNull { i ->
                            val s = segs.getJSONObject(i)
                            if (s.optString("actionType", "skip") != "skip") return@mapNotNull null
                            val pair = s.getJSONArray("segment")
                            Segment((pair.getDouble(0) * 1000).toLong(), (pair.getDouble(1) * 1000).toLong(), s.optString("category"))
                        }
                    } ?: emptyList()
            }
        }.getOrDefault(emptyList())
        cache[videoId] = result
        return result
    }

    fun label(category: String): String = com.wetube.app.data.t(
        when (category) {
            "sponsor" -> "تم تخطي إعلان الرعاية"
            "selfpromo" -> "تم تخطي ترويج"
            "interaction" -> "تم تخطي طلب الاشتراك"
            "intro" -> "تم تخطي المقدمة"
            "outro" -> "تم تخطي الخاتمة"
            "preview" -> "تم تخطي الملخص"
            else -> "تم تخطي جزء بدون موسيقى"
        },
        when (category) {
            "sponsor" -> "Skipped sponsor"
            "selfpromo" -> "Skipped self-promotion"
            "interaction" -> "Skipped subscribe reminder"
            "intro" -> "Skipped intro"
            "outro" -> "Skipped outro"
            "preview" -> "Skipped preview"
            else -> "Skipped non-music part"
        },
    )
}
