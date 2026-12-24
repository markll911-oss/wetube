package com.wetube.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import java.io.File
import java.util.UUID

/** Playlists and the list of downloaded files, saved as small JSON files in app storage. */
object LibraryStore {
    private lateinit var playlistsFile: File
    private lateinit var downloadsFile: File
    private lateinit var historyFile: File
    private lateinit var resumeFile: File
    private lateinit var subsFile: File

    private val _subs = MutableStateFlow<List<Channel>>(emptyList())
    val subscriptions: StateFlow<List<Channel>> = _subs

    @Synchronized
    fun toggleSubscription(c: Channel) {
        val list = if (_subs.value.any { it.url == c.url }) _subs.value.filterNot { it.url == c.url } else _subs.value + c
        _subs.value = list
        write(subsFile, list.map { it.toJson() })
    }

    /** Where each video was left off (ms), keyed by URL or local URI. */
    private val _resume = MutableStateFlow<Map<String, Long>>(emptyMap())
    val resume: StateFlow<Map<String, Long>> = _resume
    /** Fraction watched (0..1) for drawing progress bars on thumbnails. */
    private val _progress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val progress: StateFlow<Map<String, Float>> = _progress

    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists

    private val _downloads = MutableStateFlow<List<DownloadedFile>>(emptyList())
    val downloads: StateFlow<List<DownloadedFile>> = _downloads

    private val _history = MutableStateFlow<List<VideoItem>>(emptyList())
    val history: StateFlow<List<VideoItem>> = _history

    fun init(context: Context) {
        playlistsFile = File(context.filesDir, "playlists.json")
        downloadsFile = File(context.filesDir, "downloads.json")
        historyFile = File(context.filesDir, "history.json")
        _playlists.value = readArray(playlistsFile).map { Playlist.fromJson(it) }
        _downloads.value = readArray(downloadsFile).map { DownloadedFile.fromJson(it) }
        _history.value = readArray(historyFile).map { VideoItem.fromJson(it) }
        subsFile = File(context.filesDir, "subscriptions.json")
        _subs.value = readArray(subsFile).map { Channel.fromJson(it) }
        resumeFile = File(context.filesDir, "resume.json")
        runCatching {
            if (resumeFile.exists()) {
                val o = org.json.JSONObject(resumeFile.readText())
                val r = LinkedHashMap<String, Long>(); val pr = LinkedHashMap<String, Float>()
                o.keys().forEach { k -> val e = o.getJSONArray(k); r[k] = e.getLong(0); pr[k] = e.getDouble(1).toFloat() }
                _resume.value = r; _progress.value = pr
            }
        }
    }

    private fun readArray(f: File): List<org.json.JSONObject> = runCatching {
        if (!f.exists()) return emptyList()
        val arr = JSONArray(f.readText())
        (0 until arr.length()).map { arr.getJSONObject(it) }
    }.getOrDefault(emptyList())

    /** Saves happen one after another on their own thread, so the screen never waits for the disk. */
    private val disk = java.util.concurrent.Executors.newSingleThreadExecutor()

    private fun write(f: File, items: List<org.json.JSONObject>) {
        val text = JSONArray().apply { items.forEach { put(it) } }.toString()
        writeLater(f, text)
    }

    /** A full disk or a write error must never close the app: the list stays in memory and is saved next time. */
    private fun writeLater(f: File, text: String) = disk.execute {
        runCatching {
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
        }
    }

    @Synchronized
    private fun savePlaylists(list: List<Playlist>) {
        _playlists.value = list
        write(playlistsFile, list.map { it.toJson() })
    }

    fun createPlaylist(name: String, initial: List<VideoItem> = emptyList(), keep: Boolean = false): Playlist {
        val p = Playlist(UUID.randomUUID().toString(), name.trim().ifBlank { t("قائمة جديدة", "New playlist") }, initial, keep)
        savePlaylists(_playlists.value + p)
        return p
    }

    fun renamePlaylist(id: String, name: String) =
        savePlaylists(_playlists.value.map { if (it.id == id) it.copy(name = name) else it })

    fun deletePlaylist(id: String) = savePlaylists(_playlists.value.filterNot { it.id == id })

    fun addToPlaylist(id: String, item: VideoItem) = savePlaylists(_playlists.value.map {
        if (it.id == id && it.items.none { e -> e.key == item.key }) it.copy(items = it.items + item) else it
    })

    /** Adds a downloaded file; if the playlist already has the online version of it, the file takes its place. */
    fun addLocalToPlaylist(id: String, item: VideoItem) = savePlaylists(_playlists.value.map { p ->
        if (p.id != id || p.items.any { it.key == item.key }) p
        else {
            val i = p.items.indexOfFirst { it.localUri == null && it.url.isNotBlank() && it.url == item.url }
            if (i >= 0) p.copy(items = p.items.toMutableList().apply { set(i, item) }) else p.copy(items = p.items + item)
        }
    })

