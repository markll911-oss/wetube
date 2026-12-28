import com.wetube.app.net.Http
import com.wetube.tv.Awake
import com.wetube.tv.Pictures
import com.wetube.tv.Startup
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.*

class ComputerTest {
    private val folder = Files.createTempDirectory("computer").toFile()
    private var asked = 0
    private fun site(code: Int, data: ByteArray) { Http.interceptors.clear(); Http.interceptors += okhttp3.Interceptor { c -> asked++; Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(code).message("x").body(data.toResponseBody(null)).build() } }
    private fun photo(w: Int, h: Int) = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).also { i -> for (x in 0 until w) for (y in 0 until h) i.setRGB(x, y, (x * 7 xor y * 13) * 4099) }.let { i -> ByteArrayOutputStream().also { ImageIO.write(i, "jpg", it) }.toByteArray() }
    @AfterTest fun end() { Http.interceptors.clear(); folder.deleteRecursively() }

    @Test fun picturesAreMadeSmallOnceAndKept() {
        val big = photo(1280, 720); site(200, big)
        val p = Pictures(folder); val url = "https://i.ytimg.com/vi/abc/hq720.jpg?sqp=1&rs=2"
        val (type, data) = p.get(url, 576)!!
        val i = ImageIO.read(data.inputStream())
        assertEquals("image/jpeg", type); assertEquals(576, i.width); assertEquals(324, i.height); assertTrue(data.size < big.size)
        assertContentEquals(data, Pictures(folder).get(url, 576)!!.second); assertEquals(1, asked)
        assertEquals(384, ImageIO.read(p.get(url, 384)!!.second.inputStream()).width)
        // Small already, or WebP: as it came.
        val small = photo(320, 180); site(200, small); assertContentEquals(small, p.get("https://i.ytimg.com/s.jpg", 576)!!.second)
        val webp = "RIFF1234WEBPVP8 rest".toByteArray(); site(200, webp); assertEquals("image/webp", p.get("https://i.ytimg.com/w.webp", 576)!!.first)
    }

    @Test fun picturesOnlyFromTheVideoSites() {
        site(200, photo(700, 400)); val p = Pictures(folder)
        for (u in listOf("http://192.168.8.1/admin", "https://evil.com/ytimg.com/a.jpg", "https://ytimg.com.evil.com/a.jpg", "https://xytimg.com/a", "file:///etc/passwd", "")) assertNull(p.get(u, 576), u)
        assertEquals(0, asked)
        site(404, ByteArray(0)); repeat(9) { assertFailsWith<IOException> { p.get("https://i.ytimg.com/gone.jpg", 576) } } // each gives its turn back
        site(200, photo(700, 400)); assertNotNull(p.get("https://i.ytimg.com/gone.jpg", 576))
    }

    @Test fun opensWithWindowsUntilTurnedOff() {
        val start = File(folder, "Startup").apply { mkdirs() }; val off = File(folder, "off"); val bat = File(start, "WeTube-TV.bat")
        fun at(name: String) = Startup(start, File(folder, name).apply { mkdirs(); File(this, "WeTube.bat").writeText("x") }, off) {}
        at("WeTube-TV-26 (1) 100% تلفاز").run { prepare(); assertEquals(true, state()) }
        assertTrue("100%% تلفاز\"" in bat.readText() && "\r\nstart \"WeTube TV\" /min WeTube.bat quiet\r\n" in bat.readText(), bat.readText())
        val next = at("WeTube-TV-27"); next.prepare(); assertTrue("WeTube-TV-27" in bat.readText())
        assertEquals(false, next.set(false)); assertFalse(bat.exists())
        at("WeTube-TV-28").run { prepare(); assertEquals(false, state()); assertEquals(true, set(true)) }
        assertNull(Startup(null, folder, off) {}.state()); assertNull(Startup(start, File(folder, "none"), off) {}.set(true))
    }

    @Test fun awakeOnlyAroundWatching() {
        val n = java.util.concurrent.atomic.AtomicInteger()
        val a = Awake({}, { n.incrementAndGet() }, 20, 200); val t = a.start()
        Thread.sleep(150); assertEquals(0, n.get())
        a.used(); Thread.sleep(150); assertTrue(n.get() > 2)
        Thread.sleep(200); val then = n.get(); Thread.sleep(150); assertEquals(then, n.get()); t.interrupt()
    }
}
