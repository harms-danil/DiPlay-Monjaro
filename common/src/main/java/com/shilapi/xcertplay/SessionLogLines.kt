package com.shilapi.xcertplay

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Diagnostic lines from outside a CarPlay window: experiment switches, the car hotspot started when DiPlay opens.
 * With a window open they go to its session log ([sink]); without one they are appended to `logs/diplay.log`,
 * which the next window keeps as `previous.log`, so the diagnostic report has them either way.
 */
internal object SessionLogLines {
    /** The running CarPlay window's session log. */
    @Volatile var sink: ((String) -> Unit)? = null

    private val writer = Executors.newSingleThreadExecutor { Thread(it, "diplay-session-lines").apply { isDaemon = true } }

    fun append(context: Context, line: String, nowMillis: Long = System.currentTimeMillis()) {
        DetailedLog.init(context)
        val current = sink
        if (current != null) {
            runCatching { current(line) }
            return
        }
        val file = File(File(context.applicationContext.filesDir, "logs"), "diplay.log")
        val stamped = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(nowMillis)) + "  " + line
        val safe = DiagnosticRedactor.redact(stamped) ?: return
        // Into the detailed log even when diplay.log has stopped growing.
        DetailedLog.append(safe, nowMillis)
        runCatching {
            writer.execute {
                runCatching {
                    // Without a window nothing rotates the file; stop at the size a window's log rotates at.
                    if (file.length() >= SessionLogFile.MAX_BYTES) return@runCatching
                    file.parentFile?.mkdirs()
                    file.appendText(safe + "\n")
                }
            }
        }
    }

    /** Waits, at most 2 s, for lines on their way to the file: before a window rotates it, and in tests. */
    internal fun awaitIdle() {
        val done = CountDownLatch(1)
        writer.execute { done.countDown() }
        done.await(2, TimeUnit.SECONDS)
    }
}
