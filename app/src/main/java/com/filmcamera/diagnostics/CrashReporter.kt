package com.filmcamera.diagnostics

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Minimal, dependency-free crash/diagnostic capture.
 *
 * The app ships to devices with no adb attached, so an uncaught exception that
 * kills the process previously left no trace at all ("re-develop does nothing").
 * This writes the stack trace to app storage and MainActivity surfaces it on the
 * next launch with a Share action, so a crash can be reported without USB.
 */
object CrashReporter {
    private const val CRASH_FILE = "crash_last.txt"
    private const val DIAG_FILE = "diag.log"
    private const val DIAG_MAX_BYTES = 256 * 1024

    @Volatile private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                val text = buildString {
                    append("time: ").append(stamp).append('\n')
                    append("thread: ").append(thread.name).append('\n')
                    append("exception: ").append(error.javaClass.name).append(": ").append(error.message).append('\n')
                    append(error.stackTraceToString())
                }
                File(app.filesDir, CRASH_FILE).writeText(text)
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Last crash text, or null if none was recorded. */
    fun pending(context: Context): String? = runCatching {
        val f = File(context.applicationContext.filesDir, CRASH_FILE)
        if (f.exists()) f.readText().takeIf { it.isNotBlank() } else null
    }.getOrNull()

    fun clear(context: Context) {
        runCatching { File(context.applicationContext.filesDir, CRASH_FILE).delete() }
    }

    /** Append a timestamped diagnostic line (bounded size). */
    fun diag(context: Context, message: String) {
        runCatching {
            val f = File(context.applicationContext.filesDir, DIAG_FILE)
            if (f.exists() && f.length() > DIAG_MAX_BYTES) f.delete()
            val stamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
            f.appendText("$stamp $message\n")
        }
    }

    fun diagText(context: Context): String? = runCatching {
        val f = File(context.applicationContext.filesDir, DIAG_FILE)
        if (f.exists()) f.readText().takeIf { it.isNotBlank() } else null
    }.getOrNull()

    /**
     * Returns the diagnostic tail when the previous run shows a Develop tap or
     * re-develop enqueue that never reached a worker start/failure (the silent
     * no-op signature), otherwise null.
     */
    fun pendingAnomaly(context: Context): String? = runCatching {
        val lines = diagText(context)?.lines() ?: return null
        val idx = lines.indexOfLast {
            it.contains("sheet: Develop tap") || it.contains("redevelop: enqueue")
        }
        if (idx < 0) return null
        val progressed = lines.drop(idx + 1).any {
            it.contains("worker: start") || it.contains("worker: OK") || it.contains("redevelop: FAILED")
        }
        if (progressed) null else lines.takeLast(40).joinToString("\n")
    }.getOrNull()

    fun clearDiag(context: Context) {
        runCatching { File(context.applicationContext.filesDir, DIAG_FILE).delete() }
    }
}
