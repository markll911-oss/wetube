package com.wetube.tv

/** Presses made on a phone, waiting for the TV page to take them. */
class Buttons {
    private class Press(val number: Long, val name: String, val at: Long)
    private val lock = Object()
    private val presses = ArrayDeque<Press>()
    private var last = 0L
    @Volatile private var asked = 0L

    /** False when no TV page is listening. */
    fun press(name: String): Boolean {
        if (name !in NAMES) throw IllegalArgumentException("unknown button: $name")
        synchronized(lock) {
            presses += Press(++last, name, System.currentTimeMillis())
            while (presses.size > 50) presses.removeFirst()
            lock.notifyAll()
        }
        return System.currentTimeMillis() - asked < WAIT + 5_000
    }

    /** Presses after number [after], at once or when one comes; a page that just opened (-1) only learns the last number. */
    fun take(after: Long): Pair<Long, List<String>> = synchronized(lock) {
        asked = System.currentTimeMillis()
        if (after < 0 || after > last) return last to emptyList()
        val end = System.currentTimeMillis() + WAIT
        while (last == after) { val left = end - System.currentTimeMillis(); if (left <= 0) break; lock.wait(left) }
        asked = System.currentTimeMillis()
        // A press that waited long is not wanted any more.
        last to presses.filter { it.number > after && asked - it.at < 5_000 }.map { it.name }
    }

    companion object {
        private const val WAIT = 20_000L
        val NAMES = setOf("up", "down", "left", "right", "ok", "hold", "back", "play", "rewind", "forward", "next", "home", "search")
    }
}
