import com.sun.net.httpserver.HttpServer
import com.wetube.app.data.Channel
import com.wetube.app.data.SourceStatus
import com.wetube.app.net.Http
import com.wetube.tv.Pictures
import com.wetube.tv.Posters
import com.wetube.tv.Subtitles
import com.wetube.tv.Api
import com.wetube.tv.Buttons
import com.wetube.tv.Caption
import com.wetube.tv.Captions
import com.wetube.tv.Library
import com.wetube.tv.Media
import com.wetube.tv.ExternalDisks
import com.wetube.tv.Mine
import com.wetube.tv.Movies
import com.wetube.tv.Opening
import com.wetube.tv.Producer
import com.wetube.tv.TvApp
import com.wetube.tv.TvRemote
import com.wetube.tv.Server
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.services.youtube.ItagItem
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.*

/** Stands in for YouTube's media server: takes the range from the link and answers 200, as YouTube does. */
class FakeYouTube {
    /** Which links are refused, as YouTube does part-way through a video. */
    @Volatile var refuse: (Map<String, String>) -> Boolean = { false }
    /** Milliseconds before each answer. */
    @Volatile var wait = 0L
    private val issue = java.util.concurrent.atomic.AtomicInteger()
    val requests = java.util.concurrent.CopyOnWriteArrayList<String>()
    val http: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    init {
        http.createContext("/videoplayback") { x ->
            val q = x.requestURI.query.split("&").associate { it.substringBefore('=') to it.substringAfter('=') }
            requests += x.requestMethod + " " + x.requestURI.query
            if (wait > 0) Thread.sleep(wait)
            if (refuse(q)) { x.sendResponseHeaders(403, -1); x.close(); return@createContext }
            val data = long?.let { File(it, "${q["f"]}.mp4").readBytes() } ?: FakeYouTube::class.java.getResourceAsStream("/web/test-${q["f"]}.mp4")!!.readBytes()
            val (a, b) = q["range"]!!.split("-")
            val part = data.copyOfRange(a.toInt(), minOf(b.toIntOrNull() ?: Int.MAX_VALUE, data.size - 1) + 1)
            x.responseHeaders.set("Content-Type", "video/mp4")
            x.sendResponseHeaders(200, part.size.toLong()); x.responseBody.use { out ->
                // RATE: bytes a second, for a slow line.
                val rate = System.getenv("RATE")?.toInt()
                if (rate == null) out.write(part) else for (i in part.indices step rate / 20) { out.write(part, i, minOf(rate / 20, part.size - i)); Thread.sleep(50) }
            }
        }
        // A broadcast's pieces, as YouTube has them: nothing may be added to the signed path.
        http.createContext("/videoplayback/live/") { x ->
            val data = if (x.requestURI.rawQuery != null || x.requestHeaders.containsKey("Range") || x.requestMethod != "GET") null else FakeYouTube::class.java.getResourceAsStream("/hls/" + x.requestURI.path.substringAfterLast('/'))?.readBytes()
            x.sendResponseHeaders(if (data == null) 400 else 200, data?.size?.toLong() ?: -1); data?.let { d -> x.responseBody.use { it.write(d) } }; x.close()
        }
        http.createContext("/hls/") { x ->
            val data = FakeYouTube::class.java.getResourceAsStream("/hls/" + x.requestURI.path.substringAfterLast('/'))?.readBytes()
            x.sendResponseHeaders(if (data == null) 404 else 200, data?.size?.toLong() ?: -1); data?.let { d -> x.responseBody.use { it.write(d) } }; x.close()
        }
        http.executor = java.util.concurrent.Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
        http.start()
    }
    /** Answers for Dailymotion, so the app's own search, grouping and channel code runs; every other site is out of reach. */
    val asked = java.util.concurrent.CopyOnWriteArrayList<String>(); @Volatile var offline = false
    val translated = java.util.concurrent.atomic.AtomicInteger(); @Volatile var last = System.getenv("LAST")?.toInt() ?: 12; @Volatile var noTranslate = false; @Volatile var tubeTranslates = false
    fun web() = okhttp3.Interceptor { c ->
        val u = c.request().url
        if (u.host == "127.0.0.1") return@Interceptor c.proceed(c.request())
        if (u.host.endsWith("wikipedia.org")) {
            val q = u.queryParameter("gsrsearch")!!; asked += q; if (offline) throw java.io.IOException("no internet")
            fun page(i: Int, title: String, about: String, pic: Boolean = true) = JSONObject().put("index", i).put("title", title).put("description", about).apply { if (pic) put("thumbnail", JSONObject().put("source", "https://upload.wikimedia.org/$i/${title.hashCode()}.jpg")) }
            val pages = if ("Matrix" in q) listOf(page(3, "The Matrix", "1999 film by the Wachowskis"), page(1, "The Matrix (franchise)", "American media franchise"), page(2, "The Matrix Reloaded", "2003 film")) else if ("Heat" in q) listOf(page(1, "Heat (1986 film)", "1986 film")) else emptyList()
            return@Interceptor Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(JSONObject().put("query", JSONObject().put("pages", JSONArray(pages))).toString().toResponseBody("application/json".toMediaType())).build()
        }
        if (u.host == "upload.wikimedia.org") {
            val i = java.awt.image.BufferedImage(600, 900, 1).apply { createGraphics().run { color = java.awt.Color.getHSBColor((u.hashCode() and 255) / 255f, .6f, .6f); fillRect(0, 0, 600, 900); color = java.awt.Color.WHITE; for (k in 0..20) drawLine(k * 30, 0, 600 - k * 20, 900); dispose() } }
            return@Interceptor Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(i, "jpg", it) }.toByteArray().toResponseBody(null)).build()
        }
        if (u.host == "i.ytimg.com") { // a picture of its own for each address
            val i = java.awt.image.BufferedImage(1280, 720, 1).apply { createGraphics().run { color = java.awt.Color.getHSBColor((u.hashCode() and 255) / 255f, .6f, .7f); fillRect(0, 0, 1280, 720); color = java.awt.Color.WHITE; for (k in 0..40) drawLine(k * 32, 0, 1280 - k * 20, 720); dispose() } }
            return@Interceptor Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(i, "jpg", it) }.toByteArray().toResponseBody(null)).build()
        }
        if (u.host == "translate.googleapis.com") {
            val f = c.request().body as okhttp3.FormBody; val q = (0 until f.size).first { f.name(it) == "q" }.let(f::value); translated.incrementAndGet()
            if (noTranslate) return@Interceptor Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(429).message("No").body("".toResponseBody(null)).build()
            // Answers in pieces that do not follow the lines, and once with two lines run together.
            val t = q.split("\n").let { l -> if (l.size > 20) listOf(l[0] + " " + l[1]) + l.drop(2) else l }.joinToString("\n") { "عربي $it" }
            return@Interceptor Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(JSONArray().put(JSONArray(t.chunked(50).map { JSONArray().put(it).put("x") })).put(JSONObject.NULL).put("en").toString().toResponseBody("application/json".toMediaType())).build()
        }
        if (u.encodedPath == "/api/timedtext" && (u.queryParameter("empty") != null || u.queryParameter("tlang") != null && !tubeTranslates)) return@Interceptor Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(if (u.queryParameter("empty") != null) 200 else 429).message("x").body("".toResponseBody(null)).build()
        if (u.encodedPath == "/api/timedtext") return@Interceptor Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(
            "<transcript>${(0..34).joinToString("") { "<text start=\"${it * 2}.0\" dur=\"3.5\">${if (u.queryParameter("tlang") == "ar") "سطر الترجمة العربية رقم" else "It&amp;#39;s line"} $it</text>" }}</transcript>".toResponseBody("text/xml".toMediaType())).build()
        fun video(id: String, title: String, owner: String, secs: Int) = JSONObject().put("id", id).put("title", title).put("duration", secs)
            .put("owner.screenname", owner).put("owner.username", "ch" + owner.length).put("views_total", 12345).put("created_time", System.currentTimeMillis() / 1000 - 86400 * 9)
        val page = u.queryParameter("page")?.toInt() ?: 1
        val q = u.queryParameter("search").orEmpty()
        val asked = Regex("الحلقة (\\d+)").find(q)?.groupValues?.get(1)?.toInt()
        val body: Any = when {
            u.host == "www.dailymotion.com" -> JSONObject().put("qualities", JSONObject().put("auto", JSONArray().put(JSONObject().put("type", "application/x-mpegURL").put("url", "http://127.0.0.1:${http.address.port}/hls/master.m3u8"))))
            u.host != "api.dailymotion.com" -> throw java.io.IOException("out of reach: ${u.host}")
            u.encodedPath.endsWith("/videos") && u.encodedPath != "/videos" -> JSONObject().put("has_more", page < 2).put("list", JSONArray((1..20).map { video("c$page$it", "فيديو القناة ${(page - 1) * 20 + it}", "قناة الدراما", 700) }))
            u.encodedPath.startsWith("/user/") -> JSONObject().put("screenname", "قناة الدراما").put("followers_total", 1250000)
            asked != null -> JSONObject().put("list", JSONArray(if (asked <= last) listOf(video("s$asked", "مسلسل ليالي الشمال الحلقة $asked مترجمة", "قناة الدراما", 2700)) else emptyList()))
            "ليالي" in q && "مسلسل" !in q -> JSONObject().put("list", JSONArray())
            "مسلسل" in q -> JSONObject().put("has_more", page < 2).put("list", JSONArray((1..7).map { it + (page - 1) * 7 }.filter { it != 4 && it <= 11 }.map { video("s$it", "مسلسل ليالي الشمال الحلقة $it مترجمة", "قناة الدراما", 2700) } + video("x$page", "مقطع من مسلسل مترجم الحلقة القادمة", "أخبار", 90)))
            else -> JSONObject().put("has_more", page < 3).put("list", JSONArray((1..15).map { video("v$page$it", "${q.ifEmpty { "رائج" }} رقم ${(page - 1) * 15 + it} بعنوان طويل قليلًا ليظهر في سطرين على شاشة التلفاز الكبيرة", "قناة ${it % 4}", 200 + it * 40) }))
        }
        Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body.toString().toResponseBody("application/json".toMediaType())).build()
    }
    private fun url(f: String, size: Int, c: String, itag: Int = if (f == "video") 136 else 140) = "http://127.0.0.1:${http.address.port}/videoplayback?f=$f&clen=$size&itag=$itag&c=$c&n=${issue.incrementAndGet()}"
    /** LONG: a folder with longer videos and their formats.json, for watching the player over time. */
    private val long = System.getenv("LONG")
    /** The answer of the second client, in YouTube's own form. */
    fun producer(seconds: Long = 0) = if (long != null) Producer.Answer(com.grack.nanojson.JsonParser.array().from(File(long, "formats.json").readText()).map { (it as com.grack.nanojson.JsonObject).apply { put("url", url(getString("f"), getInt("size"), "IOS_PRODUCER", getInt("itag"))) } }, null, title = "x", seconds = 70) else Producer.Answer(com.grack.nanojson.JsonParser.array().from("""[
      {"itag":136,"url":"${url("video", 762654, "IOS_PRODUCER")}","mimeType":"video/mp4; codecs=\"avc1.4d401f\"","bitrate":620000,"width":1280,"height":720,"fps":25,"initRange":{"start":"0","end":"792"},"indexRange":{"start":"793","end":"892"}},
      {"itag":135,"url":"${url("video", 762654, "IOS_PRODUCER", 135)}","mimeType":"video/mp4; codecs=\"avc1.4d401f\"","bitrate":310000,"width":854,"height":480,"fps":25,"initRange":{"start":"0","end":"792"},"indexRange":{"start":"793","end":"892"}},
      {"itag":140,"url":"${url("audio", 83943, "IOS_PRODUCER")}","mimeType":"audio/mp4; codecs=\"mp4a.40.2\"","bitrate":68000,"audioSampleRate":"44100","audioChannels":2,"initRange":{"start":"0","end":"728"},"indexRange":{"start":"729","end":"828"}}]""").map { it as com.grack.nanojson.JsonObject }.let { l -> if (System.getenv("FULLHD") == null) l else l + com.grack.nanojson.JsonParser.`object`().from("""{"itag":137,"url":"${url("video", 762654, "IOS_PRODUCER", 137)}","mimeType":"video/mp4; codecs=\"avc1.640028\"","bitrate":2500000,"width":1920,"height":1080,"fps":25,"initRange":{"start":"0","end":"792"},"indexRange":{"start":"793","end":"892"}}""") }, null, title = "فيديو \"تجربة\"", seconds = seconds)
    fun info(id: String): StreamInfo {
        val v = ItagItem.getItag(136).apply { initStart = 0; initEnd = 792; indexStart = 793; indexEnd = 892; codec = "avc1.4d401f"; width = 1280; height = 720; fps = 25; bitrate = 620000 }
        val a = ItagItem.getItag(140).apply { initStart = 0; initEnd = 728; indexStart = 729; indexEnd = 828; codec = "mp4a.40.2"; bitrate = 68000; sampleRate = 44100; audioChannels = 2 }
        return StreamInfo(ServiceList.YouTube.serviceId, "u", "u", StreamType.VIDEO_STREAM, id, "فيديو \"تجربة\"", 0).apply {
            duration = 10
            subtitles = listOf(org.schabi.newpipe.extractor.stream.SubtitlesStream.Builder().setContent("https://www.youtube.com/api/timedtext?v=$id&lang=en&fmt=ttml", true)
                .setMediaFormat(MediaFormat.TTML).setLanguageCode("en").setAutoGenerated(true).build())
            videoOnlyStreams = listOf(VideoStream.Builder().setId("136").setContent(url("video", 762654, "VISIONOS"), true).setIsVideoOnly(true).setMediaFormat(MediaFormat.MPEG_4).setResolution("720p").setItagItem(v).build())
            audioStreams = listOf(AudioStream.Builder().setId("140").setContent(url("audio", 83943, "VISIONOS"), true).setMediaFormat(MediaFormat.M4A).setAverageBitrate(68).setItagItem(a).build())
        }
    }
}

