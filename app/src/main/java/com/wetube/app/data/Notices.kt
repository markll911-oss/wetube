package com.wetube.app.data

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.wetube.app.App
import com.wetube.app.R
import com.wetube.app.net.Http
import com.wetube.app.ui.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject

/** App notifications for new versions and stopped sources, written in Arabic and English. */
object Notices {
    private const val ID_UPDATE = 2001
    private const val ID_SOURCES = 2002

    private fun post(context: Context, id: Int, title: String, text: String) {
        val open = PendingIntent.getActivity(
            context, id, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, App.CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text.lineSequence().firstOrNull { it.isNotBlank() } ?: text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        // No notification permission: nothing is shown (the in-app message still appears).
        runCatching { NotificationManagerCompat.from(context).notify(id, n) }
    }

    /** New version: title and changes in both languages. Shown every time the app opens until updated. */
    fun update(context: Context, info: UpdateInfo) {
        val ar = info.notesAr.ifBlank { "تحسينات وإصلاحات." }
        val en = info.notesEn.ifBlank { "Improvements and fixes." }
        post(context, ID_UPDATE, "تحديث جديد WeTube ${info.version} · New update", "$ar\n\n$en")
    }

    fun sourcesStopped(context: Context, names: List<String>) {
        val list = names.joinToString("، ")
        post(context, ID_SOURCES, "مصادر متوقفة · Sources stopped",
            "توقّف: $list. أوقفناه من البحث مؤقتاً لين يتصلّح.\n\nStopped: ${names.joinToString(", ")}. Hidden from search until it is fixed.")
    }
}

/**
 * Weekly source check. A GitHub job tests every source each week and writes which ones stopped working;
 * the app reads it when it opens and leaves those sources out of search, so search stays fast.
 */
object SourceStatus {
    private const val URL = "https://raw.githubusercontent.com/markll911-oss/wetube/source-status/status.json"
    private const val CONFIG = "https://raw.githubusercontent.com/markll911-oss/wetube/main/sources.json"

    /** Source ids from the check: dailymotion, odysee, okru, vk, archive. */
    @Volatile var broken: Set<String> = emptySet()
        private set

    /** Turned off by hand in sources.json (or stopped in the weekly check). */
    @Volatile private var disabled: Set<String> = emptySet()

    /** Addresses that can be changed online in sources.json when a site moves (e.g. "vk.site"). */
    @Volatile private var hosts: Map<String, String> = emptyMap()

    fun ok(id: String) = id !in broken && id !in disabled

    fun host(key: String, default: String): String = hosts[key]?.trimEnd('/')?.ifBlank { null } ?: default

    private fun loadConfig(text: String) {
        val o = JSONObject(text)
        val d = o.optJSONArray("disabled")
        disabled = (0 until (d?.length() ?: 0)).map { d!!.getString(it) }.toSet()
        val h = o.optJSONObject("hosts")
        hosts = h?.keys()?.asSequence()?.associateWith { h.optString(it) }.orEmpty()
        o.optJSONArray("live_sections")?.let { a -> LiveTv.setSections(a) }
    }

    private val names = mapOf("dailymotion" to "Dailymotion", "odysee" to "Odysee", "okru" to "OK.ru", "vk" to "VK", "archive" to "Archive.org")

    suspend fun refresh(context: Context) = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        broken = prefs.getStringSet("broken_sources", emptySet()).orEmpty()
        prefs.getString("sources_config", null)?.let { runCatching { loadConfig(it) } }
        // Source settings kept online, so a site that moves can be fixed without a new version.
        runCatching {
            val text = Http.api.newCall(Request.Builder().url(CONFIG + "?t=" + System.currentTimeMillis()).build()).execute().use { r ->
                if (!r.isSuccessful) return@runCatching
                r.body.string()
            }
            loadConfig(text)
            prefs.edit().putString("sources_config", text).apply()
        }
        runCatching {
            val o = Http.api.newCall(Request.Builder().url("$URL?t=" + System.currentTimeMillis()).build()).execute().use { r ->
                if (!r.isSuccessful) return@runCatching
                JSONObject(r.body.string())
            }
            val arr = o.optJSONArray("broken")
            val now = (0 until (arr?.length() ?: 0)).map { arr!!.getString(it) }.toSet()
            val checked = o.optString("checked")
            broken = now
            prefs.edit().putStringSet("broken_sources", now).apply()
            // One notification per weekly check that found a stopped source.
            if (now.isNotEmpty() && prefs.getString("broken_notified", "") != checked) {
                Notices.sourcesStopped(context, now.map { names[it] ?: it })
                prefs.edit().putString("broken_notified", checked).apply()
            }
        }
    }
}
