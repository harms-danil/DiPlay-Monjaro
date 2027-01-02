package com.shilapi.xcertplay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import com.shilapi.xcertplay.airplay.CarPlayClusterDisplay
import com.shilapi.xcertplay.glance.CarPlayGlance
import com.shilapi.xcertplay.hud.NavigationOutputs
import com.shilapi.xcertplay.hud.ClusterTurnGuidance
import kotlin.math.max

/**
 * CarPlay's dashboard map (stream 111) on the Geely/ECARX instrument cluster. Display 2 (1920x1080)
 * feeds the windshield HUD from its lower part; in the DIM's map mode the cluster shows its top
 * 1920x720 and keeps drawing its own speed, rpm, gear, fuel, clock and warnings over it, as over its
 * own navigation map. The map fills a window there ([Layout], by default all of it) and the iPhone is
 * asked for a stream of exactly that size. No safe area is set: the cluster's icons and texts change
 * with the car's state, and they are drawn over the map, so they stay visible whatever lies under them.
 *
 * DiPlay switches the DIM itself ([EcarxDim]) when the window opens and closes, unless another app
 * (a cluster dashboard such as mSpeed) already holds map mode: then the mode is left as it is. The
 * window is opened by MConfig+ 48.2's action "DiAuto/DiPlay карта на приборке", which sends
 * [ACTION_SHOW], or by [ACTION_TOGGLE]; DiPlay answers
 * [ACTION_SHOWN]. [ACTION_HIDE] removes the window and sends [ACTION_END]; a session that ends while
 * the map is shown sends [ACTION_END] and gives the cluster its stock view back, and so does the next
 * start after a process that died with the map shown (without END: nothing is listening then).
 * When something else gives the cluster its stock view back (MConfig+'s own toggle, the cluster
 * menu, the car), the global NaviMode setting changes, the window closes too and END is sent, so
 * DiPlay does not keep a map the cluster no longer shows. It also leaves the cluster when the driver calls the
 * navigator there by its key ([STOCK_KEY_COMMAND]). While the window is not shown the iPhone
 * is asked not to draw the cluster map (stopUI). [ACTION_LAYOUT] moves or resizes the window (extras x, y, w, h);
 * the stream follows at the next connection.
 *
 * HUD mode (off by default; the Settings switch or [ACTION_HUD_MODE]) uses the same stream for a small map in the free band of the
 * windshield HUD instead: below the cluster's top 1920x720 on display 2, between MConfig+'s street and
 * track lines. The iPhone is asked for a stream a few times that window's size (it takes a stream of the
 * window's own size for a tiny screen with huge controls), shown scaled down. SRC (MConfig+ action 38)
 * opens and closes the window, which also closes with the session; with `auto` it follows the route by
 * itself instead, and with `always` it opens with the session. The cluster's map mode is never touched (mSpeed may hold it). An open window is announced
 * with [ACTION_HUD_SHOWN] and a closed one with [ACTION_HUD_END], so MConfig+ 48.3+ sends HIDE at the
 * next SRC press; mSpeed does not follow them. On HUD_SHOWN MConfig+ adds its own HUD window again, opaque
 * and above ours, so DiPlay lays its HUD windows over it once more shortly after. With [hudKeyMoves] each press
 * takes the open map to the whole cluster and back instead of closing it (2026-12-23 request), on the same stream.
 *
 * With [dialsOn] the cluster window stands between a dashboard app's round dials ([DialsWindow]) and leaves them
 * visible. [hudLook] darkens the HUD map's background.
 */
internal object GeelyClusterMap {
    private const val TAG = "DiPlay-GeelyClusterMap"
    const val ACTION_SHOW = "hud.AAMAP_SHOW"
    const val ACTION_HIDE = "hud.AAMAP_HIDE"
    const val ACTION_SHOWN = "hud.AAMAP_SHOWN"
    const val ACTION_END = "hud.AAMAP_END"
    /** MConfig+ 48.3+: an app's map is on the HUD; it leaves the cluster alone and remembers the map is open. */
    const val ACTION_HUD_SHOWN = "hud.AAMAP_HUD_SHOWN"
    const val ACTION_HUD_END = "hud.AAMAP_HUD_END"
    const val ACTION_TOGGLE = "com.shilapi.xcertplay.GEELY_CLUSTER_MAP_TOGGLE"
    const val ACTION_LAYOUT = "com.shilapi.xcertplay.GEELY_CLUSTER_MAP_LAYOUT"
    /**
     * What the firmware itself does at a press of the WeChat key (code 200400): it sets this flag, and the app that owns
     * the key's action clears it and acts. MConfig+ can run it for one press once the default action is off for
     * all of them. Checked in the car on 2026-12-23: the navigator went to the cluster and back.
     */
    const val STOCK_KEY_COMMAND = "settings put global handle_we_chat_action 1"
    private const val STOCK_KEY_SETTING = "handle_we_chat_action"
    /**
     * `--ez on` turns the HUD map on or off (left out: the saved choice, off until set); `--ez auto` (default false) opens the window by
     * itself while a route is guided instead of by SRC, `--ez always` (default false) while CarPlay is connected;
     * `--ei x y w h` moves it (display 2 pixels).
     * The iPhone draws a stream `k` times the window (default 5: it takes a 192x96 display for a tiny
     * screen with huge controls), shown scaled down in the window; `--es content map|instruments`,
     * `--ei mx my` (where the iPhone puts the car, percent of the stream) and `--ei sa` (percent of each
     * edge kept clear) tune its view. They apply at the next connection.
     * With a darkened [hudLook] `x y w h` move that look's own window, and the stream keeps the full map's shape.
     */
    const val ACTION_HUD_MODE = "com.shilapi.xcertplay.GEELY_HUD_MAP_MODE"
    /**
     * The permission a sender of the setup broadcasts ([ACTION_LAYOUT], [ACTION_HUD_MODE], the HUD test and
     * info windows) must hold. `adb shell` and root have it, apps cannot get it, so no other app on the head
     * unit can draw on the windshield or move the map. SRC's show, hide and toggle stay open for MConfig+.
     */
    const val SHELL_ONLY = android.Manifest.permission.DUMP
    /** The part of display 2 that reaches the cluster. */
    const val CANVAS_WIDTH = 1920
    const val CANVAS_HEIGHT = 720
    // Settings backups carry this file's keys by name (SettingsBackupCodec): a new choice goes there too.
    private const val PREFS = "geely_cluster_map"
    private const val KEY_X = "x"
    private const val KEY_Y = "y"
    private const val KEY_W = "w"
    private const val KEY_H = "h"
    private const val KEY_HUD_MODE = "hud_mode"
    /** The menu over CarPlay, not the driver in Settings, turned [KEY_HUD_MODE] on. */
    internal const val KEY_HUD_MODE_BY_MENU = "hud_mode_by_menu"
    private const val KEY_HUD_AUTO = "hud_auto"
    private const val KEY_HUD_ALWAYS = "hud_always"
    private const val KEY_HUD_KEY_MOVES = "hud_key_moves"
    private const val KEY_DIALS = "dials"
    private const val KEY_DIALS_W = "dials_w"
    // Named anew in 1.16.0. Until then the map between the dials had another shape, and its top edge and height
    // ("dials_y", "dials_h") were moved to free what the usual place frees now: they are left behind, in a backup too.
    private const val KEY_DIALS_Y = "dials_top"
    private const val KEY_DIALS_H = "dials_height"
    private const val KEY_DIALS_ZOOM = "dials_zoom"
    /** What the last route was to [TurnlessRoute]: what a navigator did, not a choice, so it stays out of a backup. */
    private const val KEY_TURNLESS = "turnless_route"
    private const val KEY_HUD_LOOK = "hud_look"
    private const val KEY_HUD_CUT = "hud_cut"
    private const val KEY_HUD_ZOOM = "hud_zoom"
    private const val KEY_HUD_BRIGHT = "hud_bright"
    private const val KEY_HUD_GRID = "hud_grid"
    private const val KEY_HUD_LOOK_X = "hud_look_x"
    private const val KEY_HUD_LOOK_Y = "hud_look_y"
    private const val KEY_HUD_LOOK_W = "hud_look_w"
    private const val KEY_HUD_LOOK_H = "hud_look_h"
    private const val KEY_HUD_X = "hud_x"
    private const val KEY_HUD_Y = "hud_y"
    private const val KEY_HUD_W = "hud_w"
    private const val KEY_HUD_H = "hud_h"
    private const val KEY_HUD_K = "hud_k"
    private const val KEY_HUD_CONTENT = "hud_content"
    private const val KEY_HUD_MX = "hud_mx"
    private const val KEY_HUD_MY = "hud_my"
    private const val KEY_HUD_SA = "hud_sa"
    /** The free band of MConfig+'s HUD between its street and track lines (tested on the windshield 2026-10-28). */
    internal val HUD_DEFAULT = HudRect(0, 762, 192, 96)
    /** The stream's size as a multiple of the HUD window: 5 shows more of the map than the 4 used before 1.13.0. */
    private const val HUD_FACTOR = 5
    /** Where the iPhone puts the car on the HUD map, percent from the left; 30 before 1.13.0. */
    private const val HUD_MARKER_X = 36
    private const val HUD_TICK_MILLIS = 1_000L
    /** After a failed attempt to open the HUD window, to log once and not every second. */
    private const val HUD_RETRY_MILLIS = 30_000L
    /** MConfig+ adds its HUD window again 300 ms after HUD_SHOWN; ours go over it after that. */
    private const val HUD_RAISE_DELAY_MILLIS = 800L
    /**
     * A HUD window that a reconnect closed opens again when the next session's stream starts within this time.
     * Without it the window stayed closed after every "Reconnect now" (Monjaro, 2026-12-13, 17:05 and 17:07)
     * until SRC was pressed again, and the picture seemed lost.
     */
    private const val HUD_REOPEN_MILLIS = 120_000L
    /** A SHOW or HIDE this soon after the map moved answers its broadcasts, not the driver's finger. */
    private const val MOVE_ECHO_MILLIS = 700L
    /** The navigator's key this soon after the map came to the cluster belongs to the same double press. */
    private const val STOCK_KEY_ECHO_MILLIS = 1_500L
    /** Set while DiPlay holds the cluster in map mode, so a killed process is undone at the next start. */
    private const val KEY_HELD = "dim_held"
    /** ECARX names every extra display "HDMI", so the canvas that reaches the cluster is found by id. */
    internal const val DISPLAY_ID = 2
    private const val MIRROR_KEY = "geely-cluster"
    /** ECARX keeps the cluster's navigation mode here; 3 is the map mode DiPlay switches to. */
    private const val NAVI_MODE_SETTING = "NaviMode"
    /** A mode change this soon after DiPlay's own switch is DiPlay's, not someone else's. */
    private const val OWN_SWITCH_GRACE_MILLIS = 1_500L
    private const val NAVI_MODE_CHECK_DELAY_MILLIS = 500L
    /** The decoder may still write to the surface right after the window goes. */
    private const val SURFACE_RELEASE_DELAY_MILLIS = 1_000L

