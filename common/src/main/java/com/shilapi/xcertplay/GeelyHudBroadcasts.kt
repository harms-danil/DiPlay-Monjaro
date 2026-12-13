package com.shilapi.xcertplay

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.shilapi.xcertplay.glance.CarPlayGlance
import com.shilapi.xcertplay.host.R
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One turn as MConfig+ draws it on the HUD; null fields are not sent. */
internal data class GeelyHudTurn(
    /** Arrow drawable, or 0 for none (CarPlay shows no icon for "proceed to the route"). */
    val arrow: Int,
    /** Roundabout exit drawn on the arrow, 1..19. */
    val exit: Int?,
    val distance: String,
    val road: String,
    val arrival: String?,
    val remainingDistance: String?,
    val remainingTime: String?,
)

/**
 * Who gets CarPlay's guidance, by what is installed. mHUD hears it from MConfig+ when MConfig+ runs, which
 * passes DiPlay's turns on to every app; a second copy from DiPlay would give mHUD two sources.
 */
internal data class HintTargets(
    val mconfig: Boolean,
    val mspeed: Boolean,
    val mhud: Boolean,
    /** The screensaver apps that show the trip's arrival, distance and time, in [GeelyHudBroadcasts.SCREENSAVER_PACKAGES] order. */
    val screensavers: List<String>,
) {
    val any: Boolean get() = mconfig || mspeed || mhud || screensavers.isNotEmpty()

    companion object {
        val NONE = HintTargets(mconfig = false, mspeed = false, mhud = false, screensavers = emptyList())
    }
}

/**
 * Sends CarPlay's next turn to MConfig+ (`plus.monjaro`), which draws it on the Geely/ECARX
 * windshield HUD. MConfig+ takes navigation from the broadcasts of the patched Yandex Navigator
 * (`com.yandex.*`); from 48.1 it also takes `hud.NAVI_ALIVE` as a watchdog and `hud.NAVI_END` to
 * clear the HUD. Runs only where MConfig+ or the cluster dashboard mSpeed is installed; the turn
 * comes from [CarPlayGlance].
 *
 * mSpeed (`ru.stellar.mspeed`, a cluster dashboard) gets the turn as MConfig+ passes it on,
 * `plus.monjaro.NAVIGATION_UPDATE`, at the same 1-3 s pace: it hides its route card after 12 s
 * without an update, and MConfig+ passes a turn on only when it changes. Not as `com.yandex.*`:
 * mSpeed reads `DISTANCE` as the distance to the turn, MConfig+ as what is left of the route.
 *
 * mHUD (`ack48.monjarodev.mhud`, a HUD app) gets the same `NAVIGATION_UPDATE` when MConfig+ is not there to
 * pass it on. The screensavers "Заставка" and "Заставка Home" (`dd.monjaro.screensaver*`) listen for the
 * trip's `com.yandex.ARRIVAL/DISTANCE/TIME` and `hud.NAVI_END`, so they get copies of those.
 *
 * Every turn carries [EXTRA_SOURCE] `diplay`, [EXTRA_ROUTE_ACTIVE] and [EXTRA_ON_SCREEN] (whether CarPlay is on
 * the head unit's screen), so a receiver can tell CarPlay's turns from Yandex Navigator's and choose one.
 * Until receivers do, [TurnHints] keeps DiPlay quiet while Yandex guides ([TurnHintMode.AUTO]).
 */
internal object GeelyHudBroadcasts {
    private const val TAG = "DiPlay-GeelyHud"
    const val MCONFIG_PACKAGE = "plus.monjaro"
    private const val MSPEED_PACKAGE = "ru.stellar.mspeed"
    const val MHUD_PACKAGE = "ack48.monjarodev.mhud"
    val SCREENSAVER_PACKAGES = listOf("dd.monjaro.screensaverHome", "dd.monjaro.screensaver")
    /** An app may be installed during a drive; what is installed is looked at again this often. */
    private const val TARGETS_MILLIS = 60_000L
    const val ACTION_MANEUVER = "com.yandex.MANEUVER"
    const val ACTION_DISTANCE_TO_TURN = "com.yandex.NIXT"
    const val ACTION_STREET = "com.yandex.NEXTSTREET"
    const val ACTION_ARRIVAL = "com.yandex.ARRIVAL"
    const val ACTION_REMAINING_DISTANCE = "com.yandex.DISTANCE"
    const val ACTION_REMAINING_TIME = "com.yandex.TIME"
    const val ACTION_ALIVE = "hud.NAVI_ALIVE"
    const val ACTION_END = "hud.NAVI_END"
    const val ACTION_NAVIGATION_UPDATE = "plus.monjaro.NAVIGATION_UPDATE"
    const val ACTION_NAVIGATION_ENDED = "plus.monjaro.NAVIGATION_ENDED"
    /** "diplay" on every broadcast DiPlay sends; Yandex Navigator sends none. */
    const val EXTRA_SOURCE = "source"
    const val SOURCE_DIPLAY = "diplay"
    /** true while CarPlay guides a route; the end of a route is the usual `hud.NAVI_END`. */
    const val EXTRA_ROUTE_ACTIVE = "route_active"
    /** Whether CarPlay is on the head unit's screen when the turn is sent. */
    const val EXTRA_ON_SCREEN = "on_screen"
    private const val TICK_MILLIS = 1_000L
    /** MConfig+ 48.1 clears the HUD after 10 s without `hud.NAVI_ALIVE`. */
    private const val RESEND_MILLIS = 3_000L
    /** Side of the arrow bitmap in pixels, as the patched Yandex Navigator sends it; MConfig+ scales it. */
    private const val ARROW_BITMAP_SIZE = 128
    /** CarPlay shows this step ("towards ...") without an icon. */
    private const val PROCEED_TO_ROUTE = 11

