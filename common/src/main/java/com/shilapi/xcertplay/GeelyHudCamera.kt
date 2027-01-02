package com.shilapi.xcertplay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.shilapi.xcertplay.adb.AdbKeys
import com.shilapi.xcertplay.adb.LocalAdb
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** What apps showed on the windshield at one moment: [glass] is [HUD_GLASS] in its own pixels, [scene] what DiPlay had there. */
internal class HudShot(val glass: Bitmap, val scene: Scene) {
    /** DiPlay's own windows, which Settings moves about: null for one that was not open. */
    data class Scene(val map: HudRect?, val look: HudLook, val zoom: Int, val cut: Int, val info: HudRect?, val lines: List<HudInfoLine>?,
        val bright: Int = 100) {
        /** What of the picture is theirs, on display 2: the map, and the readout's text, whose window is mostly empty. */
        val own by lazy {
            listOfNotNull(map?.toRectF(), info?.let { hudInfoText(hudInfoPaint(), it, lines.orEmpty()).apply { inset(-HUD_INFO_END, 0f) } })
        }
    }

    /** Whether something stands over and under the free band, where MConfig+ writes, DiPlay's own windows aside. */
    val street by lazy { lit(HUD_GLASS.y, GeelyClusterMap.HUD_DEFAULT.y) }
    val track by lazy { lit(GeelyClusterMap.HUD_DEFAULT.run { y + height }, HUD_GLASS.y + HUD_GLASS.height) }

    private fun lit(top: Int, bottom: Int): Boolean {
        val row = IntArray(glass.width)
        for (y in top until bottom) {
            glass.getPixels(row, 0, row.size, 0, y - HUD_GLASS.y, row.size, 1)
            for (at in row.indices) {
                if (maxOf(Color.red(row[at]), Color.green(row[at]), Color.blue(row[at])) < LIT) continue
                if (scene.own.none { it.contains(HUD_GLASS.x + at + 0.5f, y + 0.5f) }) return true
            }
        }
        return false
    }

    private companion object {
        /** Darker than this, 0..255, a colour hardly shows on the glass. */
        const val LIT = 64
    }
}

/**
 * Pictures of the windshield for the HUD window's editor (2026-12-31 request), one after another while it is open. An
 * app may not see another's windows, so they come from `screencap` over the head unit's own ADB, where the driver has
 * let DiPlay in; it is never asked for here. What the car itself draws on the glass, such as the speed, is not in them.
 */
