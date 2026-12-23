package com.shilapi.xcertplay.network

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Brings the car's Wi-Fi client back to the iPhone's hotspot after it was lost while CarPlay runs.
 *
 * On a Monjaro (2026-12-19 to 12-23) the iPhone's hotspot went silent 19-32 s into every call longer than about
 * 25 s, and the car then stayed offline: DiPlay pauses its search for networks during CarPlay, so it does not
 * join by itself. The driver had to open the car's Wi-Fi page, which searches every 5 s and makes the music
 * stutter. This decides only when to try: a search costs the sound a short gap each, so never during a call,
 * and only [DELAYS_NS] times for one loss. A new call starts the count again, as its end may bring the hotspot back.
 * CarPlay may reconnect in the same call that took the network away, with a new controller: [memory] outlives it.
 */
internal class CarWifiReturn(
    private val callActive: () -> Boolean,
    /** One blocking attempt, whether the client joined; runs through [launch]. */
    private val attempt: () -> Boolean,
    private val nanoTime: () -> Long = System::nanoTime,
    private val launch: (() -> Unit) -> Unit = { work ->
        Thread(work, "diplay-car-wifi-return").apply { isDaemon = true }.start()
    },
    private val memory: Memory = PROCESS,
) {
    /** What the next controller must know. Not the count and its clock: those belong to one session's loss. */
    class Memory {
        @Volatile var wasConnected = false
        @Volatile var joinedAtNs: Long? = null
        @Volatile var stopped = false
    }

    private val running = AtomicBoolean(false)
    private var lostSinceNs: Long? = null
    private var tries = 0

    /** Each poll of [CarWifiWatch], on its thread. */
    @Synchronized
    fun onPoll(snapshot: CarWifiClientState.Snapshot, nowNs: Long) {
        when {
            // Switched off by the driver or the car: not ours to bring back.
            snapshot.enabled == false -> { memory.wasConnected = false; startAgain() }
            snapshot.joined -> { memory.wasConnected = true; startAgain() }
            // Still joining, or unknown: neither a loss nor a success.
            snapshot.connected != false -> Unit
            // A client that has not been on a network has nothing to go back to.
            !memory.wasConnected || memory.stopped -> Unit
            callActive() -> startAgain()
            else -> {
                val since = lostSinceNs ?: nowNs.also { lostSinceNs = it }
                if (tries >= DELAYS_NS.size || nowNs - since < DELAYS_NS[tries]) return
                if (!running.compareAndSet(false, true)) return
                tries += 1
                launch {
                    try {
                        if (attempt()) memory.joinedAtNs = nanoTime()
                    } finally {
                        running.set(false)
                    }
                }
            }
        }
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
        tries = 0
    }

    internal companion object {
        /** After the loss, or the end of the call it happened in. */
        val DELAYS_NS = longArrayOf(5_000_000_000L, 60_000_000_000L, 180_000_000_000L)
        private val PROCESS = Memory()
        const val SESSION_DROP_NS = 20_000_000_000L
    }
}
