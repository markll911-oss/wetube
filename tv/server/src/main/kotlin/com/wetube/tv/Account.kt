package com.wetube.tv

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonWriter
import com.wetube.app.net.Http
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.TimeUnit

/**
 * The viewer's own YouTube account, used for a video only while YouTube refuses to show videos without one.
 * They sign in on Google's page in a browser window of WeTube's own; WeTube never sees the password. The sign-in is kept in
 * [folder] on this computer, goes to youtube.com and nowhere else, and is never written to the log or shown to other devices.
 */
class Account(private val folder: File, private val log: (String) -> Unit, private val links: Links = Solver(File(folder, "player"), log), private val browser: File? = findBrowser()) {
    private val file = File(folder, "signed-in.json")
    private val cookies = LinkedHashMap<String, String>()
    /** none, open (the window waits for them), closed, failed, expired. */
    @Volatile var step = "none"; private set
    @Volatile private var window: Process? = null

    init { runCatching { if (file.exists()) JSONObject(file.readText()).let { o -> o.keySet().forEach { cookies[it] = o.getString(it) } } } }

    val signedIn get() = synchronized(cookies) { usable(cookies) }
    val ready get() = signedIn && step != "expired"
    /** Null where nobody can sign in: no browser was found, as on a Raspberry Pi. */
    fun state(): JSONObject? = if (browser == null && !signedIn) null else JSONObject().put("signedIn", signedIn).put("step", step)

    private fun save() = synchronized(cookies) {
        folder.mkdirs()
        val tmp = File(folder, "signed-in.tmp").apply { delete(); createNewFile() }
        // On Windows the folder is the user's own already.
        runCatching { Files.setPosixFilePermissions(tmp.toPath(), PosixFilePermissions.fromString("rw-------")) }
        tmp.writeText(JSONObject(cookies as Map<*, *>).toString())
        Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }

    fun signOut() {
        window?.destroy()
        synchronized(cookies) { cookies.clear(); file.delete() }
        step = "none"; log("account: signed out, the sign-in is deleted")
    }

    /** Reads YouTube's player script ahead, so the first video need not wait for it. */
    fun prepare() { if (ready) Thread { runCatching { links.stamp(CLIENTS[0].script) }.onFailure { log("account: player script: ${it.message}") } }.apply { isDaemon = true }.start() }

    // ---- Signing in ----

    @Synchronized fun signIn(): Boolean {
        if (window?.isAlive == true) return true
        val b = browser ?: return false
        step = "open"
        Thread { runCatching { step = if (wait(b)) "none" else "closed" }.onFailure { step = "failed"; log("account: signing in: ${it.javaClass.simpleName}: ${it.message}") }
            if (step == "none") { log("account: signed in"); prepare() } }.apply { isDaemon = true }.start()
        return true
    }

    /** Opens the window and waits until YouTube has let them in; the window then closes and what the browser kept is deleted. */
    private fun wait(browser: File): Boolean {
        val profile = File(folder, "browser").apply { deleteRecursively(); mkdirs() }
        val port = ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { it.localPort }
        val p = ProcessBuilder(listOf(browser.path, "--user-data-dir=${profile.absolutePath}", "--remote-debugging-port=$port", "--no-first-run", "--no-default-browser-check", "--disable-sync", "--new-window") + EXTRA + START)
            .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        window = p
        try {
            val until = System.currentTimeMillis() + 15 * 60_000
            var tab: Tab? = null; var seen = 0
            while (System.currentTimeMillis() < until) {
                Thread.sleep(1000)
                if (!p.isAlive) return false
                try {
                    val t = tab ?: Tab.open(port).also { tab = it }
                    val now = read(t.ask("Storage.getCookies"))
                    // Seen twice: the page sets several, one after another.
                    if (!usable(now) || ++seen < 3) continue
                    synchronized(cookies) { cookies.clear(); cookies += now; save() }
                    runCatching { t.ask("Browser.close") }
                    return true
                } catch (e: Exception) { tab = null } // not open yet
            }
            return false
        } finally {
            if (!p.waitFor(5, TimeUnit.SECONDS)) { p.descendants().forEach { it.destroy() }; p.destroy(); p.waitFor(5, TimeUnit.SECONDS) }
            window = null
            for (i in 1..10) if (profile.deleteRecursively()) break else Thread.sleep(500) // Windows holds files for a moment
        }
    }

    /** Only YouTube's own; Google's others are not needed and not kept. */
    private fun read(answer: JSONObject): Map<String, String> = answer.getJSONArray("cookies").map { it as JSONObject }
        .filter { it.getString("domain").trimStart('.').let { d -> d == "youtube.com" || d == "www.youtube.com" } }.associate { it.getString("name") to it.getString("value") }

