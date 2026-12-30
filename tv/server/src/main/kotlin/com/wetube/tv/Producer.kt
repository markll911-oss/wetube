package com.wetube.tv

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonWriter
import com.wetube.app.net.Http
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.services.youtube.ItagItem
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream

/**
 * A second way to ask YouTube for a video's streams. The extractor only uses the VISIONOS client, and since autumn 2026
 * YouTube often answers its streams with 403 after about a minute (NewPipe issue 13824, yt-dlp issue 18323).
 * IOS_PRODUCER gives H.264 up to 1080p and AAC, which is all the TV plays, without scripts or tokens.
 * The version is the one in yt-dlp's client list and needs raising when YouTube retires it.
 */
object Producer {
    /** [hls] is there for live broadcasts. */
    class Answer(val formats: List<JsonObject>, val hls: String?, val captions: List<Caption> = emptyList(), val title: String = "", val seconds: Long = 0, val live: Boolean = false)

    private const val VERSION = "0.147.945"
    const val USER_AGENT = "com.google.ios.youtubeproducer/$VERSION (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"

    /** Blocking. Fails when YouTube refuses the video. */
    fun ask(id: String): Answer {
        var r = player(id, null)
        // A first request has no visitor id; the answer carries one, which YouTube may insist on.
        if (!ok(r)) r.getObject("responseContext").getString("visitorData")?.let { r = player(id, it) }
        val status = r.getObject("playabilityStatus")
        check(ok(r)) { "${status.getString("status")}: ${status.getString("reason")}" }
        return Answer(usable(r.getObject("streamingData").getArray("adaptiveFormats")), r.getObject("streamingData").getString("hlsManifestUrl"),
            r.getObject("captions").getObject("playerCaptionsTracklistRenderer").getArray("captionTracks").filterIsInstance<JsonObject>()
                .filter { it.has("baseUrl") }.map { Caption(it.getString("languageCode", "?"), it.getString("kind") == "asr", it.getString("baseUrl"), USER_AGENT) },
            r.getObject("videoDetails").getString("title", ""), r.getObject("videoDetails").getString("lengthSeconds")?.toLongOrNull() ?: 0, r.getObject("videoDetails").getBoolean("isLive"))
    }

    internal fun usable(formats: List<Any?>) = formats.filterIsInstance<JsonObject>()
            .filter { it.has("url") && it.has("initRange") && it.has("indexRange") && !it.getBoolean("isDrc") }
            // Dubbed videos list every language: keep the original one.
            .filter { !it.has("audioTrack") || it.getObject("audioTrack").getBoolean("audioIsDefault") }

    private fun ok(r: JsonObject) = r.getObject("playabilityStatus").getString("status") == "OK"

    private fun player(id: String, visitor: String?): JsonObject {
        val client = mutableMapOf<String, Any>(
            "clientName" to "IOS_PRODUCER", "clientVersion" to VERSION, "deviceMake" to "Apple", "deviceModel" to "iPhone16,2",
            "osName" to "iPhone", "osVersion" to "18.3.2.22D82", "hl" to "ar", "gl" to "SA",
        )
        visitor?.let { client["visitorData"] = it }
        val body = JsonWriter.string(mapOf("context" to mapOf("client" to client), "videoId" to id, "contentCheckOk" to true, "racyCheckOk" to true))
        val b = Request.Builder().url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
            .header("User-Agent", USER_AGENT).header("X-YouTube-Client-Name", "92").header("X-YouTube-Client-Version", VERSION)
            .post(body.toRequestBody("application/json".toMediaType()))
        visitor?.let { b.header("X-Goog-Visitor-Id", it) }
        return Http.api.newCall(b.build()).execute().use { JsonParser.`object`().from(it.body.string()) }
    }

    /** Puts these streams in [info] in place of the extractor's; false when there is no usable video and sound. */
    fun apply(info: StreamInfo, formats: List<JsonObject>): Boolean {
        val video = ArrayList<VideoStream>(); val audio = ArrayList<AudioStream>()
        for (f in formats) {
            val mime = f.getString("mimeType").orEmpty()
            val item = runCatching { ItagItem.getItag(f.getInt("itag")) }.getOrNull() ?: continue
            item.codec = mime.substringAfter("codecs=\"", "").substringBefore('"')
            item.bitrate = f.getInt("bitrate")
            f.getObject("initRange").let { item.initStart = it.getString("start").toInt(); item.initEnd = it.getString("end").toInt() }
            f.getObject("indexRange").let { item.indexStart = it.getString("start").toInt(); item.indexEnd = it.getString("end").toInt() }
            val itag = f.getInt("itag").toString()
            if (mime.startsWith("video/mp4")) {
                item.width = f.getInt("width"); item.height = f.getInt("height"); item.fps = f.getInt("fps")
                video += VideoStream.Builder().setId(itag).setContent(f.getString("url"), true).setIsVideoOnly(true)
                    .setMediaFormat(MediaFormat.MPEG_4).setResolution("${item.height}p").setItagItem(item).build()
            } else if (mime.startsWith("audio/mp4")) {
                item.sampleRate = f.getString("audioSampleRate")?.toIntOrNull() ?: 44100; item.audioChannels = f.getInt("audioChannels", 2)
                audio += AudioStream.Builder().setId(itag).setContent(f.getString("url"), true).setMediaFormat(MediaFormat.M4A)
                    .setAverageBitrate(f.getInt("averageBitrate", item.bitrate) / 1000).setItagItem(item).build()
            }
        }
        if (video.isEmpty() || audio.isEmpty()) return false
        info.videoOnlyStreams = video; info.audioStreams = audio
        return true
    }
}
