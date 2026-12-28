import com.wetube.tv.TvApp
import com.wetube.tv.TvPackage
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TvAppTest {
    private val folder = Files.createTempDirectory("tvapp").toFile()
    private val tv = FakeDevTv(folder)
    private val file = File(folder, "tv-app.json")
    private fun app() = TvApp(file, { listOf("192.168.1.5:8787") }, {}, tv.sshPort, tv.keyPort, tv.renewAt)

    @AfterTest fun end() { tv.close(); folder.deleteRecursively() }

    private fun TvApp.wait(): JSONObject { for (i in 1..300) { if (state().getString("step") != "working") break; Thread.sleep(50) }; return state() }

    private fun sh(vararg c: String, dir: File = folder): String = ProcessBuilder(*c).directory(dir).redirectErrorStream(true).start().let { p -> p.inputStream.readBytes().toString(Charsets.UTF_8).also { assertEquals(0, p.waitFor(), it) } }

    @Test fun `installs, opens and extends`() {
        val app = app(); app.install("127.0.0.1", " 7B2F1A ")
        val s = app.wait()
        assertEquals("done", s.getString("step"), s.toString()); assertTrue(s.getBoolean("installed"))
        assertEquals("!<arch>\n", tv.received.copyOf(8).toString(Charsets.UTF_8))
        assertTrue(tv.commands.any { it.contains("applicationManager/launch") && it.contains(TvPackage.ID) }, tv.commands.toString())
        assertTrue(tv.commands.any { it.startsWith("/bin/rm") })
        assertEquals(listOf(tv.token), tv.renewed.toList())
        // After a restart the saved key is enough.
        assertTrue(app().renew()); assertEquals(2, tv.renewed.size)
        tv.token = "no such file; x"; assertFalse(app().renew()); assertEquals(2, tv.renewed.size)
    }

    @Test fun `says what went wrong`() {
        fun said(pass: String = "7B2F1A", at: String = "127.0.0.1") = app().run { install(at, pass); wait() }.also { assertEquals("failed", it.getString("step")) }.getString("message")
        assertTrue("الرمز غير صحيح" in said("wrong")); assertTrue("عنوان التلفاز" in said(at = "tv; reboot"))
        tv.refuse = "no space"; assertTrue("no space" in said())
        tv.refuse = null; tv.accept = false; assertTrue("رفض التلفاز المفتاح" in said())
        assertFalse(app().state().getBoolean("installed"))
        assertTrue(tv.renewed.isEmpty())
    }

    @Test fun `package has LG's layout`() {
        File(folder, "a.ipk").writeBytes(TvPackage.build(listOf("192.168.1.5:8787")))
        assertEquals("debian-binary\ncontrol.tar.gz\ndata.tar.gz\n", sh("ar", "t", "a.ipk")); sh("ar", "x", "a.ipk")
        assertEquals("2.0\n", File(folder, "debian-binary").readText())
        sh("tar", "xzf", "control.tar.gz"); sh("tar", "xzf", "data.tar.gz")
        assertTrue("Package: com.wetube.tv\n" in File(folder, "control").readText())
        val at = File(folder, "usr/palm/applications/com.wetube.tv")
        val info = JSONObject(File(at, "appinfo.json").readText())
        assertEquals("com.wetube.tv", info.getString("id")); for (k in listOf("main", "icon", "largeIcon")) assertTrue(File(at, info.getString(k)).length() > 0)
        assertTrue("""KNOWN = ["192.168.1.5:8787"]""" in File(at, "index.html").readText())
        assertContentEquals(javaClass.getResourceAsStream("/tvapp/icon.png")!!.readBytes(), File(at, "icon.png").readBytes())
        assertEquals("com.wetube.tv", JSONObject(File(folder, "usr/palm/packages/com.wetube.tv/packageinfo.json").readText()).getString("app"))
    }
}
