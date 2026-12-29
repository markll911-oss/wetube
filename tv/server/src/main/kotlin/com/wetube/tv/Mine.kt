package com.wetube.tv

import com.wetube.app.data.VideoItem
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** The viewer's own video files: those in one folder on this computer, and in the folders inside it. Sent to the TV as they are. */
class Mine(val folder: File) {
    private class Group(val name: String, val files: List<Pair<VideoItem, File>>)
    @Volatile private var files = emptyMap<String, File>()

    init { runCatching { folder.mkdirs() } }

    /** Read anew each time, so a file copied here shows up without a restart. */
    private fun read(): List<Group> {
        val all = folder.walkTopDown().maxDepth(DEPTH).onEnter { it == folder || !it.isHidden && !it.name.startsWith('.') }
            .filter { plays(it) && !it.isHidden && !it.name.startsWith('.') && it.isFile }.toList()
        files = all.associateBy(::address)
        return all.groupBy { it.parentFile }.toList().sortedWith { a, b -> if (a.first == folder) -1 else if (b.first == folder) 1 else compare(a.first.path, b.first.path) }.map { (dir, l) ->
            val name = if (dir == folder) "" else dir.relativeTo(folder).invariantSeparatorsPath.replace("/", " / ")
            Group(name, l.sortedWith { a, b -> compare(a.name, b.name) }.map { VideoItem(address(it), it.nameWithoutExtension, name, uploadedAt = it.lastModified()) to it })
        }
    }

    fun list(): JSONObject {
        val groups = read()
        return JSONObject().put("folder", folder.path).put("groups", JSONArray(groups.map { g -> JSONObject().put("name", g.name).put("items", JSONArray(g.files.map { it.first.toJson() })) }))
    }

    /** The files after [url] in its folder. */
    fun after(url: String): List<VideoItem> = read().firstOrNull { g -> g.files.any { it.first.url == url } }?.files.orEmpty().map { it.first }.dropWhile { it.url != url }.drop(1)

    /** Only a file that was found in the folder; the TV never names a path. */
    fun file(url: String): File? = (files[url] ?: read().let { files[url] })?.takeIf { it.isFile }

    companion object {
        private const val PREFIX = "mine:"
        private const val DEPTH = 6
        private val TYPES = mapOf("mp4" to "video/mp4", "m4v" to "video/mp4", "mov" to "video/quicktime", "mkv" to "video/x-matroska", "webm" to "video/webm", "avi" to "video/x-msvideo",
            "ts" to "video/mp2t", "mts" to "video/mp2t", "m2ts" to "video/mp2t", "mpg" to "video/mpeg", "mpeg" to "video/mpeg", "vob" to "video/mpeg", "wmv" to "video/x-ms-wmv", "asf" to "video/x-ms-asf", "3gp" to "video/3gpp")

        fun owns(url: String) = url.startsWith(PREFIX)
        fun type(f: File) = TYPES[f.extension.lowercase()] ?: "application/octet-stream"
        /** Where the TV fetches the file of [url]. */
        fun link(url: String) = "/file/" + url.removePrefix(PREFIX)
        fun url(link: String) = PREFIX + link.removePrefix("/file/")

        /** Stays the same between starts, as history and lists keep it. */
        fun address(f: File) = PREFIX + hash(f.absolutePath) + "." + f.extension.lowercase()
        fun hash(path: String) = MessageDigest.getInstance("SHA-256").digest(path.toByteArray()).take(10).joinToString("") { "%02x".format(it) }
        fun plays(f: File) = f.extension.lowercase() in TYPES

        /** "Part 2" before "Part 10". */
        fun compare(a: String, b: String): Int {
            val x = PIECES.findAll(a.lowercase()).map { it.value }.toList(); val y = PIECES.findAll(b.lowercase()).map { it.value }.toList()
            for (i in 0 until minOf(x.size, y.size)) {
                val m = x[i].toBigIntegerOrNull(); val n = y[i].toBigIntegerOrNull()
                val c = if (m != null && n != null) m.compareTo(n) else x[i].compareTo(y[i])
                if (c != 0) return c
            }
            return if (x.size != y.size) x.size - y.size else a.compareTo(b)
        }
        private val PIECES = Regex("\\d+|\\D+")
    }
}