class ServerTest {
    private val yt = FakeYouTube()
    private var producer = { yt.producer() }
    private fun media(load: (String) -> StreamInfo) = Media(load, { producer() })
    private val file = File.createTempFile("library", ".json").apply { delete() }
    private val showsFile = File.createTempFile("shows", ".json").apply { delete() }
    private var tvs = emptyList<String>()
    private val folder = java.nio.file.Files.createTempDirectory("opening").toFile()
    private val disk = java.nio.file.Files.createTempDirectory("disk").toFile()
    private var disks = listOf(disk)
    private val videos = java.nio.file.Files.createTempDirectory("videos").toFile()
    private val main = media { if (it == "blockedVid0") throw IllegalStateException("Sign in") else yt.info(it) }
    init { SourceStatus.onlyYouTube = false; Http.interceptors.clear(); Http.interceptors += yt.web(); forget() }
    /** Searches are kept for ten minutes, which would carry one test's series into the next. */
    private fun forget() = com.wetube.app.data.YouTubeRepo::class.java.getDeclaredField("searchCache").apply { isAccessible = true }.get(com.wetube.app.data.YouTubeRepo).let { (it as MutableMap<*, *>).clear() }
    private val tvApp = TvApp(File(folder, "tv-app.json"), { emptyList() }, {})
    private val server = Server(listOf(0), main, Api(main, Library(file), {}, null, showsFile, Mine(videos), Movies(File(folder, "movies-folder.txt"), posters = Posters(File(folder, "posters"))) { disks }), Opening(folder), TvRemote(File(folder, "tv.json"), {}) { tvs }, tvApp, { listOf("192.168.1.5") }, {}).apply { start() }
    private val client = HttpClient.newHttpClient()
    private fun call(path: String, body: String? = null, range: String? = null, origin: String? = null): HttpResponse<ByteArray> {
        val b = HttpRequest.newBuilder(URI("http://127.0.0.1:${server.port}$path"))
        range?.let { b.header("Range", it) }
        origin?.let { b.header("Origin", it) }
        if (body != null) b.POST(HttpRequest.BodyPublishers.ofString(body))
        return client.send(b.build(), HttpResponse.BodyHandlers.ofByteArray())
    }
    private fun text(path: String) = call(path).body().toString(Charsets.UTF_8)
    private fun json(path: String, body: JSONObject? = null) = call(path, body?.toString()).let { assertEquals(200, it.statusCode(), it.body().toString(Charsets.UTF_8)); JSONObject(it.body().toString(Charsets.UTF_8)) }
    private fun items(o: JSONObject) = o.getJSONArray("items").map { it as JSONObject }
    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
    private fun play(id: String, again: Boolean = false) = JSONObject().put("item", JSONObject().put("url", "https://www.youtube.com/watch?v=$id").put("title", "…")).put("again", again)
    @AfterTest fun stop() { server.stop(); yt.http.stop(0) }

