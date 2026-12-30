package com.wetube.tv

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.wetube.app.data.YouTubeRepo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Serves the TV page, the computer's setup page and the video to devices on the home network. */
class Server(ports: List<Int>, private val media: Media, private val api: Api, private val opening: Opening, private val remote: TvRemote, private val app: TvApp, private val addresses: () -> List<String>, private val log: (String) -> Unit,
    private val pictures: Pictures? = null, private val startup: Startup? = null, private val used: () -> Unit = {}, private val account: Account? = null) {
    /** What the TV should play: changes when a link or search words are sent from the computer. */
    private class Selection(val number: Int, val url: String, val search: String)

    @Volatile private var selection = Selection(0, "", "")
    private val buttons = Buttons()
    @Volatile private var tvReport = ""
    /** Devices other than this computer that reached the program, by address: shows whether the TV gets here at all. */
    private val devices = ConcurrentHashMap<String, String>()
    private val threads = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }

    /** One listener for each port that is free; fails only when none is. */
    private val listeners: List<HttpServer>
    val port: Int get() = listeners.first().address.port

    init {
        val tries = ports.map { p -> runCatching { HttpServer.create(InetSocketAddress(p), 0) } }
        listeners = tries.mapNotNull { it.getOrNull() }
        if (listeners.isEmpty()) tries.first().getOrThrow()
        listeners.forEach(::serve)
    }

    private fun serve(http: HttpServer) {
        http.executor = threads
        http.createContext("/") { x ->
            try {
                seen(x)
                if (!allowed(x.remoteAddress.address, x.requestHeaders.getFirst("Host"))) x.text(403, "forbidden")
                // A web site open in some browser at home must not change the lists.
                else if (!sameSite(x.requestHeaders.getFirst("Origin"), x.requestHeaders.getFirst("Host"))) x.text(403, "forbidden")
                else route(x)
            } catch (e: IOException) {
                // The TV closes a request when it seeks or changes quality: nothing to report.
                if (x.responseCode == -1) runCatching { x.text(502, e.message ?: "network error") }
            } catch (e: Exception) {
                log("error ${x.requestURI.path}: $e")
                if (x.responseCode == -1) runCatching { x.text(500, e.message ?: e.toString()) }
            } finally { x.close() }
        }
    }

    fun start() = listeners.forEach { it.start() }
    fun stop() = listeners.forEach { it.stop(0) }

    private fun seen(x: HttpExchange) {
        val from = x.remoteAddress.address
        if (from.isLoopbackAddress || devices.containsKey(from.hostAddress) || devices.size >= 50) return
        val agent = x.requestHeaders.getFirst("User-Agent").orEmpty().take(300)
        devices[from.hostAddress] = if (Regex("Web0S|webOS|SMART-TV|SmartTV", RegexOption.IGNORE_CASE).containsMatchIn(agent)) "tv" else "other"
        log("device ${from.hostAddress} · $agent")
    }

    /** Addresses to type on the TV, the shortest first: port 80 needs no number. */
    private fun links(): List<String> = addresses().flatMap { a ->
        listeners.map { it.address.port }.sorted().map { if (it == 80) a else "$a:$it" }
    }

    private fun route(x: HttpExchange) {
        val path = x.requestURI.path
        val post = x.requestMethod == "POST"
        if (!post && x.requestMethod != "GET") { x.text(405, "method not allowed"); return }
        if (USE.any(path::startsWith)) used()
        when {
            path == "/pic" -> x.query().let { q -> pictures?.get(q["u"].orEmpty(), q["w"]?.toIntOrNull() ?: 576) }.let { p ->
                if (p == null) x.text(404, "no picture") else { x.responseHeaders["Cache-Control"] = "public, max-age=604800"; x.send(200, p.first, p.second) }
            }
            // Only from the computer itself.
            // Which folder the TV may see is decided on the computer alone.
            post && path == "/api/movies-folder" -> if (!x.remoteAddress.address.isLoopbackAddress) x.text(403, "forbidden") else if (api.movies?.choose(x.body()) == true) x.text(200, "ok") else x.text(400, "no such folder")
            // Signing in and out is for whoever sits at the computer.
            post && path == "/api/account" -> if (!x.remoteAddress.address.isLoopbackAddress || account == null) x.text(403, "forbidden") else when (x.body().trim()) {
                "in" -> if (account.signIn()) x.text(200, "ok") else x.text(400, "no browser")
                "out" -> { account.signOut(); x.text(200, "ok") }
                else -> x.text(400, "in or out")
            }
            post && path == "/api/autostart" -> if (!x.remoteAddress.address.isLoopbackAddress) x.text(403, "forbidden") else { startup?.set(x.body().trim() == "on"); x.text(200, "ok") }
            post && path == "/api/select" -> {
                val text = x.body().trim()
                val url = Media.videoId(text)?.let { "https://www.youtube.com/watch?v=$it" }?.takeIf { "youtu" in text } ?: YouTubeRepo.normalizeVideoUrl(text)
                if (text.isEmpty() || (url == null && Regex("https?://\\S+").matches(text))) x.text(400, "bad link")
                else { selection = Selection(selection.number + 1, url.orEmpty(), if (url == null) text.take(200) else ""); x.json(JSONObject().put("ok", true)) }
            }
            post && path == "/api/report" -> { tvReport = x.body(); log("tv: $tvReport"); x.text(200, "ok") }
            // The opening waits for a press of OK: press it on the TV that asks, and on no other device.
            path == "/api/ok" -> {
                if (post) remote.press(x.remoteAddress.address)
                x.json(JSONObject().put("step", remote.step(x.remoteAddress.address).name.lowercase()))
            }
            // The TV's page moves its own TV's pointer, and no other device's.
            post && path == "/api/pointer" -> JSONObject(x.body()).let { o ->
                x.json(JSONObject().put("ok", remote.point(x.remoteAddress.address, o.optInt("dx").coerceIn(-50, 50), o.optInt("dy").coerceIn(-50, 50), o.optInt("times"), o.optBoolean("click"))))
            }
            // A phone used as the remote, and the TV page waiting for its presses.
            path == "/api/button" -> if (post) x.json(JSONObject().put("heard", buttons.press(x.body().trim())))
                else buttons.take(x.query()["after"]?.toLongOrNull() ?: -1).let { (n, l) -> x.json(JSONObject().put("number", n).put("presses", JSONArray(l))) }
            post && path == "/api/app" -> JSONObject(x.body()).let { o -> app.install(o.getString("tv"), o.getString("passphrase")); x.json(app.state()) }
            post && path == "/api/ok-again" -> { remote.askAgain(); x.text(200, "ok") }
            post && path == "/api/opening" -> {
                val data = x.requestBody.readNBytes(Opening.MAX + 1)
                if (data.size > Opening.MAX) x.text(413, "too big")
                else if (data.isEmpty()) { opening.remove(); x.text(200, "ok") }
                else if (opening.save(x.query()["name"].orEmpty(), data)) x.text(200, "ok") else x.text(400, "not a sound file")
            }
            path == "/api/state" -> x.json(JSONObject().put("number", selection.number).put("url", selection.url).put("search", selection.search)
                .put("version", VERSION).put("videos", api.mine?.folder?.path ?: "").put("moviesFolder", api.movies?.folder() ?: "").put("movies", JSONArray(api.movies?.roots().orEmpty().map { it.path })).put("opening", opening.address()).put("openingPicked", opening.picked()).put("okRefused", remote.anyRefused()).put("app", app.state()).put("report", tvReport).put("account", account?.state() ?: JSONObject.NULL).put("autostart", startup?.state() ?: JSONObject.NULL).put("addresses", JSONArray(links()))
                .put("devices", JSONArray(devices.map { (ip, kind) -> JSONObject().put("ip", ip).put("tv", kind == "tv") })))
            path.startsWith("/api/") -> {
                val o = try { api.answer(path.removePrefix("/api/"), x.query()) { JSONObject(x.body()) } } catch (e: Exception) {
                    log("$path: ${e.javaClass.simpleName}: ${e.message}")
                    return x.text(502, e.message ?: e.javaClass.simpleName)
                }
                if (o == null) x.text(404, "not found") else x.json(o)
            }
            post -> x.text(404, "not found")
            path.startsWith("/hls/") -> media.hls(path.substringAfterLast('/').substringBefore('.')).let { m ->
                if (m == null) x.text(404, "unknown playlist") else x.send(200, "application/vnd.apple.mpegurl", m.toByteArray())
            }
            path.startsWith("/mpd/") -> {
                val mpd = media.resolve(checkNotNull(Media.videoId(path.substringAfterLast('/'))) { "bad video" }).mpd
                if (mpd == null) x.text(404, "no manifest") else x.send(200, "application/dash+xml", mpd.toByteArray())
            }
            path.startsWith("/media/") -> stream(x, path.substringAfterLast('/').substringBefore('.'))
            path.startsWith("/poster/") -> api.movies?.poster(path.removePrefix("/poster/")).let { p ->
                if (p == null) x.text(404, "no poster") else { x.responseHeaders["Cache-Control"] = "public, max-age=604800"; x.send(200, Pictures.type(p), p) }
            }
            path.startsWith("/file/") -> file(x, api.own(Mine.url(path)))
            path == "/opening-sound" -> opening.read().let { if (it == null) x.text(404, "no sound") else x.part(it.first, it.second) }
            path == "/" -> { remote.prepare(x.remoteAddress.address); x.resource("tv.html") }
            path == "/remote" -> x.resource("remote.html")
            path == "/setup" -> x.resource("setup.html")
            else -> x.resource(path.removePrefix("/"))
        }
    }

    private fun stream(x: HttpExchange, key: String) {
        val range = x.requestHeaders.getFirst("Range")
        val r = media.open(key, range) ?: return x.text(404, "unknown stream")
        r.use {
            if (!r.isSuccessful) { log("stream: HTTP ${r.code}"); return x.text(502, "stream HTTP ${r.code}") }
            val length = r.body.contentLength()
            x.responseHeaders["Content-Type"] = r.header("Content-Type") ?: "video/mp4"
            x.responseHeaders["Accept-Ranges"] = "bytes"
            r.header("Content-Range")?.let { cr ->
                val total = media.size(key)
                x.responseHeaders["Content-Range"] = if (cr.endsWith("/*") && total != null) cr.dropLast(1) + total else cr
            }
            x.sendResponseHeaders(if (range == null) 200 else r.code, if (length > 0) length else 0)
            r.body.byteStream().copyTo(x.responseBody, 64 * 1024)
        }
    }

    /** One of the viewer's own videos, whole or from the place asked for. */
    private fun file(x: HttpExchange, f: File?) {
        if (f == null) return x.text(404, "no such file")
        RandomAccessFile(f, "r").use { r ->
            val size = r.length(); val range = x.requestHeaders.getFirst("Range")?.let { Regex("bytes=(\\d*)-(\\d*)").matchEntire(it) }?.takeIf { it.groupValues[1] + it.groupValues[2] != "" }
            val a = range?.groupValues?.get(1) ?: "0"; val b = range?.groupValues?.get(2).orEmpty()
            // "bytes=-500" is the last 500.
            val from = a.toLongOrNull() ?: maxOf(0, size - b.toLong()); val to = minOf(if (a.isEmpty()) size - 1 else b.toLongOrNull() ?: Long.MAX_VALUE, size - 1)
            x.responseHeaders["Accept-Ranges"] = "bytes"
            if (from > to) { x.responseHeaders["Content-Range"] = "bytes */$size"; return x.text(416, "bad range") }
            x.responseHeaders["Content-Type"] = Mine.type(f)
            if (range != null) x.responseHeaders["Content-Range"] = "bytes $from-$to/$size"
            x.sendResponseHeaders(if (range == null) 200 else 206, to - from + 1)
            r.seek(from)
            val piece = ByteArray(256 * 1024); var left = to - from + 1
            while (left > 0) { val n = r.read(piece, 0, minOf(left, piece.size.toLong()).toInt()); if (n < 0) break; x.responseBody.write(piece, 0, n); left -= n }
        }
    }

    /** Built-in files. */
    private fun HttpExchange.resource(name: String) {
        val data = if (!Regex("[a-z0-9-]+\\.[a-z0-9]+").matches(name)) null
            else Server::class.java.getResourceAsStream("/web/$name")?.use { it.readBytes() }
        if (data == null) return text(404, "not found")
        val type = when (name.substringAfterLast('.')) {
            "html" -> "text/html; charset=utf-8"; "js" -> "text/javascript; charset=utf-8"; "css" -> "text/css; charset=utf-8"
            "mpd" -> "application/dash+xml"; "mp4" -> "video/mp4"; "ttf" -> "font/ttf"; "woff2" -> "font/woff2"; "png" -> "image/png"
            "mp3" -> "audio/mpeg"; else -> "application/octet-stream"
        }
        // Pages name their files with the version, so the TV can keep those, and what it compiled from them, until the next one.
        if (type.startsWith("text/html")) return part(type, FILES.replace(data.toString(Charsets.UTF_8), "$1?v=$VERSION\"").replace("data-pics=\"\"", "data-pics=\"${second(this)}\"").toByteArray())
        if (requestURI.rawQuery == "v=$VERSION" || name.endsWith(".ttf") || name.endsWith(".woff2") || name == "glow.png") responseHeaders["Cache-Control"] = "public, max-age=2592000"
        part(type, data)
    }

    /** The other port: a browser opens few connections to one, and pictures must not keep the video waiting. */
    private fun second(x: HttpExchange) = listeners.map { it.address.port }.firstOrNull { it != x.localAddress.port } ?: ""

    /** Sends all of [data], or the piece asked for: players ask for sound in pieces. */
    private fun HttpExchange.part(type: String, data: ByteArray) {
        responseHeaders["Accept-Ranges"] = "bytes"
        val m = requestHeaders.getFirst("Range")?.let { Regex("bytes=(\\d+)-(\\d*)").matchEntire(it) }
        if (m == null) return send(200, type, data)
        val from = m.groupValues[1].toInt()
        val to = minOf(m.groupValues[2].toIntOrNull() ?: Int.MAX_VALUE, data.size - 1)
        if (from > to) return text(416, "bad range")
        responseHeaders["Content-Range"] = "bytes $from-$to/${data.size}"
        send(206, type, data.copyOfRange(from, to + 1))
    }

    private fun HttpExchange.body() = requestBody.readNBytes(256 * 1024).toString(Charsets.UTF_8)
    private fun HttpExchange.text(code: Int, s: String) = send(code, "text/plain; charset=utf-8", s.toByteArray())
    private fun HttpExchange.json(o: JSONObject) = send(200, "application/json; charset=utf-8", o.toString().toByteArray())
    private fun HttpExchange.query() = requestURI.rawQuery.orEmpty().split('&').filter { '=' in it }
        .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8) }
    private fun HttpExchange.send(code: Int, type: String, data: ByteArray) {
        responseHeaders["Content-Type"] = type
        if (!responseHeaders.containsKey("Cache-Control")) responseHeaders["Cache-Control"] = "no-store"
        sendResponseHeaders(code, if (data.isEmpty()) -1 else data.size.toLong())
        responseBody.write(data)
    }

    companion object {
        /** What someone watching asks for; the pages also ask for small things by themselves. */
        private val USE = listOf("/media/", "/file/", "/hls/", "/mpd/", "/api/play", "/api/search")
        private val FILES = Regex("((?:src|href)=\"/[a-z0-9-]+\\.(?:js|css|png))\"")
        fun sameSite(origin: String?, host: String?) = origin == null || origin.substringAfter("://") == host

        /** Only the home network, and only by address: a web site can't reach this through a name of its own. */
        fun allowed(from: InetAddress, host: String?): Boolean {
            val name = host.orEmpty().substringBeforeLast(':')
            return (from.isLoopbackAddress || from.isSiteLocalAddress || from.isLinkLocalAddress) &&
                (name == "localhost" || Regex("\\d{1,3}(\\.\\d{1,3}){3}").matches(name))
        }
    }
}