    /** Points series lists at episodes that were downloaded but not linked yet (e.g. after a list was re-made). */
    fun relinkDownloads() {
        val files = _downloads.value.filter { it.kind == DownloadKind.VIDEO }.associateBy { it.sourceUrl }
        val fixed = _playlists.value.map { p ->
            if (!p.keep) p else p.copy(items = p.items.map { v -> if (v.localUri == null) files[v.url]?.toVideoItem() ?: v else v })
        }
        if (fixed != _playlists.value) savePlaylists(fixed)
    }

    fun unlinkLocal(uri: String, online: VideoItem) = savePlaylists(_playlists.value.map { p ->
        if (p.items.none { it.localUri == uri }) p
        else p.copy(items = p.items.mapNotNull { if (it.localUri == uri) online.takeIf { o -> o.url.isNotBlank() } else it })
    })

    /** A saved file moved to a new place: playlists point to the new one. */
    fun relinkLocal(oldUri: String, newUri: String) = savePlaylists(_playlists.value.map { p ->
        if (p.items.none { it.localUri == oldUri }) p
        else p.copy(items = p.items.map { if (it.localUri == oldUri) it.copy(localUri = newUri) else it })
    })

    fun replaceInPlaylist(id: String, index: Int, item: VideoItem) = savePlaylists(_playlists.value.map {
        if (it.id == id && index in it.items.indices) it.copy(items = it.items.toMutableList().apply { set(index, item) }) else it
    })

    fun removeFromPlaylist(id: String, index: Int) = savePlaylists(_playlists.value.map {
        if (it.id == id && index in it.items.indices) it.copy(items = it.items.toMutableList().apply { removeAt(index) }) else it
    })

    fun moveInPlaylist(id: String, from: Int, to: Int) = savePlaylists(_playlists.value.map {
        if (it.id == id && from in it.items.indices && to in it.items.indices) {
            val l = it.items.toMutableList(); val x = l.removeAt(from); l.add(to, x); it.copy(items = l)
        } else it
    })

    @Synchronized
    fun addDownload(d: DownloadedFile) {
        val list = listOf(d) + _downloads.value.filterNot { it.id == d.id }
        _downloads.value = list
        write(downloadsFile, list.map { it.toJson() })
    }

    /** The same saved file, reached through a new address (keeps its place in the list). */
    @Synchronized
    fun relinkDownload(id: String, newUri: String) {
        val list = _downloads.value.map { if (it.id == id) it.copy(uri = newUri) else it }
        _downloads.value = list
        write(downloadsFile, list.map { it.toJson() })
    }

    /** Remembers the Gallery copy of a saved file, so deleting the file deletes that copy too. */
    @Synchronized
    fun setGalleryCopy(id: String, uri: String) {
        val list = _downloads.value.map { if (it.id == id) it.copy(galleryUri = uri) else it }
        _downloads.value = list
        write(downloadsFile, list.map { it.toJson() })
    }

    @Synchronized
    fun removeDownload(id: String) {
        val list = _downloads.value.filterNot { it.id == id }
        _downloads.value = list
        write(downloadsFile, list.map { it.toJson() })
    }

    @Synchronized
    fun addHistory(item: VideoItem) {
        if (item.isLocal) return
        val list = (listOf(item) + _history.value.filterNot { it.url == item.url }).take(100)
        _history.value = list
        write(historyFile, list.map { it.toJson() })
    }

    private var lastResumeWrite = 0L

    /** Remembers the position; forgets it when the video is (almost) finished. */
    @Synchronized
    fun saveResume(key: String, posMs: Long, durMs: Long, force: Boolean = false) {
        if (durMs < 60_000) return
        val r = _resume.value.toMutableMap(); val pr = _progress.value.toMutableMap()
        if (posMs < 5_000 || posMs > durMs - 15_000) {
            r.remove(key)
            pr.remove(key)
            if (posMs > durMs - 15_000) pr[key] = 1f
        } else {
            // Move it to the end, so the entries dropped below are the ones watched longest ago.
            r.remove(key); pr.remove(key)
            r[key] = posMs; pr[key] = posMs.toFloat() / durMs
        }
        // Keep the most recent 300 entries.
        while (r.size > 300) r.remove(r.keys.first())
        while (pr.size > 300) pr.remove(pr.keys.first())
        _resume.value = r; _progress.value = pr
        val now = System.currentTimeMillis()
        if (force || now - lastResumeWrite > 10_000) {
            lastResumeWrite = now
            val o = org.json.JSONObject()
            pr.forEach { (k, v) -> o.put(k, org.json.JSONArray().put(r[k] ?: 0L).put(v.toDouble())) }
            writeLater(resumeFile, o.toString())
        }
    }

    @Synchronized
    fun clearHistory() {
        _history.value = emptyList()
        write(historyFile, emptyList())
    }
}