internal class GeelyHudCamera(
    private val context: Context,
    private val source: Source = AdbSource(context.applicationContext),
    private val scene: () -> HudShot.Scene = { sceneNow(context) },
    private val worker: ExecutorService =
        Executors.newSingleThreadExecutor { Thread(it, "diplay-hud-camera").apply { isDaemon = true } },
    /** Main thread: the newest picture, or null when there is none; after the first try none will come. */
    private val show: (HudShot?) -> Unit,
) {
    interface Source {
        /** A PNG of the whole display, or null and why in [problem]. On the worker's thread. */
        fun take(): ByteArray?
        val problem: String
        /** Whether that is because the head unit's ADB does not let DiPlay in, which the driver can change. */
        val refused: Boolean
        /** On the main thread, while [take] may still run. */
        fun close()
    }

    private val main = Handler(Looper.getMainLooper())
    private var stopped = false // main thread
    private var logged = false // main thread
    private var seen = false // main thread
    private var missed = 0 // main thread: pictures in a row that did not come
    private var words: List<HudInfoLine>? = null // main thread: the readout's, when the last picture was asked for
    private var left: HudShot.Scene? = null // main thread: what the last rest began with
    private var rests = 0 // main thread: rests in a row that DiPlay's windows stayed as they were

    /** Main thread: whether it has turned out if there are pictures; one that nobody could place says nothing yet. */
    var tried = false
        private set
    /** Main thread: there is no picture because ADB did not let DiPlay in. */
    val refused get() = tried && source.refused

    /** Main thread, as [stop]. */
    fun start() {
        if (stopped) return
        val before = scene()
        words = before.lines
        val started = SystemClock.elapsedRealtime()
        worker.execute {
            val png = runCatching { source.take() }.getOrNull()
            val glass = png?.let(::hudGlassOf)
            val millis = SystemClock.elapsedRealtime() - started
            main.post {
                if (stopped) return@post
                if (!logged) SessionLogLines.append(context.applicationContext, "HUD window picture: " + when {
                    glass != null -> "read, ${png.size / 1024} KB in $millis ms"
                    png != null -> "not one of the glass: ${describe(png)}"
                    else -> source.problem
                })
                logged = true
                // Otherwise a finger moved something meanwhile, and nobody knows which place the picture shows.
                if (glass == null || scene() == before) {
                    tried = true
                    show(glass?.let { HudShot(it, before) })
                }
                seen = seen || glass != null
                missed = if (glass == null) missed + 1 else 0
                if (seen) main.postDelayed(::next, REST_MILLIS) else stop()
            }
        }
    }

    /** The window may stay open for a whole drive: when nobody has moved anything for a while, pictures come seldom. */
    private fun next() {
        val now = scene()
        // The readout's words change by themselves on the way: new ones are worth one picture, not two minutes of them.
        val still = now.copy(lines = null)
        rests = if (still == left) rests + 1 else 0
        left = still
        // And so is a picture that did not come: the drawing would stand in for it until the next turn.
        val waits = rests >= BUSY_RESTS && rests % IDLE_RESTS != 0 && now.lines == words && missed != 1
        if (waits) main.postDelayed(::next, REST_MILLIS) else start()
    }

    fun stop() {
        if (stopped) return
        stopped = true
        main.removeCallbacksAndMessages(null)
        source.close()
        worker.shutdownNow()
    }

    private class AdbSource(private val context: Context) : Source {
        @Volatile private var adb: LocalAdb? = null
        @Volatile private var closed = false
        @Volatile override var problem = "no ADB"
            private set
        @Volatile override var refused = false
            private set

        override fun take(): ByteArray? {
            // The key is read here, or made the first time, which is slow.
            val link = adb ?: LocalAdb(AdbKeys.load(context)).also { adb = it }
            if (closed) link.cancelPendingOperations()
            val access = link.connect(mayAsk = false)
            refused = access != LocalAdb.Access.READY
            if (refused) {
                problem = "ADB $access"
                return null
            }
            problem = "the command failed"
            return link.exec("screencap -d ${GeelyClusterMap.DISPLAY_ID} -p", TAKE_MILLIS, MAX_BYTES)
        }

        override fun close() {
            closed = true
            adb?.cancelPendingOperations()
        }
    }

    companion object {
        /** Between two pictures: one costs the head unit up to a second of work. */
        const val REST_MILLIS = 1_500L
        /** About two minutes; after them every tenth rest ends with a picture. */
        const val BUSY_RESTS = 60
        const val IDLE_RESTS = 10
        private const val TAKE_MILLIS = 5_000
        private const val MAX_BYTES = 12 * 1024 * 1024

        private fun sceneNow(context: Context) = HudShot.Scene(GeelyClusterMap.openHudRect(), GeelyClusterMap.hudLook(context),
            GeelyClusterMap.hudZoom(context), GeelyClusterMap.hudCut(context),
            GeelyHudInfo.rect(context).takeIf { GeelyHudInfo.shownLines != null }, GeelyHudInfo.shownLines,
            GeelyClusterMap.hudBright(context))

        /** `screencap` says in words why it cannot. */
        private fun describe(output: ByteArray): String = sizeOf(output).let { (width, height) ->
            if (width > 0) "${width}x$height"
            else String(output, 0, minOf(output.size, 80), Charsets.UTF_8).filter { it in ' '..'~' }.ifEmpty { "${output.size} bytes" }
        }
    }
}

private fun sizeOf(png: ByteArray): Pair<Int, Int> {
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(png, 0, png.size, size)
    return size.outWidth to size.outHeight
}

/** The windshield's part of a [png] of display 2, null if there is none in it. */
internal fun hudGlassOf(png: ByteArray): Bitmap? {
    val glass = HUD_GLASS.run { Rect(x, y, x + width, y + height) }
    val (width, height) = sizeOf(png)
    if (width < glass.right || height < glass.bottom) return null
    return runCatching {
        @Suppress("DEPRECATION") val decoder = BitmapRegionDecoder.newInstance(png, 0, png.size, false)
        try {
            decoder?.decodeRegion(glass, null)
        } finally {
            decoder?.recycle()
        }
    }.getOrNull()
}
