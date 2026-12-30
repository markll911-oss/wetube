import com.wetube.app.data.YouTubeRepo
import com.wetube.app.net.Asked
import com.wetube.app.net.Http
import com.wetube.tv.Account
import com.wetube.tv.Links
import com.wetube.tv.Media
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.test.*

class AccountTest {
    private val folder = java.nio.file.Files.createTempDirectory("account").toFile()
    private val asked = java.util.concurrent.CopyOnWriteArrayList<okhttp3.Request>()
    private val said = java.util.concurrent.CopyOnWriteArrayList<String>()
    private var answer = { r: okhttp3.Request -> ok() }
    private var set: String? = null
    private val links = object : Links {
        override fun stamp(variant: String) = if ("tcl" in variant) 20802001 else 20802
        override fun solve(variant: String, n: Collection<String>, s: Collection<String>) = (n.map { it to "N$it" } + s.map { it to it.reversed() }).toMap()
    }

    private fun format(itag: Int, mime: String, more: JSONObject) = more.put("itag", itag).put("mimeType", mime).put("bitrate", 620000).put("width", 1280).put("height", 720).put("fps", 25).put("audioSampleRate", "44100").put("audioChannels", 2)
        .put("initRange", JSONObject().put("start", "0").put("end", "792")).put("indexRange", JSONObject().put("start", "793").put("end", "892"))
    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
    private fun ok() = JSONObject().put("playabilityStatus", JSONObject().put("status", "OK")).put("videoDetails", JSONObject().put("title", "حلقة").put("lengthSeconds", "70"))
        .put("streamingData", JSONObject().put("adaptiveFormats", JSONArray()
            .put(format(136, "video/mp4; codecs=\"avc1.4d401f\"", JSONObject().put("signatureCipher", "s=${enc("ab=c")}&sp=sig&url=${enc("http://127.0.0.1:1/videoplayback?c=TVHTML5&n=xyz&itag=136&clen=9")}")))
            .put(format(140, "audio/mp4; codecs=\"mp4a.40.2\"", JSONObject().put("url", "http://127.0.0.1:1/videoplayback?c=TVHTML5&n=xyz&itag=140&clen=9")))
            .put(format(137, "video/mp4; codecs=\"avc1.4d401f\"", JSONObject()))))
    private fun refused(reason: String, known: String) = JSONObject().put("playabilityStatus", JSONObject().put("status", "LOGIN_REQUIRED").put("reason", reason))
        .put("responseContext", JSONObject().put("serviceTrackingParams", JSONArray().put(JSONObject().put("params", JSONArray().put(JSONObject().put("key", "logged_in").put("value", known))))))

    init {
        File(folder, "signed-in.json").writeText("""{"LOGIN_INFO":"secretA","SAPISID":"secretB","__Secure-3PAPISID":"secretC"}""")
        Http.interceptors.clear()
        Http.interceptors += okhttp3.Interceptor { c ->
            if (c.request().url.host != "www.youtube.com") throw java.io.IOException("out of reach")
            asked += c.request()
            val o = answer(c.request())
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").apply { set?.let { header("Set-Cookie", it) } }.body(o.toString().toResponseBody(null)).build()
        }
        YouTubeRepo.noteWorks(); Asked.forget()
    }
    @AfterTest fun rest() { Http.interceptors.clear(); YouTubeRepo.noteWorks(); Asked.forget(); folder.deleteRecursively() }
    private fun account() = Account(folder, { said += it }, links, null)

    @Test fun linksOfAnAccountAreMadeToWork() {
        val a = account().ask("aqz-KE-bpKQ")
        // The one without a link is left out.
        assertEquals(listOf(136, 140), a.formats.map { it.getInt("itag") })
        val u = a.formats[0].getString("url"); assertContains(u, "n=Nxyz"); assertContains(u, "sig=c%3Dba"); assertContains(a.formats[1].getString("url"), "n=Nxyz")
        val r = asked.single(); assertContains(r.header("Cookie")!!, "LOGIN_INFO=secretA"); assertTrue(r.header("Authorization")!!.startsWith("SAPISIDHASH "))
        assertContains(Buffer().also { r.body!!.writeTo(it) }.readUtf8(), "\"signatureTimestamp\":20802001")
        // The known form: SHA-1 of the time, the id and the site.
        assertEquals("SAPISIDHASH 1_" + java.security.MessageDigest.getInstance("SHA-1").digest("1 x https://www.youtube.com".toByteArray()).joinToString("") { "%02x".format(it) }, Account.proof(mapOf("SAPISID" to "x"), 1))
    }

    @Test fun theAccountIsAskedOnlyDuringARefusal() {
        var plain = 0; var refuse = false; var loads = 0
        val m = Media({ loads++; error("LOGIN_REQUIRED: not a bot") }, { plain++; if (refuse) error("LOGIN_REQUIRED: not a bot") else FakeYouTube().producer(10) }, { said += it }, account = account())
        assertNotNull(m.resolve("aqz-KE-bp01").mpd); assertEquals(1, plain); assertEquals(0, asked.size)
        refuse = true
        assertNotNull(m.resolve("aqz-KE-bp02").mpd); assertEquals(2, plain); assertEquals(1, asked.size); assertTrue(YouTubeRepo.youTubeResting); assertEquals(0, loads)
        // While it lasts the refused way is left alone, also when the TV asks again; videos merely rested on cost the account nothing.
        m.resolve("aqz-KE-bp03"); m.resolve("aqz-KE-bp03", again = true); assertEquals(2, plain); assertEquals(3, asked.size); assertEquals(0, loads)
        m.warm("aqz-KE-bp04", sure = false); Thread.sleep(200); assertEquals(3, asked.size)
        m.warm("aqz-KE-bp05"); Thread.sleep(400); assertEquals(4, asked.size)
        assertTrue(said.none { "secret" in it })
    }

    @Test fun aSignInThatEndedIsSaidOnce() {
        answer = { refused("not a bot", "0") }
        val a = account(); YouTubeRepo.noteError(IllegalStateException("not a bot"))
        val m = Media({ error("not asked") }, { error("not asked") }, account = a)
        assertContains(assertFails { m.resolve("aqz-KE-bpKQ") }.message!!, "ACCOUNT_SIGNED_OUT"); assertEquals("expired", a.step); assertEquals(1, asked.size)
        assertContains(assertFails { m.resolve("aqz-KE-bpKQ") }.message!!, "ACCOUNT_SIGNED_OUT"); assertEquals(1, asked.size)
        // Refused although YouTube knows who asks: both ways are tried, and the sign-in stays.
        answer = { refused("Private video", "1") }; asked.clear()
        val b = account(); assertContains(assertFails { b.ask("aqz-KE-bpKQ") }.message!!, "ACCOUNT_REFUSED"); assertEquals(2, asked.size); assertTrue(b.ready)
        answer = { ok().apply { getJSONObject("streamingData").put("adaptiveFormats", JSONArray().put(format(137, "video/mp4", JSONObject()))) } }
        assertContains(assertFails { b.ask("aqz-KE-bpKQ") }.message!!, "ACCOUNT_NO_STREAMS")
    }

    @Test fun theSignInIsRenewedKeptAndDeleted() {
        set = "SIDCC=new1; Domain=.youtube.com; Path=/; Secure"
        val a = account(); a.ask("aqz-KE-bpKQ")
        assertEquals("new1", JSONObject(File(folder, "signed-in.json").readText()).getString("SIDCC"))
        set = "LOGIN_INFO=EXPIRED; Max-Age=0"
        assertFails { a.ask("aqz-KE-bpKQ") }; assertEquals("expired", a.step)
        a.signOut(); assertFalse(File(folder, "signed-in.json").exists()); assertFalse(a.signedIn); assertNull(a.state())
    }
}
