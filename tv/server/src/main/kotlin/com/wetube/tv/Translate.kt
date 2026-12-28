package com.wetube.tv

import com.wetube.app.net.Http
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONArray
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Translates captions with Google Translate's free service, the one its browser add-on uses. Only the captions' text is sent. */
object Translate {
    private const val MOST = 3000
    private val pool = Executors.newFixedThreadPool(4) { Thread(it).apply { isDaemon = true } }

    /** Blocking. As many lines as came in, in the same order. */
    fun lines(all: List<String>, to: String): List<String> {
        val parts = ArrayList<MutableList<String>>(); var size = 0
        for (l in all.map { it.replace('\n', ' ') }) {
            if (parts.isEmpty() || size + l.length > MOST) { parts += ArrayList<String>(); size = 0 }
            parts.last() += l; size += l.length + 1
        }
        return parts.map { p -> pool.submit(Callable { part(p, to) }) }.flatMap { it.get() }
    }

    private fun part(lines: List<String>, to: String): List<String> {
        val body = FormBody.Builder().add("client", "gtx").add("sl", "auto").add("tl", to).add("dt", "t").add("q", lines.joinToString("\n")).build()
        val text = Http.api.newCall(Request.Builder().url("https://translate.googleapis.com/translate_a/single").header("User-Agent", Http.DESKTOP_UA).post(body).build()).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("translate HTTP ${r.code}")
            JSONArray(r.body.string()).getJSONArray(0).joinToString("") { (it as JSONArray).optString(0, "") }
        }
        val out = text.trimEnd('\n').split('\n').map { it.trim() }
        if (out.size == lines.size) return out
        // Two lines became one: smaller parts find out which.
        if (lines.size == 1) return listOf(out.joinToString(" "))
        val half = lines.size / 2
        return part(lines.take(half), to) + part(lines.drop(half), to)
    }
}
