package com.shilapi.xcertplay.media

import android.media.AudioManager
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray

/**
 * Tells a permanent focus loss to another app from DiPlay's own hand-over.
 *
 * DiPlay asks for media focus twice: the sink's [AudioFocusCoordinator] when a music stream opens, and the
 * media-key session when the iPhone starts playing. Each takes focus from the other, which is the −1, −1, +1 at
 * the start of every track in the Monjaro logs; in the 2026-12-15 log the forwarded gain came 2 ms before or after
 * the loss. A loss of one requester is a hand-over exactly when the other one asked more recently: Android then
 * gave focus to the other one. The order is stamped before each request and taken back when it is refused, so it
 * does not depend on when the callbacks run. Any other permanent loss means another app took the sound; the host
 * then pauses the iPhone if another player really plays (owner, 2026-12-15: the music started last plays).
 *
 * The 1.4.0 rule that left focus to the car's Bluetooth player is gone. That player pauses the iPhone over AVRCP
 * whenever the iPhone starts playing and the player holds no focus (Android 9's A2dpSinkStreamHandler), so leaving
 * it focus never stopped those pauses (2026-12-15, 13 of 13), and it kept the car's own music playing over
 * CarPlay. Only dropping its link to the iPhone stops them (the host's GeelyBluetoothMusic).
 */
object OwnFocusRequests {
    /** DiPlay's two media focus requests. */
    enum class Requester { SINK, MEDIA_KEYS }

    private val order = AtomicLong()
    private val lastAsked = AtomicLongArray(Requester.values().size)

    /**
     * Runs [request] (Android's focus request; true when granted) for [requester], stamped as DiPlay's newest
     * request before it runs, so the loss it causes the other requester finds the stamp. A refused request takes
     * its stamp back. Lock-free, any thread. DiPlay asks for no delayed focus gain (AUDIOFOCUS_REQUEST_DELAYED): a
     * delayed grant would come with its stamp already taken back.
     */
    fun request(requester: Requester, request: () -> Boolean): Boolean {
        val index = requester.ordinal
        val previous = lastAsked.get(index)
        val stamp = order.incrementAndGet()
        lastAsked.set(index, stamp)
        val granted = request()
        if (!granted) lastAsked.compareAndSet(index, stamp, previous)
        return granted
    }

    /** Whether [lost]'s loss went to DiPlay's other request: that one asked more recently. */
    fun handOver(lost: Requester): Boolean = lastAsked.get(other(lost).ordinal) > lastAsked.get(lost.ordinal)

    /** Whether [change] of [lost]'s request means another app took focus for good. */
    fun takenByAnotherApp(lost: Requester, change: Int): Boolean =
        change == AudioManager.AUDIOFOCUS_LOSS && !handOver(lost)

    private fun other(requester: Requester) = Requester.values().first { it != requester }

    internal fun resetForTest() {
        order.set(0)
        Requester.values().forEach { lastAsked.set(it.ordinal, 0) }
    }
}