    private val main = Handler(Looper.getMainLooper())
    private val worker by lazy { Handler(HandlerThread("diplay-geely-cluster").apply { start() }.looper) }
    @Volatile private var available: Boolean? = null
    @Volatile private var checkedAt = 0L
    @Volatile private var wanted = false
    /** The mode of the current session, set when it connects; Settings may switch it during it ([switchHudLive]). */
    @Volatile private var activeHud = false
    /** Main thread: a HUD session whose open map a press took to the cluster; [activeHud] is false meanwhile. */
    private var movedToCluster = false
    private var movedAt = 0L // main thread, elapsedRealtime; 0 before the first move
    private var clusterShownAt = 0L // main thread, elapsedRealtime the map last opened on the cluster
    private var stockKeyAt = 0L // main thread, elapsedRealtime the stock key's flag was seen set; 0 when it is not
    private var leftForStockKeyAt = 0L // main thread, elapsedRealtime that key made the map leave the cluster; 0 when used
    // main thread: the "CarPlay map on instrument cluster" setting, latched per session. Off, the host
    // requests no cluster stream, so SRC and the HUD route must not open a black window or flip the DIM.
    private var mapEnabled = false
    /** HUD mode only: the window follows the route by itself instead of waiting for SRC. */
    @Volatile private var hudAuto = false
    /** HUD mode only: the window opens with the session and stays until SRC closes it or the session ends. */
    @Volatile private var hudAlways = false
    private var hudRouteSeen = false // main thread: the route that auto already acted on
    private var hudAutoOpened = false // main thread: the open map was opened by the route or "Always", not by SRC
    private var reopenHudAuto = false // main thread: [hudAutoOpened] of the map a reconnect closed
    private var hudRetryAt = 0L // main thread, elapsedRealtime before which the HUD window is not opened again
    private var context: Context? = null // main thread
    private var connected = false // main thread
    private var window: WindowManager? = null // main thread
    private var root: MapFrame? = null // main thread
    private var picture: TextureView? = null // main thread: the map in the open window
    private var softEdges: SoftEdges? = null // main thread: HUD window only
    private var turnCard: ClusterTurnCardView? = null // main thread
    private var call: CallCardLines? = null // main thread, experiment call_card
    private var hudCall: HudCallPlate? = null // main thread: the call over the small HUD map
    private var testPattern: EmulatorCluster.TestPattern? = null // main thread: emulator only, until a stream comes
    private var card = TurnCard(null, 0, 0, 0, 0, false) // main thread
    private var ownSwitchAt = 0L // main thread, elapsedRealtime of DiPlay's last DIM switch
    private var ownSwitchOff = false // main thread: that switch gave the cluster its stock view back
    /** Tests replace it to make a window fail. */
    internal var addWindow: (WindowManager, View, WindowManager.LayoutParams) -> Unit = { manager, view, params -> manager.addView(view, params) }
    private var ownsDim = false // main thread: DiPlay switched the cluster to map mode for this window
    private var hudAnnounced = false // main thread: HUD_SHOWN was sent for the open HUD window
    /** elapsedRealtime until which a HUD window closed by a reconnect opens again; 0 for none. */
    @Volatile private var reopenHudUntil = 0L

    /**
     * The map window on the cluster canvas, by default all of it. Width and height are multiples of 8,
     * as the stream sizes are. A smaller window leaves black around the map: on a Monjaro with the
     * seat belt fastened the stock readings leave x 0-1820, y 115-555 free (photos 2026-10-22).
     */
    data class Layout(val x: Int, val y: Int, val width: Int, val height: Int) {
        companion object {
            val DEFAULT = Layout(0, 0, CANVAS_WIDTH, CANVAS_HEIGHT)
            // A typo in the broadcast must not save a window too small to read.
            internal const val MIN_WIDTH = 320
            internal const val MIN_HEIGHT = 120

            fun sanitize(x: Int, y: Int, width: Int, height: Int): Layout {
                val w = (width.coerceIn(MIN_WIDTH, CANVAS_WIDTH) / 8) * 8
                val h = (height.coerceIn(MIN_HEIGHT, CANVAS_HEIGHT) / 8) * 8
                return Layout(x.coerceIn(0, CANVAS_WIDTH - w), y.coerceIn(0, CANVAS_HEIGHT - h), w, h)
            }
        }
    }

    /** The cluster window: between the dials with [dialsOn], else the one ACTION_LAYOUT saved. */
    fun layout(context: Context): Layout = if (dialsOn(context)) dialsWindow(context).layout else savedLayout(context)

    /** The window over the whole cluster, unless ACTION_LAYOUT saved a smaller one. */
    internal fun savedLayout(context: Context): Layout {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val d = Layout.DEFAULT
        return Layout.sanitize(prefs.getInt(KEY_X, d.x), prefs.getInt(KEY_Y, d.y), prefs.getInt(KEY_W, d.width),
            prefs.getInt(KEY_H, d.height))
    }

