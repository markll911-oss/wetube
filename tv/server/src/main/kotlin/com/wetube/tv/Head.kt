package com.wetube.tv

import java.io.InputStream

/** The first [size] bytes of a stream, fetched ahead so that they are on this computer when the TV asks. Can be read while they still arrive. */
class Head(val size: Int, private val from: () -> InputStream) {
    private val lock = Object()
    private val data = ByteArray(size)
    private var have = 0
    private var over = false

    init {
        Thread {
            runCatching {
                from().use { s ->
                    while (have < size) {
                        val n = s.read(data, have, size - have)
                        if (n < 0) break
                        synchronized(lock) { have += n; lock.notifyAll() }
                    }
                }
            }
            synchronized(lock) { over = true; lock.notifyAll() }
        }.apply { isDaemon = true }.start()
    }

    /** Waits for byte [at]; false when it will not come. */
    fun has(at: Long): Boolean = synchronized(lock) {
        val end = System.currentTimeMillis() + 15_000
        while (have <= at && !over) { val left = end - System.currentTimeMillis(); if (left <= 0) break; lock.wait(left) }
        have > at
    }

    fun read(start: Int, end: Int): InputStream = object : InputStream() {
        private var at = start
        override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xff }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (at > end) return -1
            if (!has(at.toLong())) throw java.io.IOException("the stream stopped")
            val n = minOf(len, end - at + 1, synchronized(lock) { have } - at)
            data.copyInto(b, off, at, at + n); at += n
            return n
        }
    }
}
