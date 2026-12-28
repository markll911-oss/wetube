import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.apache.sshd.common.NamedFactory
import org.apache.sshd.common.kex.BuiltinDHFactories
import org.apache.sshd.common.signature.BuiltinSignatures
import org.apache.sshd.server.ServerBuilder
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.channel.ChannelSession
import org.apache.sshd.server.command.Command
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider
import org.apache.sshd.server.Environment
import org.apache.sshd.server.ExitCallback
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CopyOnWriteArrayList

/** Answers like a TV in Developer Mode: its key page, its old SSH server (ssh-rsa and group14-sha1 only) and LG's installer. */
class FakeDevTv(folder: File) : AutoCloseable {
    val commands = CopyOnWriteArrayList<String>()
    val renewed = CopyOnWriteArrayList<String>()
    @Volatile var received = ByteArray(0)
    /** Set to make the installer refuse. */
    @Volatile var refuse: String? = null
    @Volatile var accept = true
    @Volatile var token = "0123456789abcdef0123456789abcdef"
    private val pem = File(folder, "webos_rsa").also { f ->
        check(ProcessBuilder("openssl", "genrsa", "-aes128", "-traditional", "-passout", "pass:7B2F1A", "-out", f.path, "2048").redirectErrorStream(true).start().also { it.inputStream.readBytes() }.waitFor() == 0)
    }.readText()
    private val web = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = when (request.url.encodedPath) {
                "/webos_rsa" -> MockResponse(body = pem)
                "/renew" -> { renewed += request.url.queryParameter("sessionToken").orEmpty(); MockResponse(body = """{"result":"success","errorCode":"200","errorMsg":"GNL"}""") }
                else -> MockResponse(code = 404)
            }
        }
        start(java.net.InetAddress.getByName("127.0.0.1"), 0)
    }
    val keyPort get() = web.port
    val renewAt get() = "http://127.0.0.1:${web.port}/renew"
    private val ssh = SshServer.setUpDefaultServer().apply {
        host = "127.0.0.1"
        keyPairProvider = SimpleGeneratorHostKeyProvider(File(folder, "host").toPath()).apply { algorithm = "RSA"; keySize = 2048 }
        signatureFactories = listOf(BuiltinSignatures.rsa)
        keyExchangeFactories = NamedFactory.setUpTransformedFactories(false, listOf(BuiltinDHFactories.dhg14), ServerBuilder.DH2KEX)
        setPublickeyAuthenticator { user, _, _ -> accept && user == "prisoner" }
        setCommandFactory { _, line -> Run(line) }
        start()
    }
    val sshPort get() = ssh.port

    private inner class Run(private val line: String) : Command {
        private lateinit var input: InputStream; private lateinit var out: OutputStream; private lateinit var end: ExitCallback
        override fun setInputStream(i: InputStream) { input = i }
        override fun setOutputStream(o: OutputStream) { out = o }
        override fun setErrorStream(e: OutputStream) {}
        override fun setExitCallback(c: ExitCallback) { end = c }
        override fun destroy(channel: ChannelSession) {}
        override fun start(channel: ChannelSession, env: Environment) { Thread { runCatching { work() } }.apply { isDaemon = true }.start() }
        private fun say(s: String) { out.write((s + "\n").toByteArray()); out.flush() }
        private fun work() {
            commands += line
            when {
                line.contains("/bin/cat > ") -> received = input.readBytes()
                line.contains("devmode_enabled") -> say(token)
                line.contains("dev/install") -> {
                    say("""{"returnValue":true,"subscribed":true}"""); Thread.sleep(100)
                    // An answer may come in two pieces.
                    say("""{"details":{"state":"installing",""" + "\n" + """"packageId":""},"statusValue":12}"""); Thread.sleep(100)
                    say(refuse?.let { """{"details":{"state":"FAILED_IPKG_INSTALL","reason":"$it","errorCode":-5}}""" } ?: """{"details":{"state":"installed","packageId":"com.wetube.tv"},"statusValue":30}""")
                    // Like luna-send -i: stays until its input ends.
                    input.readBytes()
                }
                line.contains("luna-send-pub") -> say("""{"returnValue":true}""")
            }
            end.onExit(0)
        }
    }

    override fun close() { ssh.stop(true); web.close() }
}
