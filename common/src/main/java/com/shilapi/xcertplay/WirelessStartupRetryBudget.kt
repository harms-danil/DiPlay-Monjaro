package com.shilapi.xcertplay

import com.shilapi.xcertplay.network.WirelessStartupFailure
import com.shilapi.xcertplay.network.WirelessStartupPolicy

internal class WirelessStartupRetryBudget {
    /**
     * The next automatic attempt. [slow]: the quick retries are used up and DiPlay keeps trying once a minute
     * instead of stopping (Monjaro, 2026-12-13: after five retries the iPhone was back but DiPlay waited for a tap).
     * [restartHotspot]: the iPhone took the Wi-Fi details over Bluetooth again and again but never joined the car's
     * hotspot, so the hotspot is switched off and on before the attempt.
     */
    data class Retry(val delayMillis: Long, val slow: Boolean, val restartHotspot: Boolean)

    var retries = 0
        private set
    /** Attempts in a row that ended with the iPhone not joining the car's hotspot after StartSession. */
    var hotspotMisses = 0
        private set
    private var frameSession: Any? = null
    private var firstFrameMillis = 0L

    /** Null only for a failure that no further attempt can change. */
    fun next(failure: WirelessStartupFailure): Retry? {
        if (!failure.retryable) return null
        val attempt = retries++
        hotspotMisses = if (failure == WirelessStartupFailure.FIRST_TCP_TIMEOUT) hotspotMisses + 1 else 0
        val slow = attempt >= WirelessStartupPolicy.MAX_STARTUP_RETRIES
        val delay = if (slow) WirelessStartupPolicy.SLOW_RETRY_MILLIS
            else (2_000L * (1L shl attempt)).coerceAtMost(30_000L)
        return Retry(delay, slow, restartsHotspot(hotspotMisses))
    }

    fun firstFrame(session: Any, nowMillis: Long): Boolean {
        if (frameSession === session) return false
        frameSession = session
        firstFrameMillis = nowMillis
        return true
    }

    fun resetIfStable(session: Any, nowMillis: Long): Boolean {
        if (frameSession !== session || nowMillis - firstFrameMillis < WirelessStartupPolicy.STABLE_SESSION_MILLIS) return false
        retries = 0
        hotspotMisses = 0
        return true
    }

    fun disconnected() { frameSession = null }
    fun manualRetry() { retries = 0; hotspotMisses = 0; disconnected() }

    companion object {
        /** The second miss in a row restarts the hotspot, then every fourth: once in four minutes when slow. */
        internal fun restartsHotspot(misses: Int): Boolean {
            val first = WirelessStartupPolicy.HOTSPOT_RESTART_AFTER_MISSES
            return misses >= first && (misses - first) % WirelessStartupPolicy.HOTSPOT_RESTART_EVERY_MISSES == 0
        }
    }
}
