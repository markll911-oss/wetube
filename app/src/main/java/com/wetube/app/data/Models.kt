package com.wetube.app.data

import org.json.JSONObject

/** A video as shown in lists, or an entry of a playlist. */
data class VideoItem(
    val url: String,
    val title: String,
    val uploader: String = "",
    val durationSec: Long = -1,
    val thumbnail: String? = null,
    /** content:// or file:// URI when this entry is a downloaded file. */
    val localUri: String? = null,
    /** For local entries: whether the file is audio only. */
    val localIsAudio: Boolean = false,
    val uploaderUrl: String? = null,
    /** Upload time in epoch ms, or -1 when unknown. */
    val uploadedAt: Long = -1,
    val uploadedText: String? = null,
    val viewCount: Long = -1,
    val uploaderAvatar: String? = null,
) {
    val isLocal get() = localUri != null
    val key get() = localUri ?: url

    fun toJson(): JSONObject = JSONObject()
        .put("url", url).put("title", title).put("uploader", uploader)
        .put("duration", durationSec).put("thumb", thumbnail ?: "")
        .put("local", localUri ?: "").put("localAudio", localIsAudio)
        .put("uurl", uploaderUrl ?: "").put("at", uploadedAt)
        .put("views", viewCount).put("avatar", uploaderAvatar ?: "")

    companion object {
        fun fromJson(o: JSONObject) = VideoItem(
            url = o.optString("url"),
            title = o.optString("title"),
            uploader = o.optString("uploader"),
            durationSec = o.optLong("duration", -1),
            thumbnail = o.optString("thumb").ifBlank { null },
            localUri = o.optString("local").ifBlank { null },
            localIsAudio = o.optBoolean("localAudio"),
            uploaderUrl = o.optString("uurl").ifBlank { null },
            uploadedAt = o.optLong("at", -1),
            viewCount = o.optLong("views", -1),
            uploaderAvatar = o.optString("avatar").ifBlank { null },
        )
    }
}

data class Channel(val url: String, val name: String, val avatar: String?) {
    fun toJson(): JSONObject = JSONObject().put("url", url).put("name", name).put("avatar", avatar ?: "")
    companion object {
        fun fromJson(o: JSONObject) = Channel(o.getString("url"), o.optString("name"), o.optString("avatar").ifBlank { null })
    }
}

data class Playlist(val id: String, val name: String, val items: List<VideoItem>,
                    /** Series downloads: files stay listed in Downloads too. */
                    val keep: Boolean = false) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("keep", keep)
        .put("items", org.json.JSONArray().apply { items.forEach { put(it.toJson()) } })

    companion object {
        fun fromJson(o: JSONObject): Playlist {
            val arr = o.optJSONArray("items")
            val items = if (arr == null) emptyList() else (0 until arr.length()).map {
                VideoItem.fromJson(arr.getJSONObject(it))
            }
            return Playlist(o.getString("id"), o.getString("name"), items, o.optBoolean("keep"))
        }
    }
}

enum class DownloadKind { VIDEO, MP3, AUDIO }

data class DownloadedFile(
    val id: String,
    val title: String,
    val uploader: String,
    val thumbnail: String?,
    val sourceUrl: String,
    val uri: String,
    val displayName: String,
    val kind: DownloadKind,
    val sizeBytes: Long,
    val createdAt: Long,
    val durationSec: Long,
    /** Sub-folder the file sits in (a series' name), or null when it is straight in the downloads folder. */
    val folder: String? = null,
    /** The copy made by "Save to Gallery", deleted together with the file. */
    val galleryUri: String? = null,
) {
    fun toVideoItem() = VideoItem(
        url = sourceUrl, title = title, uploader = uploader, durationSec = durationSec,
        thumbnail = thumbnail, localUri = uri, localIsAudio = kind != DownloadKind.VIDEO,
    )

    fun toJson(): JSONObject = JSONObject().put("id", id).put("title", title)
        .put("uploader", uploader).put("thumb", thumbnail ?: "").put("src", sourceUrl)
        .put("uri", uri).put("name", displayName).put("kind", kind.name)
        .put("size", sizeBytes).put("at", createdAt).put("duration", durationSec)
        .put("folder", folder ?: "").put("gallery", galleryUri ?: "")

    companion object {
        fun fromJson(o: JSONObject) = DownloadedFile(
            id = o.getString("id"), title = o.optString("title"), uploader = o.optString("uploader"),
            thumbnail = o.optString("thumb").ifBlank { null }, sourceUrl = o.optString("src"),
            uri = o.getString("uri"), displayName = o.optString("name"),
            kind = runCatching { DownloadKind.valueOf(o.optString("kind")) }.getOrDefault(DownloadKind.VIDEO),
            sizeBytes = o.optLong("size"), createdAt = o.optLong("at"), durationSec = o.optLong("duration", -1),
            folder = o.optString("folder").ifBlank { null }, galleryUri = o.optString("gallery").ifBlank { null },
        )
    }
}

fun formatDuration(sec: Long): String {
    if (sec < 0) return ""
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun formatSize(bytes: Long): String = when {
    bytes <= 0 -> ""
    bytes < 1024 * 1024 -> "%.0f KB".format(bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
    else -> "%.2f GB".format(bytes / 1024.0 / 1024.0 / 1024.0)
}