    private fun saveLayout(context: Context, layout: Layout) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_X, layout.x)
            .putInt(KEY_Y, layout.y).putInt(KEY_W, layout.width).putInt(KEY_H, layout.height).apply()
    }

    /** Whether the cluster map stands between a dashboard's dials instead of over the whole cluster (off by default). */
    fun dialsOn(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_DIALS, false)

    fun saveDialsOn(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_DIALS, on).apply()
        applyClusterWindow()
    }

    fun dialsWindow(context: Context): DialsWindow {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val d = DialsWindow.DEFAULT
        return DialsWindow.sanitize(prefs.getInt(KEY_DIALS_W, d.width), prefs.getInt(KEY_DIALS_Y, d.y),
            prefs.getInt(KEY_DIALS_H, d.height))
    }

    /** Saves only what changed: a default saved here would outlive a change of the default. */
    fun saveDialsWindow(context: Context, window: DialsWindow) {
        val old = dialsWindow(context)
        val next = DialsWindow.sanitize(window.width, window.y, window.height)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply {
            if (next.width != old.width) putInt(KEY_DIALS_W, next.width)
            if (next.y != old.y) putInt(KEY_DIALS_Y, next.y)
            if (next.height != old.height) putInt(KEY_DIALS_H, next.height)
        }.apply()
        applyClusterWindow()
    }

    /** The place, the size and the zoom it began with. */
    fun resetDialsWindow(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_DIALS_W).remove(KEY_DIALS_Y)
            .remove(KEY_DIALS_H).remove(KEY_DIALS_ZOOM).apply()
        applyClusterWindow()
    }

    /** The zoom of the picture between the dials, percent ([DIALS_ZOOMS]). */
    fun dialsZoom(context: Context): Int = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getInt(KEY_DIALS_ZOOM, 100).coerceIn(DIALS_ZOOMS.first(), DIALS_ZOOMS.last())

    /** Applies at once to an open map. */
    fun saveDialsZoom(context: Context, percent: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_DIALS_ZOOM, percent).apply()
        applyClusterWindow()
    }

    /**
     * What this session's stream was asked for: the cluster window's size and whether it stood between the dials,
     * null for a HUD stream or none; and where the iPhone puts the car in it, percent.
     */
    data class ClusterStream(val width: Int, val height: Int, val dials: Boolean)
    @Volatile var clusterStream: ClusterStream? = null
    @Volatile var streamMarker: Pair<Int, Int> = 50 to 50

    /** Whether a picture cut to its window is cut around its middle and not around [streamMarker]; main thread. */
    private var turnless: TurnlessRoute? = null
    private var carMiddle = false

    /**
     * Whether a reconnect brings the saved cluster window a picture of its own shape. With the HUD map on it does
     * not: the stream is the HUD's then.
     */
    fun clusterSizeNeedsReconnect(context: Context): Boolean {
        if (hudMode(context) || (clusterStream == null && hudStreamWindow == null)) return false
        val window = layout(context)
        return clusterStream != ClusterStream(window.width, window.height, dialsOn(context))
    }

    fun hudLook(context: Context): HudLook = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString(KEY_HUD_LOOK, null)?.let { name -> HudLook.entries.firstOrNull { it.name == name } } ?: HudLook.FULL

    /** How bright a line must be to stay with [HudLook.ROUTE], 0..100. */
    fun hudCut(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_HUD_CUT, HUD_CUT_DEFAULT).coerceIn(0, 100)

    /** Applies at once to an open HUD map. */
    fun saveHudLook(context: Context, look: HudLook) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_HUD_LOOK, look.name).apply()
        applyHudRect()
    }

    /** Applies at once to an open HUD map. */
    fun saveHudCut(context: Context, cut: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_HUD_CUT, cut).apply()
        applyHudRect()
    }

    /** A darkened look's zoom of the map, percent ([HUD_ZOOMS]). */
    fun hudZoom(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_HUD_ZOOM, 100).coerceIn(HUD_ZOOMS.first(), HUD_ZOOMS.last())

    /** Applies at once to an open HUD map. */
    fun saveHudZoom(context: Context, percent: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_HUD_ZOOM, percent).apply()
        applyHudRect()
    }

    /** How light a darkened look's lines are, percent ([HUD_BRIGHTS]). */
    fun hudBright(context: Context): Int = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getInt(KEY_HUD_BRIGHT, 100).coerceIn(HUD_BRIGHTS.first(), HUD_BRIGHTS.last())

    /** Applies at once to an open HUD map. */
    fun saveHudBright(context: Context, percent: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_HUD_BRIGHT, percent).apply()
        applyHudRect()
    }

    /** Whether the HUD window's picture in Settings has a grid that pulls the map to its lines. */
    fun hudGrid(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_HUD_GRID, true)

    fun saveHudGrid(context: Context, on: Boolean) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_HUD_GRID, on).apply()

    private fun showHudLook() {
        val app = context ?: return
        val look = hudLook(app)
        picture?.let { applyHudLook(it, look, hudCut(app), hudBright(app)) }
        softEdges?.visibility = if (look == HudLook.FULL) View.GONE else View.VISIBLE
    }

    /** Whether the stream and window are the HUD's small map rather than the cluster's. */
    fun hudMode(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_HUD_MODE, false)

    /** Saves the setting; the stream and window follow it at the next connection. */
    fun saveHudMode(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_HUD_MODE, on)
            .remove(KEY_HUD_MODE_BY_MENU).apply()
    }

    /** Whether the HUD map opens by itself while a route is guided (off by default). */
    fun hudAuto(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_HUD_AUTO, false)

    private fun hudAlways(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_HUD_ALWAYS, false)

    /** Whether the key takes an open HUD map to the cluster and back instead of closing it (off by default). */
    fun hudKeyMoves(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_HUD_KEY_MOVES, false)

    /** Applies from the next press. */
    fun saveHudKeyMoves(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_HUD_KEY_MOVES, on).apply()
    }

    /**
     * When the map goes to the HUD, as one choice (2026-12-15: two switches, "HUD instead of the cluster" and
     * "HUD while navigating", read as one setting). [HudOpen.OFF] keeps the cluster map; the others put it on
     * the HUD and differ in what opens it.
     */
    enum class HudOpen { OFF, BUTTON, ROUTE, ALWAYS }

    fun hudOpen(context: Context): HudOpen = when {
        !hudMode(context) -> HudOpen.OFF
        hudAlways(context) -> HudOpen.ALWAYS
        hudAuto(context) -> HudOpen.ROUTE
        else -> HudOpen.BUTTON
    }

    /**
     * Saves the choice. Off keeps when the HUD map opened, so the HUD switch on Overview brings it back as it
     * was. Whether the HUD replaces the cluster waits for [switchHudLive] or the next connection, as
     * [saveHudMode]; what opens the HUD map applies at once.
     */
    fun saveHudOpen(context: Context, open: HudOpen) {
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_HUD_MODE, open != HudOpen.OFF).remove(KEY_HUD_MODE_BY_MENU)
        if (open != HudOpen.OFF) {
            edit.putBoolean(KEY_HUD_AUTO, open == HudOpen.ROUTE).putBoolean(KEY_HUD_ALWAYS, open == HudOpen.ALWAYS)
        }
        edit.apply()
        if (open == HudOpen.OFF) return
        hudAuto = open == HudOpen.ROUTE
        hudAlways = open == HudOpen.ALWAYS
        main.post {
            when {
                // By SRC only now: a map the route or the session opened closes; one SRC opened stays.
                open == HudOpen.BUTTON -> { hudRouteSeen = false; if (hudAutoOpened) hideRequested() }
                // An automatic choice applies at once: a map SRC closed under the old choice opens by the new one's rule.
                !wanted -> hudRouteSeen = false
            }
        }
    }

    /**
     * The HUD window size the current stream was asked for at the connection; null without a HUD stream.
     * Only a window of another size needs a reconnect: a move, or a size put back, does not.
     */
    @Volatile var hudStreamWindow: Pair<Int, Int>? = null

    /**
     * Whether the saved HUD window needs a stream of another size than the one this session has. A darkened look's
     * window never does: it shows a part of the full map's stream.
     */
    fun hudSizeNeedsReconnect(context: Context): Boolean {
        val stream = hudStreamWindow ?: return false
        val rect = hudFullRect(context)
        return stream != (rect.width to rect.height)
    }

    /**
     * Whether the next connection brings the map a picture of its window's shape, which this session's is not. The HUD
     * switched on in a session that began on the cluster does not count: the whole picture is fitted there.
     */
    fun mapNeedsReconnect(context: Context): Boolean = clusterSizeNeedsReconnect(context) || hudSizeNeedsReconnect(context)

    /**
     * The HUD map window, in display 2 pixels. A darkened [hudLook] has its own place and size (2026-12-31 request),
     * so the full map comes back as it was.
     */
    fun hudRect(context: Context): HudRect {
        val full = hudFullRect(context)
        if (hudLook(context) == HudLook.FULL) return full
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val d = narrowHudRect(full)
        return clampHudRect(prefs.getInt(KEY_HUD_LOOK_X, d.x), prefs.getInt(KEY_HUD_LOOK_Y, d.y),
            prefs.getInt(KEY_HUD_LOOK_W, d.width), prefs.getInt(KEY_HUD_LOOK_H, d.height))
    }

    /** The full map's window; the stream has its shape with every look. */
    fun hudFullRect(context: Context): HudRect {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val d = HUD_DEFAULT
        return clampHudRect(prefs.getInt(KEY_HUD_X, d.x), prefs.getInt(KEY_HUD_Y, d.y),
            prefs.getInt(KEY_HUD_W, d.width), prefs.getInt(KEY_HUD_H, d.height))
    }

    /**
     * Saves the present look's window, kept inside display 2; the full map's stream follows it at the next
     * connection, as with GEELY_HUD_MAP_MODE. Returns what was saved.
     */
    fun saveHudRect(context: Context, rect: HudRect): HudRect {
        val next = clampHudRect(rect.x, rect.y, rect.width, rect.height)
        val keys = if (hudLook(context) == HudLook.FULL) HUD_FULL_KEYS else HUD_LOOK_KEYS
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        keys.zip(listOf(next.x, next.y, next.width, next.height)).forEach { (key, value) -> edit.putInt(key, value) }
        edit.apply()
        return next
    }

    /**
     * The full map goes back to the band tested on the windshield, a darkened one into the full map's middle, with the
     * zoom, the brightness and the cut-off it began with; and onto the glass in any case.
     */
    fun resetHudRect(context: Context): HudRect {
        val look = hudLook(context)
        if (look == HudLook.FULL) return saveHudRect(context, HUD_DEFAULT)
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_HUD_ZOOM).remove(KEY_HUD_BRIGHT)
        HUD_LOOK_KEYS.forEach { edit.remove(it) }
        // Only this look has it, and shows it beside the button.
        if (look == HudLook.ROUTE) edit.remove(KEY_HUD_CUT)
        edit.apply()
        // It stands in the full map's window. If that one is nowhere on the glass, the finger cannot reach this one
        // either, and nothing else moves the map: the full map goes back too.
        if (!touchesHudGlass(hudRect(context))) {
            val full = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            HUD_FULL_KEYS.zip(HUD_DEFAULT.run { listOf(x, y, width, height) }).forEach { (key, value) -> full.putInt(key, value) }
            full.apply()
        }
        return hudRect(context)
    }

    private val HUD_FULL_KEYS = listOf(KEY_HUD_X, KEY_HUD_Y, KEY_HUD_W, KEY_HUD_H)
    private val HUD_LOOK_KEYS = listOf(KEY_HUD_LOOK_X, KEY_HUD_LOOK_Y, KEY_HUD_LOOK_W, KEY_HUD_LOOK_H)

    /** How the iPhone is asked to draw the HUD map: stream size as a multiple of the window, view, car place. */
    data class HudStream(val factor: Int, val content: CarPlayClusterDisplay.Content, val markerX: Int,
        val markerY: Int, val edge: Int)

    fun hudStream(context: Context): HudStream {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val content = prefs.getString(KEY_HUD_CONTENT, null)
            ?.let { name -> CarPlayClusterDisplay.Content.entries.firstOrNull { it.name == name } }
            ?: CarPlayClusterDisplay.Content.MAP
        return HudStream(prefs.getInt(KEY_HUD_K, HUD_FACTOR).coerceIn(1, 8), content,
            prefs.getInt(KEY_HUD_MX, HUD_MARKER_X).coerceIn(5, 95), prefs.getInt(KEY_HUD_MY, 50).coerceIn(5, 95),
            prefs.getInt(KEY_HUD_SA, 0).coerceIn(0, 40))
    }

    /**
     * [ACTION_HUD_MODE] used to save the defaults of its time with whatever it changed. Those 4 and 30 were nobody's
     * choice, so the present defaults take their place; see [RetiredSettings].
     */
    fun forgetOldHudDefaults(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val edit = prefs.edit()
        if (prefs.getInt(KEY_HUD_K, 0) == 4) edit.remove(KEY_HUD_K)
        if (prefs.getInt(KEY_HUD_MX, 0) == 30) edit.remove(KEY_HUD_MX)
        edit.apply()
    }

    private fun setHeld(context: Context, held: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_HELD, held).apply()
    }

    private data class TurnCard(val guidance: ClusterTurnGuidance?, val x: Int, val y: Int,
        val size: Int, val opacity: Int, val night: Boolean)

    /** Whether this head unit gets the cluster map this way: an ECARX canvas, the DIM SDK and MConfig+. */
    fun available(context: Context): Boolean {
        val now = SystemClock.elapsedRealtime()
        cachedAvailability(available, checkedAt, now)?.let { return it }
        return synchronized(this) {
            cachedAvailability(available, checkedAt, now)
                ?: detect(context.applicationContext ?: context).also {
                    if (it != available) Log.i(TAG, "Geely cluster map ${if (it) "available" else "not available"}")
                    available = it
                    checkedAt = now
                }
        }
    }

    fun attach(appContext: Context) {
        if (context != null || !available(appContext)) return
        val app = appContext.applicationContext
        context = app
        releaseStale(app)
        NavigationOutputs.clusterUiFilter = { requested -> requested && wanted }
        CarPlayGlance.addConnectionListener { next -> main.post { onConnected(next) } }
        MapMirrors.addStreamListener { active ->
            if (active && reopenHudUntil != 0L) main.post { reopenHud() }
            else if (active && !wanted) control(false)
            testPattern?.visibility = if (active) View.GONE else View.VISIBLE
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    ACTION_SHOW, ACTION_HIDE, ACTION_TOGGLE -> onMapKey(intent.action)
                    ACTION_LAYOUT -> relayout(intent)
                    ACTION_HUD_MODE -> setHudMode(intent)
                }
            }
        }
        val keys = IntentFilter().apply {
            addAction(ACTION_SHOW)
            addAction(ACTION_HIDE)
            addAction(ACTION_TOGGLE)
        }
        ContextCompat.registerReceiver(app, receiver, keys, ContextCompat.RECEIVER_EXPORTED)
        val setup = IntentFilter().apply {
            addAction(ACTION_LAYOUT)
            addAction(ACTION_HUD_MODE)
        }
        ContextCompat.registerReceiver(app, receiver, setup, SHELL_ONLY, null, ContextCompat.RECEIVER_EXPORTED)
        runCatching {
            app.contentResolver.registerContentObserver(Settings.Global.getUriFor(NAVI_MODE_SETTING), false,
                object : ContentObserver(main) {
                    override fun onChange(selfChange: Boolean) {
                        main.removeCallbacks(checkNaviMode)
                        main.postDelayed(checkNaviMode, NAVI_MODE_CHECK_DELAY_MILLIS)
                    }
                })
        }.onFailure { Log.w(TAG, "cannot watch the cluster's navigation mode", it) }
        runCatching {
            app.contentResolver.registerContentObserver(Settings.Global.getUriFor(STOCK_KEY_SETTING), false,
                object : ContentObserver(main) {
                    override fun onChange(selfChange: Boolean) = onStockKeyFlag()
                })
        }.onFailure { Log.w(TAG, "cannot watch the navigator's key", it) }
        activeHud = hudMode(app)
        hudAuto = hudAuto(app)
        hudAlways = hudAlways(app)
        main.postDelayed(hudTick, HUD_TICK_MILLIS)
        Log.i(TAG, if (activeHud) "HUD map mode: window ${hudRect(app)}, opens by SRC" +
            when {
                hudAlways -> " and by itself while CarPlay is connected"
                hudAuto -> " and by itself while a route is guided"
                else -> ""
            }
            else "waiting for the cluster map to be asked for; window ${layout(app)}")
    }

    /**
     * HUD mode with `auto`: the map window follows the route, open while the iPhone guides one (with turns or,
     * as Yandex Navigator, without) and closed otherwise; with `always` it opens with the session. Without them SRC (MConfig+ action 38, which sends [ACTION_SHOW] and [ACTION_HIDE]) opens
     * and closes the window, as for the cluster map.
     */
    private val hudTick = object : Runnable {
        override fun run() {
            val app = context ?: return
            val turn = CarPlayGlance.hudSnapshot().maneuverType != null
            val guided = CarPlayGlance.routeGuided()
            // A picture cut to its window follows the car, with any way of opening the map.
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val route = turnless ?: TurnlessRoute(prefs.getBoolean(KEY_TURNLESS, false)).also { turnless = it }
            val last = route.last
            val middle = route.step(guided, turn, SystemClock.elapsedRealtime())
            // Kept for the next start of DiPlay: the first route of a drive is the one the driver watches.
            if (route.last != last) prefs.edit().putBoolean(KEY_TURNLESS, route.last).apply()
            if (middle != carMiddle) {
                carMiddle = middle
                experimentDetail(if (middle) "a route without turns: the picture is cut around its middle"
                    else "the picture is cut around the car's place in the stream again")
                root?.takeUnless(::displayGone)?.let { picture?.requestLayout() }
            }
            // A map the key took to the cluster still ends with its route.
            if ((activeHud || movedToCluster) && (hudAuto || hudAlways) && mapEnabled) {
                // Edge-triggered, so SRC stays an override: the route starting opens the map, the route
                // ending closes it, and nothing in between fights a press of the key.
                // A route without turns counts too: Yandex Navigator sends none, and its map still belongs on the HUD.
                // "Always" treats the whole session as one route: it opens once, and SRC closes it until the next one.
                val routeActive = hudRouteActive(connected, hudAlways, turn, guided)
                val now = SystemClock.elapsedRealtime()
                when (hudStep(routeActive, hudRouteSeen, now >= hudRetryAt)) {
                    HudStep.OPEN -> {
                        wanted = true
                        // A window SRC already opened stays SRC's: Off or "By button" must not close it later.
                        val wasOpen = root != null
                        if (show()) { hudRouteSeen = true; if (!wasOpen) hudAutoOpened = true } else {
                            wanted = false
                            hudRetryAt = now + HUD_RETRY_MILLIS
                        }
                    }
                    HudStep.CLOSE -> {
                        hudRouteSeen = false
                        if (wanted) hideRequested()
                    }
                    HudStep.NONE -> Unit
                }
            }
            main.postDelayed(this, HUD_TICK_MILLIS)
        }
    }

    internal enum class HudStep { OPEN, CLOSE, NONE }

    /** Whether the automatic HUD map has a reason to be open: "Always" for the whole session, a route otherwise. */
    internal fun hudRouteActive(connected: Boolean, always: Boolean, turn: Boolean, guided: Boolean): Boolean =
        connected && (always || turn || guided)

    /** One tick of the automatic HUD map, edge-triggered on [routeActive] against the route already acted on. */
    internal fun hudStep(routeActive: Boolean, seen: Boolean, retryDue: Boolean): HudStep = when {
        routeActive && !seen && retryDue -> HudStep.OPEN
        !routeActive && seen -> HudStep.CLOSE
        else -> HudStep.NONE
    }

    private fun setHudMode(intent: Intent) {
        val app = context ?: return
        val old = hudRect(app)
        val next = clampHudRect(intent.getIntExtra("x", old.x), intent.getIntExtra("y", old.y),
            intent.getIntExtra("w", old.width), intent.getIntExtra("h", old.height))
        val on = if (intent.hasExtra("on")) intent.getBooleanExtra("on", true) else hudMode(app)
        // A setting since 1.4.0, logged as Settings logs its switches.
        if (on != hudMode(app)) {
            SessionLogLines.append(app, "Setting ${ExperimentKeys.HUD_MAP}: ${if (on) "off → on" else "on → off"} (intent)")
        }
        val stream = hudStream(app)
        val content = when (intent.getStringExtra("content")?.lowercase()) {
            "map" -> CarPlayClusterDisplay.Content.MAP
            "instruments" -> CarPlayClusterDisplay.Content.INSTRUMENTS
            else -> stream.content
        }
        // Only a window the sender named, into the present look's keys: an unset one of a darkened look follows the full map's.
        if (listOf("x", "y", "w", "h").any(intent::hasExtra)) saveHudRect(app, next)
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_HUD_MODE, on)
            .putString(KEY_HUD_CONTENT, content.name)
            // Only what the sender named: a default saved here would outlive a change of the default.
            .apply {
                for ((extra, key) in listOf("k" to KEY_HUD_K, "mx" to KEY_HUD_MX, "my" to KEY_HUD_MY, "sa" to KEY_HUD_SA)) {
                    val value = intent.getIntExtra(extra, Int.MIN_VALUE)
                    if (value != Int.MIN_VALUE) putInt(key, value)
                }
            }
            .putBoolean(KEY_HUD_AUTO, if (intent.hasExtra("auto")) intent.getBooleanExtra("auto", false) else hudAuto(app))
            .putBoolean(KEY_HUD_ALWAYS, if (intent.hasExtra("always")) intent.getBooleanExtra("always", false) else hudAlways(app))
            // The sender chose the place now: the menu over CarPlay no longer takes the HUD back off.
            .apply { if (intent.hasExtra("on")) remove(KEY_HUD_MODE_BY_MENU) }
            .apply()
        hudAuto = hudAuto(app)
        hudAlways = hudAlways(app)
        // Without a session nothing latches the mode, so the emulator takes it at once while no window is open:
        // otherwise LAYOUT would stay ignored after the HUD mode is turned off, until a window opens again.
        if (EmulatorCluster.active() && !connected && root == null) activeHud = on
        if (on && activeHud) applyHudRect()
        val look = hudLook(app)
        Log.i(TAG, "HUD map mode ${if (on) "on" else "off"}, window $old -> $next; an open window follows, " +
            if (look == HudLook.FULL) "the stream at the next connection" else "look $look: the stream stays the full map's")
    }

    /** Closes the window when the cluster left map mode without DiPlay asking for it. */
    private val checkNaviMode = Runnable {
        val app = context ?: return@Runnable
        if (activeHud) return@Runnable
        if (root == null || SystemClock.elapsedRealtime() - ownSwitchAt < OWN_SWITCH_GRACE_MILLIS) return@Runnable
        val mode = naviMode(app) ?: return@Runnable
        if (mode == EcarxDim.NAVI_MODE_FULL) return@Runnable
        Log.i(TAG, "the cluster left map mode (NaviMode $mode) without DiPlay; closing the map window")
        experimentDetail("the cluster left map mode (naviMode $mode) on its own; closing the map window")
        leaveCluster()
    }

    /**
     * The key's own action moves the navigator between the center screen and the cluster, where it would lie unseen
     * under the map: whichever was called last is shown. The firmware sets the flag and the app that moves the
     * navigator clears it, so a flag nobody clears changes nothing. Main thread.
     */
    private fun onStockKeyFlag() {
        val app = context ?: return
        val now = SystemClock.elapsedRealtime()
        if (runCatching { Settings.Global.getInt(app.contentResolver, STOCK_KEY_SETTING, 0) }.getOrDefault(0) != 0) {
            stockKeyAt = now
            return
        }
        // A flag cleared at once may never be seen set.
        val pressedAt = if (stockKeyAt != 0L) stockKeyAt else now
        stockKeyAt = 0L
        if (activeHud || root == null) return
        // With the key's usual action left on, the double press that brought the map here sets the flag too.
        if (pressedAt - clusterShownAt < STOCK_KEY_ECHO_MILLIS) {
            experimentDetail("the navigator's key ignored: the same press brought the map to the cluster")
            return
        }
        Log.i(TAG, "the navigator was called by its key; the map leaves the cluster")
        experimentDetail("the navigator was called by its key; the map leaves the cluster")
        leaveCluster()
        leftForStockKeyAt = now
    }

    /** The cluster is someone else's now: its mode is left as it is, and a map that came from the HUD goes back there. */
    private fun leaveCluster() {
        wanted = false
        control(false)
        close(restoreCluster = false)
        send(ACTION_END)
        // The driver took the cluster back, not the map away: it returns to the HUD it came from.
        if (movedToCluster) {
            movedToCluster = false
            activeHud = true
            wanted = true
            // An answer of MConfig+ to these broadcasts must not take the cluster again.
            movedAt = SystemClock.elapsedRealtime()
            if (!show()) wanted = false
        }
    }

    /**
     * Settings turned the map off during a session: the window closes now (stopUI, END to MConfig+), and
     * neither SRC nor the HUD route opens it again in this session. Turning it on needs a new session.
     */
    fun closeForSettingOff() {
        main.post {
            mapEnabled = false
            reopenHudUntil = 0L
            if (!wanted) return@post
            Log.i(TAG, "the cluster map setting was turned off; closing the map window")
            experimentDetail("setting turned off during the session; closing the map window")
            hideRequested()
        }
    }

    /** The wheel key: MConfig+ sends SHOW and HIDE by turns, a plain broadcast action TOGGLE. Main thread. */
    internal fun onMapKey(action: String?) {
        if (action != ACTION_TOGGLE && samePressTookTheMapAway()) return
        when (action) {
            ACTION_SHOW -> if (!moveByKey()) showRequested()
            ACTION_HIDE -> if (!moveByKey()) hideRequested()
            ACTION_TOGGLE -> toggle()
        }
    }

    /**
     * With the key's usual action left on, a double press meant to put the map away does so by the flag already;
     * the map action that follows must not bring the map back.
     */
    private fun samePressTookTheMapAway(): Boolean {
        val left = leftForStockKeyAt
        leftForStockKeyAt = 0L
        if (left == 0L || SystemClock.elapsedRealtime() - left >= STOCK_KEY_ECHO_MILLIS) return false
        experimentDetail("a map press ignored: the same press already took the map off the cluster")
        return true
    }

    /** Shows the map when it is hidden and hides it, or moves it ([hudKeyMoves]), when it is shown. Main thread. */
    fun toggle() {
        if (samePressTookTheMapAway()) return
        if (moveByKey()) return
        if (wanted) hideRequested() else showRequested()
    }

    /**
     * A press on an open HUD map while [hudKeyMoves] is on: the map goes to the cluster, or back. MConfig+ hears END
     * for the place it left and SHOWN for the new one, so its next press comes too. False when the press is to open
     * or close the map as usual.
     */
    private fun moveByKey(): Boolean {
        val app = context ?: return false
        if (!wanted || root == null || !(activeHud || movedToCluster)) return false
        // Back from the cluster also after the choice was changed meanwhile: closing it there would lose the HUD map.
        if (!hudKeyMoves(app) && !movedToCluster) return false
        val now = SystemClock.elapsedRealtime()
        if (movedAt != 0L && now - movedAt < MOVE_ECHO_MILLIS) {
            experimentDetail("a press ${now - movedAt} ms after the map moved ignored")
            return true
        }
        moveMap(now)
        return true
    }

    /** Takes the open map of a HUD session to the cluster, or back. Main thread. */
    private fun moveMap(now: Long, by: String = "map key") {
        movedAt = now
        // Whoever opened the map, the route or the driver, still decides when it closes.
        val auto = hudAutoOpened
        val toCluster = activeHud
        hide("taken off the ${if (toCluster) "HUD" else "cluster"} by the $by")
        if (toCluster) {
            activeHud = false
            movedToCluster = true
        }
        wanted = true
        var shown = show()
        if (!shown && toCluster) {
            close()
            movedToCluster = false
            activeHud = true
            shown = show()
        }
        wanted = shown
        hudAutoOpened = auto && shown
        experimentDetail("$by: " + when {
            !shown -> "the map could not be moved and is closed"
            toCluster && !movedToCluster -> "the cluster did not take the map; it stays on the HUD"
            toCluster -> "map moved from the HUD to the cluster"
            else -> "map moved back to the HUD"
        })
    }

    /** The HUD map's open window as it stands on display 2, null without one. Main thread. */
    fun openHudRect(): HudRect? = (root?.takeIf { activeHud && !displayGone(it) }?.layoutParams as? WindowManager.LayoutParams)
        ?.let { HudRect(it.x, it.y, it.width, it.height) }

    /** Where the map is, or can be put from the menu over CarPlay. */
    enum class Place { HUD, CLUSTER, OFF }

    fun place(): Place = when {
        !wanted || root == null -> Place.OFF
        activeHud -> Place.HUD
        else -> Place.CLUSTER
    }

    /** Empty without a map in this session. Main thread. */
    fun places(): List<Place> = if (connected && mapEnabled) Place.entries else emptyList()

    /**
     * A choice in the menu over CarPlay. Unlike the key, it names the place. The HUD in a session set to the cluster
     * turns "Map on the HUD" on, as Settings would: the map moves now, its shape follows at the next connection.
     * The cluster is for this session only, unless it was the menu that turned the setting on: then it goes off again.
     * Main thread.
     */
    fun moveTo(target: Place) {
        if (target !in places() || target == place()) return
        experimentDetail("menu: the map goes to $target from ${place()}")
        if (target == Place.OFF) return hideRequested()
        if (target == Place.HUD && !activeHud && !movedToCluster) {
            context?.let {
                saveHudMode(it, true)
                SessionLogLines.append(it, "Setting ${ExperimentKeys.HUD_MAP}: off → on (menu over CarPlay)")
            }
            context?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()?.putBoolean(KEY_HUD_MODE_BY_MENU, true)?.apply()
            switchHudLive(true)
        }
        if (target == Place.CLUSTER && context?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                ?.getBoolean(KEY_HUD_MODE_BY_MENU, false) == true) {
            context?.let {
                saveHudMode(it, false)
                SessionLogLines.append(it, "Setting ${ExperimentKeys.HUD_MAP}: on → off (menu over CarPlay)")
            }
            switchHudLive(false)
        }
        if (place() == Place.OFF) showRequested()
        // A HUD session opens the map on the HUD first.
        val now = place()
        if (now != Place.OFF && now != target) moveMap(SystemClock.elapsedRealtime(), by = "menu")
    }

    private fun showRequested() {
        // SRC on a map the route opened only tells MConfig+ it is open (below): the map stays the route's.
        if (root == null) hudAutoOpened = false
        val emulator = EmulatorCluster.active()
        // Without a session nothing latches the mode, so the emulator takes the saved one at each show.
        if (emulator && !connected && root == null) activeHud = context?.let { hudMode(it) } ?: false
        val enabled = mapEnabled || (emulator && context?.let { AirPlayPersistence.loadClusterMapEnabled(it) } == true)
        when (clusterMapRequest(connected || emulator, enabled)) {
            ClusterMapRequest.NO_SESSION -> {
                Log.i(TAG, "cluster map asked for without a CarPlay session; ignored")
                experimentEvent("refused: asked for without a CarPlay session")
                return
            }
            ClusterMapRequest.DISABLED -> {
                Log.i(TAG, "cluster map asked for while the cluster map setting is off; ignored")
                experimentDetail("show asked for while the setting is off; ignored")
                return
            }
            ClusterMapRequest.ALLOWED -> Unit
        }
        wanted = true
        if (activeHud) {
            // Already open (by the route or the toggle): MConfig+ only learns it now, so its next press hides.
            if (root != null) announceHud() else if (!show()) wanted = false
            return
        }
        // Without the window (no overlay permission, no display 2) the iPhone must not keep
        // drawing the map, and MConfig+ gets no answer.
        if (root != null) send(ACTION_SHOWN) else if (!show()) wanted = false
    }

    private fun hideRequested() = hide("hidden")

    private fun hide(event: String) {
        hudAutoOpened = false
        if (!wanted) return
        experimentEvent(event)
        wanted = false
        control(false)
        close()
        if (!activeHud) send(ACTION_END)
        // The next map of this session opens on the HUD again.
        if (movedToCluster) {
            movedToCluster = false
            activeHud = true
        }
    }

    private fun relayout(intent: Intent) {
        val app = context ?: return
        if (activeHud) {
            Log.i(TAG, "cluster map layout asked for in HUD mode; ignored (GEELY_HUD_MAP_MODE moves the HUD map)")
            return
        }
        if (dialsOn(app)) {
            Log.i(TAG, "cluster map layout asked for while the map stands between the dials; ignored")
            return
        }
        val old = layout(app)
        val next = Layout.sanitize(intent.getIntExtra("x", old.x), intent.getIntExtra("y", old.y),
            intent.getIntExtra("w", old.width), intent.getIntExtra("h", old.height))
        saveLayout(app, next)
        val frame = root
        val manager = window
        if (frame != null && manager != null && !displayGone(frame)) {
            runCatching { manager.updateViewLayout(frame, windowParams(next.x, next.y, next.width, next.height)) }
                .onSuccess { testPattern?.moveTo(next.x, next.y) }
        }
        Log.i(TAG, "cluster map window $old -> $next; " +
            if (movedToCluster) "the stream keeps the HUD window's shape" else "the stream size follows at the next connection")
        ExperimentLog.detail(app, ExperimentKeys.CLUSTER_MAP, "window $old → $next, " +
            if (movedToCluster) "the stream keeps the HUD window's shape" else "applies at the next connection")
    }

    /** A process killed while it held the cluster leaves it on display 2's last frame or black. */
    private fun releaseStale(app: Context) {
        if (!app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_HELD, false)) return
        val mode = EcarxDim.naviMode(app)
        Log.i(TAG, "a previous run left the cluster in map mode (naviMode $mode); giving it back")
        ExperimentLog.detail(app, ExperimentKeys.CLUSTER_MAP, "a previous run left the cluster in map mode " +
            "(naviMode $mode); giving it back")
        EcarxDim.switch(app, false)
        setHeld(app, false)
    }

    /** The turn card DiPlay draws over the dashboard map, as on the other cluster outputs. */
    fun setTurnCard(guidance: ClusterTurnGuidance?, x: Int, y: Int, size: Int, opacity: Int, night: Boolean) {
        main.post {
            card = TurnCard(guidance, x, y, size, opacity, night)
            applyTurnCard()
        }
    }

    private fun detect(context: Context): Boolean = runCatching {
        val emulator = EmulatorCluster.active()
        if (!emulator && (!GeelyHudBroadcasts.installed(context) || !EcarxDim.present())) return false
        val displays = (context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)?.displays
            ?: return false
        val canvas = displays.firstOrNull { it.displayId == DISPLAY_ID } ?: return false
        emulator || !ownCluster(canvas)
    }.getOrDefault(false)

    /**
     * On the Geely FX11 display 2 is the 1920x720 cluster itself, and [GeelyClusterDisplay]'s presentation
     * already shows the map there; this window and its stream rules would hide it.
     */
    private fun ownCluster(display: Display): Boolean {
        if (!GeelyClusterDisplay.supported()) return false
        val size = ClusterMapPresentation.sizeOf(display)
        return GeelyClusterDisplay.matches(display, size.x, size.y)
    }

    private fun onConnected(next: Boolean) {
        connected = next
        if (next) {
            activeHud = context?.let { hudMode(it) } ?: false
            mapEnabled = context?.let { AirPlayPersistence.loadClusterMapEnabled(it) } ?: false
            // A restored backup writes these straight to the file: read them again, as the mode above.
            context?.let { hudAuto = hudAuto(it); hudAlways = hudAlways(it) }
            return
        }
        val shown = wanted
        wanted = false
        reopenHudAuto = shown && hudAutoOpened
        hudAutoOpened = false
        reopenHudUntil = if (shown && (activeHud || movedToCluster)) SystemClock.elapsedRealtime() + HUD_REOPEN_MILLIS else 0L
        close()
        if (shown && !activeHud) send(ACTION_END)
        if (movedToCluster) activeHud = true
        movedToCluster = false
    }

    /** Main thread, when the stream starts: opens the HUD window again that the last disconnect closed. */
    private fun reopenHud() {
        val until = reopenHudUntil
        reopenHudUntil = 0L
        if (wanted) return
        val skipped = when {
            !connected -> "CarPlay is not connected"
            !activeHud -> "HUD mode is off"
            !mapEnabled -> "the map is off"
            SystemClock.elapsedRealtime() > until -> "the reconnect took over ${HUD_REOPEN_MILLIS / 1000} s"
            else -> null
        }
        if (skipped != null) {
            experimentDetail("HUD window not opened again: $skipped")
            control(false)
            return
        }
        wanted = true
        if (show()) {
            hudAutoOpened = reopenHudAuto
            experimentDetail("HUD window opened again after the reconnect")
        } else {
            wanted = false
            control(false)
        }
    }

    /**
     * Settings moved or resized the HUD window: an open one follows at once. The stream keeps the size it was
     * asked for at the connection and is stretched to the new window, so a wider or taller window shows at once
     * (2026-12-15: a fitted picture only grew black bars when one side changed). A stream of the new shape, and
     * so an undistorted, sharper picture, comes with the next connection.
     */
    fun applyHudRect() {
        main.post {
            val app = context ?: return@post
            val frame = root ?: return@post
            val manager = window ?: return@post
            if (!activeHud || displayGone(frame)) return@post
            val rect = hudRect(app)
            runCatching { manager.updateViewLayout(frame, windowParams(rect.x, rect.y, rect.width, rect.height, touchable = false)) }
                .onSuccess {
                    showHudLook()
                    // The zoom may be all that changed, and then no layout pass would come.
                    picture?.requestLayout()
                    testPattern?.moveTo(rect.x, rect.y)
                    Log.i(TAG, "HUD map window moved to $rect while open")
                    experimentDetail("window ${rect.width}x${rect.height} at ${rect.x},${rect.y} applied while open")
                }
                .onFailure { Log.w(TAG, "HUD map window could not follow the new place", it) }
        }
    }

    /** Laying out a window whose display has gone crashes Android 9 (seen on the emulator, 2026-12-31). */
    private fun displayGone(frame: View): Boolean = frame.display?.isValid == false

    /** Settings changed the cluster window's place or shape: an open one follows at once, as [applyHudRect]. */
    private fun applyClusterWindow() {
        main.post {
            val app = context ?: return@post
            val frame = root ?: return@post
            val manager = window ?: return@post
            if (activeHud || displayGone(frame)) return@post
            val next = layout(app)
            runCatching { manager.updateViewLayout(frame, windowParams(next.x, next.y, next.width, next.height)) }
                .onSuccess {
                    frame.dials = if (dialsOn(app)) dialsWindow(app) else null
                    testPattern?.moveTo(next.x, next.y)
                    // Also when only the shape changed and no layout pass would come.
                    picture?.requestLayout()
                    experimentDetail("window ${next.width}x${next.height} at ${next.x},${next.y}" +
                        (if (frame.dials != null) ", zoom ${dialsZoom(app)} %" else "") + " applied while open")
                }
                .onFailure { Log.w(TAG, "cluster map window could not follow the new place", it) }
        }
    }

    /**
     * A stream asked for this window's mode fills it, stretched to the shape the window has now. One asked for
     * the other mode (the HUD switched on or off during the session) is fitted whole, its shape kept, until the
     * next connection asks for the right one. Between the dials every stream fills the window, cut around the car:
     * the HUD's wide one that the key brought there would be a thin strip if fitted. So does a darkened HUD map,
     * whose window has a shape of its own. What is cut off is cut around the car: the place the stream asked for, or the
     * picture's middle ([TurnlessRoute]). Main thread.
     */
    private fun fitTexture(view: TextureView, width: Int, height: Int) {
        val aspect = (MapMirrors.streamAspect * 1000).toInt()
        val darkened = context?.let { hudLook(it) != HudLook.FULL } == true
        val fit = pictureFit(onHud = activeHud, darkened = darkened, dials = root?.dials != null,
            hudStream = hudStreamWindow != null, dialsStream = clusterStream?.dials == true)
        if (fit == PictureFit.STRETCH) {
            view.setTransform(null)
            return
        }
        if (fit == PictureFit.FILL) {
            val zoom = context?.let { if (activeHud) hudZoom(it) else dialsZoom(it) } ?: 100
            val (carX, carY) = if (carMiddle) 50 to 50 else streamMarker
            val crop = fillCrop(width, height, aspect, 1000, carX, carY, zoom)
            view.setTransform(Matrix().apply {
                setScale(crop.scaleX, crop.scaleY)
                postTranslate(crop.dx, crop.dy)
            })
            softEdges?.fit(max(0f, crop.dx), max(0f, crop.dy))
            return
        }
        val (scaleX, scaleY) = hudFitScale(width, height, aspect, 1000)
        view.setTransform(Matrix().apply { setScale(scaleX, scaleY, width / 2f, height / 2f) })
    }

    /**
     * Settings switched the HUD map on or off during a session: an open map moves between the cluster and the
     * HUD at once, on the stream this session already has. False when that cannot be: no session, or no map
     * stream in it (the map was off at the connection), so the change waits for the next connection. Main thread.
     */
    fun switchHudLive(on: Boolean): Boolean {
        if (!connected || !mapEnabled) return false
        if (movedToCluster && !on) {
            // The map is on the cluster already, where it belongs from now on.
            movedToCluster = false
            hudAutoOpened = false
            hudRouteSeen = false
            return true
        }
        if (activeHud == on) return true
        // A map the route or the session opened belongs to the HUD: turning the HUD off closes it, SRC opens the cluster's.
        val closed = wanted && hudAutoOpened && !on
        val shown = wanted && !closed
        if (wanted) hideRequested()
        activeHud = on
        reopenHudUntil = 0L
        hudRouteSeen = false
        Log.i(TAG, "HUD map mode ${if (on) "on" else "off"} during the session; the map window ${
            when {
                shown -> "moves now"
                closed -> "the route or Always opened closes"
                else -> "opens there next"
            }}, a stream of its shape comes with the next connection")
        experimentDetail("HUD ${if (on) "on" else "off"} during the session" + when {
            shown -> ", map window moved"
            closed -> ", automatic HUD map closed"
            else -> ""
        })
        if (shown) showRequested()
        return true
    }

    /** Opens the window and answers MConfig+; false when it could not be opened. */
    private fun show(): Boolean {
        val app = context ?: return false
        if (root != null) return true
        return runCatching {
            val target = displayWindow(app)
            val displayContext = target.context
            val manager = target.manager
            val frame = MapFrame(displayContext)
            val texture = TextureView(displayContext).apply { surfaceTextureListener = MirrorSurface() }
            frame.addView(texture,
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            if (EmulatorCluster.active()) {
                val place = if (activeHud) hudRect(app).let { it.x to it.y } else layout(app).let { it.x to it.y }
                val title = if (activeHud) "DiPlay HUD map (emulator)" else "DiPlay cluster map (emulator)"
                testPattern = EmulatorCluster.TestPattern(displayContext, place.first, place.second, title).also {
                    it.visibility = if (MapMirrors.streamActive) View.GONE else View.VISIBLE
                    frame.addView(it, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT))
                }
            }
            if (activeHud) {
                val rect = hudRect(app)
                texture.addOnLayoutChangeListener { view, left, top, right, bottom, _, _, _, _ ->
                    fitTexture(view as TextureView, right - left, bottom - top)
                }
                val edges = SoftEdges(displayContext)
                frame.addView(edges,
                    FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                // During a call two lines cover the small map: the name, then the state or time.
                hudCall = HudCallPlate(displayContext, rect.height).also { frame.addView(it,
                    FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)) }
                applyCall()
                addWindow(manager, frame, windowParams(rect.x, rect.y, rect.width, rect.height, touchable = false))
                window = manager
                root = frame
                picture = texture
                softEdges = edges
                showHudLook()
                ownsDim = false
                Log.i(TAG, "HUD map window $rect shown on display $DISPLAY_ID")
                experimentEvent("applied: window ${rect.width}x${rect.height}")
                announceHud()
                return@runCatching
            }
            texture.addOnLayoutChangeListener { view, left, top, right, bottom, _, _, _, _ ->
                fitTexture(view as TextureView, right - left, bottom - top)
            }
            val cardView = ClusterTurnCardView(displayContext).apply { visibility = View.GONE }
            frame.addView(cardView,
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            val layout = layout(app)
            frame.dials = if (dialsOn(app)) dialsWindow(app) else null
            addWindow(manager, frame, windowParams(layout.x, layout.y, layout.width, layout.height))
            window = manager
            root = frame
            picture = texture
            turnCard = cardView
            clusterShownAt = SystemClock.elapsedRealtime()
            applyTurnCard()
            applyCall()
            // A cluster dashboard (mSpeed, Monjaro Dashboard) may already hold map mode to draw on display 2.
            // Then DiPlay only lays its window over it and leaves the mode alone on hide, as MConfig+ does.
            // Right after DiPlay's own switch back the setting may still read map mode: that is not another app's.
            val releasing = movedToCluster && ownSwitchOff &&
                SystemClock.elapsedRealtime() - ownSwitchAt < OWN_SWITCH_GRACE_MILLIS
            ownsDim = releasing || naviMode(app) != EcarxDim.NAVI_MODE_FULL
            if (ownsDim) {
                setHeld(app, true)
                ownSwitchAt = SystemClock.elapsedRealtime()
                ownSwitchOff = false
                EcarxDim.switch(app, true)
            }
            send(ACTION_SHOWN)
            Log.i(TAG, "cluster map window $layout shown on display $DISPLAY_ID; " +
                if (ownsDim) "cluster switched to map mode" else "cluster already in map mode, left as it is")
            experimentEvent("applied: window ${layout.width}x${layout.height}, " +
                if (ownsDim) "cluster switched to map mode" else "cluster was already in map mode")
        }.onFailure {
            Log.w(TAG, "cluster map window failed", it)
            experimentEvent("error: window failed (${ExperimentLog.errorName(it)})")
        }.isSuccess
    }

    /**
     * Under the HUD map's key while the window is the HUD's, else under the dashboard map's. A session latches
     * the mode; between sessions the saved one counts, as the next session will use it.
     */
    private fun experimentEvent(event: String) {
        val app = context ?: return
        val hud = if (connected || root != null) activeHud else hudMode(app)
        ExperimentLog.event(app, if (hud) ExperimentKeys.HUD_MAP else ExperimentKeys.CLUSTER_MAP, event)
    }

    private fun experimentDetail(event: String) {
        context?.let { ExperimentLog.detail(it, ExperimentKeys.CLUSTER_MAP, event) }
    }

    /** Tells MConfig+ the HUD map is open, then lays DiPlay's HUD windows over the one it adds again. */
    private fun announceHud() {
        hudAnnounced = true
        send(ACTION_HUD_SHOWN)
        main.removeCallbacks(raiseHud)
        // Only MConfig+ 48.3 and later add their window again; with an older one a raise only restarts the stream.
        if (context?.let { mconfigReaddsHudWindow(it) } == true) main.postDelayed(raiseHud, HUD_RAISE_DELAY_MILLIS)
        // The map has just opened over the readout, which the driver may have put on it.
        else GeelyHudInfo.raise()
    }

    /** The last window added lies on top, so the map window is added once more; the stream follows its new surface. */
    private val raiseHud = Runnable {
        val frame = root ?: return@Runnable
        val manager = window ?: return@Runnable
        if (!activeHud) return@Runnable
        val params = frame.layoutParams as? WindowManager.LayoutParams ?: return@Runnable
        runCatching { manager.removeViewImmediate(frame) }
        val added = runCatching { manager.addView(frame, params) }
            .onFailure { Log.w(TAG, "HUD map window could not be laid over MConfig+'s; closing it", it) }.isSuccess
        if (!added) {
            // The window is gone: say so, so SRC opens it again and MConfig+ does not wait for a HIDE.
            wanted = false
            hudAutoOpened = false
            control(false)
            close()
        }
        GeelyHudInfo.raise()
    }

    private fun mconfigReaddsHudWindow(context: Context): Boolean = runCatching {
        val name = context.packageManager.getPackageInfo(GeelyHudBroadcasts.MCONFIG_PACKAGE, 0).versionName
        mconfigVersionAtLeast(name, 48, 3)
    }.getOrDefault(false)

    internal fun windowParams(x: Int, y: Int, width: Int, height: Int, touchable: Boolean = true) =
        WindowManager.LayoutParams(width, height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
        }

    /** The context to build a view for display 2 and the window manager to add it with. */
    internal class DisplayWindow(val context: Context, val manager: WindowManager)

    /** Display 2's overlay context and window manager; throws when the display or its manager is missing. */
    internal fun displayWindow(app: Context): DisplayWindow {
        val display = (app.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)
            ?.getDisplay(DISPLAY_ID) ?: error("display $DISPLAY_ID is missing")
        val displayContext = windowContext(app, display)
        val manager = displayContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            ?: error("no window manager on display $DISPLAY_ID")
        return DisplayWindow(displayContext, manager)
    }

    /** A context for an overlay window on [display]; shared by the HUD windows. */
    internal fun windowContext(app: Context, display: Display): Context {
        val displayContext = app.createDisplayContext(display)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            displayContext.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        } else displayContext
    }

    /**
     * [restoreCluster] false: the cluster already left map mode on its own, so it is left as it is. The
     * stock view also stays when another app held map mode before the window opened.
     */
    private fun close(restoreCluster: Boolean = true) {
        val frame = root
        val manager = window
        root = null
        picture = null
        softEdges = null
        window = null
        turnCard = null
        hudCall = null
        testPattern = null
        val owned = ownsDim
        ownsDim = false
        main.removeCallbacks(raiseHud)
        val announced = hudAnnounced
        hudAnnounced = false
        if (frame != null && manager != null) runCatching { manager.removeViewImmediate(frame) }
        // After the window is gone: MConfig+ may add its own HUD window again on END.
        if (announced) send(ACTION_HUD_END)
        if (frame == null || manager == null) return
        context?.let { app ->
            if (restoreCluster && owned) {
                ownSwitchAt = SystemClock.elapsedRealtime()
                ownSwitchOff = true
                EcarxDim.switch(app, false)
            }
            setHeld(app, false)
        }
        Log.i(TAG, "cluster map window closed")
    }

    private fun naviMode(app: Context): Int? =
        runCatching { Settings.Global.getInt(app.contentResolver, NAVI_MODE_SETTING) }.getOrNull()

    private fun applyTurnCard() {
        val view = turnCard ?: return
        view.setLayout(card.x, card.y, card.size)
        view.setOpacity(card.opacity)
        view.setNightMode(card.night)
        view.setGuidance(card.guidance)
    }

    /** Experiment call_card: the call over the cluster map's turn card and over the HUD map, or null. */
    fun setCall(lines: CallCardLines?) {
        main.post {
            if (call == lines) return@post
            call = lines
            applyCall()
        }
    }

    private fun applyCall() {
        turnCard?.setCall(call)
        hudCall?.show(call)
    }

    /** showUI/stopUI go through the session's command worker, never the main thread. */
    private fun control(shown: Boolean) {
        worker.post { runCatching { NavigationOutputs.clusterStreamControl(shown) } }
    }

    /**
     * To every app, as the MConfig+ author's mod does. MConfig+ follows them; mSpeed 0.15 has no receiver for them
     * and goes on drawing under the map.
     */
    private fun send(action: String) {
        val sent = runCatching { context?.sendBroadcast(Intent(action)) }.isSuccess
        experimentDetail("sent $action ok=$sent")
    }

    private class MirrorSurface : TextureView.SurfaceTextureListener {
        private var surface: Surface? = null

        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
            val next = Surface(texture)
            surface = next
            MapMirrors.set(MIRROR_KEY, next)
            if (wanted) control(true)
        }

        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
            MapMirrors.set(MIRROR_KEY, null)
            val old = surface
            surface = null
            main.postDelayed({
                runCatching {
                    old?.release()
                    texture.release()
                }
            }, SURFACE_RELEASE_DELAY_MILLIS)
            return false
        }

        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit

        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
    }
}

