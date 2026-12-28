import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicInteger

/** Answers like a webOS TV's network remote, with a certificate of its own. */
class FakeTv(private val thinks: Long = 100) : AutoCloseable {
    @Volatile var allow = true
    val questions = AtomicInteger()
    val input = LinkedBlockingQueue<String>()
    private val web = MockWebServer()
    val address: String

    init {
        val own = HeldCertificate.Builder().commonName("LGE TV").build()
        web.useHttps(HandshakeCertificates.Builder().heldCertificate(own).build().sslSocketFactory())
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse.Builder().webSocketUpgrade(if (request.url.encodedPath == "/") main else pointer).build()
        }
        web.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
        address = "wss://127.0.0.1:${web.port}/"
    }

    private val main: WebSocketListener get() = object : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            val m = JSONObject(text); val id = m.getString("id")
            fun say(type: String, payload: JSONObject) = webSocket.send(JSONObject().put("type", type).put("id", id).put("payload", payload).toString())
            when {
                m.getString("type") == "register" && m.getJSONObject("payload").optString("client-key") == "k1" -> say("registered", JSONObject().put("client-key", "k1"))
                m.getString("type") == "register" -> {
                    questions.incrementAndGet(); say("response", JSONObject().put("pairingType", "PROMPT").put("returnValue", true))
                    Thread.sleep(thinks)
                    if (allow) say("registered", JSONObject().put("client-key", "k1"))
                    else webSocket.send("""{"type":"error","id":"$id","error":"403 User denied access","payload":{}}""")
                }
                // Names a host this computer cannot reach.
                else -> say("response", JSONObject().put("returnValue", true).put("socketPath", "wss://tv.invalid:${web.port}/resources/abc/netinput.pointer.sock"))
            }
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
    }

    private val pointer: WebSocketListener get() = object : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) { input += text }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
    }

    override fun close() = web.close()
}
