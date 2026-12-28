package com.wetube.tv

import com.wetube.app.data.Episodes

/** Songs always start from the beginning: where they were left is not kept. */
object Songs {
    private val words = Regex("""\b(songs?|lyrics?|lyrical|remix|mashup|jukebox|audio|mujra|non ?stop|mp3|ost|dj|mix|music|playlist)\b|[أا]غني[ةه]|[أا]غاني|ريمكس|كوكتيل|شيل[ةه]|شيلات|قوالي""", RegexOption.IGNORE_CASE)
    private val films = Regex("""\b(movies?|films?|drama)\b|فيلم|فلم|مسلسل""", RegexOption.IGNORE_CASE)

    /**
     * [ms]: its length. [music]: YouTube files it under music. YouTube often files songs elsewhere, so anything short that
     * is no episode counts as one, and longer ones go by their title.
     */
    fun isSong(title: String, ms: Long, music: Boolean = false): Boolean = Episodes.number(title) == null &&
        (music || ms in 1 until 600_000 || words.containsMatchIn(title) && !films.containsMatchIn(title))
}
