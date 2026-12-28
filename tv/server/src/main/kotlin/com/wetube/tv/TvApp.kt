package com.wetube.tv

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.KeyPair
import com.jcraft.jsch.Session
import com.wetube.app.net.Http
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Puts WeTube on the TV as an app, through the Developer Mode its owner turned on: in an app the remote's arrows reach
 * the page, which they do not in the TV's browser. Does what LG's own ares-install does.
 */
class TvApp(
    private val file: File, private val computers: () -> List<String>, private val log: (String) -> Unit,
    private val sshPort: Int = 9922, private val keyPort: Int = 9991, private val renewAt: String = "https://developer.lge.com/secure/ResetDevModeSession.dev",
) {
    /** What the setup page shows. [step]: none, working, done or failed. */
    @Volatile private var step = "none"
    @Volatile private var message = ""
    private val saved = runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())

    fun state(): JSONObject = JSONObject().put("step", step).put("message", message).put("installed", saved.optBoolean("installed")).put("tv", saved.optString("tv"))

    private class Problem(message: String) : Exception(message)

    /** Starts installing on [tv]; [state] tells how it goes. */
    fun install(tv: String, passphrase: String) {
        synchronized(this) { if (step == "working") return; step = "working"; message = "جارٍ الاتصال بالتلفاز…" }
        Thread {
            try { run(tv.trim(), passphrase.trim()); step = "done"; message = "ثُبّت WeTube على التلفاز. افتحه من قائمة التطبيقات." }
            catch (e: Problem) { log("tv app: ${e.message}"); message = e.message!!; step = "failed" }
            catch (e: Exception) { log("tv app: $e"); message = "توقف التثبيت. السبب: ${e.message ?: e}"; step = "failed" }
        }.apply { isDaemon = true }.start()
    }

    private fun run(tv: String, passphrase: String) {
        if (!Regex("\\d{1,3}(\\.\\d{1,3}){3}").matches(tv)) throw Problem("عنوان التلفاز غير صحيح. مثال: 192.168.8.105")
        if (!open(tv, sshPort)) throw Problem("لم يرد التلفاز على $tv. تأكد أن Dev Mode Status مشغّل، وأن العنوان صحيح.")
        val key = try { Http.api.newCall(Request.Builder().url("http://$tv:$keyPort/webos_rsa").build()).execute().use { r -> check(r.isSuccessful) { "HTTP ${r.code}" }; r.body.string() } }
            catch (e: Exception) { log("tv app key: $e"); throw Problem("لم يصل مفتاح التلفاز. افتح تطبيق Developer Mode وشغّل Key Server، ثم حاول مرة أخرى.") }
        val pair = KeyPair.load(JSch(), key.toByteArray(), null)
        if (pair.isEncrypted && !pair.decrypt(passphrase)) throw Problem("الرمز غير صحيح. اكتبه كما يظهر في Developer Mode، مع الانتباه إلى الأحرف الكبيرة والصغيرة.")
        synchronized(saved) { saved.put("tv", tv).put("key", key).put("passphrase", passphrase); save() }
        session().use { s ->
            message = "جارٍ نقل التطبيق…"
            val pack = TvPackage.build(computers()); val at = "/media/developer/temp/${TvPackage.ID}.ipk"
            s.exec("/bin/mkdir -p /media/developer/temp; /bin/cat > $at", pack)
            message = "جارٍ التثبيت على التلفاز…"
            val why = StringBuilder()
            val ok = s.follow("/usr/bin/luna-send-pub -i luna://com.webos.appInstallService/dev/install '${JSONObject().put("id", "com.ares.defaultName").put("ipkUrl", at).put("subscribe", true)}'") { o ->
                log("tv app: $o")
                val d = o.optJSONObject("details"); val state = d?.optString("state").orEmpty()
                when {
                    o.has("returnValue") && !o.getBoolean("returnValue") -> { why.append(o.optString("errorText")); false }
                    state.contains("FAILED", true) -> { why.append(d!!.optString("reason").ifEmpty { state }); false }
                    state.contains("installed", true) || state.startsWith("SUCCESS", true) -> true
                    else -> null
                }
            }
            runCatching { s.exec("/bin/rm -f $at") }
            if (ok != true) throw Problem("رفض التلفاز التثبيت. السبب: ${why.ifEmpty { "لم يرد في الوقت المحدد" }}")
            synchronized(saved) { saved.put("installed", true); save() }
            runCatching { s.follow("/usr/bin/luna-send-pub -n 1 luna://com.webos.applicationManager/launch '${JSONObject().put("id", TvPackage.ID)}'", 8) { o -> log("tv app launch: $o"); true } }
        }
        renew()
    }

    /**
     * Presses "EXTEND" of the Developer Mode app: the TV turns the mode off, and removes the app, when its time runs out.
     * True when LG accepted it.
     */
    fun renew(): Boolean {
        if (!saved.optBoolean("installed") || !open(saved.getString("tv"), sshPort)) return false
        val r = runCatching {
            val token = session().use { it.exec("/bin/cat /var/luna/preferences/devmode_enabled") }.trim()
            check(Regex("[A-Za-z0-9]{8,128}").matches(token)) { "no session token" }
            Http.api.newCall(Request.Builder().url("$renewAt?sessionToken=$token").build()).execute().use { r -> JSONObject(r.body.string()).also { check(it.optString("result") == "success") { it.optString("errorMsg").ifEmpty { "HTTP ${r.code}" } } } }
        }
        log("developer mode time: " + (r.exceptionOrNull()?.let { "not extended, ${it.message}" } ?: "extended"))
        return r.isSuccess
    }

    /** Extends twice a day, and tries every ten minutes while the TV is off. */
    fun keepAlive() { Thread { while (true) { val ok = runCatching { renew() }.getOrDefault(false); Thread.sleep(if (ok) 12 * 3600_000L else 600_000L) } }.apply { isDaemon = true }.start() }

    private fun open(host: String, port: Int) = runCatching { Socket().use { it.connect(InetSocketAddress(host, port), 3000) } }.isSuccess

    private fun save() { file.absoluteFile.parentFile.mkdirs(); file.writeText(saved.toString()) }

    /** The TV's address and key as saved. TVs have an old SSH server, so its older algorithms are allowed too. */
    private fun session(): Line {
        val ssh = JSch()
        ssh.addIdentity("tv", saved.getString("key").toByteArray(), null, saved.getString("passphrase").toByteArray())
        val s = ssh.getSession("prisoner", saved.getString("tv"), sshPort)
        s.setConfig("StrictHostKeyChecking", "no")
        for (k in listOf("server_host_key", "PubkeyAcceptedAlgorithms")) s.setConfig(k, JSch.getConfig(k) + ",ssh-rsa")
        s.setConfig("kex", JSch.getConfig("kex") + ",diffie-hellman-group14-sha1,diffie-hellman-group1-sha1")
        s.setConfig("PreferredAuthentications", "publickey")
        try { s.connect(15_000) } catch (e: JSchException) {
            log("tv app ssh: $e")
            throw if (e.message.orEmpty().contains("auth", true)) Problem("رفض التلفاز المفتاح. أوقف Key Server وشغّله من جديد، ثم حاول مرة أخرى.") else e
        }
        return Line(s)
    }

    private class Line(private val s: Session) : AutoCloseable {
        override fun close() = s.disconnect()

        /** Runs [command] to its end and gives its output. */
        fun exec(command: String, input: ByteArray = ByteArray(0)): String {
            val c = s.openChannel("exec") as ChannelExec
            val errors = ByteArrayOutputStream()
            c.setCommand(command); c.setInputStream(input.inputStream()); c.setErrStream(errors)
            val out = c.inputStream
            c.connect(15_000)
            try {
                val text = out.readBytes().toString(Charsets.UTF_8)
                for (i in 1..100) if (!c.isClosed) Thread.sleep(50)
                check(c.exitStatus <= 0) { "TV: ${errors.toString(Charsets.UTF_8).trim().ifEmpty { "exit ${c.exitStatus}" }}" }
                return text
            } finally { c.disconnect() }
        }

        /** Reads JSON answers of [command], which may keep running, until [each] gives an end. */
        fun follow(command: String, seconds: Int = 120, each: (JSONObject) -> Boolean?): Boolean? {
            val c = s.openChannel("exec") as ChannelExec
            c.setCommand(command)
            // Its input stays open: the command stops when that ends.
            val hold = c.outputStream; val out: InputStream = c.inputStream
            c.connect(15_000)
            val stop = Thread { runCatching { Thread.sleep(seconds * 1000L); c.disconnect() } }.apply { isDaemon = true; start() }
            try {
                val text = StringBuilder()
                return out.bufferedReader().untilAnswer { l ->
                    text.append(l)
                    val o = runCatching { JSONObject(text.toString()) }.getOrNull() ?: return@untilAnswer null
                    text.clear()
                    each(o)
                }
            } finally { stop.interrupt(); runCatching { hold.close() }; c.disconnect() }
        }

        /** Until [f] gives something. */
        private fun java.io.BufferedReader.untilAnswer(f: (String) -> Boolean?): Boolean? {
            while (true) { val l = runCatching { readLine() }.getOrNull() ?: return null; f(l)?.let { return it } }
        }
    }
}
