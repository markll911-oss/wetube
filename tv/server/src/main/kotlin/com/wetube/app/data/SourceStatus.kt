package com.wetube.app.data

import com.wetube.app.net.Http
import okhttp3.Request
import org.json.JSONObject

/** Which sources are stopped or moved, read from the same online files as the Android app (sources.json and the weekly check). */
object SourceStatus {
    private const val URL = "https://raw.githubusercontent.com/markll911-oss/wetube/source-status/status.json"
    private const val CONFIG = "https://raw.githubusercontent.com/markll911-oss/wetube/main/sources.json"

    @Volatile private var broken: Set<String> = emptySet()
    @Volatile private var disabled: Set<String> = emptySet()
    @Volatile private var hosts: Map<String, String> = emptyMap()

    /** The viewer wants YouTube alone on the TV. Tests turn it off, because another site stands in for YouTube's search there. */
    @Volatile var onlyYouTube = true

    fun ok(id: String) = !onlyYouTube && id !in broken && id !in disabled
    fun host(key: String, default: String): String = hosts[key]?.trimEnd('/')?.ifBlank { null } ?: default

    private fun get(url: String): JSONObject = Http.api.newCall(Request.Builder().url("$url?t=" + System.currentTimeMillis()).build()).execute().use { r ->
        check(r.isSuccessful) { "HTTP ${r.code}" }
        JSONObject(r.body.string())
    }

    private fun strings(o: JSONObject, key: String) = o.optJSONArray(key)?.map { it.toString() }.orEmpty().toSet()

    /** Blocking. Without internet the built-in lists stay. */
    fun refresh() {
        runCatching {
            val o = get(CONFIG)
            disabled = strings(o, "disabled")
            hosts = o.optJSONObject("hosts")?.let { h -> h.keySet().associateWith { h.optString(it) } }.orEmpty()
            o.optJSONArray("live_sections")?.let { LiveTv.setSections(it) }
        }
        runCatching { broken = strings(get(URL), "broken") }
    }
}
