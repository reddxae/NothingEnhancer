package com.nothing.enhancer.ui

import java.io.File
import java.util.concurrent.TimeUnit

internal object SystemUiRestart {
    const val COMMAND = "command -v pkill >/dev/null 2>&1 || exit 127; pkill -x -f com.android.systemui"

    fun run(): Boolean = try {
        finish(ProcessBuilder("su", "-c", COMMAND)
            .redirectOutput(File("/dev/null")).redirectError(File("/dev/null")).start())
    } catch (_: Exception) { false }

    internal fun finish(process: Process): Boolean = try {
        process.waitFor(30, TimeUnit.SECONDS) && process.exitValue() == 0
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        false
    } finally {
        if (process.isAlive) process.destroyForcibly() else process.destroy()
    }
}