    @Test fun videoGoesThroughThisComputer() {
        val p = json("/api/play", play("aqz-KE-bpKQ"))
        assertEquals("فيديو \"تجربة\"", p.getJSONObject("item").getString("title")); assertEquals("/mpd/aqz-KE-bpKQ", p.getString("mpd"))
        val mpd = text("/mpd/aqz-KE-bpKQ")
        assertFalse("videoplayback" in mpd, mpd)
        val video = Regex("<BaseURL>(/media/\\d+)</BaseURL>").find(mpd)!!.groupValues[1]
        val r = call(video, range = "bytes=793-892")
        assertEquals(206, r.statusCode())
        assertEquals("bytes 793-892/762654", r.headers().firstValue("Content-Range").get())
        assertEquals("sidx", r.body().copyOfRange(4, 8).toString(Charsets.US_ASCII))
        assertTrue(yt.requests.all { it.startsWith("POST") && "range=793-892" in it && "rn=" in it }, yt.requests.toString())
        assertEquals(762654, call(video).body().size)
    }

    @Test fun filmsOfTheDiskInTheirFolders() {
        fun put(path: String) = File(disk, path).apply { parentFile.mkdirs(); writeBytes(byteArrayOf(1, 2, 3)) }
        fun list(dir: String = "", again: Int = 1) = items(json("/api/movies?dir=$dir&again=$again"))
        fun shown(l: List<JSONObject>) = l.map { if (it.has("folder")) it.getString("name") + "/" + it.getInt("count") else it.getString("title") }
        put("أفلام/The.Matrix.1999.1080p.BluRay.x264-GRP/The.Matrix.1999.1080p.BluRay.x264-GRP.mkv"); put("أفلام/The.Matrix.1999.1080p.BluRay.x264-GRP/sample.mkv"); put("أفلام/The.Matrix.1999.1080p.BluRay.x264-GRP/info.txt")
        put("أفلام/The Sound of Music (1965).mp4"); put("\$RECYCLE.BIN/x.mp4"); put(".Trash/x.mp4"); put("empty/y.txt")
        // Only one folder with films: its content is the first screen.
        assertEquals(listOf("The Matrix (1999)", "The Sound of Music (1965)"), shown(list()))
        put("مسلسلات/ليلى/الموسم 1/Leila.S01E02.720p.mkv"); put("مسلسلات/ليلى/الموسم 1/Leila.S01E10.720p.mkv")
        val top = list(); assertEquals(listOf("أفلام/2", "الموسم 1/2"), shown(top))
        val films = list(top[0].getString("folder"), 0); val eps = list(top[1].getString("folder"), 0)
        assertEquals(listOf("Leila S01E02", "Leila S01E10"), shown(eps))
        fun next(v: JSONObject) = items(json("/api/next", JSONObject().put("item", v))).map { it.getString("title") }
        assertEquals(listOf("Leila S01E10"), next(eps[0])); assertEquals(emptyList(), next(films[0]))
        val link = json("/api/play", JSONObject().put("item", films[1])).getString("mp4"); assertContentEquals(byteArrayOf(1, 2, 3), call(link).body())
        // A film is no song, whatever its name.
        json("/api/change", JSONObject().put("op", "progress").put("url", films[1].getString("url")).put("title", films[1].getString("title")).put("pos", 600_000).put("dur", 9_000_000))
        assertEquals(1, json("/api/library").getJSONArray("progress").length()); assertTrue(Library(file).toJson().getJSONArray("progress").length() == 1)
        // The folder named on the computer takes the disk's place.
        assertEquals(400, call("/api/movies-folder", File(disk, "nowhere").path).statusCode())
        assertEquals(200, call("/api/movies-folder", File(disk, "مسلسلات").path).statusCode()); assertEquals(shown(eps), shown(list(again = 0)))
        assertEquals(200, call("/api/movies-folder", "").statusCode()); assertEquals(shown(top), shown(list(again = 0)))
        // Pulled out: nothing is left of it, and the reason is told.
        disks = emptyList(); assertEquals(0, list(again = 0).size)
        disk.deleteRecursively(); assertEquals(502, call("/api/play", JSONObject().put("item", films[1]).toString()).statusCode()); assertEquals(404, call(link).statusCode())
    }

    /** Only on Windows, where the disks are asked for. */
    @Test fun windowsTellsHowADiskIsConnected() {
        if (!System.getProperty("os.name").startsWith("Windows")) return
        val told = File.listRoots().associate { it.path to ExternalDisks.bus(it.path.take(2)) }
        println("disks: $told"); assertTrue(told.getValue("C:\\") >= 0, told.toString())
        assertTrue(ExternalDisks.find(::println).none { it.path == "C:\\" })
        val m = Movies(File(folder, "chosen.txt")); assertTrue(m.choose("c")); assertEquals("C:\\", m.folder()); assertEquals(listOf(File("C:\\")), m.roots())
    }

