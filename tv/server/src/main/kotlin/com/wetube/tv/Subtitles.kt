package com.wetube.tv

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

/** Subtitle files (SRT, VTT) lying beside a film, or in a "Subs" folder there. */
object Subtitles {
    private val TYPES = setOf("srt", "vtt")
    private val FOLDERS = setOf("subs", "sub", "subtitles", "subtitle", "ترجمة", "الترجمة", "ترجمات")
    private const val MAX = 5_000_000L
    private val LANGUAGES = mapOf("ar" to "ar", "ara" to "ar", "arabic" to "ar", "عربي" to "ar", "عربية" to "ar", "العربية" to "ar", "مترجم" to "ar", "en" to "en", "eng" to "en", "english" to "en",
        "fr" to "fr", "fre" to "fr", "fra" to "fr", "french" to "fr", "es" to "es", "spa" to "es", "spanish" to "es", "de" to "de", "ger" to "de", "deu" to "de", "german" to "de", "tr" to "tr", "tur" to "tr", "turkish" to "tr",
        "ur" to "ur", "urd" to "ur", "urdu" to "ur", "hi" to "hi", "hin" to "hi", "hindi" to "hi", "fa" to "fa", "per" to "fa", "persian" to "fa", "it" to "it", "ita" to "it", "italian" to "it")

    fun of(film: File): List<Caption> {
        val here = film.parentFile?.listFiles().orEmpty()
        val alone = here.count { Mine.plays(it) } == 1
        val stem = film.nameWithoutExtension.lowercase(); val title = Movies.title(film.nameWithoutExtension).lowercase()
        fun mine(name: String) = name.lowercase().startsWith(stem) || Movies.title(name).lowercase().let { it == title || it.startsWith("$title.") }
        val found = here.filter { alone || mine(it.nameWithoutExtension) } + here.filter { it.name.lowercase() in FOLDERS && it.isDirectory }.flatMap { d ->
            d.listFiles().orEmpty().flatMap { f -> if (f.isDirectory) { if (alone || mine(f.name)) f.listFiles().orEmpty().toList() else emptyList() } else if (alone || mine(f.nameWithoutExtension)) listOf(f) else emptyList() }
        }
        val count = HashMap<String, Int>()
        return found.filter { it.extension.lowercase() in TYPES && it.isFile && it.length() in 1..MAX && !it.name.startsWith('.') }
            // The one named like the film before others of the same language.
            .sortedWith(compareBy<File> { !it.name.lowercase().startsWith(stem) }.thenBy { it.name.length }.thenBy { it.name }).take(30).map { f ->
                val lang = language(f, stem); val n = count.merge(lang, 1, Int::plus)!!
                Caption(lang, false, "${f.path} ${f.lastModified()}", file = f, number = n)
            }
    }

    /** From the file's name, else from what is written in it. */
    private fun language(f: File, stem: String): String {
        val name = f.nameWithoutExtension.lowercase(); val rest = if (name.startsWith(stem)) name.removePrefix(stem) else name
        // The film's own name may hold such a word, so only the end of the file's name counts.
        rest.split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }.takeLast(2).reversed().firstNotNullOfOrNull { LANGUAGES[it] }?.let { return it }
        val text = text(f.inputStream().use { it.readNBytes(40_000) }, whole = false)
        val letters = text.count { it.isLetter() }; val arabic = text.count { it in '\u0600'..'\u06FF' && it.isLetter() }
        return when {
            arabic * 3 > letters -> if (text.count { it in "پچگژی" } * 50 > arabic) "fa" else "ar"
            Regex("\\b(the|and|you|is)\\b", RegexOption.IGNORE_CASE).findAll(text).count() > 10 -> "en"
            else -> "und"
        }
    }

    /** Older Arabic files are written in Windows' own Arabic letters. */
    fun text(d: ByteArray, whole: Boolean = true): String {
        fun at(i: Int) = d.getOrElse(i) { 0 }.toInt() and 255
        if (at(0) == 0xFF && at(1) == 0xFE) return String(d, 2, d.size - 2, Charsets.UTF_16LE)
        if (at(0) == 0xFE && at(1) == 0xFF) return String(d, 2, d.size - 2, Charsets.UTF_16BE)
        // The beginning of a file may end inside a letter.
        var n = d.size
        if (!whole) { while (n > 0 && at(n - 1) and 0xC0 == 0x80) n--; if (n > 0 && at(n - 1) >= 0xC0) n-- }
        return try { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(d, 0, n)).toString().removePrefix("\uFEFF") }
        catch (e: CharacterCodingException) { String(d, Charset.forName("windows-1256")) }
    }

    private val TIME = Regex("(?:(\\d+):)?(\\d{1,2}):(\\d{1,2})[,.](\\d{1,3})\\s*-->\\s*(?:(\\d+):)?(\\d{1,2}):(\\d{1,2})[,.](\\d{1,3})")

    fun read(f: File): List<Captions.Cue> = parse(text(f.readBytes())).ifEmpty { throw java.io.IOException("subtitles unreadable") }

    fun parse(text: String): List<Captions.Cue> {
        val cues = ArrayList<Captions.Cue>(); val lines = text.lines(); var i = 0
        while (i < lines.size) {
            val m = TIME.find(lines[i++]) ?: continue
            fun secs(at: Int) = m.groupValues.let { g -> (g[at].toIntOrNull() ?: 0) * 3600 + g[at + 1].toInt() * 60 + g[at + 2].toInt() + g[at + 3].padEnd(3, '0').toInt() / 1000.0 }
            val said = ArrayList<String>()
            while (i < lines.size && lines[i].isNotBlank() && !TIME.containsMatchIn(lines[i])) said += lines[i++]
            // No empty line before the next number.
            if (i < lines.size && TIME.containsMatchIn(lines[i]) && said.lastOrNull()?.trim()?.toIntOrNull() != null) said.removeLast()
            val words = said.joinToString("\n") { it.replace(Regex("<[^>]*>|\\{\\\\[^}]*\\}"), "").replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&").trim() }.trim()
            if (words.isNotEmpty() && secs(5) > secs(1)) cues += Captions.Cue(secs(1), secs(5), words)
        }
        return cues.sortedBy { it.from }
    }
}
