package com.wetube.tv

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.wetube.app.data.VideoItem
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.DosFileAttributes
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * The films on the external disks of this computer, or in the folder the viewer named on the computer's page. Only ever read.
 * A film alone in its folder is shown by itself, as nobody wants to open a folder for each.
 */
class Movies(private val chosen: File, private val log: (String) -> Unit = {}, private val posters: Posters? = null, private val external: () -> List<File> = { ExternalDisks.find(log) }) {
    /** [art]: a picture beside it. [known]: its name is surely a film's, and may be looked up; a family video's never is. */
    private class Film(val item: VideoItem, val file: File, val size: Long, val art: File? = null, val known: Boolean = false)
    private class Dir(val id: String, val name: String) { val dirs = ArrayList<Dir>(); val films = ArrayList<Film>(); val pictures = ArrayList<File>(); val count: Int get() = films.size + dirs.sumOf { it.count } }
    private class Tree(val roots: List<File>, val top: Dir) {
        val at = System.currentTimeMillis(); val dirs = HashMap<String, Dir>(); val films = HashMap<String, Pair<Film, Dir>>()
        init { fun note(d: Dir) { dirs[d.id] = d; d.films.forEach { films[it.item.url] = it to d }; d.dirs.forEach(::note) }; note(top) }
    }

    @Volatile private var tree: Tree? = null
    private var reading: CompletableFuture<Tree>? = null

    fun folder(): String = runCatching { chosen.readText().trim() }.getOrDefault("")
    /** Empty for the external disks. False when there is no such folder. */
    fun choose(path: String): Boolean {
        val p = path.trim().trim('"').let { if (Regex("[A-Za-z]:?").matches(it)) it.take(1).uppercase() + ":\\" else it }
        if (p.isEmpty()) chosen.delete() else { if (!File(p).isAbsolute || !File(p).isDirectory) return false; chosen.writeText(p) }
        return true
    }
    fun roots(): List<File> = folder().let { if (it.isEmpty()) external() else listOf(File(it)).filter(File::isDirectory) }

    /** What is known, after waiting for a reading that is needed for at most [wait] ms: a large disk takes longer. Null while the first goes on. */
    private fun tree(wait: Long, again: Boolean = false): Tree? {
        val now = roots(); val had = tree
        val same = had != null && had.roots == now
        if (same && !again && System.currentTimeMillis() - had!!.at < KEEP) return had
        val f = synchronized(this) { reading?.takeIf { !it.isDone } ?: CompletableFuture<Tree>().also { f ->
            reading = f
            Thread { try { val t = read(now); tree = t; f.complete(t) } catch (e: Throwable) { log("movies: $e"); f.completeExceptionally(e) } }.apply { isDaemon = true }.start()
        } }
        // An old list of the same disk is shown at once, and a newer one the next time.
        if (same && !again) return had
        return runCatching { f.get(wait, TimeUnit.MILLISECONDS) }.getOrNull()
    }

    private fun read(roots: List<File>): Tree {
        val began = System.currentTimeMillis()
        val all = roots.map { root -> Dir(id(root.toPath()), root.name.ifEmpty { root.path }).also { walk(root, it) } }
        all.forEach { dress(it, folder().isNotEmpty() || FILMS.containsMatchIn(it.name)) }
        val top = tidy(if (all.size == 1) all[0] else Dir("", "").apply { dirs += all }) ?: Dir("", "")
        return Tree(roots, top).also { log("movies: ${top.count} files in ${roots.joinToString()} · ${System.currentTimeMillis() - began}ms") }
    }