    /** The browser's own way to be asked things, open to this computer only while the window is. */
    private class Tab(private val ws: WebSocket, private val heard: Heard) {
        private var n = 0
        fun ask(method: String): JSONObject {
            val id = ++n; heard.next = CompletableFuture()
            ws.sendText(JSONObject().put("id", id).put("method", method).toString(), true)
            return JSONObject(heard.next.get(10, TimeUnit.SECONDS)).optJSONObject("result") ?: JSONObject()
        }
        class Heard : WebSocket.Listener {
            @Volatile var next = CompletableFuture<String>(); private val text = StringBuilder()
            override fun onText(w: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? { text.append(data); if (last) { next.complete(text.toString()); text.clear() }; w.request(1); return null }
            override fun onError(w: WebSocket, e: Throwable) { next.completeExceptionally(e) }
            override fun onClose(w: WebSocket, code: Int, why: String): CompletionStage<*>? { next.completeExceptionally(java.io.IOException("closed")); return null }
        }
        companion object {
            fun open(port: Int): Tab {
                val http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()
                val at = JSONObject(http.send(HttpRequest.newBuilder(URI("http://127.0.0.1:$port/json/version")).build(), HttpResponse.BodyHandlers.ofString()).body()).getString("webSocketDebuggerUrl")
                val h = Heard(); return Tab(http.newWebSocketBuilder().buildAsync(URI(at), h).get(10, TimeUnit.SECONDS), h)
            }
        }
    }

    // ---- Asking for a video ----

    private class Client(val script: String, val agent: String, val about: Map<String, Any>)

    /** Blocking. The video's streams as YouTube gives them to this account. */
    fun ask(id: String): Producer.Answer {
        var last: Exception? = null
        for (c in CLIENTS) try { return ask(id, c) } catch (e: Exception) { log("account $id: ${e.message}"); last = e; if (e is SignedOut) break }
        throw last!!
    }

    class SignedOut : IllegalStateException("ACCOUNT_SIGNED_OUT")

