package com.shilapi.xcertplay.network

import android.content.Context
import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The car's Wi-Fi client and its CarPlay hotspot while a wireless session runs: a line once a minute and one
 * as soon as the client's connection, its state or frequency, or the hotspot's frequency, changes (drive 17.12: CarPlay
 * stalled for seconds and, after a call, the iPhone sent music too slowly; whether the car's two Wi-Fi links
 * moved apart was not in the log). No network name or address.
 */
class CarWifiWatch internal constructor(
    private val log: (String) -> Unit,
    private val read: () -> CarWifiClientState.Snapshot,
    private val hotspot: () -> String,
    /** Asked when the driver does not tell the hotspot's frequency; null leaves the driver's answer. */
    private val adb: HotspotChannelAdb? = null,
    /** Told every poll, for [CarWifiReturn]. */
    private val onPoll: (CarWifiClientState.Snapshot, Long) -> Unit = { _, _ -> },
    /** Told the hotspot's frequency in MHz every poll that knows it, for [CarHotspotBand]. */
    private val onHotspotFrequency: (Int) -> Unit = {},
) : Closeable {
    constructor(context: Context, onPoll: (CarWifiClientState.Snapshot, Long) -> Unit, onHotspotFrequency: (Int) -> Unit,
        log: (String) -> Unit) : this(
        log,
        { CarWifiClientState.read(context.applicationContext) },
        { CarWifiClientState.hotspotFrequency(context.applicationContext) },
        HotspotChannelAdb(context.applicationContext),
        onPoll,
        onHotspotFrequency,
    )

    private data class Key(
        val enabled: Boolean?,
        val connected: Boolean?,
        val supplicant: String?,
        val frequencyMHz: Int?,
        val hotspot: String,
    )

    private val executor = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "diplay-car-wifi-watch").apply { isDaemon = true }
    }
    private var last: Key? = null
    private var lastLineNs: Long? = null

    fun start() {
        executor.scheduleWithFixedDelay({
            runCatching { tick(System.nanoTime()) }
        }, 0, POLL_SECONDS, TimeUnit.SECONDS)
    }

    /** One poll: a line when something changed, or when a minute passed since the last line. */
    @Synchronized
    internal fun tick(nowNs: Long) {
        val snapshot = read()
        onPoll(snapshot, nowNs)
        val fromDriver = hotspot()
        val hotspotFrequency = if (adb == null || !fromDriver.startsWith("unknown(")) fromDriver
            else adb.current(nowNs).let { if (it.first().isDigit()) "${it.substringBefore(',')}(ADB)" else "$fromDriver; $it" }
        CarHotspotBand.frequencyMHz(hotspotFrequency)?.let(onHotspotFrequency)
        val key = Key(snapshot.enabled, snapshot.connected, snapshot.supplicant, snapshot.frequencyMHz, hotspotFrequency)
        val changed = last != null && key != last
        val due = lastLineNs?.let { nowNs - it >= LINE_INTERVAL_NS } ?: true
        last = key
        if (!changed && !due) return
        lastLineNs = nowNs
        log(CarWifiClientState.line(if (changed) "changed during CarPlay" else "during CarPlay", snapshot, hotspotFrequency))
    }

    override fun close() {
        executor.shutdownNow()
        adb?.close()
    }

    internal companion object {
        const val POLL_SECONDS = 5L
        const val LINE_INTERVAL_NS = 60_000_000_000L
    }
}
