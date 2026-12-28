package com.wetube.app.data

/** Picks the Arabic or English text according to the language chosen in Settings. */
fun t(ar: String, en: String): String = if (Settings.isEnglish) en else ar

/** The part of the Android app's settings that the copied data code reads. */
object Settings {
    class Flag(@Volatile var value: Boolean)
    val dataSaver = Flag(false)
    @Volatile var isEnglish = false
}
