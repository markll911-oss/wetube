package com.wetube.tv

import com.wetube.app.net.Http
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Film posters from Wikipedia, found by the film's name and year and kept on this computer. */
class Posters(private val folder: File, private val log: (String) -> Unit = {}) {
    private val turns = Semaphore(2)
    @Volatile private var restUntil = 0L
    private val client by lazy { Http.api.newBuilder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build() }

    /** [title] as "Name (1999)" or "Name". Null when none is found, which is remembered for a while. */
    fun get(title: String): ByteArray? {
        val file = File(folder, Mine.hash(title.lowercase()) + ".jpg"); val none = File(folder, file.name + ".none")
        fun kept() = file.takeIf { it.exists() }?.readBytes()
        fun known() = kept() != null || none.exists() && System.currentTimeMillis() - none.lastModified() < AGAIN
        if (known()) return kept()
        turns.acquire()
        try {
            if (known()) return kept()
            if (System.currentTimeMillis() < restUntil) return null
            folder.mkdirs()
            val data = try { find(title) } catch (e: IOException) {
                // No internet, or asked too much: the other films need not wait for the same answer.
                restUntil = System.currentTimeMillis() + REST; log("posters: ${e.javaClass.simpleName} ${e.message}"); return null
            }
            if (data == null) { none.writeText(title); none.setLastModified(System.currentTimeMillis()); return null }
            val part = File(folder, file.name + ".part"); part.writeBytes(Pictures.smaller(data, WIDTH) ?: data)
            if (!part.renameTo(file)) part.delete()
            return kept()
        } finally { turns.release() }
    }

    private fun find(title: String): ByteArray? {
        val m = NAMED.matchEntire(title); val name = m?.groupValues?.get(1) ?: title; val year = m?.groupValues?.get(2)?.toInt()
        val arabic = name.any { it in '\u0600'..'\u06FF' }
        val url = HttpUrl.Builder().scheme("https").host(if (arabic) "ar.wikipedia.org" else "en.wikipedia.org").addPathSegments("w/api.php")
            .addQueryParameter("action", "query").addQueryParameter("format", "json").addQueryParameter("formatversion", "2")
            .addQueryParameter("generator", "search").addQueryParameter("gsrsearch", listOfNotNull(if (arabic) "فيلم" else null, name, year, if (arabic) null else "film").joinToString(" ")).addQueryParameter("gsrlimit", "8")
            .addQueryParameter("prop", "pageimages|description").addQueryParameter("piprop", "thumbnail").addQueryParameter("pithumbsize", "$WIDTH").addQueryParameter("pilimit", "8")
            // Posters are not free pictures, which are left out unless asked for.
            .addQueryParameter("pilicense", "any").build()
        val pages = JSONObject(ask(url).toString(Charsets.UTF_8)).optJSONObject("query")?.optJSONArray("pages") ?: JSONArray()
        val best = pages.map { it as JSONObject }.sortedBy { it.optInt("index") }.firstOrNull { fits(name, year, it.optString("title"), it.optString("description")) && it.has("thumbnail") } ?: return null
        val picture = best.getJSONObject("thumbnail").getString("source").toHttpUrlOrNull()?.takeIf { it.isHttps && it.host.endsWith(".wikimedia.org") } ?: return null
        return ask(picture)
    }

    private fun ask(url: HttpUrl): ByteArray = client.newCall(Request.Builder().url(url).header("User-Agent", "WeTube-TV/$VERSION (home media player)").build()).execute().use { r ->
        if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
        r.body.byteStream().readNBytes(MAX)
    }

    companion object {
        const val WIDTH = 500
        private const val MAX = 5 * 1024 * 1024
        private const val AGAIN = 14 * 24 * 3600_000L
        private const val REST = 5 * 60_000L
        private val NAMED = Regex("(.+) \\((\\d{4})\\)")
        private val FILM = Regex("\\bfilm|\\bmovie|فيلم|فلم", RegexOption.IGNORE_CASE)

        private fun plain(s: String) = s.lowercase().replace("&", "and").replace(Regex("[أإآ]"), "ا").replace('ة', 'ه').replace('ى', 'ي').replace(Regex("^(the|فيلم) "), "").filter { it.isLetterOrDigit() }

        /** Is the page about this film, and not the book, the song or another film of a similar name? A wrong poster is worse than none. */
        fun fits(name: String, year: Int?, page: String, about: String): Boolean {
            if (!FILM.containsMatchIn("$page $about") || Regex("film series|soundtrack|سلسلة أفلام", RegexOption.IGNORE_CASE).containsMatchIn("$page $about")) return false
            val a = plain(name); val b = plain(page.replace(Regex(" *\\([^)]*\\)$"), ""))
            val years = Regex("\\b(?:19|20)\\d\\d\\b").findAll(page.substringAfterLast('(', "") + " " + about).map { it.value.toInt() }.toList()
            if (year != null && years.isNotEmpty() && years.none { abs(it - year) <= 1 }) return false
            return a == b || year != null && year in years && minOf(a.length, b.length) >= 5 && (a.startsWith(b) || b.startsWith(a))
        }
    }
}
