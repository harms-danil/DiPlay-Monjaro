package com.shilapi.xcertplay.network

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One rejoin of the car's Wi-Fi client, as CarPlay's StartSession sees it: the companion thread [finish]es it,
 * the iAP2 loop [await]s it for a bounded time. See [CarHotspotCompanion.holdStartSession].
 */
class RejoinGate(private val nanoTime: () -> Long = System::nanoTime) {
    private val done = CountDownLatch(1)
    @Volatile private var result: Boolean? = null
    private val claimed = AtomicBoolean(false)

    /** True for the first caller only: StartSession waits on a gate once. */
    fun claim(): Boolean = claimed.compareAndSet(false, true)

    /** The rejoin ended: [joined] whether the client is connected. Later calls change nothing. */
    fun finish(joined: Boolean) {
        if (done.count == 0L) return
        result = joined
        done.countDown()
    }

    /** Blocks up to [maxMillis]. The rejoin's outcome, or null when it is still running. */
    fun await(maxMillis: Long): Outcome {
        val started = nanoTime()
        val finished = try {
            done.await(maxMillis.coerceAtLeast(0), TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        return Outcome(joined = if (finished) result else null, waitedMillis = (nanoTime() - started) / 1_000_000)
    }

    /** [joined] null: the rejoin was still running when the wait ended. */
    data class Outcome(val joined: Boolean?, val waitedMillis: Long)
}
