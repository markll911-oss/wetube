package com.wetube.app.player

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.wetube.app.data.VideoItem

object MediaIds {
    const val VIDEO = "yt:v:"
    const val AUDIO = "yt:a:"
    const val LOCAL = "local:"

    fun isYouTube(id: String) = id.startsWith(VIDEO) || id.startsWith(AUDIO)
    fun isAudioOnly(id: String) = id.startsWith(AUDIO)
    fun youTubeUrl(id: String) = id.removePrefix(VIDEO).removePrefix(AUDIO)
}

const val EXTRA_ITEM_JSON = "wetube_item"

fun VideoItem.toMediaItem(audioOnly: Boolean): MediaItem {
    val id: String
    val uri: Uri
    if (localUri != null) {
        id = MediaIds.LOCAL + localUri
        uri = Uri.parse(localUri)
    } else {
        id = (if (audioOnly) MediaIds.AUDIO else MediaIds.VIDEO) + url
        uri = Uri.parse("wetube://stream")
    }
    val extras = Bundle().apply { putString(EXTRA_ITEM_JSON, toJson().toString()) }
    val meta = MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(uploader)
        .setDisplayTitle(title)
        .setArtworkUri(thumbnail?.let { Uri.parse(it) })
        .setExtras(extras)
        .build()
    val subs = if (localUri != null && !localIsAudio) com.wetube.app.data.OfflineSubs.fileFor(url)?.let { f ->
        listOf(MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(f))
            .setMimeType(androidx.media3.common.MimeTypes.TEXT_VTT).setSelectionFlags(androidx.media3.common.C.SELECTION_FLAG_DEFAULT).build())
    } else null
    return MediaItem.Builder()
        .setMediaId(id)
        .setUri(uri)
        .apply { if (subs != null) setSubtitleConfigurations(subs) }
        .setMediaMetadata(meta)
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
        .build()
}

fun MediaItem.toVideoItem(): VideoItem? = mediaMetadata.extras?.getString(EXTRA_ITEM_JSON)?.let {
    runCatching { VideoItem.fromJson(org.json.JSONObject(it)) }.getOrNull()
}
