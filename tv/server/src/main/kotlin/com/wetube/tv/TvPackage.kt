package com.wetube.tv

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

/** Makes the TV app's package (.ipk), the way LG's ares-package lays it out: an "ar" archive of two compressed tars. */
object TvPackage {
    const val ID = "com.wetube.tv"
    /** Raise when a file in resources/tvapp changes; the pages themselves come from this computer and need no new app. */
    const val APP_VERSION = "1.0.0"

    /** [computers]: addresses with port where the app looks for this program. */
    fun build(computers: List<String>): ByteArray {
        fun res(name: String) = checkNotNull(TvPackage::class.java.getResourceAsStream("/tvapp/$name")) { name }.use { it.readBytes() }
        val info = JSONObject().put("id", ID).put("version", APP_VERSION).put("vendor", "WeTube").put("type", "web").put("main", "index.html").put("title", "WeTube")
            .put("icon", "icon.png").put("largeIcon", "largeIcon.png").put("bgColor", "#013A3E").put("iconColor", "#013A3E").put("resolution", "1920x1080")
            // Back arrives as a button, as in the browser version, and the pages decide what it does.
            .put("disableBackHistoryAPI", true)
        val index = res("index.html").toString(Charsets.UTF_8).replace("/*KNOWN*/[]", JSONArray(computers).toString())
        val app = "usr/palm/applications/$ID/"; val pack = "usr/palm/packages/$ID/"
        val files = listOf(app + "appinfo.json" to info.toString(2).toByteArray(), app + "index.html" to index.toByteArray(),
            app + "icon.png" to res("icon.png"), app + "largeIcon.png" to res("largeIcon.png"), app + "logo.png" to res("logo.png"),
            pack + "packageinfo.json" to JSONObject().put("id", ID).put("version", APP_VERSION).put("app", ID).toString(2).toByteArray())
        val folders = listOf("usr/", "usr/palm/", "usr/palm/applications/", app, "usr/palm/packages/", pack)
        val control = """
            Package: $ID
            Version: $APP_VERSION
            Section: misc
            Priority: optional
            Architecture: all
            Installed-Size: ${files.sumOf { it.second.size }}
            Maintainer: N/A <nobody@example.com>
            Description: This is a webOS application.
            webOS-Package-Format-Version: 2
            webOS-Packager-Version: x.y.x

        """.trimIndent()
        val out = ByteArrayOutputStream()
        out.write("!<arch>\n".toByteArray())
        for ((name, data) in listOf("debian-binary" to "2.0\n".toByteArray(), "control.tar.gz" to tar(emptyList(), listOf("control" to control.toByteArray())), "data.tar.gz" to tar(folders, files))) {
            out.write((name.padEnd(16) + now().toString().padEnd(12) + "0".padEnd(6) + "0".padEnd(6) + "100644".padEnd(8) + data.size.toString().padEnd(10) + "`\n").toByteArray())
            out.write(data)
            if (data.size % 2 == 1) out.write('\n'.code)
        }
        return out.toByteArray()
    }

    private fun now() = System.currentTimeMillis() / 1000

    private fun tar(folders: List<String>, files: List<Pair<String, ByteArray>>): ByteArray {
        val raw = ByteArrayOutputStream()
        fun entry(name: String, mode: String, kind: Char, data: ByteArray) {
            val head = ByteArray(512)
            fun put(at: Int, s: String) { s.toByteArray().copyInto(head, at) }
            fun octal(n: Long, digits: Int) = n.toString(8).padStart(digits, '0')
            put(0, name); put(100, mode); put(108, "0000000"); put(116, "0000000"); put(124, octal(data.size.toLong(), 11)); put(136, octal(now(), 11))
            put(148, "        "); head[156] = kind.code.toByte(); put(257, "ustar"); put(263, "00")
            put(148, octal(head.sumOf { it.toInt() and 0xff }.toLong(), 6)); head[154] = 0; head[155] = ' '.code.toByte()
            raw.write(head); raw.write(data); raw.write(ByteArray((512 - data.size % 512) % 512))
        }
        folders.forEach { entry(it, "0000755", '5', ByteArray(0)) }
        files.forEach { (n, d) -> entry(n, "0000644", '0', d) }
        raw.write(ByteArray(1024))
        return ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(raw.toByteArray()) } }.toByteArray()
    }
}
