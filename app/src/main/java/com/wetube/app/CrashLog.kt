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

    /** The saved crash, once: it is cleared after reading. Falls back to Android's own report of a freeze. */
    fun takeLast(ctx: Context): String? {
        val f = file(ctx)
        if (f.exists()) return runCatching { f.readText() }.getOrNull().also { f.delete() }?.takeIf { it.isNotBlank() }
        return lastFreeze(ctx)
    }

    /**
     * "App isn't responding": Android keeps a report of where the app was stuck (Android 11 and later).
     * Shown once per report: the main (screen) thread's part, which is what froze.
     */
    private fun lastFreeze(ctx: Context): String? {
        if (android.os.Build.VERSION.SDK_INT < 30) return null
        return runCatching {
            val am = ctx.getSystemService(android.app.ActivityManager::class.java) ?: return null
            val info = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 5)
                .firstOrNull { it.reason == android.app.ApplicationExitInfo.REASON_ANR } ?: return null
            val prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
            if (info.timestamp <= prefs.getLong("anr_seen", 0L)) return null
            prefs.edit().putLong("anr_seen", info.timestamp).apply()
            val trace = info.traceInputStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            // The "main" thread block, then a little of the rest.
            val start = trace.indexOf("\"main\"")
            val main = if (start >= 0) trace.substring(start).substringBefore("\n\n\"").take(4000) else trace.take(4000)
            buildString {
                append("WeTube ").append(BuildConfig.VERSION_NAME).append(" · Android ").append(android.os.Build.VERSION.RELEASE)
                append(" · ").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL).append('\n')
                append(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(info.timestamp)))
                append(" · ANR · ").append(info.description ?: "").append("\n\n").append(main)
            }
        }.getOrNull()
    }
}
