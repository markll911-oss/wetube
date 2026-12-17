package com.wetube.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Picks the Arabic or English text according to the language chosen in Settings. */
fun t(ar: String, en: String): String = if (Settings.isEnglish) en else ar

/** User preferences: where downloads are saved, MP3 quality. */
object Settings {
    private const val PREFS = "settings"
    private const val KEY_TREE = "save_tree"
    private const val KEY_MP3 = "mp3_kbps"

    private val _saveTree = MutableStateFlow<Uri?>(null)
    /** Folder picked by the user (SD card or anywhere), or null for Download/WeTube. */
    val saveTree: StateFlow<Uri?> = _saveTree

    private const val KEY_GALLERY = "gallery"
    private val _gallery = MutableStateFlow(false)
    /** Save videos to Movies/WeTube (shown in the Gallery) and audio to Music/WeTube. */
    val gallery: StateFlow<Boolean> = _gallery

    fun setGallery(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_GALLERY, on).apply()
        _gallery.value = on
    }

    private const val KEY_LANG = "lang"
    @Volatile var isEnglish = false
        private set
    fun setEnglish(context: Context, en: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_LANG, en).apply()
        isEnglish = en
    }

    private const val KEY_THEME = "theme"
    private const val KEY_ACCENT = "accent"
    /** 0 = dark, 1 = light, 2 = follow system. */
    private val _theme = MutableStateFlow(0)
    val theme: StateFlow<Int> = _theme
    private val _accent = MutableStateFlow(0)
    val accent: StateFlow<Int> = _accent
    fun setTheme(context: Context, v: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_THEME, v).apply(); _theme.value = v
    }
    fun setAccent(context: Context, v: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_ACCENT, v).apply(); _accent.value = v
    }

    private const val KEY_AUTO_UPDATE = "auto_update"
    private val _autoUpdate = MutableStateFlow(true)
    val autoUpdate: StateFlow<Boolean> = _autoUpdate
    fun setAutoUpdate(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_AUTO_UPDATE, on).apply()
        _autoUpdate.value = on
    }

    private const val KEY_AUTOPLAY = "autoplay_next"
    private val _autoplay = MutableStateFlow(true)
    /** When the last video in the queue ends, play the next episode or a related video (like YouTube). */
    val autoplay: StateFlow<Boolean> = _autoplay
    fun setAutoplay(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_AUTOPLAY, on).apply()
        _autoplay.value = on
    }

    private const val KEY_SPONSOR = "sponsorblock"
    private val _sponsorBlock = MutableStateFlow(true)
    /** Skip sponsor/intro/outro segments marked by the SponsorBlock community. */
    val sponsorBlock: StateFlow<Boolean> = _sponsorBlock
    fun setSponsorBlock(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_SPONSOR, on).apply()
        _sponsorBlock.value = on
    }

    /** On/off options stored by name. */
    class Flag(val key: String, default: Boolean) {
        internal val flow = MutableStateFlow(default)
        val value get() = flow.value
        val state: StateFlow<Boolean> get() = flow
        internal val def = default
        fun set(context: Context, on: Boolean) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(key, on).apply(); flow.value = on
        }
    }
    /** Lowest video quality (240p) and small thumbnails, for weak or costly internet. */
    val dataSaver = Flag("data_saver", false)
    /** Downloads wait for Wi-Fi. */
    val wifiOnly = Flag("dl_wifi_only", false)
    /** Downloads run only at night (midnight to 6 AM). */
    val nightOnly = Flag("dl_night_only", false)
    /** Delete downloaded episodes after they are watched to the end. */
    val autoDeleteWatched = Flag("auto_delete_watched", false)
    private val flags = listOf(dataSaver, wifiOnly, nightOnly, autoDeleteWatched)

    private val _mp3Kbps = MutableStateFlow(192)
    val mp3Kbps: StateFlow<Int> = _mp3Kbps

    fun init(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = p.getString(KEY_TREE, null)?.let { Uri.parse(it) }
        _saveTree.value = stored?.takeIf { uri ->
            context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
        }
        // Android (or ChromeOS) dropped the folder's permission: remember it, so the app can ask for it again.
        lostTree = stored?.takeIf { _saveTree.value == null }
        _mp3Kbps.value = p.getInt(KEY_MP3, 192)
        _gallery.value = false
        _theme.value = p.getInt(KEY_THEME, 0)
        isEnglish = p.getBoolean(KEY_LANG, false)
        _accent.value = p.getInt(KEY_ACCENT, 0)
        _autoUpdate.value = p.getBoolean(KEY_AUTO_UPDATE, true)
        _autoplay.value = p.getBoolean(KEY_AUTOPLAY, true)
        _sponsorBlock.value = p.getBoolean(KEY_SPONSOR, true)
        flags.forEach { it.flow.value = p.getBoolean(it.key, it.def) }
    }

    /** The save folder chosen before, whose permission was lost (null when all is fine). */
    @Volatile var lostTree: Uri? = null
        private set

    /**
     * The old folder's permission is kept here: saved files are still read from it while they are moved,
     * and [FolderAccess.releaseUnused] lets it go once nothing points there any more.
     */
    fun setSaveTree(context: Context, uri: Uri?) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            FolderAccess.forgetGrants()
        }
        p.edit().putString(KEY_TREE, uri?.toString()).apply()
        _saveTree.value = uri
        lostTree = null
    }

    fun setMp3Kbps(context: Context, kbps: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_MP3, kbps).apply()
        _mp3Kbps.value = kbps
    }

    /** Human-readable folder name, e.g. "SD card: Movies" or "Download/WeTube". */
    fun describe(uri: Uri?): String {
        if (uri == null) return t("داخل البرنامج", "Inside the app")
        val id = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return uri.toString()
        val volume = id.substringBefore(':')
        val path = id.substringAfter(':', "").ifBlank { "/" }
        val where = when {
            volume.equals("primary", true) -> t("الذاكرة الداخلية", "Internal storage")
            volume.equals("home", true) -> t("المستندات", "Documents")
            volume.matches(Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}")) -> t("بطاقة SD", "SD card")
            volume.matches(Regex("[0-9A-Fa-f]{12,}")) -> t("ذاكرة خارجية", "External drive")
            else -> volume
        }
        return "$where: $path"
    }
}