    private val worker by lazy { Handler(HandlerThread("diplay-geely-hud").apply { start() }.looper) }
    @Volatile private var context: Context? = null
    private var targets = HintTargets.NONE // worker thread
    private var targetsAt = 0L // worker thread, elapsedRealtime of the last look
    private var sent: GeelyHudTurn? = null // worker thread
    private var sentAt = 0L // worker thread
    private var arrowKey: Pair<Int, Int?>? = null // worker thread
    private var arrowBitmap: Bitmap? = null // worker thread
    private var arrowPng: ByteArray? = null // worker thread
    private var quietFor: String? = null // worker thread, why turns are held back now, for the log
    /** CarPlay's screen is shown on the head unit; set by CarPlayHostActivity. */
    @Volatile var onScreen = false

    private val tick = object : Runnable {
        override fun run() {
            runCatching { update() }.onFailure { Log.w(TAG, "HUD update failed", it) }
            worker.postDelayed(this, TICK_MILLIS)
        }
    }

    fun attach(appContext: Context) {
        if (context != null) return
        val app = appContext.applicationContext
        val found = targets { installed(app, it) }
        if (!found.any) return
        context = app
        runCatching { TurnHints.listen(app, SystemClock::elapsedRealtime) }
            .onFailure { Log.w(TAG, "cannot listen for Yandex Navigator", it) }
        worker.post {
            targets = found
            targetsAt = SystemClock.elapsedRealtime()
        }
        worker.post(tick)
        Log.i(TAG, "sending CarPlay guidance to $found")
    }

    /** Who gets the guidance when [installed] says which packages are on the head unit. */
    internal fun targets(installed: (String) -> Boolean): HintTargets {
        val mconfig = installed(MCONFIG_PACKAGE)
        return HintTargets(
            mconfig = mconfig,
            mspeed = installed(MSPEED_PACKAGE),
            mhud = !mconfig && installed(MHUD_PACKAGE),
            screensavers = SCREENSAVER_PACKAGES.filter(installed),
        )
    }

    /** Whether any app that shows CarPlay's turns is installed. */
    internal fun anyTarget(context: Context): Boolean = targets { installed(context, it) }.any

    /** Whether MConfig+ is installed. */
    internal fun installed(context: Context): Boolean = installed(context, MCONFIG_PACKAGE)