    private fun walk(root: File, into: Dir) {
        val open = ArrayDeque<Dir>().apply { add(into) }; val start = root.toPath()
        Files.walkFileTree(start, emptySet(), DEPTH, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(p: Path, a: BasicFileAttributes): FileVisitResult {
                // A whole disk counts as hidden in Windows.
                if (p == start) return FileVisitResult.CONTINUE
                val name = p.fileName.toString()
                if (name[0] in ".$" || name.lowercase() in SYSTEM || (a as? DosFileAttributes)?.isHidden == true) return FileVisitResult.SKIP_SUBTREE
                open.add(Dir(id(p), name).also { open.last().dirs += it })
                return FileVisitResult.CONTINUE
            }
            override fun visitFile(p: Path, a: BasicFileAttributes): FileVisitResult {
                val f = p.toFile()
                if (f.extension.lowercase() in PICTURES) open.last().pictures += f
                if (a.isRegularFile && Mine.plays(f) && f.name[0] != '.' && (a as? DosFileAttributes)?.isHidden != true && !(a.size() < 200_000_000 && SAMPLE.containsMatchIn(f.name)))
                    open.last().films += Film(VideoItem(Mine.address(f), title(f.nameWithoutExtension)), f, a.size())
                return FileVisitResult.CONTINUE
            }
            override fun visitFileFailed(p: Path, e: IOException) = FileVisitResult.CONTINUE
            override fun postVisitDirectory(p: Path, e: IOException?): FileVisitResult { if (p != start) open.removeLast(); return FileVisitResult.CONTINUE }
        })
    }

    /** Gives each film its picture, and its folder's name when that says more. */
    private fun dress(d: Dir, films: Boolean) {
        val alone = d.films.size == 1
        for ((i, f) in d.films.withIndex()) {
            val stem = f.file.nameWithoutExtension.lowercase(); val folder = title(d.name)
            val name = if (alone && !DATED.containsMatchIn(f.item.title) && DATED.containsMatchIn(folder)) folder else f.item.title
            val art = d.pictures.firstOrNull { p -> p.nameWithoutExtension.lowercase().let { it == stem || it == "$stem-poster" || alone && it in COVERS } }
            val known = !NUMBERED_EPISODE.containsMatchIn(name) && (films || DATED.containsMatchIn(name) || QUALITY.containsMatchIn(f.file.nameWithoutExtension.replace('.', ' ')))
            d.films[i] = Film(f.item.copy(title = name, thumbnail = if (art != null || known) "/poster/" + f.item.url.substringAfter(':').substringBefore('.') else null), f.file, f.size, art, known)
        }
        d.dirs.forEach { dress(it, films || FILMS.containsMatchIn(it.name)) }
    }

    /** The picture of a film: the one beside it, or a poster by its name. */
    fun poster(id: String): ByteArray? {
        val f = tree(WAIT)?.films?.entries?.firstOrNull { it.key.startsWith("mine:$id.") }?.value?.first ?: return null
        f.art?.let { a -> runCatching { a.readBytes() }.getOrNull()?.let { return Pictures.smaller(it, Posters.WIDTH) ?: it } }
        return if (f.known) posters?.get(f.item.title) else null
    }

    /** Without empty folders, and without those that hold only one thing. */
    private fun tidy(d: Dir): Dir? {
        val inside = d.dirs.mapNotNull(::tidy)
        if (d.films.isEmpty() && inside.size == 1) return inside[0]
        val out = Dir(d.id, d.name); out.films += d.films
        for (x in inside) if (x.count == 1) out.films += x.films else out.dirs += x
        if (out.count == 0) return null
        out.films.sortWith { a, b -> Mine.compare(a.item.title, b.item.title) }; out.dirs.sortWith { a, b -> Mine.compare(a.name, b.name) }
        return out
    }

    /** One folder, or the first screen. "busy": the disk is still being read, ask again. */
    fun list(id: String, again: Boolean): JSONObject {
        val t = tree(3000, again) ?: return JSONObject().put("busy", true)
        val d = if (id.isEmpty()) t.top else t.dirs[id] ?: return JSONObject().put("items", JSONArray())
        val series = series(d)
        return JSONObject().put("roots", JSONArray(t.roots.map { it.path })).put("series", series).put("items", JSONArray(
            d.dirs.map { JSONObject().put("folder", it.id).put("name", it.name).put("count", it.count) } + d.films.map { it.item.toJson().put("size", it.size) }))
    }

    /** Numbered files go on by themselves; after a film nobody expects the next in the alphabet. */
    private fun series(d: Dir) = d.films.size > 1 && d.films.count { NUMBERED.containsMatchIn(it.item.title) } * 2 > d.films.size

    fun after(url: String): List<VideoItem> { val (film, d) = tree(WAIT)?.films?.get(url) ?: return emptyList(); return if (series(d)) d.films.drop(d.films.indexOf(film) + 1).map { it.item } else emptyList() }

    fun file(url: String): File? = (tree?.films?.get(url) ?: tree(WAIT)?.films?.get(url))?.first?.file?.takeIf { it.isFile }

    companion object {
        private const val DEPTH = 10
        private const val KEEP = 5 * 60_000L
        private const val WAIT = 20_000L
        private val SYSTEM = setOf("system volume information", "windows", "program files", "program files (x86)", "programdata", "found.000")
        private val SAMPLE = Regex("\\bsample\\b", RegexOption.IGNORE_CASE)
        private val NUMBERED = Regex("s\\d{1,2} ?e\\d+|\\b(e|ep|episode|part) ?\\d+|حلق[ةه]|^\\d{1,3}\\b|\\b\\d{1,3}$", RegexOption.IGNORE_CASE)
        private val QUALITY = Regex("[ (\\[]+(480p|576p|720p|1080[pi]|2160p|4k|uhd|blu-?ray|b[dr]rip|web-?(dl|rip)?|hdtv|hdrip|dvd(rip|scr)?|x26[45]|h ?26[45]|hevc|xvid|10bit|remux|hdcam|amzn|nf)(?=[ )\\]-]|$)", RegexOption.IGNORE_CASE)
        private val FILMS = Regex("\\b(movies?|films?|cinema)\\b|[أا]فلام|فيلم|سينما", RegexOption.IGNORE_CASE)
        private val DATED = Regex(" \\(\\d{4}\\)$")
        private val NUMBERED_EPISODE = Regex("s\\d{1,2} ?e\\d+|\\b(ep|episode) ?\\d+|حلق[ةه]", RegexOption.IGNORE_CASE)
        private val PICTURES = setOf("jpg", "jpeg", "png", "webp")
        private val COVERS = setOf("poster", "folder", "cover", "movie", "front")
        private val WEBSITE = Regex("^(\\[[^]]*]|\\(?www[ .][^ .]+[ .][a-z]{2,4}\\)?)[ -]*", RegexOption.IGNORE_CASE)
        private val WORDS = Regex("[ (\\[-]+(مترجم[ةه]?|مدبلج[ةه]?|كامل[ةه]?|(ب?جود[ةه] )?عالي[ةه]|اون لاين|أون لاين|(full )?hd|full movie)[)\\]]?(?= |$)", RegexOption.IGNORE_CASE)
        private val YEAR = Regex("^(.+)[ (\\[]((?:19|20)\\d\\d)([)\\]]?)(?: (.*))?$")

        private fun id(p: Path) = Mine.hash(p.toString())

        /** "The.Matrix.1999.1080p.BluRay.x264-GRP" is "The Matrix (1999)". */
        fun title(name: String): String {
            val own = name.trim().replace(WEBSITE, "").ifEmpty { name }
            val s = if (' ' in own.trim()) own else own.replace('.', ' ')
            val plain = s.replace('_', ' ').replace(Regex(" +"), " ").trim()
            val tag = QUALITY.find(plain)
            val cut = (tag?.let { plain.take(it.range.first) } ?: plain).replace(WORDS, "").trim(' ', '-', '(', '[')
            // The last year in it; words after it, as in "1999 Remastered 1080p", belong to the copy and not to the film.
            val y = YEAR.matchEntire(cut)?.takeIf { it.groupValues[2].toInt() <= java.time.Year.now().value + 1 && (it.groupValues[4].isEmpty() || it.groupValues[3].isNotEmpty() || tag != null) }
            return (y?.let { "${it.groupValues[1].trim(' ', '-', '(', '[')} (${it.groupValues[2]})" } ?: cut).ifEmpty { name }
        }
    }
}

