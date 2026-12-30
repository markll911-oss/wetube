package com.wetube.tv

import com.wetube.app.data.SourceStatus
import com.wetube.app.net.NewPipeDownloader
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/** Shown on every page, so it is clear which copy answers. Raise it with each package. */
const val VERSION = 32

private const val PORT = 8787

/** The usual web port, so the TV address needs no number. Skipped when another program uses it. */
private const val WEB_PORT = 80

/** This computer's home network addresses, real network cards before virtual ones. */
fun homeAddresses(): List<String> = NetworkInterface.networkInterfaces().toList()
    .filter { it.isUp && !it.isLoopback }
    .sortedBy { n -> if (n.isVirtual || Regex("virtual|vmware|hyper-v|vethernet|wsl|docker|vpn|tap", RegexOption.IGNORE_CASE).containsMatchIn(n.displayName + n.name)) 1 else 0 }
    .flatMap { it.inetAddresses.toList() }
    .filter { it is Inet4Address && it.isSiteLocalAddress }
    .map { it.hostAddress }

/** [args]: "quiet" when Windows opened it, so no page comes up on the computer. */
fun main(args: Array<String>) {
    System.setProperty("java.awt.headless", "true") // pictures are only computed here, never shown
    val quiet = "quiet" in args
    val file = File("wetube-log.txt")
    val log = { s: String ->
        val line = "${LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS)} $s"
        println(line)
        synchronized(file) { runCatching { file.appendText(line + "\n") } }
        Unit
    }
    NewPipe.init(NewPipeDownloader(), Localization("ar", "SA"), ContentCountry("SA"))
    log("WeTube version $VERSION")
    com.wetube.app.data.YouTubeRepo.log = log
    // The main port decides: a second copy must not start just because port 80 is free.
    if (!free(PORT)) {
        closeOlderCopies(log)
        for (i in 1..20) if (!free(PORT)) Thread.sleep(250)
    }
    if (!free(PORT)) {
        log("NOT STARTED: port $PORT is taken by another program. Close every black WeTube window, then open WeTube.bat again.")
        explain()
        return
    }
    val library = Library(File(dataFolder(), "library.json"))
    val account = Account(File(dataFolder(), "account"), log).apply { prepare() }
    val media = Media(log = log, wanted = { library.quality }, account = account)
    val api = Api(media, library, log, File(dataFolder(), "screens.json"), File(dataFolder(), "shows.json"), Mine(videosFolder()), Movies(File(dataFolder(), "movies-folder.txt"), log, Posters(File(dataFolder(), "posters"), log)))
    Thread {
        // Right after Windows starts, the network is often not there yet.
        for (i in 1..60) if (quiet && homeAddresses().isEmpty()) Thread.sleep(1000)
        api.getReady()
        api.watchShows()
        SourceStatus.refresh()
    }.apply { isDaemon = true }.start()
    val awake = Awake(log).apply { start() }
    val startup = Startup.here(dataFolder(), log).apply { prepare() }
    val app = TvApp(File(dataFolder(), "tv-app.json"), { homeAddresses().map { "$it:$PORT" } }, log).apply { keepAlive() }
    Server(listOf(PORT, WEB_PORT), media, api, Opening(dataFolder()), TvRemote(File(dataFolder(), "tv-remote.json"), log), app, ::homeAddresses, log, Pictures(File(dataFolder(), "pictures")), startup, awake::used, account).start()
    log("WeTube started: " + homeAddresses().joinToString { "http://$it:$PORT" })
    if (!quiet) openSetup()
    Thread.currentThread().join()
}

/** On Windows a folder beside the viewer's other videos; elsewhere with WeTube's own files. */
private fun videosFolder() = if (System.getProperty("os.name").startsWith("Windows")) File(System.getProperty("user.home"), "Videos/WeTube") else File(dataFolder(), "videos")

/** Outside the program's folder, so a new version keeps the lists. */
private fun dataFolder() = File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "WeTube-TV").apply { mkdirs() }

private fun free(port: Int) = runCatching { java.net.ServerSocket(port).close() }.isSuccess

/** Ends copies of this program that are still running, usually the version before. Told by the files around their Java. */
private fun closeOlderCopies(log: (String) -> Unit) = ProcessHandle.allProcesses().filter { it.pid() != ProcessHandle.current().pid() }.forEach { p ->
    val java = p.info().command().orElse(null)?.let(::File) ?: return@forEach
    // <folder>/runtime/bin/java.exe beside <folder>/lib/wetube-tv.jar
    val folder = java.parentFile?.parentFile?.takeIf { it.name == "runtime" }?.parentFile ?: return@forEach
    if (File(folder, "lib/wetube-tv.jar").exists()) log("closing the copy running from $folder: ${p.destroy()}")
}

/** The port is not ours, so the reason is shown from a file. */
private fun explain() {
    val page = File(dataFolder(), "not-started.html")
    page.writeText("""<!DOCTYPE html><html lang="ar" dir="rtl"><meta charset="utf-8"><title>WeTube لم يبدأ</title>
        <body style="font:20px/1.8 sans-serif;max-width:640px;margin:60px auto;padding:0 20px"><h1>WeTube لم يبدأ</h1>
        <p>برنامج آخر على هذا الكمبيوتر يستخدم المنفذ $PORT. أغلق كل نوافذ WeTube السوداء، ثم افتح WeTube.bat من جديد.</p>""")
    open(page.toURI().toString())
}

private fun openSetup() = open("http://localhost:$PORT/setup")

private fun open(address: String) {
    if (WINDOWS)
        runCatching { ProcessBuilder("cmd", "/c", "start", "", address).start() }
}