    private fun ask(id: String, c: Client): Producer.Answer {
        val stamp = links.stamp(c.script)
        val body = JsonWriter.string(mapOf("context" to mapOf("client" to c.about + mapOf("hl" to "ar", "gl" to "SA", "timeZone" to "UTC", "utcOffsetMinutes" to 0)), "videoId" to id,
            "playbackContext" to mapOf("contentPlaybackContext" to mapOf("html5Preference" to "HTML5_PREF_WANTS", "signatureTimestamp" to stamp)), "contentCheckOk" to true, "racyCheckOk" to true))
        val b = Request.Builder().url("$HOME/youtubei/v1/player?prettyPrint=false").post(body.toRequestBody("application/json".toMediaType()))
            .header("User-Agent", c.agent).header("X-YouTube-Client-Name", "7").header("X-YouTube-Client-Version", VERSION5)
            .header("Origin", HOME).header("X-Origin", HOME).header("X-Goog-AuthUser", "0")
        synchronized(cookies) { b.header("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }).header("Authorization", proof(cookies, System.currentTimeMillis() / 1000)) }
        val r = NO_REDIRECT.newCall(b.build()).execute().use { x ->
            renewed(x.headers("Set-Cookie"))
            if (x.code == 401 || !signedIn) { step = "expired"; throw SignedOut() }
            check(x.isSuccessful) { "HTTP ${x.code}" }
            JsonParser.`object`().from(x.body.string())
        }
        val status = r.getObject("playabilityStatus")
        if (status.getString("status") != "OK") {
            val known = r.getObject("responseContext").getArray("serviceTrackingParams").filterIsInstance<JsonObject>().flatMap { it.getArray("params").filterIsInstance<JsonObject>() }.firstOrNull { it.getString("key") == "logged_in" }?.getString("value")
            // Refused as if nobody had signed in: the sign-in no longer counts.
            if (status.getString("status") == "LOGIN_REQUIRED" && known == "0") { step = "expired"; throw SignedOut() }
            throw IllegalStateException("ACCOUNT_REFUSED ${status.getString("status")}: ${status.getString("reason")}")
        }
        val s = r.getObject("streamingData"); val d = r.getObject("videoDetails")
        val live = d.getBoolean("isLive")
        val formats = open(s.getArray("adaptiveFormats").filterIsInstance<JsonObject>().filter { !it.has("drmFamilies") }, c)
        val hls = s.getString("hlsManifestUrl")?.let { u -> N_PATH.find(u)?.groupValues?.get(1)?.let { n -> u.replace("/n/$n", "/n/" + links.solve(c.script, listOf(n), emptyList()).getValue(n)) } ?: u }
        check(if (live) hls != null else formats.isNotEmpty()) { "ACCOUNT_NO_STREAMS" }
        return Producer.Answer(Producer.usable(formats), hls, r.getObject("captions").getObject("playerCaptionsTracklistRenderer").getArray("captionTracks").filterIsInstance<JsonObject>()
            .filter { it.has("baseUrl") }.map { Caption(it.getString("languageCode", "?"), it.getString("kind") == "asr", it.getString("baseUrl"), c.agent) },
            d.getString("title", ""), d.getString("lengthSeconds")?.toLongOrNull() ?: 0, live)
    }

    /** The formats with links that work. Those without any link are only for YouTube's own way of streaming. */
    private fun open(formats: List<JsonObject>, c: Client): List<JsonObject> {
        class Part(val f: JsonObject, val url: String, val s: String?, val name: String)
        val parts = formats.mapNotNull { f ->
            f.getString("url")?.let { return@mapNotNull Part(f, it, null, "") }
            val q = f.getString("signatureCipher")?.let { "http://x/?$it".toHttpUrlOrNull() } ?: return@mapNotNull null
            Part(f, q.queryParameter("url") ?: return@mapNotNull null, q.queryParameter("s") ?: return@mapNotNull null, q.queryParameter("sp") ?: "signature")
        }
        if (parts.isEmpty()) return emptyList()
        fun n(u: String) = u.toHttpUrlOrNull()?.queryParameter("n")
        val solved = links.solve(c.script, parts.mapNotNull { n(it.url) }.distinct(), parts.mapNotNull { it.s }.distinct())
        return parts.mapNotNull { p ->
            val u = p.url.toHttpUrlOrNull()?.newBuilder() ?: return@mapNotNull null
            n(p.url)?.let { u.setQueryParameter("n", solved.getValue(it)) }
            p.s?.let { u.setQueryParameter(p.name, solved.getValue(it)) }
            p.f.apply { put("url", u.build().toString()) }
        }
    }

    /** YouTube changes parts of a sign-in as it is used; the old ones stop counting. */
    private fun renewed(set: List<String>) {
        if (set.isEmpty()) return
        synchronized(cookies) {
            val before = HashMap(cookies)
            for (l in set) {
                val name = l.substringBefore('=').trim(); val value = l.substringAfter('=').substringBefore(';').trim()
                if (value.isEmpty() || value == "EXPIRED" || Regex("max-age=0(;|$)", RegexOption.IGNORE_CASE).containsMatchIn(l)) cookies.remove(name) else cookies[name] = value
            }
            if (before != cookies) runCatching { save() }
        }
    }

    companion object {
        private const val HOME = "https://www.youtube.com"
        private const val VERSION5 = "5.20260707"
        private val N_PATH = Regex("/n/([^/]+)")
        const val AGENT = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version"
        private const val SAMSUNG = "Mozilla/5.0 (SMART-TV; Linux; Tizen 2.4.0) AppleWebKit/538.1 (KHTML, like Gecko) Version/2.4.0 TV Safari/538.1"
        /** yt-dlp 2026.12.12's "tv_downgraded" and "tv_samsung": the first is what it uses with an account. They need raising when YouTube retires them. */
        private val CLIENTS = listOf(
            Client("player_ias_tcl.vflset/en_US/base.js", AGENT, mapOf("clientName" to "TVHTML5", "clientVersion" to VERSION5, "userAgent" to AGENT)),
            Client("tv-player-ias.vflset/tv-player-ias.js", SAMSUNG, mapOf("clientName" to "TVHTML5", "clientVersion" to VERSION5, "userAgent" to SAMSUNG, "deviceMake" to "Samsung", "deviceModel" to "UKS9800", "osName" to "Tizen", "osVersion" to "2.4.0")))
        /** The sign-in never follows YouTube to another address. */
        private val NO_REDIRECT by lazy { Http.api.newBuilder().followRedirects(false).build() }
        private val START = listOf("https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26app%3Ddesktop%26next%3D%252F")
        /** For the tests' browser. */
        private val EXTRA = System.getenv("WETUBE_BROWSER_ARGS")?.split(' ').orEmpty()

        private val IDS = listOf("SAPISID" to "SAPISIDHASH", "__Secure-1PAPISID" to "SAPISID1PHASH", "__Secure-3PAPISID" to "SAPISID3PHASH")
        fun usable(c: Map<String, String>) = "LOGIN_INFO" in c && IDS.any { it.first in c }

        /** Shows YouTube that whoever asks holds the sign-in, as its own pages do. */
        fun proof(c: Map<String, String>, now: Long) = IDS.mapNotNull { (name, scheme) ->
            val id = c[name] ?: (if (name == "SAPISID") c["__Secure-3PAPISID"] else null) ?: return@mapNotNull null
            scheme + " " + now + "_" + MessageDigest.getInstance("SHA-1").digest("$now $id $HOME".toByteArray()).joinToString("") { "%02x".format(it) }
        }.joinToString(" ")

        /** Edge comes with Windows; Chrome does as well. */
        fun findBrowser(): File? = System.getenv("WETUBE_BROWSER")?.let(::File) ?: if (!WINDOWS) null else listOf("ProgramFiles(x86)", "ProgramFiles", "LOCALAPPDATA").mapNotNull(System::getenv)
            .flatMap { listOf(File(it, "Microsoft/Edge/Application/msedge.exe"), File(it, "Google/Chrome/Application/chrome.exe")) }.sortedBy { "chrome" in it.name }.firstOrNull { it.exists() }
    }
}
