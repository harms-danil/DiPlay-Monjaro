package com.shilapi.xcertplay.network

import android.content.Context
import com.shilapi.xcertplay.hud.HeadUnitAdbShell
import java.io.Closeable
import java.util.concurrent.Executors

/**
 * The car hotspot's frequency from Android's own Wi-Fi dump over the head unit's ADB, for a driver that does not
 * tell it to an app: the Monjaro's answers errno 95 (every line of the 2026-12-18–22 logs). Read in the background
 * at the session's start and every [REFRESH_NS], or [RETRY_NS] after no answer; [current] never waits. ADB is only used when already approved.
 */
internal class HotspotChannelAdb(
    private val shell: (String) -> String?,
    private val closeShell: () -> Unit = {},
) : Closeable {
    constructor(context: Context, adb: HeadUnitAdbShell = HeadUnitAdbShell("DiPlay-HotspotChannel")) : this(
        { command -> adb.run(context.applicationContext, command, READ_TIMEOUT_MILLIS) },
        { adb.close() },
    )

    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "diplay-hotspot-channel").apply { isDaemon = true }
    }
    @Volatile private var last = "ADB not read yet"
    private var askedNs: Long? = null

    /** What the last read said: "5745, ADB", or why it is unknown. Starts the next read when due. */
    @Synchronized
    fun current(nowNs: Long): String {
        val wait = if (last == NO_ANSWER) RETRY_NS else REFRESH_NS
        if (askedNs?.let { nowNs - it >= wait } != false) {
            askedNs = nowNs
            runCatching { executor.execute { last = read() } }
        }
        return last
    }

    internal fun read(): String {
        val text = runCatching { shell(COMMAND) }.getOrNull() ?: return NO_ANSWER
        return frequency(text)?.let { "$it, ADB" } ?: "ADB: the car does not say"
    }

    override fun close() {
        executor.shutdownNow()
        // The shell's own lock may be held by a read that is still waiting; that must not hold up the caller.
        Thread({ runCatching(closeShell) }, "diplay-hotspot-channel-close").apply { isDaemon = true }.start()
    }

    internal companion object {
        const val REFRESH_NS = 300_000_000_000L
        const val RETRY_NS = 60_000_000_000L
        const val NO_ANSWER = "ADB no answer"
        const val READ_TIMEOUT_MILLIS = 5_000
        /** Only the two lines with a frequency leave the shell: the dump also names networks and addresses. */
        const val COMMAND = "dumpsys wifi | grep mReportedFrequency; iw dev 2>/dev/null | grep -A8 'type AP' | grep channel"

        /**
         * SoftApManager's "mReportedFrequency: 5745", or iw's "channel 149 (5745 MHz)" for the access point. Access
         * points in different bands say nothing: which of them carries CarPlay is not in the answer.
         */
        fun frequency(text: String): Int? {
            fun all(pattern: String) = Regex(pattern).findAll(text).map { it.groupValues[1].toInt() }
                .filter { it in 2412..2484 || it in 5160..5885 }.toList()
            return all("mReportedFrequency[:=]\\s*(\\d{4})").firstOrNull()
                ?: all("\\((\\d{4})(?:\\.\\d+)? MHz\\)").takeIf { found -> found.distinctBy { it < 5000 }.size == 1 }?.first()
        }
    }
}