    @Test fun filmPosters() {
        fun put(path: String, data: ByteArray = byteArrayOf(1)) = File(disk, path).apply { parentFile.mkdirs(); writeBytes(data) }
        val own = java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(java.awt.image.BufferedImage(40, 60, 1), "png", it) }.toByteArray()
        put("The Matrix (1999)/matrix.mkv"); put("Heat.1995.1080p.mkv"); put("Home/cover.png", own); put("Home/x.mkv"); put("زواج أحمد.mp4")
        val films = items(json("/api/movies?dir=&again=1")).associateBy { it.getString("title") }
        assertEquals(setOf("The Matrix (1999)", "Heat (1995)", "x", "زواج أحمد"), films.keys)
        fun poster(t: String) = call(films.getValue(t).getString("thumb"))
        assertEquals(200, poster("The Matrix (1999)").statusCode()); assertEquals(500, javax.imageio.ImageIO.read(poster("The Matrix (1999)").body().inputStream()).width)
        // Another film of the same name is no answer, and neither question is asked twice.
        assertEquals(404, poster("Heat (1995)").statusCode()); assertEquals(404, poster("Heat (1995)").statusCode())
        assertContentEquals(own, poster("x").body())
        // What may be a family's own video is never looked up.
        assertEquals("", films.getValue("زواج أحمد").getString("thumb")); assertEquals(listOf("The Matrix 1999 film", "Heat 1995 film"), yt.asked.toList())
        yt.offline = true; put("Dune.2021.mkv"); put("Alien.1979.mkv")
        for (f in items(json("/api/movies?dir=&again=1")).filter { "Dune" in it.getString("title") || "Alien" in it.getString("title") }) assertEquals(404, call(f.getString("thumb")).statusCode())
        assertEquals(3, yt.asked.size)
    }

    @Test fun postersFitTheirFilm() {
        assertTrue(Posters.fits("Dune", 2021, "Dune (2021 film)", "2021 film by Denis Villeneuve")); assertFalse(Posters.fits("Dune", 2021, "Dune (1984 film)", "1984 film by David Lynch"))
        assertFalse(Posters.fits("Dune", 2021, "Dune (novel)", "1965 novel by Frank Herbert")); assertTrue(Posters.fits("الفيل الأزرق", 2014, "الفيل الأزرق (فيلم)", "فيلم أُنتج عام 2014"))
        assertFalse(Posters.fits("Alien", null, "Aliens (film)", "1986 film")); assertTrue(Posters.fits("Fast and Furious", 2009, "Fast & Furious (2009 film)", "2009 film by Justin Lin"))
    }

    /** With LIVE set, asks the real Wikipedia; for a machine that reaches it. */
    @Test fun livePosters() {
        if (System.getenv("LIVE") == null) return
        Http.interceptors.clear(); val p = Posters(File(folder, "live"), ::println)
        val got = listOf("The Matrix (1999)", "Inception (2010)", "Dune (2021)", "Titanic (1997)", "Mission Impossible Fallout (2018)", "Gladiator", "الفيل الأزرق (2014)", "Spider-Man (2002)", "Dangal (2016)", "Heat (1995)").associateWith { p.get(it)?.let { d -> javax.imageio.ImageIO.read(d.inputStream()).let { i -> "${i.width}x${i.height}" } } }
        println("posters: $got"); assertTrue(got.values.count { it != null } >= 7, got.toString())
    }

    @Test fun subtitlesBesideAFilm() {
        fun put(path: String, data: ByteArray = byteArrayOf(1)) = File(disk, path).apply { parentFile.mkdirs(); writeBytes(data) }
        fun srt(line: String) = "1\r\n00:00:01,500 --> 00:00:03,000\r\n<i>$line</i>\r\n\r\n2\r\n01:00:04,000 --> 01:00:05,000\r\n{\\an8}$line\r\nثاني\r\n"
        put("A/The.Matrix.1999.1080p.mkv"); put("A/The.Matrix.1999.1080p.en.srt", srt("Hello").toByteArray()); put("A/anything.srt", srt("مرحبا بكم").toByteArray(java.nio.charset.Charset.forName("windows-1256")))
        put("A/Subs/2_French.srt", srt("Bonjour").toByteArray()); put("A/notes.txt")
        put("B/Leila.S01E01.720p.mkv"); put("B/Leila.S01E02.720p.mkv"); put("B/Leila.S01E02.srt", ("\uFEFF" + srt("السلام")).toByteArray()); put("B/other.srt", srt("x").toByteArray())
        fun captions(v: JSONObject) = items(json("/api/captions?url=" + enc(v.getString("url"))))
        fun cues(v: JSONObject, c: JSONObject) = json("/api/caption?url=${enc(v.getString("url"))}&i=${c.getInt("i")}&to=${c.getString("to")}").getJSONArray("cues")
        val top = items(json("/api/movies?dir=&again=1")); val film = top.first { it.has("url") }
        val all = captions(film); assertEquals(listOf("ar", "en", "fr"), all.map { it.getString("lang") }); assertTrue(all.all { it.getString("to").isEmpty() })
        assertEquals("[[1.5,3,\"مرحبا بكم\"],[3604,3605,\"مرحبا بكم\\nثاني\"]]", cues(film, all[0]).toString())
        val eps = items(json("/api/movies?dir=" + top.first { it.has("folder") }.getString("folder")))
        assertEquals(0, captions(eps[0]).size); assertEquals(listOf("ar"), captions(eps[1]).map { it.getString("lang") }); assertEquals("السلام", cues(eps[1], captions(eps[1])[0]).getJSONArray(0).getString(2))
        // Only English: an Arabic translation is offered, as for other videos.
        File(disk, "A/anything.srt").delete(); val c = captions(film)[0]; assertEquals("ar", c.getString("to")); assertEquals("عربي Hello", cues(film, c).getJSONArray(0).getString(2))
    }

    @Test fun filmTitles() {
        for ((a, b) in listOf("1917.2019.720p.WEB-DL" to "1917 (2019)", "2012" to "2012", "Blade Runner 2049 (2017) [2160p]" to "Blade Runner 2049 (2017)", "فيلم_الفيل_الأزرق" to "فيلم الفيل الأزرق", "Mr. Bean" to "Mr. Bean", "Spider-Man.2002.BRRip" to "Spider-Man (2002)", "Web" to "Web",
            "Blade Runner 2049" to "Blade Runner 2049", "2001.A.Space.Odyssey.1968.REMASTERED.1080p.BluRay" to "2001 A Space Odyssey (1968)", "[YTS.MX] Dune (2021) [1080p]" to "Dune (2021)", "www.site.com - Heat.1995.720p" to "Heat (1995)", "فيلم الفيل الأزرق 2014 مترجم كامل HD" to "فيلم الفيل الأزرق (2014)", "Wonder.Woman.1984.2020.WEB-DL" to "Wonder Woman 1984 (2020)"))
            assertEquals(b, Movies.title(a))
    }

    @Test fun ownFilesPlayInOrderAndNothingElseIsHandedOut() {
        val data = ByteArray(1000) { it.toByte() }
        File(videos, "رحلة 10.mkv").writeBytes(data); File(videos, "رحلة 2.mp4").writeBytes(data); File(videos, "notes.txt").writeText("x"); File(videos, ".hidden.mp4").writeText("x")
        File(videos, "مسلسل").mkdir(); File(videos, "مسلسل/الحلقة 1.AVI").writeBytes(data)
        val groups = json("/api/mine").getJSONArray("groups").map { it as JSONObject }
        assertEquals(listOf("", "مسلسل"), groups.map { it.getString("name") })
        val (two, ten) = items(groups[0]); assertEquals(listOf("رحلة 2", "رحلة 10"), listOf(two, ten).map { it.getString("title") }); assertEquals(2, items(groups[0]).size)
        val asked = yt.requests.size
        val p = json("/api/play", JSONObject().put("item", two)); assertFalse(p.getBoolean("episode"))
        val link = p.getString("mp4"); assertTrue(link.endsWith(".mp4"))
        val all = call(link); assertEquals(200, all.statusCode()); assertContentEquals(data, all.body()); assertEquals("video/mp4", all.headers().firstValue("Content-Type").get())
        val part = call(link, range = "bytes=100-199"); assertEquals(206, part.statusCode()); assertContentEquals(data.copyOfRange(100, 200), part.body()); assertEquals("bytes 100-199/1000", part.headers().firstValue("Content-Range").get())
        assertContentEquals(data.copyOfRange(990, 1000), call(link, range = "bytes=-10").body()); assertContentEquals(data.copyOfRange(990, 1000), call(link, range = "bytes=990-").body())
        assertEquals(416, call(link, range = "bytes=1000-").statusCode())
        assertEquals(listOf("رحلة 10"), items(json("/api/next", JSONObject().put("item", two))).map { it.getString("title") })
        // An episode's file name is not searched for on the internet.
        assertEquals(0, items(json("/api/next", JSONObject().put("item", items(groups[1])[0]))).size); assertEquals(asked, yt.requests.size)
        for (bad in listOf("/file/..%2Fnotes.txt", "/file/notes.txt", "/file/")) assertEquals(404, call(bad).statusCode())
        File(videos, "رحلة 2.mp4").delete()
        assertEquals(404, call(link).statusCode()); assertEquals(502, call("/api/play", JSONObject().put("item", two).toString()).statusCode())
    }

    @Test fun reportsWhenYouTubeRefuses() {
        val r = call("/api/play", play("blockedVid0").toString())
        assertEquals(502, r.statusCode()); assertTrue("Sign in" in r.body().toString(Charsets.UTF_8))
    }

    private fun videoKey(path: String = "/mpd/aqz-KE-bpKQ") = Regex("<BaseURL>(/media/\\d+)</BaseURL>").find(text(path))!!.groupValues[1]
    private fun used(name: String) = yt.requests.last().substringAfter("&$name=").substringBefore('&')

    @Test fun aRefusedLinkIsReplacedWithoutTheTvNoticing() {
        val key = videoKey()
        assertEquals(206, call(key, range = "bytes=0-99").statusCode()); assertEquals("IOS_PRODUCER", used("c"))
        yt.refuse = { it["c"] == "IOS_PRODUCER" }
        val r = call(key, range = "bytes=793-892")
        assertEquals(206, r.statusCode()); assertEquals("VISIONOS", used("c"))
        assertEquals("sidx", r.body().copyOfRange(4, 8).toString(Charsets.US_ASCII))
        // Every link known so far stops working: new ones are asked for.
        val last = used("n").toInt()
        yt.refuse = { it["n"]!!.toInt() <= last }
        assertEquals(206, call(key, range = "bytes=893-999").statusCode())
        assertTrue(used("n").toInt() > last)
    }

    @Test fun givesUpWhenEveryLinkIsRefused() {
        val key = videoKey(); yt.refuse = { true }
        val r = call(key, range = "bytes=0-99")
        assertEquals(502, r.statusCode()); assertTrue("403" in r.body().toString(Charsets.UTF_8))
        assertTrue(yt.requests.size <= 4, yt.requests.toString())
    }

    @Test fun worksWithoutTheSecondClient() {
        producer = { error("UNPLAYABLE") }
        assertEquals(206, call(videoKey(), range = "bytes=0-99").statusCode()); assertEquals("VISIONOS", used("c"))
    }

    @Test fun askingAgainStartsWithTheOtherStreams() {
        videoKey(); json("/api/play", play("aqz-KE-bpKQ", true))
        call(videoKey(), range = "bytes=0-99"); assertEquals("VISIONOS", used("c"))
    }

    @Test fun linkFromTheComputer() {
        assertEquals(400, call("/api/select", "https://example.com/").statusCode())
        assertEquals(200, call("/api/select", "https://youtu.be/dQw4w9WgXcQ?si=x").statusCode())
        assertTrue("dQw4w9WgXcQ" in text("/api/state"))
        assertEquals(200, call("/api/select", "مسلسل ليالي").statusCode()); assertEquals("مسلسل ليالي", json("/api/state").getString("search"))
        for (s in listOf("https://www.youtube.com/watch?app=desktop&v=dQw4w9WgXcQ&t=3", "https://m.youtube.com/shorts/dQw4w9WgXcQ", "dQw4w9WgXcQ")) assertEquals("dQw4w9WgXcQ", Media.videoId(s))
    }

    @Test fun searchReadsOnAndFindsTheSeries() {
        val r = json("/api/search?q=" + enc("مسلسل مترجم الحلقة"))
        assertEquals("مسلسل ليالي الشمال", r.getJSONArray("series").getJSONObject(0).getString("name"))
        assertTrue(items(r).last().getLong("duration") < 240, "short clips last")
        val plain = json("/api/search?q=" + enc("طبخ")); assertEquals(15, items(plain).size)
        val more = json("/api/more?key=" + plain.getString("more")); assertEquals(15, items(more).size); assertTrue(more.has("more"))
        assertTrue(items(json("/api/search?q=" + enc("طبخ") + "&length=MEDIUM")).all { it.getLong("duration") in 240..1200 })
        assertEquals(502, call("/api/search?q=").statusCode())
    }

    @Test fun allEpisodesInOrder() {
        val seed = items(json("/api/search?q=" + enc("مسلسل مترجم الحلقة"))).first { "الحلقة 3 " in it.getString("title") }
        var r = json("/api/series", seed)
        val end = System.currentTimeMillis() + 20_000
        while (!r.getBoolean("done") && System.currentTimeMillis() < end) { Thread.sleep(100); r = json("/api/series", seed) }
        assertEquals((1..12).toList(), items(r).map { it.getInt("ep") })
        val next = json("/api/next", JSONObject().put("item", seed))
        assertTrue("الحلقة 4 " in items(next).first().getString("title"), next.toString()); assertEquals(4, next.getInt("ep"))
        val last = JSONObject(seed.toString()).put("title", "مسلسل ليالي الشمال الحلقة 12 مترجمة").put("url", "https://www.dailymotion.com/video/s12")
        assertEquals(13, json("/api/next", JSONObject().put("item", last)).getInt("missing"))
    }

    @Test fun savedSeriesGrowsByItself() {
        val seed = items(json("/api/search?q=" + enc("مسلسل مترجم الحلقة"))).first { "الحلقة 3 " in it.getString("title") }
        fun folder() = json("/api/library").getJSONArray("shows").map { it as JSONObject }
        fun wait(ok: () -> Boolean) { val end = System.currentTimeMillis() + 20_000; while (!ok()) { assertTrue(System.currentTimeMillis() < end); Thread.sleep(100) } }
        assertEquals(0, folder().size)
        json("/api/change", JSONObject().put("op", "showSave").put("item", seed).put("name", "ليالي")); json("/api/change", JSONObject().put("op", "showSave").put("item", seed))
        wait { json("/api/series", seed).getBoolean("done") }
        assertEquals((1..12).toList(), items(json("/api/series", seed)).map { it.getInt("ep") })
        folder().single().let { assertEquals("ليالي", it.getString("name")); assertEquals(12, it.getInt("count")); assertEquals(0, it.getInt("fresh"), "nothing is new at first") }
        // Episode 13 comes out; another look finds it, and the last one watched leads to it.
        yt.last = 13; forget()
        val again = Api(main, Library(file), {}, null, showsFile)
        val s = again.shows.of(com.wetube.app.data.VideoItem.fromJson(seed))!!
        assertEquals(0, again.shows.due().size); assertEquals(1, again.shows.due(System.currentTimeMillis() + 4 * 3600_000).size)
        kotlinx.coroutines.runBlocking { again.shows.refresh(s) }
        val f = again.answer("library", emptyMap()) { JSONObject() }!!
        f.getJSONArray("shows").getJSONObject(0).let { assertEquals(13, it.getInt("count")); assertEquals(1, it.getInt("fresh")); assertEquals(13, it.getInt("last")) }
        assertTrue("الحلقة 13 " in f.getJSONArray("follows").getJSONArray(0).getJSONObject(1).getString("title"))
        val page = again.answer("series", emptyMap()) { seed }!!; assertEquals(listOf(13), items(page).filter { it.getBoolean("fresh") }.map { it.getInt("ep") })
        val id = page.getString("saved")
        assertEquals(0, again.answer("change", emptyMap()) { JSONObject().put("op", "showSeen").put("id", id) }!!.getJSONArray("shows").getJSONObject(0).getInt("fresh"))
        assertEquals(0, again.answer("change", emptyMap()) { JSONObject().put("op", "showDrop").put("id", id) }!!.getJSONArray("shows").length())
        showsFile.delete()
    }

    @Test fun channelWithMoreVideos() {
        val u = enc("https://www.dailymotion.com/ch12"); val c = json("/api/channel?url=$u")
        assertEquals("قناة الدراما", c.getJSONObject("channel").getString("name")); assertEquals(20, items(c).size)
        val more = json("/api/more?key=" + c.getString("more")); assertEquals(20, items(more).size); assertFalse(more.has("more"))
    }

    @Test fun broadcastPiecesAreAskedForAsTheyAre() {
        val address = "http://127.0.0.1:${yt.http.address.port}/videoplayback/live/master.m3u8"
        val m = Media({ StreamInfo(ServiceList.YouTube.serviceId, "u", "u", StreamType.LIVE_STREAM, it, "x", 0) }, { Producer.Answer(emptyList(), address, live = true) })
        val master = m.hls(checkNotNull(m.resolve("liveliveliv").hls).substringAfterLast('/').substringBefore('.'))!!
        val list = m.hls(master.lines().first { it.startsWith("/hls/") }.substringAfterLast('/').substringBefore('.'))!!
        m.open(list.lines().first { it.startsWith("/media/") }.substringAfterLast('/').substringBefore('.'), null)!!.use { assertEquals(200, it.code); assertEquals(0x47, it.body.bytes()[0].toInt()) }
    }

    @Test fun anotherSitesVideoGoesThroughThisComputer() {
        val p = json("/api/play", JSONObject().put("item", JSONObject().put("url", "https://www.dailymotion.com/video/v11").put("title", "x")))
        assertEquals("Dailymotion", p.getString("source"))
        val master = text(p.getString("hls")); assertFalse("/hls/part" in master || "http" in master, master)
        val list = text(master.lines().first { it.startsWith("/hls/") }); val part = list.lines().first { it.startsWith("/media/") }
        assertTrue(part.endsWith(".ts")); assertEquals(0x47, call(part).body()[0].toInt())
    }

    @Test fun listsAreKeptAndGuarded() {
        val v = JSONObject().put("url", "https://www.youtube.com/watch?v=aqz-KE-bpKQ").put("title", "أ")
        fun change(op: String, vararg o: Pair<String, Any>) = json("/api/change", JSONObject(mapOf("op" to op) + o))
        val id = change("createList", "name" to "عائلتي", "item" to v).getJSONArray("playlists").getJSONObject(0).getString("id")
        change("add", "id" to id, "item" to v); change("subscribe", "channel" to Channel("u", "ق", null).toJson()); change("watched", "item" to v)
        change("progress", "url" to "u1", "pos" to 60_000, "dur" to 600_000); change("progress", "url" to "u2", "pos" to 599_000, "dur" to 600_000)
        change("settings", "accent" to 3)
        val again = Library(file).toJson()
        assertEquals(1, again.getJSONArray("playlists").getJSONObject(0).getJSONArray("items").length()); assertEquals(1, again.getJSONArray("subs").length())
        assertEquals("""[["u1",60000,0.1],["u2",0,1]]""", again.getJSONArray("progress").toString().replace("1.0]", "1]"))
        assertEquals(3, again.getJSONObject("settings").getInt("accent")); assertTrue(again.getJSONObject("settings").getBoolean("autoplay"))
        assertEquals(403, call("/api/change", """{"op":"clearHistory"}""", origin = "https://evil.example").statusCode())
        file.writeText("broken"); Library(file); assertFalse(file.exists())
        file.absoluteFile.parentFile.listFiles { f -> f.name.startsWith(file.name) }!!.forEach { it.delete() }
    }

    @Test fun onlyYouTubeIsAsked() {
        SourceStatus.onlyYouTube = true
        assertEquals(502, call("/api/search?q=" + enc("طبخ")).statusCode(), "the stand-in site must not answer")
        assertEquals(400, call("/api/select", "https://www.dailymotion.com/video/v11").statusCode())
        assertEquals(0, items(json("/api/home")).size)
    }

    @Test fun captionsWithArabicTranslation() {
        val u = enc("https://www.youtube.com/watch?v=aqz-KE-bpKQ")
        val l = items(json("/api/captions?url=$u")); assertEquals(listOf("ar", "en"), l.map { it.getString("lang") }); assertEquals("ar", l[0].getString("to"))
        val c = json("/api/caption?url=$u&i=0&to=ar").getJSONArray("cues"); assertEquals(35, c.length())
        for (i in 0..34) assertEquals("عربي It's line $i", c.getJSONArray(i).getString(2), "every line keeps its place"); assertEquals(68.0, c.getJSONArray(34).getDouble(0))
        val asked = yt.translated.get(); json("/api/caption?url=$u&i=0&to=ar"); assertEquals(asked, yt.translated.get(), "kept")
        // The first link answers with nothing, as YouTube does without its token; the second works.
        val t = "https://www.youtube.com/api/timedtext?v="
        val two = Captions.merge(listOf(Caption("en", true, t + "a&empty=1")), listOf(Caption("en", true, t + "b"), Caption("ur", true, t + "c")))
        assertEquals(listOf("en", "ur"), two.map { it.lang }); assertEquals(35, Captions.read(two[0], "").length())
        yt.noTranslate = true; yt.tubeTranslates = true; assertTrue("العربية" in Captions.read(Caption("en", true, t + "d"), "ar").getJSONArray(0).getString(2), "YouTube's own as the last way")
        assertEquals(listOf(1.5, 4.0), Captions.parse("<timedtext><body><p t=\"1500\" d=\"2500\"><s>Hi</s><s> you</s></p></body></timedtext>").single().let { listOf(it.from, it.to) })
        val en = json("/api/caption?url=$u&i=0&to=").getJSONArray("cues").getJSONArray(1)
        assertEquals("[2,4,\"It's line 1\"]", en.toString(), "ends when the next begins, and is readable")
        assertEquals(listOf("ar"), Captions.list(listOf(Caption("ar", false, "u")), false).map { (it as JSONObject).getString("lang") })
    }

    @Test fun aPhoneIsTheRemote() {
        assertFalse(json("/api/button").getJSONArray("presses").any())
        assertEquals(500, call("/api/button", "format").statusCode())
        val waiting = java.util.concurrent.CompletableFuture.supplyAsync { json("/api/button?after=0") }
        Thread.sleep(200); assertTrue(JSONObject(call("/api/button", "left").body().toString(Charsets.UTF_8)).getBoolean("heard"))
        assertEquals("left", waiting.get().getJSONArray("presses").getString(0))
        call("/api/button", "ok"); call("/api/button", "up")
        assertEquals("""["ok","up"]""", json("/api/button?after=1").getJSONArray("presses").toString())
    }

    @Test fun theNextVideoIsReadyOnce() {
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        val m = media { asked += it; Thread.sleep(300); yt.info(it) }
        for (i in 1..3) m.warm("aqz-KE-bpKQ")
        Thread.sleep(100); m.resolve("aqz-KE-bpKQ"); assertEquals(1, asked.size)
        for (i in 10..40) { m.warm("aqz-KE-bp$i"); Thread.sleep(20) }
        Thread.sleep(1200); assertTrue(asked.size <= 9, "asks YouTube little: $asked")
    }

    @Test fun aRefusalMakesYouTubeRest() {
        val repo = com.wetube.app.data.YouTubeRepo; val asked = com.wetube.app.net.Asked
        try {
            repo.noteWorks(); asked.forget()
            var tries = 0; var loads = 0
            val m = Media({ loads++; val e = IllegalStateException("LOGIN_REQUIRED: not a bot"); repo.noteError(e); throw e }, { tries++; throw IllegalStateException("LOGIN_REQUIRED: not a bot") })
            assertFails { m.resolve("aqz-KE-bpKQ") }; assertEquals(1, tries); assertEquals(1, loads)
            assertTrue(repo.youTubeResting); assertTrue(repo.saving)
            // The viewer tries again: one quick request, and the rest does not grow.
            val until = repo.blockedUntil
            assertFails { m.resolve("aqz-KE-bpKQ", again = true) }; assertEquals(2, tries); assertEquals(1, loads); assertEquals(until, repo.blockedUntil)
            m.warm("aqz-KE-bp11"); m.warm("aqz-KE-bp12", sure = false); Thread.sleep(200); assertEquals(2, tries)
            // Refused again after the rest: a longer one.
            repo.blockedUntil = 0; repo.noteError(IllegalStateException("not a bot")); assertTrue(repo.blockedUntil - System.currentTimeMillis() > 50 * 60_000)
            repo.noteWorks(); assertFalse(repo.saving)
            // Resting on many videos asks for only a few.
            var guesses = 0
            val g = Media({ yt.info(it) }, { guesses++; yt.producer(10) })
            for (i in 10..29) { g.warm("aqz-KE-bp$i", sure = false); Thread.sleep(60) }
            Thread.sleep(300); assertTrue(guesses in 1..5, "$guesses")
            repeat(200) { asked.count("www.youtube.com"); asked.count("rr1.googlevideo.com") }
            assertEquals(200, asked.lastHour()); assertTrue(repo.saving); assertFalse(repo.youTubeResting)
        } finally { repo.noteWorks(); asked.forget() }
    }

    @Test fun playsBeforeTheDetailsAreKnown() {
        var loads = 0
        val m = Media({ loads++; yt.info(it) }, { yt.producer(10) }, wanted = { 480 })
        val p = m.resolve("aqz-KE-bpKQ")
        assertTrue(p.short); assertEquals(0, loads)
        val video = Regex("/media/(\\d+)").findAll(p.mpd!!).map { it.groupValues[1] }.toList()
        // The height the viewer chose is on the computer before the TV asks; the same bytes come without another request.
        fun read(k: String, r: String) = m.open(k, r)!!.use { it.code to it.body.bytes() }
        val (code, own) = read(video[1], "bytes=100-90000"); assertEquals(206, code)
        assertContentEquals(javaClass.getResourceAsStream("/web/test-video.mp4")!!.readBytes().copyOfRange(100, 90001), own)
        assertEquals(1, yt.requests.count { "itag=135" in it }); assertEquals(0, yt.requests.count { "itag=136" in it })
        read(video[0], "bytes=0-99"); assertEquals(1, yt.requests.count { "itag=136" in it })
        val full = m.details("aqz-KE-bpKQ"); assertEquals(1, loads); assertEquals("en", full.captions.single().lang)
        assertEquals(p.mpd, m.resolve("aqz-KE-bpKQ").mpd); m.details("aqz-KE-bpKQ"); assertEquals(1, loads)
    }

    @Test fun aRefusedBeginningIsAskedForAgain() {
        val m = Media({ yt.info(it) }, { yt.producer(10) })
        yt.refuse = { true }
        val key = Regex("/media/(\\d+)").find(m.resolve("aqz-KE-bpKQ").mpd!!)!!.groupValues[1]
        Thread.sleep(500); yt.refuse = { false }
        // The beginning never came: the ordinary way still brings the bytes.
        m.open(key, "bytes=0-99")!!.use { assertEquals(206, it.code); assertEquals(100, it.body.bytes().size) }
    }

    @Test fun searchesAreKept() {
        for (t in listOf("طبخ", "أخبار", "طبخ")) json("/api/change", JSONObject().put("op", "searched").put("text", t))
        assertEquals("""["طبخ","أخبار"]""", Library(file).toJson().getJSONArray("searches").toString())
        assertEquals("""["أخبار"]""", json("/api/change", JSONObject().put("op", "forget").put("text", "طبخ")).getJSONArray("searches").toString())
        assertEquals(0, json("/api/change", JSONObject().put("op", "forget")).getJSONArray("searches").length())
    }

    @Test fun openingSound() {
        assertEquals("/opening.mp3", json("/api/state").getString("opening")); assertEquals("audio/mpeg", call("/opening.mp3").headers().firstValue("Content-Type").get()); assertEquals(404, call("/opening-sound").statusCode())
        assertEquals(400, call("/api/opening?name=a.exe", "x").statusCode())
        assertEquals(200, call("/api/opening?name=" + enc("صوتي.MP3"), "0123456789").statusCode())
        val r = call(json("/api/state").getString("opening"), range = "bytes=2-4")
        assertEquals(206, r.statusCode()); assertEquals("234", r.body().toString(Charsets.UTF_8)); assertEquals("audio/mpeg", r.headers().firstValue("Content-Type").get())
        call("/api/opening?name=b.wav", "wav"); assertEquals(1, folder.listFiles()!!.size)
        call("/api/opening", ""); assertEquals("/opening.mp3", json("/api/state").getString("opening")); folder.delete()
    }

    private fun pressed(): String {
        call("/api/ok", ""); var s = "connecting"
        for (i in 1..80) { s = json("/api/ok").getString("step"); if (s != "connecting" && s != "asking") return s; Thread.sleep(50) }
        return s
    }

    @Test fun pressesOkOnTheTv() {
        assertEquals("none", json("/api/ok").getString("step"))
        assertEquals("failed", pressed())
        assertFalse(json("/api/pointer", JSONObject().put("dx", 12).put("times", 1)).getBoolean("ok"), "never asks the viewer")
        FakeTv().use { tv ->
            // The first door is closed, as on older TVs.
            tvs = listOf("wss://127.0.0.1:1/", tv.address)
            tv.allow = false; assertEquals("refused", pressed()); assertTrue(json("/api/state").getBoolean("okRefused"))
            tv.allow = true; assertEquals("refused", pressed()); assertEquals(1, tv.questions.get())
            call("/api/ok-again", ""); assertFalse(json("/api/state").getBoolean("okRefused"))
            assertEquals("pressed", pressed()); assertEquals("type:button\nname:ENTER\n\n", tv.input.poll(2, java.util.concurrent.TimeUnit.SECONDS))
            call("/"); assertEquals("pressed", pressed()); assertEquals("type:button\nname:ENTER\n\n", tv.input.poll(2, java.util.concurrent.TimeUnit.SECONDS)); assertEquals(2, tv.questions.get(), "asked only once after yes")
            // The pointer, for the microphone key of the TV's keyboard.
            assertTrue(json("/api/pointer", JSONObject().put("dx", 12).put("dy", 0).put("times", 3).put("click", true)).getBoolean("ok"))
            assertEquals(List(3) { "type:move\ndx:12\ndy:0\ndown:0\n\n" } + "type:click\n\n", List(4) { tv.input.poll(2, java.util.concurrent.TimeUnit.SECONDS) }); assertEquals(2, tv.questions.get())
        }
    }

    @Test fun aTakenPortIsSkipped() {
        java.net.ServerSocket(0).use { taken ->
            val two = Server(listOf(0, taken.localPort), main, Api(main, Library(file), {}), Opening(folder), TvRemote(File(folder, "tv.json"), {}) { tvs }, tvApp, { listOf("192.168.1.5") }, {})
            two.start(); assertNotEquals(taken.localPort, two.port); two.stop()
            assertFails { Server(listOf(taken.localPort), main, Api(main, Library(file), {}), Opening(folder), TvRemote(File(folder, "tv.json"), {}) { tvs }, tvApp, { emptyList() }, {}) }
        }
    }

    @Test fun onlyTheHomeNetwork() {
        val home = InetAddress.getByName("192.168.1.9")
        assertTrue(Server.allowed(home, "192.168.1.5:8787"))
        assertFalse(Server.allowed(home, "evil.example:8787"))
        assertFalse(Server.allowed(InetAddress.getByName("8.8.8.8"), "192.168.1.5:8787"))
        assertEquals(404, call("/media/99").statusCode()); assertEquals(404, call("/../build.gradle.kts").statusCode())
    }

    @Test fun picturesAutostartAndLightMode() {
        assertEquals(404, call("/pic?w=576&u=" + enc("http://192.168.8.1/x.jpg")).statusCode())
        assertTrue("data-pics=\"\"" in text("/")) // one port only here
        assertTrue(json("/api/state").isNull("autostart")); assertEquals(200, call("/api/autostart", "off").statusCode())
        assertEquals(403, call("/api/autostart", "on", origin = "http://evil.com").statusCode())
        assertTrue(json("/api/change", JSONObject().put("op", "settings").put("light", true)).getJSONObject("settings").getBoolean("light"))
        assertTrue(Library(file).toJson().getJSONObject("settings").getBoolean("light"))
    }
}

