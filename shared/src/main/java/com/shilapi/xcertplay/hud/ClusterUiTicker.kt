package com.shilapi.xcertplay.hud

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Asks the running CarPlay session every second to show the cluster map. A head-unit integration
 * that decides itself when the cluster shows the map ([BydNavigationOutputs.clusterUiFilter], the
 * Geely cluster map) turns each request into showUI or stopUI, so a cluster stream that starts after
 * the driver's last choice still gets that choice within a second.
 */
internal object ClusterUiTicker {
    private const val TICK_MILLIS = 1_000L

    private val started = AtomicBoolean(false)

    /** The running CarPlay session's showUI/stopUI control, or null without a session. */
    @Volatile var streamControl: ((Boolean) -> Unit)? = null

    fun start() {
        if (started.compareAndSet(false, true)) {
            Executors.newSingleThreadScheduledExecutor { runnable ->
                Thread(runnable, "diplay-cluster-map").apply { isDaemon = true }
            }.scheduleAtFixedRate(::tick, TICK_MILLIS, TICK_MILLIS, TimeUnit.MILLISECONDS)
        }
    }

    internal fun tick() {
        streamControl?.invoke(true)
    }
}