private const val RECHECK_MILLIS = 10_000L

/**
 * A yes holds for the process. A no is asked again after a while: at boot display 2 or the ECARX
 * classes may not be up yet, and MConfig+ may be installed later.
 */
internal enum class ClusterMapRequest { NO_SESSION, DISABLED, ALLOWED }

/** Whether a SHOW/TOGGLE (SRC) or the HUD route may open the Geely map window. */
internal fun clusterMapRequest(connected: Boolean, mapEnabled: Boolean): ClusterMapRequest = when {
    !connected -> ClusterMapRequest.NO_SESSION
    !mapEnabled -> ClusterMapRequest.DISABLED
    else -> ClusterMapRequest.ALLOWED
}

internal fun cachedAvailability(known: Boolean?, checkedAt: Long, now: Long): Boolean? = when {
    known == true -> true
    known == false && now - checkedAt < RECHECK_MILLIS -> false
    else -> null
}

/** A rectangle of display 2, in its pixels (1920x1080). */
internal data class HudRect(val x: Int, val y: Int, val width: Int, val height: Int)

private const val DISPLAY_WIDTH = 1920
private const val DISPLAY_HEIGHT = 1080
private const val MIN_SIZE = 16

/** The rectangle kept on display 2 and at least [MIN_SIZE] pixels each way. */
internal fun clampHudRect(x: Int, y: Int, width: Int, height: Int): HudRect {
    val w = width.coerceIn(MIN_SIZE, DISPLAY_WIDTH)
    val h = height.coerceIn(MIN_SIZE, DISPLAY_HEIGHT)
    return HudRect(x.coerceIn(0, DISPLAY_WIDTH - w), y.coerceIn(0, DISPLAY_HEIGHT - h), w, h)
}