/** For trying the pages in a browser with the stand-in YouTube. */
fun main() {
    SourceStatus.onlyYouTube = false
    val yt = FakeYouTube()
    // REFUSE=6: links stop working after six requests each, to watch the player carry on.
    val limit = System.getenv("REFUSE")?.toInt(); val uses = java.util.concurrent.ConcurrentHashMap<String, Int>()
    if (limit != null) yt.refuse = { uses.merge(it["n"]!!, 1, Int::plus)!! > limit }
    Http.interceptors += yt.web()
    // ASK=ms: a stand-in TV whose viewer says yes after that long. Prints each press.
    val tv = System.getenv("ASK")?.toLong()?.let { ms -> FakeTv(ms) }; val door = listOfNotNull(tv?.address)
    if (tv != null) Thread { while (true) println("FAKE TV " + tv.input.take().replace("\n", " ")) }.apply { isDaemon = true }.start()
    val library = Library(File(System.getenv("LIBRARY") ?: "/tmp/wetube-library.json"))
    // SLOW=1: answers take about as long as YouTube's do. OLD=1: without the quick answer.
    val slow = System.getenv("SLOW") != null; val seconds = if (System.getenv("OLD") != null) 0L else 70L
    if (slow) yt.wait = 350
    val media = Media({ if (slow) Thread.sleep(2200); if (it.startsWith("blocked")) error("Sign in") else yt.info(it) }, { if (slow) Thread.sleep(450); if (it.startsWith("blocked")) error("Sign in"); yt.producer(seconds) }, ::println, { library.quality })
    // DEVTV: a stand-in TV in Developer Mode too, passphrase 7B2F1A.
    val dev = System.getenv("DEVTV")?.let { FakeDevTv(java.nio.file.Files.createTempDirectory("devtv").toFile()) }
    Server((System.getenv("PORT")?.toInt() ?: 8799).let { if (System.getenv("PICS") != null) listOf(it, it + 1) else listOf(it) }, media, Api(media, library, ::println, null, System.getenv("SHOWS")?.let(::File), System.getenv("MINE")?.let { Mine(File(it)) }, Movies(File("/tmp/wetube-movies-folder.txt"), ::println, Posters(File("/tmp/wetube-posters"))) { listOfNotNull(System.getenv("DISK")?.let(::File)?.takeIf { it.isDirectory }) }).also { if (System.getenv("WATCH") != null) it.watchShows() }, Opening(File(System.getenv("OPENING") ?: "/tmp/wetube-opening")), TvRemote(File(System.getenv("OPENING") ?: "/tmp/wetube-opening", "tv.json"), ::println) { door }, TvApp(File("/tmp/wetube-tvapp-${ProcessHandle.current().pid()}.json"), { emptyList() }, ::println, dev?.sshPort ?: 1, dev?.keyPort ?: 1, dev?.renewAt ?: "http://127.0.0.1:1/"), { listOf("192.168.1.5") }, ::println, System.getenv("PICS")?.let { Pictures(File(it)) }).start(); Thread.currentThread().join()
}
