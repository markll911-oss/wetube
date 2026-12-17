package com.wetube.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.core.content.FileProvider
import com.wetube.app.BuildConfig
import com.wetube.app.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File

data class UpdateInfo(val version: String, val apkUrl: String, val notesAr: String, val notesEn: String = "") {
    /** Both languages, Arabic first. */
    val notes: String get() = listOf(notesAr, notesEn).filter { it.isNotBlank() }.joinToString("\n\n")
}

/** Checks the project's GitHub releases for a newer APK and installs it. */
object Updater {
    const val REPO = "markll911-oss/wetube"
    private const val PREF_LAST = "last_update_check"

    private val _available = MutableStateFlow<UpdateInfo?>(null)
    val available: StateFlow<UpdateInfo?> = _available
    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status

    private fun parts(v: String) = v.trimStart('v', 'V').split('.', '-').mapNotNull { it.toIntOrNull() }

    fun isNewer(remote: String, local: String = BuildConfig.VERSION_NAME): Boolean {
        val a = parts(remote); val b = parts(local)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Returns the newer release, or null if up to date. */
    suspend fun check(context: Context, manual: Boolean, onOpen: Boolean = false): UpdateInfo? = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        if (!manual && !onOpen && System.currentTimeMillis() - prefs.getLong(PREF_LAST, 0) < 6 * 3600_000L) return@withContext _available.value
        if (manual) _status.value = t("جارٍ البحث عن تحديث…", "Checking for updates…")
        // update.json first: it has the notes in both languages.
        val result = runCatching { runCatching { fromManifest() }.getOrNull() ?: fromReleases() }
        prefs.edit().putLong(PREF_LAST, System.currentTimeMillis()).apply()
        result.onSuccess { info ->
            _available.value = info
            if (manual) _status.value = if (info == null) t("لديك أحدث نسخة (${BuildConfig.VERSION_NAME})", "You have the latest version (${BuildConfig.VERSION_NAME})") else t("نسخة جديدة متاحة: ${info.version}", "New version available: ${info.version}")
        }.onFailure { if (manual) _status.value = t("تعذّر البحث عن تحديث: ${it.message}", "Could not check for updates: ${it.message}") }
        result.getOrNull()
    }

    /** update.json in the repository: {"version":"2.6","apk":"https://…/WeTube.apk","notes":"…"} */
    private fun fromManifest(): UpdateInfo? {
        val req = Request.Builder().url("https://raw.githubusercontent.com/$REPO/main/update.json?t=" + System.currentTimeMillis()).build()
        return Http.api.newCall(req).execute().use { r ->
            if (r.code == 404) return null
            if (!r.isSuccessful) throw Exception("HTTP ${r.code}")
            val o = JSONObject(r.body.string())
            val v = o.optString("version"); val apk = o.optString("apk")
            if (apk.isNotBlank() && isNewer(v)) UpdateInfo(v.trimStart('v'), apk, o.optString("notes"), o.optString("notes_en")) else null
        }
    }

    private fun fromReleases(): UpdateInfo? {
        run {
            val req = Request.Builder().url("https://api.github.com/repos/$REPO/releases/latest")
                .header("Accept", "application/vnd.github+json").build()
            Http.api.newCall(req).execute().use { r ->
                if (r.code == 404) return null
                if (!r.isSuccessful) throw Exception("HTTP ${r.code}")
                val o = JSONObject(r.body.string())
                val tag = o.optString("tag_name")
                val assets = o.optJSONArray("assets")
                var apk: String? = null
                if (assets != null) for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.optString("name").endsWith(".apk")) { apk = a.optString("browser_download_url"); break }
                }
                return if (apk != null && isNewer(tag)) UpdateInfo(tag.trimStart('v'), apk, o.optString("body")) else null
            }
        }
    }

    /** Downloads the APK and opens the system installer. */
    suspend fun downloadAndInstall(context: Context, info: UpdateInfo) {
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            _status.value = t("اسمح للبرنامج بتثبيت التحديثات ثم اضغط «تحديث» مرة أخرى", "Allow the app to install updates, then tap \"Update\" again")
            context.startActivity(
                Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        val file = withContext(Dispatchers.IO) {
            val f = File(context.cacheDir, "updates/WeTube-${info.version}.apk").apply { parentFile?.mkdirs() }
            // Older update files are no longer needed (each one is ~20 MB).
            f.parentFile?.listFiles()?.forEach { if (it != f) it.delete() }
            _status.value = t("جارٍ تنزيل التحديث…", "Downloading update…")
            try { Http.api.newCall(Request.Builder().url(info.apkUrl).build()).execute().use { r ->
                if (!r.isSuccessful) throw Exception("HTTP ${r.code}")
                val total = r.body.contentLength()
                f.outputStream().use { out ->
                    r.body.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024); var done = 0L
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            out.write(buf, 0, n); done += n
                            if (total > 0) _status.value = t("جارٍ تنزيل التحديث… ${done * 100 / total}%", "Downloading update… ${done * 100 / total}%")
                        }
                    }
                }
            } } catch (e: Exception) { f.delete(); throw e }
            f
        }
        _status.value = t("افتح شاشة التثبيت واضغط «تحديث»", "On the install screen, tap \"Update\"")
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
