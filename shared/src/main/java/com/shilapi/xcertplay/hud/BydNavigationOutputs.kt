package com.shilapi.xcertplay.hud

import android.content.Context
import com.shilapi.xcertplay.iap2.wire.Iap2Frame

/** Nonblocking boundary between phone control messages and vendor services. */
object BydNavigationOutputs {
    /** Recover a journaled interrupted output when the app opens, even before a phone reconnects. */
    fun onAppOpened(context: Context) {
        BydBluetoothSuspend.onAppOpened(context)
        com.shilapi.xcertplay.network.WifiScanPause.restoreIfNeeded(context)
    }
    @Volatile private var overlayListener: ((ClusterTurnGuidance?) -> Unit)? = null
    private val overlayLock = Any()
    private var publishedOverlay: ClusterTurnGuidance? = null
    private val overlayRoute = BydHudRouteState(
        staleRouteNs = 120_000_000_000L,
        emptyListHideNs = 8_000_000_000L,
        keepAcrossNoRoute = true,
    )

    /** The running CarPlay session: asked every second to show the cluster map (see [ClusterUiTicker]). */
    fun setClusterStreamControl(control: (Boolean) -> Unit) { ClusterUiTicker.streamControl = control }

    /** Asks the running CarPlay session to show (showUI) or hide (stopUI) the cluster map now. */
    fun clusterStreamControl(shown: Boolean) { ClusterUiTicker.streamControl?.invoke(shown) }

    /**
     * Set by a head-unit integration that decides itself when the cluster shows the map (the Geely
     * cluster map); every showUI/stopUI request passes through it.
     */
    @Volatile var clusterUiFilter: ((Boolean) -> Boolean)? = null

    fun clearClusterStreamControl(control: (Boolean) -> Unit) {
        if (ClusterUiTicker.streamControl == control) ClusterUiTicker.streamControl = null
    }

    fun start(context: Context) {
        val app = context.applicationContext
        ClusterUiTicker.start()
        CarPlayCalls.attach(app)
    }

    internal fun onFrame(frame: Iap2Frame) {
        if (frame.messageId == CarPlayCallState.CALL_STATE_UPDATE) {
            CarPlayCalls.onFrame(frame)
            return
        }
        if (frame.messageId != BydHudRouteState.ROUTE_GUIDANCE_UPDATE &&
            frame.messageId != BydHudRouteState.ROUTE_GUIDANCE_MANEUVER_UPDATE) return
        updateOverlay(frame)
    }

    /** Live next-turn state for the dashboard overlay. Called from the iAP2 thread. */
    fun setTurnOverlayListener(listener: ((ClusterTurnGuidance?) -> Unit)?) {
        overlayListener = listener
        val next = currentOverlay()
        synchronized(overlayLock) { publishedOverlay = next }
        listener?.invoke(next)
    }

    private fun updateOverlay(frame: Iap2Frame) {
        val change = synchronized(overlayLock) { overlayRoute.accept(frame.messageId, frame.payload) }
        if (change != BydHudRouteChange.NONE) refreshTurnOverlay()
    }

    /** Called every second while the presentation owner lives, even without incoming frames. */
    fun refreshTurnOverlay() {
        val next = synchronized(overlayLock) {
            val current = currentOverlay()
            if (current == publishedOverlay) return
            publishedOverlay = current
            current
        }
        overlayListener?.invoke(next)
    }

    private fun currentOverlay(): ClusterTurnGuidance? = synchronized(overlayLock) {
        overlayRoute.currentApple()?.let { apple ->
            ClusterTurnGuidance.from(BydClusterFrame.from(apple)).copy(
                arrivalEpochSeconds = apple.arrivalEpochSeconds,
                remainingSeconds = apple.remainingSeconds,
                remainingMeters = apple.remainingMeters,
            )
        }
    }

    /** The iPhone's current call, for the steering wheel's call keys. */
    fun carPlayCall(): CarPlayCallCard? = CarPlayCalls.current()

    /** Best effort while alive; Android does not guarantee callbacks before force-stop. */
    fun endNow(preserveTurnOverlay: Boolean = false) {
        CarPlayCalls.end()
        // Only a wireless session replacement retains the card. Explicit controller close
        // and wired disconnect still clear it immediately.
        if (!preserveTurnOverlay) {
            synchronized(overlayLock) { overlayRoute.clear() }
            refreshTurnOverlay()
        } else {
            synchronized(overlayLock) { overlayRoute.holdAcrossDrop() }
        }
    }
}
