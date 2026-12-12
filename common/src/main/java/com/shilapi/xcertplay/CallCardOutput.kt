package com.shilapi.xcertplay

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.shilapi.xcertplay.hud.NavigationOutputs
import com.shilapi.xcertplay.hud.CarPlayCallCard

/**
 * Experiment call_card: the iPhone's call (iAP2 CallStateUpdate, followed on every make) on the card DiPlay
 * draws over its dashboard map, and on its small HUD map. Once a second while a CarPlay session runs, so an
 * active call's time moves; the session's host draws the card on its cluster presentations, [GeelyClusterMap]
 * on the Monjaro's cluster and HUD. Logged only when the call's phase changes, never with a name.
 */
internal object CallCardOutput {
    private const val TICK_MILLIS = 1_000L
    internal val DEFAULT_SOURCE: () -> CarPlayCallCard? = { NavigationOutputs.carPlayCall() }
    @Volatile internal var source: () -> CarPlayCallCard? = DEFAULT_SOURCE

    private val main = Handler(Looper.getMainLooper())
    private var context: Context? = null // main thread
    private var host: ((CallCardLines?) -> Unit)? = null // main thread
    private var phase: CarPlayCallCard.Phase? = null // main thread

    private val ticker = object : Runnable {
        override fun run() {
            context?.let { tick(it, System.currentTimeMillis()) }
            main.postDelayed(this, TICK_MILLIS)
        }
    }

    /** A CarPlay session started; [host] draws the card on the session's cluster presentations. Main thread. */
    fun sessionStarted(context: Context, host: (CallCardLines?) -> Unit) {
        this.context = context.applicationContext
        this.host = host
        main.removeCallbacks(ticker)
        main.postDelayed(ticker, TICK_MILLIS)
    }

    /** A CarPlay screen that adopted the running session draws the card from now on. Main thread. */
    fun attachHost(host: (CallCardLines?) -> Unit) {
        this.host = host
    }

    /** A CarPlay screen closed: it no longer draws the card, unless another screen already took over. Main thread. */
    fun detachHost(host: (CallCardLines?) -> Unit) {
        if (this.host === host) this.host = null
    }

    /** The session ended: no call is left to show. Main thread. */
    fun sessionEnded() {
        main.removeCallbacks(ticker)
        val app = context
        if (app != null && phase != null) ExperimentLog.event(app, ExperimentKeys.CALL_CARD, "applied ended (session ended)")
        deliver(null)
        context = null
        host = null
        phase = null
    }

    /** Reads the call and hands its card, or none, to every output; returns what was handed. Main thread. */
    internal fun tick(context: Context, nowMillis: Long): CallCardLines? {
        val card = if (CallCardSettings.enabled(context)) source() else null
        if (card?.phase != phase) {
            ExperimentLog.event(context, ExperimentKeys.CALL_CARD, "applied " + (card?.phase?.name?.lowercase() ?: "ended"))
            phase = card?.phase
        }
        val lines = card?.let { CallCardText.lines(context, it, nowMillis) }
        deliver(lines, context)
        return lines
    }

    private fun deliver(lines: CallCardLines?, context: Context? = null) {
        val target = host
        target?.invoke(lines)
        // A card with no CarPlay window to draw it: only the dashboard map shows it. Logged once per stretch.
        val withoutHost = lines != null && target == null
        if (withoutHost != deliveredWithoutHost) {
            deliveredWithoutHost = withoutHost
            if (withoutHost && context != null) ExperimentLog.detail(context, ExperimentKeys.CALL_CARD,
                "no CarPlay window for the card; the dashboard map only")
        }
        GeelyClusterMap.setCall(lines)
    }

    private var deliveredWithoutHost = false
}
