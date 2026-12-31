package com.shilapi.xcertplay

import java.lang.ref.WeakReference

/**
 * Remembers that a setting was saved during a CarPlay session but only applies after it reconnects.
 * Keyed by the session's controller, so a new session reads as not pending without any callback.
 * Weak, so an ended session's controller is not kept alive by this marker.
 *
 * The driver may hide the reconnect bar (2026-12-15: it stayed up for the rest of the drive). Hiding keeps
 * the change pending; the next setting that waits for a reconnect shows the bar again.
 */
internal object PendingReconnect {
    private var session = WeakReference<Any>(null)
    private var hidden = false
    /** The session whose picture of the map has another shape than the map's window. */
    private var reshaped = WeakReference<Any>(null)
    private var reshapedHidden = false

    fun mark(session: Any) {
        this.session = WeakReference(session)
        hidden = false
    }

    /** [needed]: whether the map waits for a picture of its own shape. Put back as it was, it no longer does. */
    fun markMap(session: Any, needed: Boolean) {
        if (needed == (session === reshaped.get())) return
        reshaped = WeakReference(session.takeIf { needed })
        reshapedHidden = false
    }

    fun isPending(current: Any?): Boolean = current != null && (current === session.get() || current === reshaped.get())

    /** True while the bar should be on screen: something waits that the driver has not hidden it for. */
    fun isShown(current: Any?): Boolean = current != null &&
        (current === session.get() && !hidden || current === reshaped.get() && !reshapedHidden)

    fun hide() {
        hidden = true
        reshapedHidden = true
    }

    fun clear() {
        session = WeakReference(null)
        hidden = false
        reshaped = WeakReference(null)
        reshapedHidden = false
    }
}