    private fun installed(context: Context, packageName: String): Boolean = try {
        context.packageManager.getPackageInfo(packageName, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private fun update() {
        val app = context ?: return
        val now = SystemClock.elapsedRealtime()
        if (now - targetsAt >= TARGETS_MILLIS) {
            val found = targets { installed(app, it) }
            if (found != targets) Log.i(TAG, "guidance now goes to $found")
            targets = found
            targetsAt = now
        }
        val mode = TurnHints.mode(app)
        // Yandex's turns reach mSpeed, mHUD and the HUD through MConfig+ only: without it nothing would replace CarPlay's.
        val yandex = mode == TurnHintMode.AUTO && targets.mconfig && TurnHints.yandexGuiding(TurnHints.yandexHeardAt, now)
        val quiet = when {
            mode == TurnHintMode.OFF -> "switched off"
            yandex -> "Yandex Navigator is guiding"
            else -> null
        }
        if (quiet != quietFor) {
            SessionLogLines.append(app, if (quiet == null) "Turn hints: sending CarPlay's turns (${mode.stored})"
                else "Turn hints: not sent, $quiet")
            quietFor = quiet
        }
        // Yandex's turns are on the HUD now: no END, which would clear them. Switched off: CarPlay's route ends below.
        if (yandex) {
            sent = null
            return
        }
        val turn = if (quiet == null) turn(app, CarPlayGlance.hudSnapshot()) else null
        if (turn == null) {
            if (sent != null) {
                send(app, marked(Intent(ACTION_END), routeActive = false))
                if (targets.mspeed) app.sendBroadcast(marked(Intent(ACTION_NAVIGATION_ENDED), false).setPackage(MSPEED_PACKAGE))
                if (targets.mhud) app.sendBroadcast(marked(Intent(ACTION_NAVIGATION_ENDED), false).setPackage(MHUD_PACKAGE))
                sendToScreensavers(app) { marked(Intent(ACTION_END), routeActive = false) }
                sent = null
                Log.i(TAG, "route ended")
            }
            return
        }
        if (turn == sent && now - sentAt < RESEND_MILLIS) return
        if (turn != sent) Log.i(TAG, "turn ${turn.distance} '${turn.road}'")
        sendTurn(app, turn)
        sent = turn
        sentAt = now
    }

    /** DiPlay's mark on a broadcast; see [EXTRA_SOURCE]. */
    private fun marked(intent: Intent, routeActive: Boolean = true): Intent = intent
        .putExtra(EXTRA_SOURCE, SOURCE_DIPLAY)
        .putExtra(EXTRA_ROUTE_ACTIVE, routeActive)
        .putExtra(EXTRA_ON_SCREEN, onScreen)

    private fun sendTurn(context: Context, turn: GeelyHudTurn) {
        val arrow = arrow(context, turn.arrow, turn.exit)
        arrow?.let { send(context, Intent(ACTION_MANEUVER).putExtra("maneuver_bitmap", it)) }
        send(context, Intent(ACTION_DISTANCE_TO_TURN).putExtra("next_text", turn.distance))
        if (turn.road.isNotEmpty()) send(context, Intent(ACTION_STREET).putExtra("next_street", turn.road))
        turn.arrival?.let { text ->
            send(context, Intent(ACTION_ARRIVAL).putExtra("Arrival_text", text))
            sendToScreensavers(context) { marked(Intent(ACTION_ARRIVAL).putExtra("Arrival_text", text)) }
        }
        turn.remainingDistance?.let { text ->
            send(context, Intent(ACTION_REMAINING_DISTANCE).putExtra("Distance_text", text))
            sendToScreensavers(context) { marked(Intent(ACTION_REMAINING_DISTANCE).putExtra("Distance_text", text)) }
        }
        turn.remainingTime?.let { text ->
            send(context, Intent(ACTION_REMAINING_TIME).putExtra("Time_text", text))
            sendToScreensavers(context) { marked(Intent(ACTION_REMAINING_TIME).putExtra("Time_text", text)) }
        }
        send(context, Intent(ACTION_ALIVE))
        // The same fields MConfig+ 48.2 puts in its NAVIGATION_UPDATE, so mSpeed shows one card from both.
        val update = Intent(ACTION_NAVIGATION_UPDATE)
            .putExtra("title", turn.distance)
            .putExtra("text", turn.road)
            .putExtra("subtext", progress(turn))
            .putExtra("timestamp", System.currentTimeMillis())
            .let(::marked)
        val png = arrowPng.takeIf { arrow != null }
        if (png != null) {
            update.putExtra("has_image", true).putExtra("image_bytes", png)
                .putExtra("image_width", ARROW_BITMAP_SIZE).putExtra("image_height", ARROW_BITMAP_SIZE)
        } else {
            update.putExtra("has_image", false)
        }
        if (targets.mspeed) context.sendBroadcast(Intent(update).setPackage(MSPEED_PACKAGE))
        if (targets.mhud) context.sendBroadcast(Intent(update).setPackage(MHUD_PACKAGE))
    }

    /** One copy of [intent] for each installed screensaver; a fresh intent each, since a package is set on it. */
    private fun sendToScreensavers(context: Context, intent: () -> Intent) {
        for (screensaver in targets.screensavers) context.sendBroadcast(intent().setPackage(screensaver))
    }

    /** What is left of the route, as MConfig+ joins it for `subtext`: "5,0 км • 14 мин • 11:49". */
    internal fun progress(turn: GeelyHudTurn): String =
        listOfNotNull(turn.remainingDistance, turn.remainingTime, turn.arrival).filter { it.isNotBlank() }.joinToString(" • ")

    private fun send(context: Context, intent: Intent) {
        if (targets.mconfig) context.sendBroadcast(marked(intent, intent.action != ACTION_END).setPackage(MCONFIG_PACKAGE))
    }

    fun turn(context: Context, glance: CarPlayGlance.Snapshot): GeelyHudTurn? {
        val type = glance.maneuverType ?: return null
        if (!glance.connected) return null
        val proceed = type == PROCEED_TO_ROUTE
        return GeelyHudTurn(
            arrow = if (proceed) 0 else NavigationWidgetUpdater.arrow(type, glance.drivingSide),
            exit = (type - 27).takeIf { type in 28..46 },
            // Always a distance: MConfig+ shows no navigation until it has one, and ignores an empty one.
            distance = distance(context, glance.distanceMeters.toLong()),
            road = withThen(glance.road, glance.nextManeuverType?.let(::word).orEmpty()),
            arrival = glance.arrivalEpochSeconds?.takeIf { it > 0 }?.let {
                SimpleDateFormat("HH:mm", Locale.US).format(Date(it * 1000))
            },
            remainingDistance = glance.remainingMeters?.let { distance(context, it) },
            remainingTime = glance.remainingSeconds?.let { duration(context, it) },
        )
    }

    // A blank bitmap for no arrow, so MConfig+ does not keep showing the previous one.
    private fun arrow(context: Context, res: Int, exit: Int?): Bitmap? {
        if (arrowKey == res to exit) return arrowBitmap
        val bitmap = Bitmap.createBitmap(ARROW_BITMAP_SIZE, ARROW_BITMAP_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (res != 0) {
            val drawable = ContextCompat.getDrawable(context, res)?.mutate() ?: return null
            drawable.setBounds(0, 0, ARROW_BITMAP_SIZE, ARROW_BITMAP_SIZE)
            drawable.draw(canvas)
        }
        if (exit != null) {
            val badge = ARROW_BITMAP_SIZE * 0.42f
            val cx = ARROW_BITMAP_SIZE - badge / 2f
            val cy = ARROW_BITMAP_SIZE - badge / 2f
            canvas.drawCircle(cx, cy, badge / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = badge * 0.62f
                textAlign = Paint.Align.CENTER
                isFakeBoldText = true
            }
            canvas.drawText(exit.toString(), cx, cy - (text.descent() + text.ascent()) / 2f, text)
        }
        arrowKey = res to exit
        arrowBitmap = bitmap
        arrowPng = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        return bitmap
    }

    private fun withThen(road: String, then: String): String = when {
        then.isEmpty() -> road
        road.isEmpty() -> (if (russian()) "Затем " else "Then ") + then
        else -> road + (if (russian()) " · затем " else " · then ") + then
    }

    // MConfig+ is Russian-speaking; other languages get English.
    private fun russian(): Boolean = Locale.getDefault().language in setOf("ru", "uk", "kk", "be")

    /** Short name of Apple's RouteGuidanceManeuverType for the "then" hint; empty when it adds nothing. */
    fun word(type: Int): String = when (type) {
        1, 20 -> if (russian()) "налево" else "left"
        2, 21 -> if (russian()) "направо" else "right"
        47 -> if (russian()) "резко налево" else "sharp left"
        48 -> if (russian()) "резко направо" else "sharp right"
        13, 22, 49, 52 -> if (russian()) "левее" else "keep left"
        14, 23, 50, 53 -> if (russian()) "правее" else "keep right"
        4, 18, 19, 26 -> if (russian()) "разворот" else "U-turn"
        in 28..46 -> if (russian()) "по кольцу, ${type - 27}-й съезд" else "roundabout, exit ${type - 27}"
        6 -> if (russian()) "на кольцо" else "roundabout"
        10, 12, 24, 25, 27 -> if (russian()) "прибытие" else "arrive"
        else -> ""
    }

    // As the navigation widget shows them, with the unit chosen after rounding (995 m is "1,0 км").
    private fun distance(context: Context, meters: Long): String = when {
        meters < 995 -> context.getString(R.string.widget_distance_meters, ((meters + 5) / 10 * 10).toInt())
        meters < 9_950 -> context.getString(R.string.widget_distance_km_decimal, meters / 1000.0)
        else -> context.getString(R.string.widget_distance_km, ((meters + 500) / 1000).toInt())
    }

    private fun duration(context: Context, seconds: Long): String {
        val minutes = ((seconds + 30) / 60).toInt().coerceAtLeast(1)
        return if (minutes < 60) context.getString(R.string.widget_minutes, minutes)
        else context.getString(R.string.widget_hours_minutes, minutes / 60, minutes % 60)
    }
}
