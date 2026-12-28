package com.wetube.tv

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * Presses OK on the TV over the home network, as the phone remotes for webOS do. The TV's browser holds sound back
 * until a button is pressed, so this lets the opening sound start by itself. The TV asks its viewer once for permission.
 * It also moves the TV's pointer to the microphone key of the TV's keyboard, which a page cannot press.
 */
class TvRemote(private val file: File, private val log: (String) -> Unit, private val doors: (InetAddress) -> List<String> = ::usualDoors) {
    enum class Step { NONE, CONNECTING, ASKING, PRESSED, REFUSED, FAILED }

    private val steps = ConcurrentHashMap<String, Step>()
    private val saved = runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())
    private val keys = saved.optJSONObject("keys") ?: JSONObject().also { saved.put("keys", it) }
    private val refused = saved.optJSONObject("refused") ?: JSONObject().also { saved.put("refused", it) }

    fun step(tv: InetAddress): Step = steps[tv.hostAddress] ?: Step.NONE

    fun anyRefused(): Boolean = synchronized(saved) { !refused.isEmpty }

    /** The viewer wants to be asked again. */
    fun askAgain() = synchronized(saved) { refused.clear(); save() }

    /** The connection made while the page was still loading, by TV. */
    private val ready = ConcurrentHashMap<String, CompletableFuture<Ready>>()

    /** Connects to a TV that already said yes, so the press comes at once. */
    fun prepare(tv: InetAddress) {
        val name = tv.hostAddress
        if (synchronized(saved) { !keys.has(name) || refused.has(name) }) return
        val f = CompletableFuture<Ready>()
        if (ready.putIfAbsent(name, f) != null) return
        Thread {
            try { f.complete(connect(tv)) } catch (e: Exception) { f.completeExceptionally(e) }
            Thread.sleep(20_000)
            // Not used: the page needed no press.
            if (ready.remove(name, f)) runCatching { f.get().close() }
        }.apply { isDaemon = true }.start()
    }

    /** Presses OK on [tv] in the background; [step] tells how far it is. */
    fun press(tv: InetAddress) {
        val name = tv.hostAddress
        var mine = false
        steps.compute(name) { _, now -> if (now == Step.CONNECTING || now == Step.ASKING) now else { mine = true; Step.CONNECTING } }
        if (!mine) return
        Thread {
            steps[name] = try { run(tv) } catch (e: Exception) { log("remote $name: $e"); Step.FAILED }
            log("remote $name: ${steps[name]}")
        }.apply { isDaemon = true }.start()
    }

    private fun run(tv: InetAddress): Step {
        val name = tv.hostAddress
        if (synchronized(saved) { refused.has(name) }) return Step.REFUSED
        ready.remove(name)?.let { f -> runCatching { f.get().use { it.ok() } }.onSuccess { return Step.PRESSED } }
        return try { connect(tv).use { it.ok() }; Step.PRESSED } catch (e: Refused) { Step.REFUSED }
    }

    /** The connection the pointer moves through, kept while it is in use. */
    private class Hand(val line: Ready) { @Volatile var usedAt = System.currentTimeMillis() }
    private val hands = ConcurrentHashMap<String, Hand>()

    /**
     * Blocking. Moves [tv]'s pointer by ([dx], [dy]) as often as [times] says, then clicks when asked to.
     * False when the TV has not allowed this computer: it is not asked here, as the question would cover the keyboard.
     */
    fun point(tv: InetAddress, dx: Int, dy: Int, times: Int, click: Boolean): Boolean {
        val name = tv.hostAddress
        if (synchronized(saved) { !keys.has(name) || refused.has(name) }) return false
        return synchronized(pointing.computeIfAbsent(name) { Any() }) {
            for (again in listOf(true, false)) try {
                val hand = hands[name] ?: Hand(connect(tv)).also { hands[name] = it; letGo(name, it) }
                hand.usedAt = System.currentTimeMillis()
                // Small even steps: the TV speeds a pointer up when it jumps.
                repeat(times.coerceIn(0, 400)) { hand.line.buttons.send("type:move\ndx:$dx\ndy:$dy\ndown:0\n\n"); Thread.sleep(6) }
                if (click) { Thread.sleep(150); hand.line.buttons.send("type:click\n\n") }
                return@synchronized true
            } catch (e: Exception) {
                hands.remove(name)?.line?.close(); log("pointer $name: $e")
                if (!again || e is Refused) return@synchronized false
            }
            false
        }
    }
    private val pointing = ConcurrentHashMap<String, Any>()

    private fun letGo(name: String, hand: Hand) = Thread {
        while (System.currentTimeMillis() - hand.usedAt < 20_000) Thread.sleep(2_000)
        hands.remove(name, hand); hand.line.close()
    }.apply { isDaemon = true }.start()

    private class Refused : Exception("refused on the TV")

    /** The TV's line for commands, and the one for buttons it gave out. */
    private class Ready(val main: Line, val buttons: Line) : AutoCloseable {
        fun ok() { buttons.send("type:button\nname:ENTER\n\n"); buttons.finish() }
        override fun close() { buttons.close(); main.close() }
    }

    private fun connect(tv: InetAddress): Ready {
        var why: Exception? = null
        for (door in doors(tv)) {
            val line = try { Line(door) } catch (e: Exception) { why = e; continue }
            try { return Ready(line, line.buttons(tv.hostAddress)) } catch (e: Exception) { line.close(); throw e }
        }
        throw why ?: IllegalStateException("not a TV")
    }

    private fun Line.buttons(name: String): Line {
        val key = synchronized(saved) { keys.optString(name).ifEmpty { keys.keys().asSequence().firstOrNull()?.let(keys::getString).orEmpty() } }
        send(JSONObject().put("type", "register").put("id", "register").put("payload", registration(key)).toString())
        var asked = false
        while (true) {
            // The TV takes its question away after two minutes.
            val m = receive(if (asked) 130 else 10)
            val body = m.optJSONObject("payload") ?: JSONObject()
            when (m.optString("type")) {
                "response" -> if (body.optString("pairingType") == "PROMPT") { asked = true; steps[name] = Step.ASKING }
                "registered" -> {
                    synchronized(saved) { keys.put(name, body.getString("client-key")); save() }
                    break
                }
                "error" -> {
                    log("remote $name: ${m.optString("error")}")
                    check(asked) { m.optString("error") }
                    synchronized(saved) { refused.put(name, true); save() }
                    throw Refused()
                }
            }
        }
        // The question has to leave the screen first, or it would take the press.
        if (asked) Thread.sleep(1000)
        send(JSONObject().put("type", "request").put("id", "input").put("uri", "ssap://com.webos.service.networkinput/getPointerInputSocket").toString())
        var answer = receive(10)
        while (answer.optString("id") != "input") answer = receive(10)
        val path = answer.optJSONObject("payload")?.optString("socketPath").orEmpty()
        check(path.isNotEmpty()) { "no input: ${answer.optString("error")}" }
        return Line(sameHost(path, address))
    }

    private fun save() { file.absoluteFile.parentFile.mkdirs(); file.writeText(saved.toString()) }

    /** One open connection to the TV. */
    private class Line(val address: String) : AutoCloseable {
        private val inbox = LinkedBlockingQueue<Any>()
        private val socket = client.newWebSocket(Request.Builder().url(address).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { inbox += OPEN }
            override fun onMessage(webSocket: WebSocket, text: String) { inbox += runCatching { JSONObject(text) }.getOrNull() ?: return }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); inbox += IllegalStateException("closed $code $reason") }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { inbox += t }
        })

        init { try { check(next(5) == OPEN) } catch (e: Exception) { socket.cancel(); throw e } }

        fun send(text: String) = check(socket.send(text)) { "connection lost" }
        fun receive(seconds: Long): JSONObject = next(seconds) as JSONObject

        /** Waits until what was sent has left and the TV agreed to close. */
        fun finish() { socket.close(1000, null); inbox.poll(2, TimeUnit.SECONDS) }
        override fun close() { socket.close(1000, null) }

        private fun next(seconds: Long): Any = when (val m = inbox.poll(seconds, TimeUnit.SECONDS)) {
            null -> error("the TV did not answer")
            is Throwable -> throw IllegalStateException(m.message ?: m.toString(), m)
            else -> m
        }
    }

    companion object {
        private val OPEN = Any()

        /** Newer TVs listen on the first, older ones on the second. */
        private fun usualDoors(tv: InetAddress): List<String> =
            if (tv.isLoopbackAddress || !tv.isSiteLocalAddress) emptyList() else listOf("wss://${tv.hostAddress}:3001/", "ws://${tv.hostAddress}:3000/")

        /** [path] on the TV already connected to, whatever host it names. */
        private fun sameHost(path: String, address: String): String {
            fun web(s: String) = s.replaceFirst("ws", "http").toHttpUrl()
            return web(path).newBuilder().host(web(address).host).build().toString().replaceFirst("http", "ws")
        }

        private fun registration(key: String) = JSONObject().put("forcePairing", false).put("pairingType", "PROMPT").apply { if (key.isNotEmpty()) put("client-key", key) }
            .put("manifest", JSONObject().put("manifestVersion", 1).put("appVersion", "1.0").put("permissions", JSONArray(listOf("CONTROL_INPUT_JOYSTICK", "CONTROL_MOUSE_AND_KEYBOARD", "CONTROL_INPUT_TEXT"))))

        /** TVs sign their own certificate, so it cannot be checked. Used for the TV at home only, and only a press of OK and the pointer's moves are sent. */
        private val client: OkHttpClient by lazy {
            val any = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) = Unit
                override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) = Unit
                override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            }
            val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(any), SecureRandom()) }
            OkHttpClient.Builder().connectTimeout(2, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS)
                .sslSocketFactory(tls.socketFactory, any).hostnameVerifier { _, _ -> true }.build()
        }
    }
}
