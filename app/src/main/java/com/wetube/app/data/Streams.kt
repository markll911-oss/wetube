package com.wetube.app.data

import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream

/** Helpers to pick streams and to build a DASH manifest that ExoPlayer can play directly. */
object Streams {

    private fun AudioStream.isMainTrack() =
        audioTrackType == null || audioTrackType == AudioTrackType.ORIGINAL

    /** Best AAC/M4A audio, preferring the original language track. */
    fun bestM4aAudio(info: StreamInfo): AudioStream? {
        val list = info.audioStreams.filter {
            it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.format == MediaFormat.M4A
        }
        return list.filter { it.isMainTrack() }.maxByOrNull { it.averageBitrate }
            ?: list.maxByOrNull { it.averageBitrate }
    }

    /** Any progressive audio (M4A preferred, else WebM/Opus). */
    fun bestAudio(info: StreamInfo): AudioStream? = bestM4aAudio(info) ?: info.audioStreams
        .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
        .sortedWith(compareByDescending<AudioStream> { it.isMainTrack() }.thenByDescending { it.averageBitrate })
        .firstOrNull()

    /** H.264 video-only MP4 streams, highest first (widely supported on Chromebooks). */
    fun avcVideoOnly(info: StreamInfo, maxHeight: Int = 1080): List<VideoStream> = info.videoOnlyStreams
        .filter {
            it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.format == MediaFormat.MPEG_4 &&
                (it.codec ?: "").startsWith("avc1") && it.height in 1..maxHeight
        }
        .distinctBy { it.height to it.fps }
        .sortedByDescending { it.height * 1000 + it.fps }

    /** Muxed (audio+video) progressive streams, e.g. 360p. */
    fun muxed(info: StreamInfo): List<VideoStream> = info.videoStreams
        .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && !it.isVideoOnly }
        .sortedByDescending { it.height }

    private fun hasRanges(initEnd: Int, indexStart: Int, indexEnd: Int) =
        initEnd > 0 && indexEnd > indexStart && indexStart > 0

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;")
        .replace(">", "&gt;").replace("\"", "&quot;")

    /**
     * Builds a static on-demand DASH manifest with all H.264 qualities and the best M4A audio,
     * so ExoPlayer can switch quality automatically. Returns null if the streams lack index info.
     */
    fun buildDashManifest(info: StreamInfo, maxHeight: Int = 1080): String? {
        val audio = bestM4aAudio(info) ?: return null
        if (!hasRanges(audio.initEnd, audio.indexStart, audio.indexEnd)) return null
        val videos = avcVideoOnly(info, maxHeight).filter { hasRanges(it.initEnd, it.indexStart, it.indexEnd) }
        if (videos.isEmpty()) return null
        val dur = if (info.duration > 0) info.duration else return null

        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
        sb.append("<MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\" profiles=\"urn:mpeg:dash:profile:isoff-on-demand:2011\" ")
        sb.append("type=\"static\" minBufferTime=\"PT1.500S\" mediaPresentationDuration=\"PT${dur}S\">")
        sb.append("<Period start=\"PT0S\" duration=\"PT${dur}S\">")

        sb.append("<AdaptationSet id=\"0\" contentType=\"video\" mimeType=\"video/mp4\" subsegmentAlignment=\"true\">")
        videos.forEachIndexed { i, v ->
            val bw = if (v.bitrate > 0) v.bitrate else v.height * 3000
            sb.append("<Representation id=\"v$i\" codecs=\"${esc(v.codec)}\" bandwidth=\"$bw\" width=\"${v.width}\" height=\"${v.height}\"")
            if (v.fps > 0) sb.append(" frameRate=\"${v.fps}\"")
            sb.append("><BaseURL>${esc(v.content)}</BaseURL>")
            sb.append("<SegmentBase indexRange=\"${v.indexStart}-${v.indexEnd}\"><Initialization range=\"${v.initStart}-${v.initEnd}\"/></SegmentBase>")
            sb.append("</Representation>")
        }
        sb.append("</AdaptationSet>")

        val abw = if (audio.bitrate > 0) audio.bitrate else 128000
        val rate = audio.itagItem?.sampleRate?.takeIf { it > 0 } ?: 44100
        val ch = audio.itagItem?.audioChannels?.takeIf { it > 0 } ?: 2
        sb.append("<AdaptationSet id=\"1\" contentType=\"audio\" mimeType=\"audio/mp4\" subsegmentAlignment=\"true\">")
        sb.append("<Representation id=\"a0\" codecs=\"${esc(audio.codec ?: "mp4a.40.2")}\" bandwidth=\"$abw\" audioSamplingRate=\"$rate\">")
        sb.append("<AudioChannelConfiguration schemeIdUri=\"urn:mpeg:dash:23003:3:audio_channel_configuration:2011\" value=\"$ch\"/>")
        sb.append("<BaseURL>${esc(audio.content)}</BaseURL>")
        sb.append("<SegmentBase indexRange=\"${audio.indexStart}-${audio.indexEnd}\"><Initialization range=\"${audio.initStart}-${audio.initEnd}\"/></SegmentBase>")
        sb.append("</Representation></AdaptationSet>")

        sb.append("</Period></MPD>")
        return sb.toString()
    }
}
