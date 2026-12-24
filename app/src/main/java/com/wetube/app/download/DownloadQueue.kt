package com.wetube.app.download

import com.wetube.app.data.t
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.wetube.app.data.Dailymotion
import com.wetube.app.data.DownloadKind
import com.wetube.app.data.DownloadedFile
import com.wetube.app.data.LibraryStore
import com.wetube.app.data.Streams
import com.wetube.app.data.VideoItem
import com.wetube.app.data.YouTubeRepo
import com.wetube.app.net.Http
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

enum class JobState { QUEUED, RUNNING, PAUSED, DONE, FAILED, CANCELLED }

data class DownloadJob(
    val id: String,
    val item: VideoItem,
    val kind: DownloadKind,
    /** Wanted video height for VIDEO downloads (0 = best available). */
    val height: Int = 0,
    val state: JobState = JobState.QUEUED,
    val progress: Float = 0f,
    val stage: String = t("في الانتظار", "Waiting"),
    val error: String? = null,
    /** Playlist the finished file is added to (chosen in the Download dialog). */
    val playlistId: String? = null,
    /** Sub-folder to save into (a series' name), so a whole series sits in its own folder. */
    val folder: String? = null,
)

/** A simple sequential download queue; the work runs inside [DownloadService]. */
object DownloadQueue {
    private val _jobs = MutableStateFlow<List<DownloadJob>>(emptyList())
    val jobs: StateFlow<List<DownloadJob>> = _jobs

    @Volatile private var cancelId: String? = null
    @Volatile private var pauseId: String? = null

    /** Last playlist picked in the Download dialog, offered again next time. */
    @Volatile var lastPlaylistId: String? = null

