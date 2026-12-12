package com.wetube.app

import android.content.Context
import java.io.File

/**
 * Keeps the last crash (what went wrong and where) in a small file, so the next time the app opens it can show
 * it and the person can send it for fixing. Nothing leaves the phone unless they copy it.
 */
object CrashLog {
    private fun file(ctx: Context) = File(ctx.filesDir, "last_crash.txt")

    fun install(app: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { save(app, e, "thread ${t.name}") }
            previous?.uncaughtException(t, e)
        }
    }

    fun save(ctx: Context, e: Throwable, where: String = "") {
        val text = buildString {
            append("WeTube ").append(BuildConfig.VERSION_NAME).append(" · Android ").append(android.os.Build.VERSION.RELEASE)
            append(" · ").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL).append('\n')
            append(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date()))
            if (where.isNotBlank()) append(" · ").append(where)
            append("\n\n").append(android.util.Log.getStackTraceString(e).take(6000))
        }
        runCatching { file(ctx.applicationContext).writeText(text) }
    }

    /** The saved crash, once: it is cleared after reading. */
    fun takeLast(ctx: Context): String? {
        val f = file(ctx)
        if (!f.exists()) return null
        return runCatching { f.readText() }.getOrNull().also { f.delete() }?.takeIf { it.isNotBlank() }
    }
}
