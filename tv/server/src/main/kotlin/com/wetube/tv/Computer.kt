package com.wetube.tv

import com.sun.jna.Function
import java.io.File

/** Opens WeTube when Windows starts, through a small file in the user's own Startup folder. */
class Startup(private val startup: File?, private val program: File?, private val off: File, private val log: (String) -> Unit) {
    private val file = startup?.let { File(it, "WeTube-TV.bat") }

    /** Null where it can't be done: not on Windows, or not run from the package. */
    fun state(): Boolean? = if (file == null || !startup!!.isDirectory || program == null || !File(program, "WeTube.bat").exists()) null else file.exists()

    /** On each start, so a new version takes the place of the old one. The viewer's "no" stays. */
    fun prepare() { if (state() != null && !off.exists()) write() }

    fun set(on: Boolean): Boolean? {
        if (state() == null) return null
        runCatching { if (on) off.delete() else off.writeText("off") }
        if (on) write() else runCatching { file!!.delete() }
        return state()
    }

    private fun write() {
        // The folder's name can hold Arabic letters (hence UTF-8) and percent signs.
        val text = listOf("@echo off", "chcp 65001 >nul", "cd /d \"${program!!.path.replace("%", "%%")}\" || exit /b", "start \"WeTube TV\" /min WeTube.bat quiet", "").joinToString("\r\n")
        runCatching { if (!file!!.exists() || file.readText() != text) { file.writeText(text); log("opens with Windows from now on: $file") } }.onFailure { log("opening with Windows: $it") }
    }

    companion object {
        /** <folder>/runtime is the Java this runs on; WeTube.bat is beside it. */
        fun here(data: File, log: (String) -> Unit) = Startup(
            if (WINDOWS) System.getenv("APPDATA")?.let { File(it, "Microsoft/Windows/Start Menu/Programs/Startup") } else null,
            File(System.getProperty("java.home")).absoluteFile.parentFile, File(data, "no-autostart"), log)
    }
}

val WINDOWS: Boolean = System.getProperty("os.name").startsWith("Windows")

/** Keeps the computer from falling asleep while something is watched, and for ten minutes after. Its screen may still go dark. */
class Awake(private val log: (String) -> Unit, private val hold: () -> Unit = ::notIdle, private val every: Long = 30_000, private val after: Long = 10 * 60_000) {
    @Volatile private var used = 0L
    fun used() { used = System.currentTimeMillis() }

    fun start() = Thread {
        try { while (true) { if (System.currentTimeMillis() - used < after) hold(); Thread.sleep(every) } }
        catch (e: Throwable) { log("keeping the computer awake: $e") }
    }.apply { isDaemon = true; start() }

    companion object {
        /** ES_SYSTEM_REQUIRED: starts Windows' count to sleep again, and changes no setting. */
        private fun notIdle() { if (WINDOWS) Function.getFunction("kernel32", "SetThreadExecutionState").invokeInt(arrayOf(1)) }
    }
}