/**
 * The stream is [requested] times the HUD window, but never larger than display 2: a stream the hardware
 * decoder cannot take would fail the whole session.
 */
internal fun hudStreamFactor(requested: Int, width: Int, height: Int): Int =
    minOf(requested, DISPLAY_WIDTH / width.coerceAtLeast(1), DISPLAY_HEIGHT / height.coerceAtLeast(1)).coerceAtLeast(1)

/**
 * The scale for a [streamWidth]×[streamHeight] picture in a [width]×[height] view: the whole picture, centered,
 * its shape kept, black at the sides or at top and bottom. 1, 1 when the shapes match.
 */
internal fun hudFitScale(width: Int, height: Int, streamWidth: Int, streamHeight: Int): Pair<Float, Float> {
    if (width <= 0 || height <= 0 || streamWidth <= 0 || streamHeight <= 0) return 1f to 1f
    val view = width.toFloat() / height
    val stream = streamWidth.toFloat() / streamHeight
    return if (stream > view) 1f to view / stream else stream / view to 1f
}

/** MConfig+ names its versions "48.2", "48.3", "49"; its versionCode is always 1. */
internal fun mconfigVersionAtLeast(versionName: String?, major: Int, minor: Int): Boolean {
    val parts = versionName?.trim()?.split('.') ?: return false
    val first = parts.getOrNull(0)?.toIntOrNull() ?: return false
    val second = parts.getOrNull(1)?.takeWhile { it.isDigit() }?.toIntOrNull() ?: 0
    return first > major || (first == major && second >= minor)
}