/** Windows says of each disk how it is connected; an external hard disk is otherwise the same to it as one inside. */
object ExternalDisks {
    private val told = HashSet<String>()

    fun find(log: (String) -> Unit): List<File> = if (!System.getProperty("os.name").startsWith("Windows")) emptyList() else File.listRoots().filter { root ->
        val bus = try { bus(root.path.take(2)) } catch (e: Throwable) { log("disk $root: $e"); -1 }
        if (synchronized(told) { told.add("$root $bus") }) log("disk $root · connected by $bus")
        // Windows did not say: any disk but its own.
        (bus in EXTERNAL || bus == -1 && !root.path.startsWith(System.getenv("SystemDrive") ?: "C:", true)) && root.totalSpace > 0
    }

    /** STORAGE_BUS_TYPE of [drive], such as "E:", or -1. Opened without the right to read or write, which needs no administrator. */
    fun bus(drive: String): Int {
        fun call(name: String) = Function.getFunction("kernel32", name, Function.ALT_CONVENTION)
        val h = call("CreateFileW").invokePointer(arrayOf(WString("\\\\.\\$drive"), 0, 3, null, 3, 0, null))
        if (h == null || Pointer.nativeValue(h) == -1L) return -1
        try {
            val ask = Memory(12).apply { clear() }; val answer = Memory(1024).apply { clear() }
            val ok = call("DeviceIoControl").invokeInt(arrayOf(h, 0x2D1400, ask, 12, answer, 1024, IntByReference(), null))
            return if (ok == 0) -1 else answer.getInt(28)
        } finally { call("CloseHandle").invokeInt(arrayOf(h)) }
    }

    /** FireWire, USB, SD and MMC cards. */
    private val EXTERNAL = setOf(4, 7, 12, 13)
}
