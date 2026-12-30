package com.wetube.tv

import com.wetube.app.net.Http
import okhttp3.Request
import org.graalvm.polyglot.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What a signed-in answer needs before its links work. */
interface Links {
    /** The number YouTube wants to hear: which of its player's scripts the links are for. */
    fun stamp(variant: String): Int
    /** Answers for the links' "n" and "s" parts, by what was asked. */
    fun solve(variant: String, n: Collection<String>, s: Collection<String>): Map<String, String>
}

/**
 * Runs YouTube's own player script the way its page does, which links given to an account need. The work is done by yt-dlp's
 * solver (github.com/yt-dlp/ejs 0.9.0, Unlicense, with meriyah ISC and astring MIT) in GraalJS (UPL). A new player script comes
 * every few days and takes ten to forty seconds to read; what was made of it is kept in [folder], and each link then takes a moment.
 */
class Solver(private val folder: File, private val log: (String) -> Unit) : Links {
    private class Script(val name: String, val stamp: Int)
    private var id = ""; private var idAt = 0L
    private val scripts = HashMap<String, Script>()
    private var js: Context? = null
    private var held = ""

    private fun get(url: String) = Http.api.newCall(Request.Builder().url(url).header("User-Agent", Http.DESKTOP_UA).build()).execute().use { check(it.isSuccessful) { "player script HTTP ${it.code}" }; it.body.string() }

    @Synchronized override fun stamp(variant: String) = script(variant).stamp

    private fun script(variant: String): Script {
        if (System.currentTimeMillis() - idAt > 6 * 3600_000L) {
            id = checkNotNull(Regex("player\\\\?/([0-9a-f]{8})").find(get("https://www.youtube.com/iframe_api"))) { "no player script" }.groupValues[1]
            idAt = System.currentTimeMillis()
        }
        val name = "$id-" + variant.replace(Regex("[^a-z0-9]+"), "-")
        scripts[variant]?.takeIf { it.name == name }?.let { return it }
        val ready = File(folder, "$name.js"); val number = File(folder, "$name.txt")
        if (!ready.exists() || !number.exists()) {
            val started = System.currentTimeMillis()
            val text = get("https://www.youtube.com/s/player/$id/$variant")
            val stamp = checkNotNull(Regex("(?:signatureTimestamp|sts)\\s*:\\s*([0-9]{5,8})").find(text)) { "no stamp in the player script" }.groupValues[1]
            val c = engine()
            c.getBindings("js").putMember("P", text)
            val made = c.eval("js", "(() => { const r = jsc.default({ type: 'player', player: P, output_preprocessed: true, requests: [] }); P = ''; if (!r.preprocessed_player) throw new Error(r.error || 'nothing made'); return r.preprocessed_player; })()").asString()
            folder.mkdirs()
            folder.listFiles()?.filter { it.name.endsWith("-" + name.substringAfter('-') + ".js") || it.name.endsWith("-" + name.substringAfter('-') + ".txt") }?.forEach { it.delete() }
            ready.writeText(made); number.writeText(stamp); held = ""
            log("player script $name read in ${System.currentTimeMillis() - started} ms")
        }
        return Script(name, number.readText().trim().toInt()).also { scripts[variant] = it }
    }

    @Synchronized override fun solve(variant: String, n: Collection<String>, s: Collection<String>): Map<String, String> {
        val it = script(variant); val c = engine()
        if (held != it.name) { c.getBindings("js").putMember("Q", File(folder, "${it.name}.js").readText()); held = it.name }
        val asked = JSONArray().put(JSONObject().put("type", "n").put("challenges", JSONArray(n))).put(JSONObject().put("type", "sig").put("challenges", JSONArray(s)))
        c.getBindings("js").putMember("A", asked.toString())
        val r = JSONObject(c.eval("js", "JSON.stringify(jsc.default({ type: 'preprocessed', preprocessed_player: Q, requests: JSON.parse(A) }))").asString())
        val out = HashMap<String, String>()
        r.getJSONArray("responses").forEach { a -> a as JSONObject
            check(a.getString("type") == "result") { "links not solved: " + a.optString("error").take(200) }
            a.getJSONObject("data").let { d -> d.keySet().forEach { k -> out[k] = d.getString(k) } } }
        return out
    }

    /** The script sees nothing of this computer: no files, no network, no Java. */
    private fun engine(): Context = js ?: Context.newBuilder("js").option("engine.WarnInterpreterOnly", "false").build().also { c ->
        fun part(name: String) = Solver::class.java.getResourceAsStream("/$name")!!.use { it.readBytes() }.toString(Charsets.UTF_8)
        c.eval("js", part("solver-lib.js") + "\n;function require(n) { return (lib.lib ?? lib)[n]; }\nif (typeof structuredClone !== 'function') globalThis.structuredClone = x => JSON.parse(JSON.stringify(x));\n" + part("solver-core.js") + "\n;var P = '', Q = '', A = '';")
        js = c
    }
}
