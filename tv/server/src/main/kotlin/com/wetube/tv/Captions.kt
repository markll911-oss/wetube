package com.wetube.tv

import com.wetube.app.net.Http
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.util.Locale

/** One set of captions YouTube has for a video. [auto]: written by YouTube from the sound. */
class Caption(val lang: String, val auto: Boolean, val url: String, private val agent: String = Http.DESKTOP_UA, val other: Caption? = null,
              /** A subtitle file on this computer, and its place among those of the same language. */
              val file: java.io.File? = null, val number: Int = 1) {
    /** Every way to ask for them, as YouTube refuses some of its own links. */
    fun ways(): List<Pair<String, String>> = listOf(url to agent) + other?.ways().orEmpty()
    fun or(o: Caption?) = Caption(lang, auto, url, agent, o)
}

object Captions {
    /** [first], each with the same captions from [second] to fall back on, and those that only [second] has. */
    fun merge(first: List<Caption>, second: List<Caption>): List<Caption> {
        fun same(a: Caption, b: Caption) = a.lang == b.lang && a.auto == b.auto
        return first.map { a -> a.or(second.firstOrNull { same(a, it) }) } + second.filter { b -> first.none { same(it, b) } }
    }

    /** What the TV can offer, with an Arabic translation when there are no Arabic captions. */
    fun list(all: List<Caption>, english: Boolean): JSONArray {
        val shown = Locale.forLanguageTag(if (english) "en" else "ar")
        fun name(l: String) = if (l == "und") (if (english) "Subtitles" else "ترجمة") else Locale.forLanguageTag(l).getDisplayName(shown).ifBlank { l }
        val out = JSONArray()
        val source = best(all)
        if (source != null && all.none { it.lang.startsWith("ar") })
            out.put(JSONObject().put("i", all.indexOf(source)).put("lang", "ar").put("to", "ar").put("name", name("ar") + if (english) " (translated)" else " (ترجمة تلقائية)"))
        all.withIndex().sortedBy { (_, c) -> (if (c.lang.startsWith("ar")) 0 else if (c.lang.startsWith("en")) 1 else 2) + if (c.auto) 3 else 0 }.forEach { (i, c) ->
            out.put(JSONObject().put("i", i).put("lang", c.lang).put("to", "").put("name", name(c.lang) + (if (c.number > 1) " ${c.number}" else "") + if (c.auto) (if (english) " (automatic)" else " (تلقائية)") else ""))
        }
        return out
    }

    /** The one to translate from: written by a person before automatic, English before others. */
    private fun best(all: List<Caption>) = all.minByOrNull { (if (it.auto) 2 else 0) + if (it.lang.startsWith("en")) 0 else 1 }

    /** Blocking: [[start, end, text], …] in seconds. [to]: translate into this language. */
    fun read(c: Caption, to: String, log: (String) -> Unit = {}): JSONArray {
        val cues = if (to.isEmpty()) original(c, log) else kept("${c.url} $to") {
            // YouTube answers most requests for its own translation with 429 (yt-dlp issue 13831), so that comes last.
            runCatching { val o = original(c, log); Translate.lines(o.map { it.text }, to).mapIndexed { i, t -> Cue(o[i].from, o[i].to, t) } }
                .getOrElse { e -> log("captions, translating: $e"); if (c.file != null) throw e; fetch(c.url, Http.DESKTOP_UA, to) }
        }
        return JSONArray(cues.map { JSONArray().put(it.from).put(it.to).put(it.text) })
    }

    private fun original(c: Caption, log: (String) -> Unit): List<Cue> = kept(c.url) {
        if (c.file != null) return@kept Subtitles.read(c.file)
        var last: Exception? = null
        for ((url, agent) in c.ways()) try { return@kept fetch(url, agent, "") } catch (e: Exception) { last = e; log("captions ${c.lang}: ${e.message}") }
        throw last!!
    }

    /** The last few that arrived, so that turning them on again asks nobody. */
    private val had = object : LinkedHashMap<String, List<Cue>>() { override fun removeEldestEntry(e: Map.Entry<String, List<Cue>>) = size > 20 }
    private inline fun kept(key: String, get: () -> List<Cue>) = synchronized(had) { had[key] } ?: get().also { synchronized(had) { had[key] = it } }

    private fun fetch(from: String, agent: String, to: String): List<Cue> {
        val url = from.toHttpUrl().newBuilder().removeAllQueryParameters("fmt").removeAllQueryParameters("tlang").addQueryParameter("fmt", "srv1")
        if (to.isNotEmpty()) url.addQueryParameter("tlang", to)
        val text = Http.api.newCall(Request.Builder().url(url.build()).header("User-Agent", agent).build()).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("captions HTTP ${r.code}")
            r.body.string()
        }
        return parse(text).ifEmpty { throw java.io.IOException(if (text.isEmpty()) "captions empty" else "captions unreadable") }
    }

    class Cue(val from: Double, val to: Double, val text: String)

    fun parse(xml: String): List<Cue> {
        // <p t d> in thousandths is YouTube's other form, which it may send unasked.
        val lines = Jsoup.parse(xml, "", Parser.xmlParser()).select("text, p[t]").mapNotNull { e ->
            val old = e.tagName() == "text"; val unit = if (old) 1.0 else 1000.0
            val from = (e.attr(if (old) "start" else "t").toDoubleOrNull() ?: return@mapNotNull null) / unit
            // The text is escaped twice.
            val text = Parser.unescapeEntities(e.wholeText(), false).replace(Regex("<[^>]*>"), "").trim()
            if (text.isEmpty()) null else Cue(from, from + (e.attr(if (old) "dur" else "d").toDoubleOrNull()?.div(unit) ?: 3.0), text)
        }.sortedBy { it.from }
        // Automatic captions overlap: each ends when the next begins.
        return lines.mapIndexed { i, c -> Cue(c.from, minOf(c.to, lines.getOrNull(i + 1)?.from ?: c.to), c.text) }.filter { it.to > it.from }
    }
}
