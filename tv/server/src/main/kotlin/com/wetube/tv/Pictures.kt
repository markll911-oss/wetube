package com.wetube.tv

import com.wetube.app.net.Http
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.awt.Image
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Semaphore
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

/** Tile pictures in the size the TV draws them, made and kept on this computer: the TV has little to load and decode. */
class Pictures(private val folder: File) {
    private val turns = Semaphore(6)

    init { folder.mkdirs(); tidy() }

    /** Type and bytes. Null when [url] is not one of the video sites' pictures: this is no door to other addresses. */
    fun get(url: String, width: Int): Pair<String, ByteArray>? {
        if (!allowed(url)) return null
        val w = width.coerceIn(160, 1280)
        val file = File(folder, MessageDigest.getInstance("SHA-1").digest("$w $url".toByteArray()).joinToString("") { "%02x".format(it) })
        if (file.exists()) runCatching { file.readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return type(it) to it }
        turns.acquire()
        try {
            val original = Http.api.newCall(Request.Builder().url(url).header("User-Agent", Http.DESKTOP_UA).build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("picture HTTP ${r.code}")
                r.body.byteStream().readNBytes(MAX + 1)
            }
            if (original.isEmpty() || original.size > MAX) throw IOException("picture of ${original.size} bytes")
            val data = runCatching { smaller(original, w) }.getOrNull() ?: original
            // Written aside first, so a second request never reads half a picture.
            runCatching {
                val part = File.createTempFile("new", ".part", folder)
                part.writeBytes(data)
                if (!part.renameTo(file)) part.delete()
            }
            return type(data) to data
        } finally { turns.release() }
    }

    /** About 100 MB at most; the oldest go first. */
    private fun tidy() {
        val files = folder.listFiles().orEmpty().filter { it.isFile }
        files.filter { it.name.endsWith(".part") }.forEach { it.delete() }
        if (files.size > KEEP) files.sortedBy { it.lastModified() }.take(files.size - KEEP / 2).forEach { it.delete() }
    }

    companion object {
        /** Null when it is small enough already, or of a kind Java does not read (WebP): the original goes out then. */
        fun smaller(data: ByteArray, width: Int): ByteArray? {
            var image: BufferedImage = ImageIO.read(data.inputStream()) ?: return null
            if (image.width <= width) return null
            val height = maxOf(1, image.height * width / image.width)
            // By halves first, else fine lines break up.
            while (image.width >= width * 2) image = drawn(image, image.width / 2, maxOf(1, image.height / 2))
            image = drawn(image, width, height)
            val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
            return ByteArrayOutputStream().also { out ->
                ImageIO.createImageOutputStream(out).use { s ->
                    writer.output = s
                    writer.write(null, IIOImage(image, null, null), writer.defaultWriteParam.apply { compressionMode = ImageWriteParam.MODE_EXPLICIT; compressionQuality = .84f })
                }
                writer.dispose()
            }.toByteArray().takeIf { it.size < data.size }
        }

        private fun drawn(from: Image, w: Int, h: Int) = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).apply {
            createGraphics().run { setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC); drawImage(from, 0, 0, w, h, null); dispose() }
        }

        fun type(d: ByteArray) = when {
            d.size > 12 && String(d, 8, 4, Charsets.ISO_8859_1) == "WEBP" -> "image/webp"
            d.size > 4 && String(d, 1, 3, Charsets.ISO_8859_1) == "PNG" -> "image/png"
            else -> "image/jpeg"
        }

        private const val MAX = 5 * 1024 * 1024
        private const val KEEP = 3000
        private val SITES = listOf("ytimg.com", "ggpht.com", "googleusercontent.com", "dmcdn.net")
        fun allowed(url: String) = url.toHttpUrlOrNull()?.let { u -> SITES.any { u.host == it || u.host.endsWith(".$it") } } ?: false
    }
}