    fun enqueue(context: Context, item: VideoItem, kind: DownloadKind, height: Int = 0, playlistId: String? = null, folder: String? = null) {
        // Episodes of a series (a playlist made by "Download whole series") go into a folder named after it.
        val sub = folder ?: playlistId?.let { pid -> LibraryStore.playlists.value.firstOrNull { it.id == pid && it.keep }?.name }
        val job = DownloadJob(UUID.randomUUID().toString(), item, kind, height, playlistId = playlistId,
            folder = sub?.let { safeName(it) })
        synchronized(this) { _jobs.value = _jobs.value + job; save() }
        runCatching { ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java)) }
    }

    /** The thread running the current download, so pause/cancel can stop it at once (even mid-wait or mid-join). */
    @Volatile private var runner: Thread? = null

    /** Stop the running download right away: break its connection and wake it from any wait. */
    private fun stopNow(id: String, stage: String) {
        update(id, force = true) { it.copy(stage = stage) }
        currentCall?.cancel()
        runner?.interrupt()
    }

    fun cancel(id: String) {
        val j = _jobs.value.find { it.id == id } ?: return
        if (j.state == JobState.RUNNING) { cancelId = id; stopNow(id, t("جارٍ الإلغاء…", "Cancelling…")) }
        else if (j.state == JobState.QUEUED || j.state == JobState.PAUSED) {
            update(id) { it.copy(state = JobState.CANCELLED, stage = t("أُلغي", "Cancelled")) }
            appContext?.let { workDir(it, id).deleteRecursively() }
        }
    }

    /** Stops a download but keeps what was already fetched, so [resume] continues from there. */
    fun pause(id: String) {
        val j = _jobs.value.find { it.id == id } ?: return
        if (j.state == JobState.RUNNING) { pauseId = id; stopNow(id, t("جارٍ الإيقاف…", "Pausing…")) }
        else if (j.state == JobState.QUEUED) update(id) { it.copy(state = JobState.PAUSED, stage = t("متوقف مؤقتًا", "Paused")) }
    }

    /** An error the download itself did not handle: shown as a failed download instead of closing the app. */
    internal fun failUnexpected(id: String, e: Throwable) {
        update(id) { it.copy(state = JobState.FAILED, error = e.message ?: e.javaClass.simpleName,
            stage = t("فشل التحميل — اضغط إعادة المحاولة", "Download failed — tap retry")) }
    }

    /** Android's daily time limit for background downloads was reached: pause the running one (resume it later). */
    internal fun pauseForTimeLimit() {
        _jobs.value.firstOrNull { it.state == JobState.RUNNING }?.let { pauseId = it.id; currentCall?.cancel(); runner?.interrupt() }
    }

    fun resume(context: Context, id: String) {
        val j = _jobs.value.find { it.id == id } ?: return
        if (j.state != JobState.PAUSED) return
        update(id) { it.copy(state = JobState.QUEUED, stage = t("في الانتظار", "Waiting")) }
        runCatching { ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java)) }
    }

    fun clearFinished() = synchronized(this) {
        _jobs.value = _jobs.value.filter { it.state == JobState.QUEUED || it.state == JobState.RUNNING || it.state == JobState.PAUSED }
        save()
    }

    fun retry(context: Context, id: String) {
        val j = _jobs.value.find { it.id == id } ?: return
        update(id) { it.copy(state = JobState.QUEUED, progress = 0f, error = null, stage = t("في الانتظار", "Waiting")) }
        runCatching { ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java)) }
    }

    /** Shows why queued downloads are waiting (Wi-Fi only / night only). */
    internal fun setWaiting(why: String) = synchronized(this) {
        _jobs.value = _jobs.value.map { if (it.state == JobState.QUEUED) it.copy(stage = why) else it }
    }

    internal fun nextQueued(): DownloadJob? = _jobs.value.firstOrNull { it.state == JobState.QUEUED }

    /** When each job last changed on screen: progress-only changes are shown at most ~2 times a second. */
    private val lastEmit = HashMap<String, Long>()

    internal fun update(id: String, force: Boolean = false, f: (DownloadJob) -> DownloadJob) = synchronized(this) {
        val before = _jobs.value.find { it.id == id } ?: return@synchronized
        val changed = f(before)
        // Progress arrives hundreds of times a second (every network chunk, every audio frame). Redrawing the
        // Downloads page and the notification that often froze the app, so only real changes go out at once.
        if (!force && changed.state == before.state && changed.item == before.item && changed.error == before.error) {
            val t0 = System.currentTimeMillis()
            if (t0 - (lastEmit[id] ?: 0L) < 450L) return@synchronized
            lastEmit[id] = t0
        } else lastEmit[id] = System.currentTimeMillis()
        _jobs.value = _jobs.value.map { if (it.id == id) changed else it }
        val after: DownloadJob? = changed
        val now = System.currentTimeMillis()
        if (before?.state != after?.state || before?.item?.title != after?.item?.title || now - lastSave > 3000) save()
    }

    // ---- Survive the app being closed or the phone restarting ----
    @Volatile private var lastSave = 0L
    private var queueFile: File? = null

    private fun workDir(context: Context, id: String) = File(context.filesDir, "downloads-work/dl-$id")

    /** Puts the just-saved file into the playlist picked when the download started (replacing its online copy). */
    private fun addToChosenPlaylist(id: String) {
        val d = LibraryStore.downloads.value.find { it.id == id } ?: return
        val pid = _jobs.value.find { it.id == id }?.playlistId
        val local = d.toVideoItem()
        // The chosen playlist, plus every series list that holds the online copy of this episode.
        val targets = LibraryStore.playlists.value.filter { p -> p.id == pid || (p.keep && p.items.any { it.localUri == null && it.url == d.sourceUrl }) }
        targets.forEach { LibraryStore.addLocalToPlaylist(it.id, local) }
    }

    private fun save() {
        val f = queueFile ?: return
        lastSave = System.currentTimeMillis()
        val arr = org.json.JSONArray()
        _jobs.value.filter { it.state == JobState.QUEUED || it.state == JobState.RUNNING || it.state == JobState.PAUSED || it.state == JobState.FAILED }
            .forEach { j ->
                arr.put(org.json.JSONObject().put("id", j.id).put("item", j.item.toJson()).put("kind", j.kind.name)
                    .put("height", j.height).put("state", j.state.name).put("progress", j.progress.toDouble())
                    .put("error", j.error ?: "").put("playlist", j.playlistId ?: "").put("folder", j.folder ?: ""))
            }
        runCatching { f.writeText(arr.toString()) }
    }

    /** Loads unfinished downloads saved before the app was closed. Call from Application.onCreate. */
    fun restore(context: Context) {
        appContext = context.applicationContext
        val f = File(context.filesDir, "downloads-queue.json"); queueFile = f
        if (!f.exists()) return
        val list = runCatching {
            val arr = org.json.JSONArray(f.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val st = runCatching { JobState.valueOf(o.getString("state")) }.getOrDefault(JobState.PAUSED)
                // A download that was running when the app was closed waits for the user to press ▶ (or resumes on open).
                val state = if (st == JobState.RUNNING) JobState.QUEUED else st
                DownloadJob(
                    id = o.getString("id"), item = VideoItem.fromJson(o.getJSONObject("item")),
                    kind = DownloadKind.valueOf(o.getString("kind")), height = o.optInt("height"),
                    state = state, progress = o.optDouble("progress", 0.0).toFloat(),
                    stage = when (state) {
                        JobState.PAUSED -> t("متوقف مؤقتًا، اضغط ▶ للمتابعة", "Paused, tap ▶ to continue")
                        JobState.FAILED -> t("فشل التحميل", "Download failed")
                        else -> t("في الانتظار", "Waiting")
                    },
                    error = o.optString("error").ifBlank { null },
                    playlistId = o.optString("playlist").ifBlank { null },
                    folder = o.optString("folder").ifBlank { null },
                )
            }
        }.getOrDefault(emptyList())
        synchronized(this) { _jobs.value = list + _jobs.value }
    }

    /** Starts the download service if saved downloads are waiting (call when the app opens). */
    fun resumePending(context: Context) {
        if (_jobs.value.any { it.state == JobState.QUEUED })
            runCatching { ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java)) }
    }

    private fun isCancelled(id: String) = cancelId == id || pauseId == id

    /** Runs one job to completion (blocking). */
    internal fun run(context: Context, job: DownloadJob) {
        appContext = context.applicationContext
        watchNetwork(context.applicationContext)
        val id = job.id
        cancelId = null
        pauseId = null
        var paused = false
        val work = workDir(context, id).apply { mkdirs() }
        runner = Thread.currentThread()
        try {
            update(id) { it.copy(state = JobState.RUNNING, stage = t("جارٍ جلب معلومات الفيديو", "Fetching video info"), progress = 0f) }
            if (com.wetube.app.data.MoreSources.isHls(job.item.url)) { runDailymotion(context, job, work); return }
            if (com.wetube.app.data.MoreSources.isExtra(job.item.url)) { runDirect(context, job, work); return }
            val info = try { YouTubeRepo.streamInfoBlocking(job.item.url, forceRefresh = true) } catch (e: Exception) {
                if (isCancelled(id) || e is InterruptedException) throw e
                // YouTube refused it: download the same video from another source when one has it.
                update(id) { it.copy(stage = t("يوتيوب رفض، ندوّر عليه في مصدر ثاني…", "YouTube refused, looking on another source…")) }
                val alt = com.wetube.app.data.Fallback.find(job.item) ?: throw e
                val altJob = job.copy(item = job.item.copy(url = alt.url, thumbnail = job.item.thumbnail ?: alt.thumbnail))
                update(id) { it.copy(item = altJob.item) }
                if (com.wetube.app.data.MoreSources.isHls(alt.url)) runDailymotion(context, altJob, work) else runDirect(context, altJob, work)
                return
            }
            val title = info.name ?: job.item.title
            update(id) { it.copy(item = it.item.copy(title = title, thumbnail = it.item.thumbnail ?: YouTubeRepo.bestThumb(info.thumbnails))) }
            // Stream links are tied to the network they were made on: after a Wi-Fi change, get fresh ones for the same quality.
            val fresh = { itag: Int -> { refreshUrl(job.item.url, itag) } }
            val base = safeName(title)
            val progress = { p: Float, stage: String -> update(id) { it.copy(progress = p, stage = stage) } }

            val result: Pair<File, String> = when (job.kind) {
                DownloadKind.AUDIO -> {
                    val a = Streams.bestAudio(info) ?: throw IOException(t("لا يوجد صوت", "No audio"))
                    val ext = if (a.format?.suffix == "webm") "webm" else "m4a"
                    val f = File(work, "$base.$ext")
                    fetch(a.content, f, contentLength(a.itagItem?.contentLength, a.content), id, fresh(a.itag)) { progress(it, t("تحميل الصوت", "Downloading audio")) }
                    f to (if (ext == "webm") "audio/webm" else "audio/mp4")
                }
                DownloadKind.MP3 -> {
                    val a = Streams.bestAudio(info) ?: throw IOException(t("لا يوجد صوت", "No audio"))
                    val src = File(work, "audio.${a.format?.suffix ?: "m4a"}")
                    fetch(a.content, src, contentLength(a.itagItem?.contentLength, a.content), id, fresh(a.itag)) { progress(it * 0.4f, t("تحميل الصوت", "Downloading audio")) }
                    val mp3 = File(work, "$base.mp3")
                    val started = System.currentTimeMillis()
                    var lastShown = 0L
                    MediaTools.toMp3(src, mp3, com.wetube.app.data.Settings.mp3Kbps.value,
                        knownDurationUs = (info.duration.coerceAtLeast(0L)) * 1_000_000L,
                        isCancelled = { isCancelled(id) }) { p ->
                        val now = System.currentTimeMillis()
                        if (now - lastShown > 700 || p >= 1f) {
                            lastShown = now
                            val pct = (p * 100).toInt()
                            val elapsed = (now - started) / 1000
                            val left = if (p > 0.02f) ((elapsed / p) - elapsed).toLong() else -1L
                            val eta = when {
                                left < 0 -> ""
                                left >= 60 -> t(" · باقي ~${left / 60} د", " · ~${left / 60} min left")
                                else -> t(" · باقي أقل من دقيقة", " · under a minute left")
                            }
                            progress(0.4f + p * 0.6f, t("تحويل إلى MP3: $pct%", "Converting to MP3: $pct%") + eta)
                        }
                    }
                    src.delete()
                    mp3 to "audio/mpeg"
                }
                DownloadKind.VIDEO -> {
                    val videos = Streams.avcVideoOnly(info, 2160)
                    val audio = Streams.bestM4aAudio(info)
                    val muxed = Streams.muxed(info)
                    val wanted = job.height
                    val vOnly = videos.firstOrNull { wanted == 0 || it.height <= wanted }
                    val mux = muxed.firstOrNull { wanted == 0 || it.height <= wanted } ?: muxed.lastOrNull()
                    val out = File(work, "$base.mp4")
                    if (vOnly != null && audio != null && (mux == null || vOnly.height > mux.height)) {
                        val vf = File(work, "v.mp4"); val af = File(work, "a.m4a")
                        val vLen = contentLength(vOnly.itagItem?.contentLength, vOnly.content)
                        val aLen = contentLength(audio.itagItem?.contentLength, audio.content)
                        val total = (vLen + aLen).coerceAtLeast(1).toFloat()
                        val vShare = if (vLen > 0 && aLen > 0) vLen / total * 0.9f else 0.75f
                        fetch(vOnly.content, vf, vLen, id, fresh(vOnly.itag)) { progress(it * vShare, t("تحميل الفيديو ${vOnly.height}p", "Downloading video ${vOnly.height}p")) }
                        fetch(audio.content, af, aLen, id, fresh(audio.itag)) { progress(vShare + it * (0.9f - vShare), t("تحميل الصوت", "Downloading audio")) }
                        progress(0.92f, t("دمج الصوت والصورة", "Merging audio and video"))
                        MediaTools.mux(vf, af, out)
                        vf.delete(); af.delete()
                    } else if (mux != null) {
                        fetch(mux.content, out, contentLength(mux.itagItem?.contentLength, mux.content), id, fresh(mux.itag)) {
                            progress(it, t("تحميل الفيديو ${mux.height}p", "Downloading video ${mux.height}p"))
                        }
                    } else throw IOException(t("لا توجد جودة فيديو متاحة للتحميل", "No downloadable video quality available"))
                    out to "video/mp4"
                }
            }

            progress(0.98f, t("حفظ الملف", "Saving file"))
            val (file, mime) = result
            val uri = publish(context, file, mime, job.folder)
            LibraryStore.addDownload(
                DownloadedFile(
                    id = id, title = title, uploader = info.uploaderName ?: "",
                    thumbnail = YouTubeRepo.bestThumb(info.thumbnails), sourceUrl = job.item.url,
                    uri = uri.toString(), displayName = file.name, kind = job.kind,
                    sizeBytes = file.length(), createdAt = System.currentTimeMillis(), durationSec = info.duration,
                    folder = job.folder,
                )
            )
            addToChosenPlaylist(id); update(id) { it.copy(state = JobState.DONE, progress = 1f, stage = t("تم الحفظ في ", "Saved to ") + com.wetube.app.data.Settings.describe(com.wetube.app.data.Settings.saveTree.value)) }
        } catch (e: InterruptedException) {
            if (pauseId == id) { paused = true; update(id) { it.copy(state = JobState.PAUSED, stage = t("متوقف مؤقتًا، اضغط ▶ للمتابعة", "Paused, tap ▶ to continue")) } }
            else update(id) { it.copy(state = JobState.CANCELLED, stage = t("أُلغي", "Cancelled")) }
        } catch (e: Throwable) {
            if (pauseId == id) { paused = true; update(id) { it.copy(state = JobState.PAUSED, stage = t("متوقف مؤقتًا، اضغط ▶ للمتابعة", "Paused, tap ▶ to continue")) } }
            else if (isCancelled(id)) update(id) { it.copy(state = JobState.CANCELLED, stage = t("أُلغي", "Cancelled")) }
            else update(id) { it.copy(state = JobState.FAILED, stage = t("فشل التحميل", "Download failed"), error = e.message ?: e.toString()) }
        } finally {
            runner = null
            Thread.interrupted() // clear a pause/cancel interrupt so the next download starts clean
            if (!paused) work.deleteRecursively()
            cancelId = null
            pauseId = null
        }
    }

    /** Odysee / OK.ru: download the MP4 file of the chosen quality (resuming after drops), then keep it or make an MP3. */
    private fun runDirect(context: Context, job: DownloadJob, work: File) {
        val id = job.id
        val src = com.wetube.app.data.MoreSources
        val progress = { p: Float, stage: String -> update(id) { it.copy(progress = p, stage = stage) } }
        val meta = src.details(job.item.url) ?: job.item
        val title = meta.title.ifBlank { job.item.title }
        update(id) { it.copy(item = it.item.copy(title = title, thumbnail = it.item.thumbnail ?: meta.thumbnail)) }
        fun pick(fs: List<com.wetube.app.data.DirectFile>) = when {
            fs.isEmpty() -> throw IOException(t("لا توجد جودة متاحة للتحميل", "No downloadable quality available"))
            job.kind != DownloadKind.VIDEO -> fs.filter { it.height in 1..480 }.maxByOrNull { it.height } ?: fs.last()
            job.height > 0 -> fs.firstOrNull { it.height <= job.height } ?: fs.last()
            else -> fs.first()
        }
        var file = pick(src.files(job.item.url))
        val share = if (job.kind == DownloadKind.VIDEO) 0.95f else 0.4f
        val label = if (job.kind == DownloadKind.VIDEO) (if (file.height > 0) t("تحميل الفيديو ${file.height}p", "Downloading video ${file.height}p") else t("تحميل الفيديو", "Downloading video")) else t("تحميل الصوت", "Downloading audio")
        val raw = File(work, "source.mp4")
        val buffer = ByteArray(64 * 1024)
        var attempt = 0
        while (true) {
            if (isCancelled(id)) throw InterruptedException()
            try {
                val have = raw.length()
                val req = Request.Builder().url(file.url).header("User-Agent", Http.DESKTOP_UA)
                    .apply { if (have > 0) header("Range", "bytes=$have-") }.build()
                val call = Http.media.newCall(req)
                currentCall = call
                call.execute().use { r ->
                    if (r.code == 416) return@use // already complete
                    if (!r.isSuccessful) throw HttpCodeException(r.code)
                    val append = have > 0 && r.code == 206
                    val total = (r.body.contentLength().takeIf { it > 0 } ?: -1L).let { if (it > 0 && append) it + have else it }
                    FileOutputStream(raw, append).use { out ->
                        r.body.byteStream().use { input ->
                            var done = if (append) have else 0L
                            var last = 0L
                            while (true) {
                                if (isCancelled(id)) throw InterruptedException()
                                val n = input.read(buffer); if (n < 0) break
                                out.write(buffer, 0, n); done += n
                                val now = System.currentTimeMillis()
                                if (total > 0 && now - last > 500) {
                                    last = now
                                    progress(done.toFloat() / total * share, label + " · ${(done * 100 / total).toInt()}%")
                                }
                            }
                        }
                    }
                }
                break
            } catch (e: IOException) {
                if (isCancelled(id)) throw InterruptedException()
                if (++attempt >= 12) throw e
                appContext?.let { ctx -> waitForNetwork(ctx, id) { update(id) { it.copy(stage = t("بانتظار الإنترنت…", "Waiting for internet…")) } } }
                if (e is HttpCodeException) {
                    // Link expired (or the network changed): get a fresh one for the same quality and start over.
                    runCatching { src.files(job.item.url).let { fs -> file = fs.firstOrNull { it.height == file.height } ?: pick(fs) } }
                    raw.delete()
                }
                Thread.sleep(minOf(1000L * attempt, 5000L))
            } finally { currentCall = null }
        }
        if (raw.length() <= 0) throw IOException(t("تعذّر التحميل", "Download failed"))
        val base = safeName(title)
        val (out, mime) = if (job.kind == DownloadKind.VIDEO) {
            val f = File(work, "$base.mp4"); raw.renameTo(f); f to "video/mp4"
        } else {
            val mp3 = File(work, "$base.mp3")
            MediaTools.toMp3(raw, mp3, com.wetube.app.data.Settings.mp3Kbps.value,
                knownDurationUs = meta.durationSec.coerceAtLeast(0) * 1_000_000L, isCancelled = { isCancelled(id) }) { p ->
                progress(share + p * (1 - share), t("تحويل إلى MP3: ${(p * 100).toInt()}%", "Converting to MP3: ${(p * 100).toInt()}%"))
            }
            raw.delete()
            mp3 to "audio/mpeg"
        }
        progress(0.98f, t("حفظ الملف", "Saving file"))
        val uri = publish(context, out, mime, job.folder)
        LibraryStore.addDownload(
            DownloadedFile(
                id = id, title = title, uploader = meta.uploader, thumbnail = meta.thumbnail ?: job.item.thumbnail,
                sourceUrl = job.item.url, uri = uri.toString(), displayName = out.name, kind = job.kind,
                sizeBytes = out.length(), createdAt = System.currentTimeMillis(), durationSec = meta.durationSec,
                folder = job.folder,
            )
        )
        addToChosenPlaylist(id); update(id) { it.copy(state = JobState.DONE, progress = 1f, stage = t("تم الحفظ في ", "Saved to ") + com.wetube.app.data.Settings.describe(com.wetube.app.data.Settings.saveTree.value)) }
    }

    /** Dailymotion / VK: download the HLS segments of the chosen quality, then make an MP4 or MP3. */
    private fun runDailymotion(context: Context, job: DownloadJob, work: File) {
        val id = job.id
        val progress = { p: Float, stage: String -> update(id) { it.copy(progress = p, stage = stage) } }
        val meta = com.wetube.app.data.MoreSources.hlsDetails(job.item.url) ?: job.item
        val title = meta.title.ifBlank { job.item.title }
        update(id) { it.copy(item = it.item.copy(title = title, thumbnail = it.item.thumbnail ?: meta.thumbnail)) }
        var variants = Dailymotion.variants(com.wetube.app.data.MoreSources.hlsMaster(job.item.url))
        if (variants.isEmpty()) throw IOException(t("لا توجد جودة متاحة للتحميل", "No downloadable quality available"))
        fun pick(vs: List<Dailymotion.Variant>) = when {
            // MP3 only needs the sound: take a small video stream (same audio).
            job.kind != DownloadKind.VIDEO -> vs.filter { it.height in 1..480 }.maxByOrNull { it.height } ?: vs.last()
            job.height > 0 -> vs.firstOrNull { it.height <= job.height } ?: vs.last()
            else -> vs.first()
        }
        var variant = pick(variants)
        var (init, segs) = Dailymotion.segments(variant.url)
        if (segs.isEmpty()) throw IOException(t("لا توجد مقاطع للتحميل", "Nothing to download"))
        val fmp4 = init != null
        val partsDir = File(work, "parts").apply { mkdirs() }
        val share = if (job.kind == DownloadKind.VIDEO) 0.95f else 0.4f
        val buffer = ByteArray(64 * 1024)
        fun download(url: String, dest: File) {
            if (dest.exists()) return
            val tmp = File(dest.path + ".part")
            var attempt = 0
            while (true) {
                if (isCancelled(id)) throw InterruptedException()
                try {
                    val call = Http.media.newCall(Request.Builder().url(url).header("User-Agent", Http.DESKTOP_UA).build())
                    currentCall = call
                    call.execute().use { r ->
                        if (!r.isSuccessful) throw HttpCodeException(r.code)
                        val expected = r.body.contentLength()
                        var got = 0L
                        FileOutputStream(tmp).use { out ->
                            r.body.byteStream().use { input ->
                                while (true) {
                                    if (isCancelled(id)) throw InterruptedException()
                                    val n = input.read(buffer); if (n < 0) break
                                    out.write(buffer, 0, n)
                                    got += n
                                }
                            }
                        }
                        // Dailymotion's servers sometimes send a piece cut short or not a video piece at all.
                        // Joined into the film, such a piece makes the player hang at that spot, so get it again.
                        if (expected > 0 && got != expected) throw IOException("piece cut short ($got of $expected)")
                        if (got == 0L) throw IOException("empty piece")
                        if (!fmp4 && dest.name != "init" && tmp.inputStream().use { it.read() } != 0x47) throw IOException("not a video piece")
                    }
                    tmp.renameTo(dest); return
                } catch (e: IOException) {
                    if (isCancelled(id)) throw InterruptedException()
                    tmp.delete()
                    if (++attempt >= 12) throw e
                    appContext?.let { ctx -> waitForNetwork(ctx, id) { update(id) { it.copy(stage = t("بانتظار الإنترنت…", "Waiting for internet…")) } } }
                    if (e is HttpCodeException) {
                        // Links expired (or the network changed): get fresh ones for the same quality.
                        runCatching {
                            variants = Dailymotion.variants(com.wetube.app.data.MoreSources.hlsMaster(job.item.url))
                            variant = variants.firstOrNull { it.height == variant.height } ?: pick(variants)
                            val fresh = Dailymotion.segments(variant.url)
                            if (fresh.second.size == segs.size) { init = fresh.first; segs = fresh.second }
                        }
                    }
                    Thread.sleep(minOf(1000L * attempt, 5000L))
                } finally { currentCall = null }
            }
        }
        val label = if (job.kind == DownloadKind.VIDEO && variant.height > 0) t("تحميل الفيديو ${variant.height}p", "Downloading video ${variant.height}p") else t("تحميل الصوت", "Downloading audio")
        init?.let { download(it, File(partsDir, "init")) }
        segs.forEachIndexed { i, _ ->
            download(segs[i], File(partsDir, "%06d".format(i)))
            progress((i + 1f) / segs.size * share, label + " · ${((i + 1f) / segs.size * 100).toInt()}%")
        }
        // Join the pieces into one stream file.
        val joined = File(work, if (fmp4) "joined.mp4" else "joined.ts")
        FileOutputStream(joined).use { out ->
            File(partsDir, "init").takeIf { it.exists() }?.inputStream()?.use { it.copyTo(out) }
            segs.indices.forEach { i -> File(partsDir, "%06d".format(i)).inputStream().use { it.copyTo(out) } }
        }
        val base = safeName(title)
        val (file, mime) = if (job.kind == DownloadKind.VIDEO) {
            progress(0.96f, t("تجهيز ملف MP4", "Preparing the MP4 file"))
            val out = File(work, "$base.mp4")
            MediaTools.toSeekableMp4(context, joined, out) { isCancelled(id) }
            out to "video/mp4"
        } else {
            val mp3 = File(work, "$base.mp3")
            val started = System.currentTimeMillis()
            var lastShown = 0L
            MediaTools.toMp3(joined, mp3, com.wetube.app.data.Settings.mp3Kbps.value,
                knownDurationUs = meta.durationSec.coerceAtLeast(0) * 1_000_000L, isCancelled = { isCancelled(id) }) { p ->
                val now = System.currentTimeMillis()
                if (now - lastShown > 700 || p >= 1f) {
                    lastShown = now
                    val elapsed = (now - started) / 1000
                    val left = if (p > 0.02f) ((elapsed / p) - elapsed).toLong() else -1L
                    val eta = if (left >= 60) t(" · باقي ~${left / 60} د", " · ~${left / 60} min left") else ""
                    progress(share + p * (1 - share), t("تحويل إلى MP3: ${(p * 100).toInt()}%", "Converting to MP3: ${(p * 100).toInt()}%") + eta)
                }
            }
            mp3 to "audio/mpeg"
        }
        joined.delete(); partsDir.deleteRecursively()
        progress(0.98f, t("حفظ الملف", "Saving file"))
        val uri = publish(context, file, mime, job.folder)
        LibraryStore.addDownload(
            DownloadedFile(
                id = id, title = title, uploader = meta.uploader, thumbnail = meta.thumbnail ?: job.item.thumbnail,
                sourceUrl = job.item.url, uri = uri.toString(), displayName = file.name, kind = job.kind,
                sizeBytes = file.length(), createdAt = System.currentTimeMillis(), durationSec = meta.durationSec,
                folder = job.folder,
            )
        )
        addToChosenPlaylist(id); update(id) { it.copy(state = JobState.DONE, progress = 1f, stage = t("تم الحفظ في ", "Saved to ") + com.wetube.app.data.Settings.describe(com.wetube.app.data.Settings.saveTree.value)) }
    }

    private fun contentLength(known: Long?, url: String): Long {
        if (known != null && known > 0) return known
        return Uri.parse(url).getQueryParameter("clen")?.toLongOrNull() ?: -1L
    }

    private const val CHUNK = 4L * 1024 * 1024

    /** Finds the same quality (itag) in freshly fetched stream info. */
    private fun refreshUrl(videoUrl: String, itag: Int): String? = runCatching {
        val info = YouTubeRepo.streamInfoBlocking(videoUrl, forceRefresh = true)
        info.videoOnlyStreams.orEmpty().firstOrNull { it.itag == itag }?.content
            ?: info.videoStreams.orEmpty().firstOrNull { it.itag == itag }?.content
            ?: info.audioStreams.orEmpty().firstOrNull { it.itag == itag }?.content
    }.getOrNull()

    /** The request in flight, so a network change can break it at once instead of waiting for a timeout. */
    @Volatile private var currentCall: okhttp3.Call? = null
    @Volatile private var networkWatch: android.net.ConnectivityManager.NetworkCallback? = null

    /** Call once: when the device switches network, drop dead connections and restart the current chunk. */
    fun watchNetwork(context: Context) {
        if (networkWatch != null) return
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return
        val cb = object : android.net.ConnectivityManager.NetworkCallback() {
            private var last: android.net.Network? = null
            override fun onAvailable(network: android.net.Network) {
                if (last != null && last != network) breakConnections()
                last = network
            }
            override fun onLost(network: android.net.Network) { breakConnections() }
        }
        runCatching { cm.registerDefaultNetworkCallback(cb); networkWatch = cb }
    }

    private fun breakConnections() {
        currentCall?.cancel()
        runCatching { Http.media.connectionPool.evictAll() }
    }

    /** Waits (up to ~10 minutes) until there is a working internet connection again. */
    private fun waitForNetwork(context: Context, jobId: String, onWait: () -> Unit) {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return
        var waited = 0
        while (waited < 600) {
            if (isCancelled(jobId)) throw InterruptedException()
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            if (caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
                caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return
            if (waited == 0) onWait()
            Thread.sleep(1000); waited++
        }
    }

    @Volatile private var appContext: Context? = null

    /**
     * Downloads in 4 MB ranges (YouTube throttles single long requests). Each chunk is retried;
     * after a network change the download waits for the connection, gets a fresh link for the
     * same quality and continues from where it stopped.
     */
    private fun fetch(firstUrl: String, dest: File, length: Long, jobId: String, refresh: () -> String?, onProgress: (Float) -> Unit) {
        var url = firstUrl
        // Continue a paused download from the bytes already on disk.
        val already = if (dest.exists()) dest.length().let { if (length > 0) minOf(it, length) else it } else 0L
        if (dest.exists() && dest.length() != already) java.io.RandomAccessFile(dest, "rw").use { it.setLength(already) }
        FileOutputStream(dest, already > 0).use { out ->
            var pos = already
            val buffer = ByteArray(64 * 1024)
            while (length < 0 || pos < length) {
                if (isCancelled(jobId)) throw InterruptedException()
                val end = if (length > 0) minOf(pos + CHUNK, length) - 1 else pos + CHUNK - 1
                var attempt = 0
                var got: Long
                while (true) {
                    try {
                        got = 0
                        val req = Request.Builder().url(url).header("Range", "bytes=$pos-$end").build()
                        val call = Http.media.newCall(req)
                        currentCall = call
                        call.execute().use { resp ->
                            if (resp.code == 416 && length < 0) return@use
                            if (!resp.isSuccessful) throw HttpCodeException(resp.code)
                            resp.body.byteStream().use { input ->
                                while (true) {
                                    if (isCancelled(jobId)) throw InterruptedException()
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    out.write(buffer, 0, n)
                                    got += n
                                    if (length > 0) onProgress(((pos + got).toFloat() / length).coerceIn(0f, 1f))
                                }
                            }
                        }
                        break
                    } catch (e: IOException) {
                        if (isCancelled(jobId)) throw InterruptedException()
                        // Roll back the partial chunk and try again.
                        out.channel.truncate(pos); out.channel.position(pos)
                        if (++attempt >= 12) throw if (e is HttpCodeException) IOException("HTTP ${e.code}") else e
                        runCatching { Http.media.connectionPool.evictAll() }
                        appContext?.let { ctx ->
                            waitForNetwork(ctx, jobId) { update(jobId) { it.copy(stage = t("بانتظار الإنترنت…", "Waiting for internet…")) } }
                        }
                        // Expired or network-bound link: fetch a fresh one for the same quality.
                        if (e is HttpCodeException || attempt % 3 == 0) refresh()?.let { url = it }
                        Thread.sleep(minOf(1000L * attempt, 5000L))
                    } finally {
                        currentCall = null
                    }
                }
                pos += got
                if (length < 0 && got < CHUNK) break
                if (got == 0L) throw IOException(t("انقطع التحميل", "Download interrupted"))
            }
        }
        onProgress(1f)
    }

    private class HttpCodeException(val code: Int) : IOException("HTTP $code")

    private fun safeName(title: String): String =
        title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim().take(120).ifBlank { "video" }

    /** Saves into the shared Download/WeTube folder (visible in the Chromebook Files app). */
    private fun publish(context: Context, file: File, mime: String, folder: String?): Uri {
        val tree = com.wetube.app.data.Settings.saveTree.value
        if (tree != null) {
            // A folder the user picked in Settings (SD card, USB drive, any folder).
            return saveInTree(context, tree, file.name, mime, folder) { o -> file.inputStream().use { it.copyTo(o, 256 * 1024) } }
        }
        // Default: inside the app (not shown in the Gallery).
        return saveInApp(context, file.name, folder) { o -> file.inputStream().use { it.copyTo(o, 256 * 1024) } }
    }

    private fun appDir(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, "WeTube").apply { mkdirs() }

    private fun saveInApp(context: Context, name: String, folder: String?, write: (java.io.OutputStream) -> Unit): Uri {
        val dir = if (folder == null) appDir(context) else File(appDir(context), folder).apply { mkdirs() }
        var target = File(dir, name)
        var i = 1
        val base = target.nameWithoutExtension; val ext = target.extension
        while (target.exists()) target = File(dir, "$base ($i).$ext").also { i++ }
        FileOutputStream(target).use(write)
        return Uri.fromFile(target)
    }

    private fun saveInTree(context: Context, tree: Uri, name: String, mime: String, folder: String?, write: (java.io.OutputStream) -> Unit): Uri {
        val resolver = context.contentResolver
        val root = android.provider.DocumentsContract.buildDocumentUriUsingTree(
            tree, android.provider.DocumentsContract.getTreeDocumentId(tree)
        )
        val parent = if (folder == null) root else subFolder(context, tree, folder)
        val uri = android.provider.DocumentsContract.createDocument(resolver, parent, mime, name)
            ?: throw IOException(t("تعذّر إنشاء الملف في المجلد المختار", "Could not create the file in the chosen folder"))
        try {
            (resolver.openOutputStream(uri) ?: throw IOException(t("تعذّر الكتابة في المجلد المختار", "Could not write to the chosen folder"))).use(write)
        } catch (e: Exception) {
            // Don't leave an empty or half-written file behind in the user's folder.
            runCatching { android.provider.DocumentsContract.deleteDocument(resolver, uri) }
            throw e
        }
        return uri
    }

    /** The folder [name] right inside the chosen folder [tree], made when it is not there yet. */
    private fun subFolder(context: Context, tree: Uri, name: String): Uri {
        val rootId = android.provider.DocumentsContract.getTreeDocumentId(tree)
        val children = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootId)
        runCatching {
            context.contentResolver.query(children, arrayOf(
                android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE,
            ), null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    if (c.getString(1) == name && c.getString(2) == android.provider.DocumentsContract.Document.MIME_TYPE_DIR)
                        return android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                }
            }
        }
        val root = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
        return android.provider.DocumentsContract.createDocument(context.contentResolver, root,
            android.provider.DocumentsContract.Document.MIME_TYPE_DIR, name)
            ?: throw IOException(t("تعذّر إنشاء مجلد «$name»", "Could not create the folder \"$name\""))
    }

    private fun mimeOf(d: DownloadedFile) = when (d.kind) {
        DownloadKind.VIDEO -> "video/mp4"
        DownloadKind.MP3 -> "audio/mpeg"
        DownloadKind.AUDIO -> if (d.displayName.endsWith(".webm")) "audio/webm" else "audio/mp4"
    }

    private val _moveStatus = MutableStateFlow<String?>(null)
    /** Progress text while files are being moved to a new folder. */
    val moveStatus: StateFlow<String?> = _moveStatus

    /** Moves every saved file to [tree] (or back inside the app when null). Blocking. */
    fun relocateAll(context: Context, tree: Uri?) {
        val all = LibraryStore.downloads.value
        var moved = 0; var failed = 0
        all.forEachIndexed { i, d ->
            _moveStatus.value = t("جارٍ نقل الملفات ${i + 1} من ${all.size}…", "Moving files ${i + 1} of ${all.size}…")
            val old = com.wetube.app.data.FolderAccess.resolve(context, d.uri) ?: Uri.parse(d.uri)
            val result = runCatching {
                // Already in the chosen folder (e.g. the same folder picked again): nothing to copy.
                inTree(tree, old)?.let { here ->
                    if (here.toString() != d.uri) { LibraryStore.relinkDownload(d.id, here.toString()); LibraryStore.relinkLocal(d.uri, here.toString()) }
                    return@runCatching
                }
                val write: (java.io.OutputStream) -> Unit = { o ->
                    context.contentResolver.openInputStream(old)!!.use { it.copyTo(o, 256 * 1024) }
                }
                val newUri = if (tree != null) saveInTree(context, tree, d.displayName, mimeOf(d), d.folder, write)
                    else saveInApp(context, d.displayName, d.folder, write)
                LibraryStore.addDownload(d.copy(uri = newUri.toString()))
                LibraryStore.relinkLocal(d.uri, newUri.toString())
                if (deleteUri(context, old)) cleanUpFolder(context, old, d.folder)
            }
            if (result.isSuccess) moved++ else failed++
        }
        // The old folder's permission is no longer needed once nothing is left in it.
        com.wetube.app.data.FolderAccess.releaseUnused(context)
        _moveStatus.value = if (all.isEmpty()) null else
            t("تم نقل $moved ملف", "Moved $moved files") + (if (failed > 0) t(" (تعذّر نقل $failed)", " ($failed failed)") else "")
    }

    /** [file] addressed through [tree] when it is inside that folder, else null. */
    private fun inTree(tree: Uri?, file: Uri): Uri? {
        if (tree == null || file.scheme != "content" || file.authority != tree.authority) return null
        return runCatching {
            if (!android.provider.DocumentsContract.isTreeUri(file)) return null
            val treeId = android.provider.DocumentsContract.getTreeDocumentId(tree)
            val docId = android.provider.DocumentsContract.getDocumentId(file)
            val inside = docId == treeId || (treeId.endsWith(":") && docId.startsWith(treeId)) || docId.startsWith("$treeId/")
            if (inside) android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, docId) else null
        }.getOrNull()
    }

    /**
     * Deletes the file at [uri] from the disk. True only when it is really gone: before, a refused delete (for
     * example when ChromeOS had dropped the folder's permission) was ignored, so the file vanished from the app
     * but stayed on the laptop.
     */
    private fun deleteUri(context: Context, uri: Uri): Boolean {
        if (uri.scheme == "file") {
            val f = File(uri.path ?: return true)
            f.delete()
            return !f.exists()
        }
        val resolver = context.contentResolver
        // The file's own address first, then the same file through every folder the app may still write to.
        val tries = LinkedHashSet<Uri>().apply { add(uri); addAll(com.wetube.app.data.FolderAccess.addressesOf(context, uri)) }
        for (u in tries) {
            val ok = runCatching {
                if (android.provider.DocumentsContract.isDocumentUri(context, u)) android.provider.DocumentsContract.deleteDocument(resolver, u)
                else resolver.delete(u, null, null) > 0
            }.getOrDefault(false)
            if (ok || !exists(context, u)) return true
        }
        return false
    }

    /** False only when Android says the file is not there (a refused look counts as "still there"). */
    private fun exists(context: Context, uri: Uri): Boolean = try {
        context.contentResolver.query(uri, arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)
            ?.use { it.moveToFirst() } ?: true
    } catch (e: java.io.FileNotFoundException) { false
    } catch (e: Exception) {
        val m = (e.message ?: "") + " " + (e.cause?.message ?: "")
        !(e.cause is java.io.FileNotFoundException || m.contains("not found", true) || m.contains("No such file", true) || m.contains("Missing file", true))
    }

    /** After deleting or moving a file that sat in a series folder, deletes that folder when nothing is left in it. */
    private fun cleanUpFolder(context: Context, file: Uri, folder: String?) {
        if (folder == null) return
        runCatching {
            if (file.scheme == "file") {
                val dir = File(file.path!!).parentFile ?: return
                if (dir.name == folder && dir.parentFile == appDir(context) && dir.list()?.isEmpty() == true) dir.delete()
                return
            }
            val dir = parentDirOf(context, file) ?: return
            val name = context.contentResolver.query(dir, arrayOf(android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
            if (name == folder) removeEmptyTreeDir(context, dir)
        }
    }

    /** A series folder inside the chosen folder that held [file] (null when the file sat straight in it). */
    private fun parentDirOf(context: Context, file: Uri): Uri? = runCatching {
        if (!android.provider.DocumentsContract.isTreeUri(file)) return null
        val treeId = android.provider.DocumentsContract.getTreeDocumentId(file)
        val docId = android.provider.DocumentsContract.getDocumentId(file)
        val parentId = docId.substringBeforeLast('/', "")
        if (parentId.isEmpty() || parentId == treeId || parentId.length <= treeId.length) null
        else android.provider.DocumentsContract.buildDocumentUriUsingTree(file, parentId)
    }.getOrNull()

    /** Deletes a series folder in the chosen folder once its last episode is gone. */
    private fun removeEmptyTreeDir(context: Context, dir: Uri) {
        runCatching {
            val children = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(dir, android.provider.DocumentsContract.getDocumentId(dir))
            val empty = context.contentResolver.query(children, arrayOf(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)
                ?.use { it.count == 0 } ?: false
            if (empty) android.provider.DocumentsContract.deleteDocument(context.contentResolver, dir)
        }
    }



    /** Copies a saved file into the phone's Gallery (videos) or music library (audio). Blocking. */
    fun saveToGallery(context: Context, item: VideoItem) {
        val src = Uri.parse(item.localUri ?: throw IOException("not local"))
        val d = LibraryStore.downloads.value.firstOrNull { it.uri == item.localUri }
        val isAudio = item.localIsAudio
        val name = d?.displayName ?: (safeName(item.title) + if (isAudio) ".mp3" else ".mp4")
        val mime = d?.let { mimeOf(it) } ?: if (isAudio) "audio/mpeg" else "video/mp4"
        val dir = if (isAudio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/WeTube" + (d?.folder?.let { "/$it" } ?: ""))
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val collection = if (isAudio) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                else MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val resolver = context.contentResolver
            val uri = resolver.insert(collection, values) ?: throw IOException("insert failed")
            try {
                resolver.openOutputStream(uri)!!.use { o -> resolver.openInputStream(src)!!.use { it.copyTo(o, 256 * 1024) } }
            } catch (e: Exception) { resolver.delete(uri, null, null); throw e }
            values.clear(); values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            d?.let { LibraryStore.setGalleryCopy(it.id, uri.toString()) }
        } else {
            val folder = File(File(Environment.getExternalStoragePublicDirectory(dir), "WeTube"), d?.folder ?: "").apply { mkdirs() }
            var target = File(folder, name); var i = 1
            while (target.exists()) target = File(folder, "${File(name).nameWithoutExtension} ($i).${File(name).extension}").also { i++ }
            FileOutputStream(target).use { o -> context.contentResolver.openInputStream(src)!!.use { it.copyTo(o, 256 * 1024) } }
            android.media.MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(mime), null)
            d?.let { LibraryStore.setGalleryCopy(it.id, Uri.fromFile(target).toString()) }
        }
    }

    /** Deletes a saved file from the disk (and its Gallery copy). Returns false, and keeps it listed, when it can't. */
    fun deleteFile(context: Context, d: DownloadedFile): Boolean {
        val uri = com.wetube.app.data.FolderAccess.resolve(context, d.uri) ?: Uri.parse(d.uri)
        if (!deleteUri(context, uri)) {
            // Keep it in the app so it can be deleted once the folder can be reached again; ask for the folder.
            com.wetube.app.data.FolderAccess.request()
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                android.widget.Toast.makeText(context.applicationContext,
                    t("ما قدرت أحذف «${d.displayName}» من الجهاز. اختر مجلد التحميلات مرة ثانية وجرّب.",
                        "Couldn't delete \"${d.displayName}\" from the device. Choose the downloads folder again and retry."),
                    android.widget.Toast.LENGTH_LONG).show()
            }
            return false
        }
        cleanUpFolder(context, uri, d.folder)
        d.galleryUri?.let { g -> runCatching { deleteUri(context, Uri.parse(g)) } }
        LibraryStore.removeDownload(d.id)
        // Playlists keep the episode, pointing back to its online copy.
        LibraryStore.unlinkLocal(d.uri, d.toVideoItem().copy(localUri = null, localIsAudio = false))
        return true
    }

    /** Files watched to the end (except the one playing now). */
    fun watchedFiles(): List<DownloadedFile> {
        val pr = LibraryStore.progress.value
        val playing = com.wetube.app.player.PlayerConnection.state.value.current?.localUri
        return LibraryStore.downloads.value.filter { (pr[it.uri] ?: 0f) >= 0.99f && it.uri != playing }
    }

    /** Settings "auto delete watched": frees space by removing finished episodes. */
    fun cleanWatched(context: Context): Int {
        if (!com.wetube.app.data.Settings.autoDeleteWatched.value) return 0
        val w = watchedFiles()
        return w.count { runCatching { deleteFile(context, it) }.getOrDefault(false) }
    }
}
