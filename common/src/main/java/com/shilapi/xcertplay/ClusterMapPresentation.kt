package com.shilapi.xcertplay

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.content.res.ColorStateList
import android.widget.FrameLayout
import android.widget.ProgressBar
import com.shilapi.xcertplay.airplay.CarPlayClusterDisplay
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.hud.ClusterTurnGuidance

/**
 * Shows CarPlay's instrument-cluster stream on the Geely cluster's projection display (display 2).
 * The cluster shows that display only while the DIM service projects it (see [GeelyClusterProjection]).
 */
internal class ClusterMapPresentation(
    context: Context,
    display: Display,
    private val onSurface: (Surface?) -> Unit,
) : Presentation(context, display) {
    // The placeholder until the map arrives: a small spinner.
    private var waitingLabel: View? = null
    private var turnCardView: ClusterTurnCardView? = null
    private var videoView: View? = null
    private var streamActive = false
    var outputSurface: Surface? = null
        private set
    var mapVisible = true
        private set

    private val projectionHandler = Handler(Looper.getMainLooper())
    private val projectionWatchdog = ClusterProjectionWatchdog()
    private val projectionTick = object : Runnable {
        override fun run() {
            if (projectionWatchdog.onStatus(GeelyClusterProjection.status())) {
                Log.i(TAG, "cluster projection was taken away; asking for it again")
                if (GeelyClusterProjection.set(true, context)) projectionWatchdog.assertedProjection()
            }
            projectionHandler.postDelayed(this, PROJECTION_TICK_MILLIS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The cluster follows DiPlay's theme.
        val dark = context.resolveAppNightNow()
        val placeholder = if (dark) Color.BLACK else Color.rgb(233, 238, 246)
        val root = FrameLayout(context).apply { setBackgroundColor(placeholder) }
        val videoParams = FrameLayout.LayoutParams(-1, -1)
        val surfaceView = SurfaceView(context)
        surfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                Log.i(TAG, "cluster surface created")
                outputSurface = holder.surface
                onSurface(holder.surface)
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                Log.i(TAG, "cluster surface ${width}x$height")
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                Log.i(TAG, "cluster surface destroyed")
                onSurface(null)
                // SurfaceHolder owns this surface; do not release it ourselves.
                outputSurface = null
            }
        })
        root.addView(surfaceView, videoParams)
        videoView = surfaceView
        val waitingColor = if (dark) Color.WHITE else Color.DKGRAY
        val density = context.resources.displayMetrics.density
        waitingLabel = FrameLayout(context).apply {
            setBackgroundColor(placeholder)
            addView(ProgressBar(context).apply {
                isIndeterminate = true
                indeterminateTintList = ColorStateList.valueOf(waitingColor)
                contentDescription = context.getString(R.string.cluster_waiting_for_map)
            }, FrameLayout.LayoutParams((40 * density).toInt(), (40 * density).toInt(), Gravity.CENTER))
        }
        root.addView(waitingLabel, FrameLayout.LayoutParams(videoParams))
        turnCardView = ClusterTurnCardView(context).apply { visibility = View.GONE }
        root.addView(turnCardView, FrameLayout.LayoutParams(-1, -1))
        root.addView(ClusterMusicView(context), FrameLayout.LayoutParams(videoParams))
        // Start with the placeholder visible; SurfaceView would otherwise cover the light
        // backdrop with an empty black surface before the first stream notification.
        // SurfaceView ignores fractional alpha before API 34. Keep its decoder surface
        // visible and fade an opaque ordinary View over it instead.
        if (videoView !is SurfaceView) videoView?.alpha = if (streamActive) 1f else 0f
        waitingLabel?.apply {
            alpha = if (streamActive) 0f else 1f
            visibility = if (streamActive) View.GONE else View.VISIBLE
        }
        setContentView(root)
    }

    override fun onStart() {
        super.onStart()
        // On the Geely head unit the cluster keeps its factory layer over Android's display 2
        // until the DIM service is asked to project; the stock map does the same.
        if (!GeelyClusterDisplay.supported()) return
        projectionWatchdog.reset()
        if (GeelyClusterProjection.set(true, context)) projectionWatchdog.assertedProjection()
        // That switch belongs to the head unit, not to DiPlay: waking the stock map moves the
        // projection there and its session end turns the switch off, with no display callback and
        // no onStop here to notice. Watch the state for as long as this presentation is up.
        projectionHandler.removeCallbacks(projectionTick)
        projectionHandler.postDelayed(projectionTick, PROJECTION_TICK_MILLIS)
    }

    override fun onStop() {
        if (GeelyClusterDisplay.supported()) {
            projectionHandler.removeCallbacks(projectionTick)
            // Hand the projection back only while DiPlay still holds it. The switch is head-unit-wide
            // and the stock map drives it too, so when the map owns the cluster (the wheel key woke
            // it) switching it off here would take the map off the cluster as well. Read it back
            // first: the last readings decide, and this final one is the freshest evidence.
            val handBack = projectionWatchdog.shouldHandBack(GeelyClusterProjection.status())
            if (handBack) GeelyClusterProjection.set(false, context)
            projectionWatchdog.reset()
        }
        super.onStop()
    }

    /**
     * Cross-fades the waiting placeholder over the live map. TextureView can also fade the
     * video; legacy SurfaceView stays visible under the placeholder to preserve its surface.
     */
    fun setStreamActive(active: Boolean) {
        if (streamActive == active) return
        // Update before cancelling: a cancelled fade must not hide the newly restored label.
        streamActive = active
        val video = videoView
        val label = waitingLabel
        video?.animate()?.cancel()
        label?.animate()?.cancel()
        if (video == null || label == null) return
        label.visibility = View.VISIBLE
        // Animate from the current opacity so a stream reversal does not jump or restart.
        if (video !is SurfaceView) video.animate().alpha(if (active) 1f else 0f).setDuration(300).start()
        label.animate().alpha(if (active) 0f else 1f).setDuration(300).withEndAction {
            if (streamActive == active) label.visibility = if (active) View.GONE else View.VISIBLE
        }.start()
    }

    /** Window alpha hides the pixels without destroying the TextureView/decoder surface. */
    fun setMapVisible(visible: Boolean) {
        mapVisible = visible
        window?.let { window ->
            val alpha = if (visible) 1f else 0f
            if (window.attributes.alpha != alpha) window.attributes = window.attributes.apply { this.alpha = alpha }
        }
    }

    fun setTurnCardOverlay(xPercent: Int, yPercent: Int, sizePercent: Int) {
        turnCardView?.setLayout(xPercent, yPercent, sizePercent)
    }

    fun setTurnCardNightMode(night: Boolean) {
        turnCardView?.setNightMode(night)
    }

    fun setTurnCardOpacity(percent: Int) {
        turnCardView?.setOpacity(percent)
    }

    fun setTurnCardGuidance(guidance: ClusterTurnGuidance?) {
        turnCardView?.setGuidance(guidance)
    }

    /** Experiment call_card: the call shown in the turn card's place, or null. */
    fun setCallCard(lines: CallCardLines?) {
        turnCardView?.setCall(lines)
    }

    companion object {
        const val TAG = "DiPlay-Cluster"

        /**
         * How often the Geely projection state is read. One binder transaction, and the watchdog needs
         * two off readings anyway, so the cluster is back within ~4 s of the stock map releasing it.
         */
        const val PROJECTION_TICK_MILLIS = 2_000L

        /** Geely's cluster projection display; other head units have none DiPlay can use. */
        fun findDisplay(context: Context): Display? {
            if (!GeelyClusterDisplay.supported()) return null
            val displays = context.getSystemService(DisplayManager::class.java)
                ?.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION) ?: return null
            return displays.firstOrNull { display ->
                val size = sizeOf(display)
                GeelyClusterDisplay.matches(display, size.x, size.y)
            }
        }

        fun describeDisplays(context: Context): String =
            context.getSystemService(DisplayManager::class.java)?.displays
                ?.joinToString {
                    val size = sizeOf(it)
                    "${it.displayId}:${it.name} ${size.x}x${size.y} flags=${it.flags} valid=${it.isValid}"
                }.orEmpty()

        fun diagnosticReport(context: Context): String = buildString {
            appendLine("clusterEnabled=${AirPlayPersistence.loadClusterMapEnabled(context)}")
            appendLine("allDisplays=${describeDisplays(context)}")
            val presentations = context.getSystemService(DisplayManager::class.java)
                ?.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).orEmpty()
            appendLine("presentationDisplayIds=${presentations.joinToString { it.displayId.toString() }}")
            val selected = findDisplay(context)
            append("selectedCluster=${selected?.let { "${it.displayId}:${it.name}" } ?: "none"}")
        }

        fun sizeOf(display: Display): Point = Point().also {
            @Suppress("DEPRECATION")
            display.getRealSize(it)
        }
    }
}
