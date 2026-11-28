package com.wetube.app.net

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

object Http {
    const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"

    /** Client for InnerTube / web pages (used by the extractor). */
    val api: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    /** Client for media bytes (googlevideo.com), with YouTube-specific request rewriting. */
    val media: OkHttpClient by lazy {
        api.newBuilder()
            .readTimeout(40, TimeUnit.SECONDS)
            .addInterceptor(VideoPlaybackInterceptor())
            .build()
    }
}

/**
 * YouTube media servers throttle or reject plain "Range:" GET requests on progressive/DASH
 * streams. Like NewPipe does, we move the range into the `range=` query parameter, add a
 * request number (`rn=`), use a POST with a tiny body, and send a user agent that matches the
 * client the URL was issued for. The 200 response is rewritten as 206 so that ExoPlayer and our
 * downloader treat it as the partial content it is.
 */
class VideoPlaybackInterceptor : Interceptor {
    private val requestNumber = AtomicLong(0)

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val url = original.url
        if (!url.encodedPath.startsWith("/videoplayback")) return chain.proceed(original)

        val rangeHeader = original.header("Range")
        var start = 0L
        var end = -1L
        if (rangeHeader != null) {
            val m = Regex("bytes=(\\d+)-(\\d*)").find(rangeHeader)
            if (m != null) {
                start = m.groupValues[1].toLong()
                end = m.groupValues[2].toLongOrNull() ?: -1L
            }
        }
        val urlBuilder = url.newBuilder()
        if (url.queryParameter("rn") == null) {
            urlBuilder.addQueryParameter("rn", requestNumber.incrementAndGet().toString())
        }
        if (rangeHeader != null && url.queryParameter("range") == null) {
            urlBuilder.addQueryParameter("range", if (end >= 0) "$start-$end" else "$start-")
        }
        val full = url.toString()
        val ua = if (YoutubeParsingHelper.isVisionOsStreamingUrl(full))
            YoutubeParsingHelper.getVisionOsUserAgent(null) else Http.DESKTOP_UA

        val builder: Request.Builder = original.newBuilder()
            .url(urlBuilder.build())
            .removeHeader("Range")
            .header("User-Agent", ua)
            .post(byteArrayOf(0x78, 0).toRequestBody(null))
        if (YoutubeParsingHelper.isWebStreamingUrl(full)) {
            builder.header("Origin", "https://www.youtube.com")
                .header("Referer", "https://www.youtube.com/")
                .header("Sec-Fetch-Dest", "empty")
                .header("Sec-Fetch-Mode", "cors")
                .header("Sec-Fetch-Site", "cross-site")
        }
        val response = chain.proceed(builder.build())
        if (rangeHeader != null && response.code == 200) {
            val len = response.body.contentLength()
            val last = if (len > 0) start + len - 1 else if (end >= 0) end else start
            return response.newBuilder()
                .code(206)
                .message("Partial Content")
                .header("Content-Range", "bytes $start-$last/*")
                .build()
        }
        return response
    }
}
