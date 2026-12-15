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

    fun mark(session: Any) {
        this.session = WeakReference(session)
        hidden = false
    }

    fun isPending(current: Any?): Boolean = current != null && current === session.get()

    /** True while the bar should be on screen: pending and not hidden by the driver. */
    fun isShown(current: Any?): Boolean = isPending(current) && !hidden

    fun hide() { hidden = true }

    fun clear() {
        session = WeakReference(null)
        hidden = false
    }
}
