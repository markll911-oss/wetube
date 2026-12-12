package com.wetube.app.data

import java.io.File

/** Subtitles were removed from the app; this only cleans up files saved by older versions. */
object OfflineSubs {
    fun cleanUp() { runCatching { File(com.wetube.app.App.instance.filesDir, "subs").deleteRecursively() } }
}
