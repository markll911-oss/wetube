package com.wetube.app.ui

import android.view.KeyEvent
import com.wetube.app.data.t
import com.wetube.app.player.PlayerConnection
import kotlinx.coroutines.flow.MutableStateFlow

/** Keyboard shortcuts for Chromebooks and tablets with a keyboard. */
object KeyShortcuts {
    /** True while the user types in a text field, so letters go to the field instead. */
    @Volatile var typing = false
    /** Bumped to ask the home screen to open and focus the search box. */
    val focusSearch = MutableStateFlow(0)

    val list: List<Pair<String, String>>
        get() = listOf(
            "Space / K" to t("تشغيل / إيقاف", "Play / pause"),
            "J / L" to t("رجوع / تقديم 10 ثوانٍ", "Back / forward 10 seconds"),
            "← / →" to t("رجوع / تقديم 5 ثوانٍ", "Back / forward 5 seconds"),
            "N / P" to t("الفيديو التالي / السابق", "Next / previous video"),
            "F" to t("ملء الشاشة", "Full screen"),
            "M" to t("كتم الصوت", "Mute"),
            "Shift + > / <" to t("أسرع / أبطأ", "Faster / slower"),
            "/" to t("البحث", "Search"),
            "Esc" to t("رجوع / خروج من ملء الشاشة", "Back / leave full screen"),
        )

    /** Returns true when the key was handled. */
    fun handle(e: KeyEvent, toggleFullscreen: () -> Unit, openSearch: () -> Unit): Boolean {
        if (typing || e.action != KeyEvent.ACTION_DOWN || e.isCtrlPressed || e.isAltPressed) return false
        if (e.keyCode == KeyEvent.KEYCODE_SLASH && !e.isShiftPressed) { openSearch(); return true }
        val c = PlayerConnection.controller.value ?: return false
        if (c.mediaItemCount == 0) return false
        fun seekBy(ms: Long) = c.seekTo((c.currentPosition + ms).coerceAtLeast(0))
        when (e.keyCode) {
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_K -> { if (c.isPlaying) c.pause() else c.play() }
            KeyEvent.KEYCODE_J -> seekBy(-10_000)
            KeyEvent.KEYCODE_L -> seekBy(10_000)
            KeyEvent.KEYCODE_DPAD_LEFT -> seekBy(-5_000)
            KeyEvent.KEYCODE_DPAD_RIGHT -> seekBy(5_000)
            KeyEvent.KEYCODE_N -> c.seekToNextMediaItem()
            KeyEvent.KEYCODE_P -> c.seekToPreviousMediaItem()
            KeyEvent.KEYCODE_F -> toggleFullscreen()
            KeyEvent.KEYCODE_M -> c.volume = if (c.volume > 0f) 0f else 1f
            KeyEvent.KEYCODE_PERIOD -> if (e.isShiftPressed) c.setPlaybackSpeed((c.playbackParameters.speed + 0.25f).coerceAtMost(2f)) else return false
            KeyEvent.KEYCODE_COMMA -> if (e.isShiftPressed) c.setPlaybackSpeed((c.playbackParameters.speed - 0.25f).coerceAtLeast(0.25f)) else return false
            else -> return false
        }
        return true
    }
}
