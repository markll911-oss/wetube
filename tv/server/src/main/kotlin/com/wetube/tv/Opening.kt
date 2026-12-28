package com.wetube.tv

import java.io.File

/** The sound played with the logo when the TV opens the pages: the built-in one, or a file picked on the computer's page. */
class Opening(private val folder: File) {
    private fun file(): File? = folder.listFiles { f -> f.nameWithoutExtension == "opening" && f.extension in TYPES }?.firstOrNull()

    /** Changes with the file, so the TV never plays an older one it kept. */
    fun address(): String = file()?.let { "/opening-sound?${it.lastModified()}" } ?: "/opening.mp3"

    fun picked() = file() != null

    fun read(): Pair<String, ByteArray>? = file()?.let { TYPES.getValue(it.extension) to it.readBytes() }

    /** False when the name is not that of a sound file. */
    fun save(name: String, data: ByteArray): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext !in TYPES || data.isEmpty()) return false
        remove()
        folder.mkdirs()
        File(folder, "opening.$ext").writeBytes(data)
        return true
    }

    /** Back to the built-in sound. */
    fun remove() { while (true) if (file()?.delete() != true) return }

    companion object {
        const val MAX = 10 * 1024 * 1024
        private val TYPES = mapOf("mp3" to "audio/mpeg", "m4a" to "audio/mp4", "aac" to "audio/aac", "wav" to "audio/wav", "ogg" to "audio/ogg", "opus" to "audio/ogg", "mp4" to "audio/mp4")
    }
}
