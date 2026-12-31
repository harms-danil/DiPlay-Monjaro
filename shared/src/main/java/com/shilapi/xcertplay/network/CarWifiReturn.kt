package com.shilapi.xcertplay.network

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Brings the car's Wi-Fi client back to the iPhone's hotspot after it was lost while CarPlay runs.
 *
 * On a Monjaro (2026-12-19 to 12-23) the iPhone's hotspot went silent 19-32 s into every call longer than about
 * 25 s, and the car then stayed offline: DiPlay pauses its search for networks during CarPlay, so it does not
 * join by itself. The driver had to open the car's Wi-Fi page, which searches every 5 s and makes the music
 * stutter. This decides only when to start: a search costs the sound a short gap, so never during a call, and
 * [START_AFTER_NS] after the loss or the call. The hotspot may be silent for minutes after a call (2026-12-24: three
 * tries in the first 3 minutes all came too early), so the first attempt goes on for [OFTEN_NS]. An iPhone whose
 * hotspot stays off for the whole drive is not worth that: after it, one short attempt a minute, with the car's own
 * search paused in between.
 * CarPlay may reconnect in the same call that took the network away, with a new controller: [memory] outlives it.
 */
internal class CarWifiReturn(
    private val callActive: () -> Boolean,
    /**
     * Blocking for as many milliseconds, or until the client joined, a call began or the session ended; whether it
     * joined, null when it did not search at all. Runs through [launch].
     */
    private val attempt: (Long) -> Boolean?,
    private val nanoTime: () -> Long = System::nanoTime,
    private val launch: (() -> Unit) -> Unit = { work ->
        Thread(work, "diplay-car-wifi-return").apply { isDaemon = true }.start()
    },
    private val memory: Memory = PROCESS,
    /** When the iPhone last answered over CarPlay, by [nanoTime]; null when that is not known. */
    private val heardNs: () -> Long? = { null },
) {
    /** What the next controller must know. Not the clocks: those belong to one session's loss. */
    class Memory {
        @Volatile var wasConnected = false
        @Volatile var joinedAtNs: Long? = null
        @Volatile var stopped = false
    }

    private val running = AtomicBoolean(false)
    private var lostSinceNs: Long? = null
    private var startedNs: Long? = null
    /** An attempt for this loss searched and ended without a join. */
    @Volatile private var searched = false

    /** Each poll of [CarWifiWatch], on its thread. */
    @Synchronized
    fun onPoll(snapshot: CarWifiClientState.Snapshot, nowNs: Long) {
        when {
            // Switched off by the driver or the car: not ours to switch on. Off and on again is how a driver
            // repairs it by hand, and our pause would keep the client from joining then, so the search goes on after.
            snapshot.enabled == false -> startAgain()
            snapshot.joined -> {
                memory.wasConnected = true
                // A short attempt may end while the client still joins: [onSessionEnded] must know of that join too.
                if (searched) returned(startedNs, nowNs)
                startAgain()
            }
            // Still joining, or unknown: neither a loss nor a success.
            snapshot.connected != false -> Unit
            // A client that has not been on a network has nothing to go back to.
            !memory.wasConnected || memory.stopped -> Unit
            callActive() -> startAgain()
            else -> {
                val since = lostSinceNs ?: nowNs.also { lostSinceNs = it }
                if (nowNs - since < START_AFTER_NS) return
                val often = nowNs - since < OFTEN_NS
                val again = if (often) AGAIN_AFTER_NS else RARELY_AFTER_NS
                if (startedNs?.let { nowNs - it < again } == true) return
                if (!running.compareAndSet(false, true)) return
                startedNs = nowNs
                val waitMillis = if (often) maxOf((OFTEN_NS - (nowNs - since)) / 1_000_000, RARE_WAIT_MILLIS) else RARE_WAIT_MILLIS
                launch {
                    try {
                        when (attempt(waitMillis)) {
                            true -> returned(nowNs, nanoTime())
                            false -> searched = true
                            null -> Unit
                        }
                    } finally {
                        running.set(false)
                    }
                }
            }
        }
    }

    /**
     * The client joined after a search that began at [sinceNs]. An iPhone silent since before that search had already
     * left the car's hotspot, together with its own: its session is dead, and its end is not this return's doing
     * (Monjaro, 2026-12-31: silent 8 s before the search and 19 s before the join, ended 1.5 s after it).
     */
    private fun returned(sinceNs: Long?, joinedNs: Long) {
        val heard = heardNs()
        if (heard != null && sinceNs != null && heard < sinceNs - SILENT_NS) return
        memory.joinedAtNs = joinedNs
    }

    /**
     * The CarPlay session ended. A client that joins may move the hotspot to another channel, and a session then
     * drops 9-12 s later (see [CarHotspotCompanion.holdStartSession]): CarPlay matters more, so no more returns
     * while this process lives.
     * True when this session ended that way.
     */
    @Synchronized
    fun onSessionEnded(): Boolean {
        startAgain()
        val joined = memory.joinedAtNs ?: return false
        memory.joinedAtNs = null
        if (nanoTime() - joined >= SESSION_DROP_NS) return false
        memory.stopped = true
        return true
    }

    private fun startAgain() {
        lostSinceNs = null
        startedNs = null
        searched = false
    }

    internal companion object {
        /** After the loss, or the end of the call it happened in. */
        const val START_AFTER_NS = 5_000_000_000L
        /** Without an answer that comes every second. A client that joins at once finds the last one from before its search. */
        const val SILENT_NS = 2_000_000_000L
        /** How long after the loss the search goes on without a break. */
        const val OFTEN_NS = 600_000_000_000L
        /** In that time, when an attempt ended early, such as before the car's search was paused at all. */
        const val AGAIN_AFTER_NS = 15_000_000_000L
        const val RARELY_AFTER_NS = 60_000_000_000L
        /** Room for one search of a Monjaro: up to 2 s to switch it on over ADB, 4.3 s for it and 1 s to join. */
        const val RARE_WAIT_MILLIS = 12_000L
        private val PROCESS = Memory()
        const val SESSION_DROP_NS = 20_000_000_000L
    }
}
