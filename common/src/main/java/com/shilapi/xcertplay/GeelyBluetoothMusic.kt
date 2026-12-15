package com.shilapi.xcertplay

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.shilapi.xcertplay.glance.CarPlayGlance
import java.lang.reflect.InvocationTargetException

/**
 * On the Geely/ECARX head unit the car's own Bluetooth music (A2DP sink) stays connected to the iPhone
 * while CarPlay plays. Each time the iPhone starts playing, the car's player, holding no audio focus, sends
 * it a pause over AVRCP (Android 9's A2dpSinkStreamHandler: SRC_PLAY without focus → sendAvrcpPause), and
 * CarPlay music stops about half a second after it started: 13 times of 13 on 2026-12-15 while that link was up,
 * never while it was down. While a CarPlay session is connected this drops the car's Bluetooth music link to
 * the iPhone, and again each time the car brings it back. Calls (HFP) and the pairing stay. Nothing brings the
 * link back after the session: the car or the iPhone connects it again on its own, at the latest when
 * Bluetooth reconnects. Wired sessions are covered too, as a bonded iPhone keeps the link over the cable as well.
 *
 * The iPhone is the one chosen in DiPlay; without one, the one the wireless start talked to over Bluetooth;
 * without that, the one the session names in its `disableBluetooth` command (`deviceID`), as wireless CarPlay
 * asks the car to let go of it. Each step goes to the session log ("Car Bluetooth music: …"): until 1.5 it
 * went to logcat only, and no report could tell whether it ran.
 */
internal object GeelyBluetoothMusic {
    private const val TAG = "DiPlay-GeelyBtMusic"
    /** BluetoothProfile.A2DP_SINK, hidden from the public SDK. */
    private const val PROFILE_A2DP_SINK = 11
    /** BluetoothA2dpSink.ACTION_CONNECTION_STATE_CHANGED, hidden from the public SDK. */
    private const val ACTION_STATE = "android.bluetooth.a2dp-sink.profile.action.CONNECTION_STATE_CHANGED"
    /** The car may report the link several times in a row; one try per burst. */
    private const val DEBOUNCE_MILLIS = 500L
    /**
     * A car that brings the link back at once would otherwise be fought for the whole drive, each
     * reconnect possibly sending its own AVRCP pause and loading the Bluetooth stack HFP shares.
     */
    internal const val MAX_DROPS_PER_SESSION = 3
    private const val SOURCE_CHOSEN = "chosen in DiPlay"
    private const val SOURCE_BLUETOOTH_START = "CarPlay's Bluetooth start"
    private const val SOURCE_REQUEST = "CarPlay's request"

    private val main by lazy { Handler(Looper.getMainLooper()) }
    @Volatile private var context: Context? = null
    private var connected = false // main thread
    private var proxy: BluetoothProfile? = null // main thread
    private var receiver: BroadcastReceiver? = null // main thread
    private var unavailable = false // main thread: the platform has no disconnect(); not asked again in this process
    private var drops = 0 // main thread: links dropped in this session
    private val drop = Runnable { dropLink() }
    /** The iPhone the running session named in `disableBluetooth`; main thread, cleared when it ends. */
    private var sessionPhone: String? = null

    /** The iPhone whose music link is dropped and where its address came from, or null. */
    private fun phoneAndSource(app: Context): Pair<String, String>? =
        DiPlayPreferences.phoneAddress(app)?.let { it to SOURCE_CHOSEN }
            ?: CarPlayBackgroundSession.snapshot()?.controller?.wirelessIphoneAddress?.let { it to SOURCE_BLUETOOTH_START }
            ?: sessionPhone?.let { it to SOURCE_REQUEST }

    private fun phone(app: Context): String? = phoneAndSource(app)?.first

    private val macPattern = Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}")

    /**
     * A Bluetooth address from the session, upper case, or null when [raw] is not one. The command's plist may
     * carry it as text, as a number or as six bytes.
     */
    internal fun sessionAddress(raw: Any?): String? {
        val text = when (raw) {
            is String -> raw.trim().uppercase(java.util.Locale.US)
            is Number -> raw.toLong().takeIf { it in 1L..0xFFFF_FFFF_FFFFL }?.let { value ->
                (5 downTo 0).joinToString(":") { "%02X".format(java.util.Locale.US, (value shr (it * 8)) and 0xFF) }
            }
            is ByteArray -> raw.takeIf { it.size == 6 }?.joinToString(":") { "%02X".format(java.util.Locale.US, it) }
            else -> null
        }
        return text?.takeIf { macPattern.matches(it) && it != "00:00:00:00:00:00" }
    }

    /** What the session sent as `deviceID`, without the value: for the log when it is not an address. */
    internal fun describeRaw(raw: Any?): String = when (raw) {
        null -> "none"
        is String -> "text of ${raw.length} characters"
        is ByteArray -> "${raw.size} bytes"
        else -> raw.javaClass.simpleName
    }

    /**
     * The session named its iPhone ([raw] is the `deviceID` of `disableBluetooth`). Without a chosen iPhone or one
     * from the Bluetooth start the car's music link to it is dropped from now on. Any thread.
     */
    fun sessionNamedPhone(raw: Any?) {
        val address = sessionAddress(raw)
        main.post {
            val app = context ?: return@post
            if (address == null) {
                note(app, "CarPlay's request names no usable iPhone address (${describeRaw(raw)})")
                return@post
            }
            if (sessionPhone == address) return@post
            sessionPhone = address
            if (!connected) return@post
            // A start that found no iPhone registered nothing: start now with whatever address is known by now.
            if (receiver == null) {
                start()
            } else if (phoneAndSource(app)?.second == SOURCE_REQUEST) {
                note(app, "the iPhone comes from CarPlay's request")
                main.removeCallbacks(drop)
                main.post(drop)
            }
        }
    }

    /** One line to the session log and the detailed log, without any address. */
    private fun note(app: Context, line: String, warn: Boolean = false) {
        if (warn) Log.w(TAG, line) else Log.i(TAG, line)
        SessionLogLines.append(app, "Car Bluetooth music: $line")
    }

    @Synchronized
    fun attach(appContext: Context) {
        if (context != null) return
        context = appContext.applicationContext
        CarPlayGlance.addConnectionListener { next -> main.post { onConnected(next) } }
        main.post { if (CarPlayGlance.snapshot().connected) onConnected(true) }
        note(appContext.applicationContext ?: appContext, "watching (Geely head unit)")
    }

    /** Whether a state change of [device] means the car's music link to [phone] is (coming) up. */
    fun linkUp(state: Int, device: String?, phone: String?): Boolean =
        phone != null && device.equals(phone, ignoreCase = true) &&
            (state == BluetoothProfile.STATE_CONNECTED || state == BluetoothProfile.STATE_CONNECTING)

    private fun onConnected(next: Boolean) {
        if (next == connected) return
        connected = next
        if (next) start() else stop()
    }

    private fun start() {
        val app = context ?: return
        drops = 0
        if (unavailable) {
            note(app, "not dropped: this head unit refused it earlier in this process; CarPlay music may pause", warn = true)
            return
        }
        val source = phoneAndSource(app)?.second
        if (source == null) {
            note(app, "no iPhone known yet (none chosen in DiPlay, no Bluetooth start, no CarPlay request); left alone")
            return
        }
        note(app, "dropping the link to the CarPlay iPhone while CarPlay runs (iPhone from: $source)")
        val adapter = BluetoothAdapter.getDefaultAdapter() ?: return
        val stateReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
                if (connected && linkUp(state, device?.address, phone(app))) {
                    val delay = dropDelayMillis(drops)
                    if (drops < MAX_DROPS_PER_SESSION) note(app, "the car brings the link back (state $state); dropping it in $delay ms")
                    main.removeCallbacks(drop)
                    main.postDelayed(drop, delay)
                }
            }
        }
        ContextCompat.registerReceiver(app, stateReceiver, IntentFilter(ACTION_STATE), ContextCompat.RECEIVER_EXPORTED)
        receiver = stateReceiver
        val listener = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, connectedProxy: BluetoothProfile) {
                main.post {
                    if (!connected || proxy != null) {
                        if (proxy !== connectedProxy) adapter.closeProfileProxy(profile, connectedProxy)
                        return@post
                    }
                    proxy = connectedProxy
                    dropLink()
                }
            }

            override fun onServiceDisconnected(profile: Int) {
                main.post { proxy = null }
            }
        }
        val asked = try {
            adapter.getProfileProxy(app, listener, PROFILE_A2DP_SINK)
        } catch (error: SecurityException) {
            note(app, "Bluetooth music profile not readable (SecurityException)", warn = true)
            false
        }
        if (!asked) note(app, "no Bluetooth music profile on this head unit")
    }

    private fun stop() {
        val app = context
        if (receiver != null && app != null) note(app, "CarPlay ended; links dropped in this session: $drops")
        main.removeCallbacks(drop)
        sessionPhone = null
        receiver?.let { registered -> runCatching { context?.unregisterReceiver(registered) } }
        receiver = null
        proxy?.let { open -> runCatching { BluetoothAdapter.getDefaultAdapter()?.closeProfileProxy(PROFILE_A2DP_SINK, open) } }
        proxy = null
    }

    /** Drops the car's music link to the chosen iPhone if it is up; nothing else is touched. */
    private fun dropLink() {
        val app = context ?: return
        val open = proxy ?: return
        if (!connected || unavailable) return
        val phone = phone(app) ?: return
        try {
            val device = open.connectedDevices.orEmpty().firstOrNull { it.address.equals(phone, ignoreCase = true) }
            if (device == null) {
                if (drops == 0) note(app, "not connected to the CarPlay iPhone now")
                return
            }
            if (drops >= MAX_DROPS_PER_SESSION) {
                if (drops == MAX_DROPS_PER_SESSION) {
                    drops += 1
                    note(app, "the car brought it back $MAX_DROPS_PER_SESSION times; left alone for this session;" +
                        " CarPlay music may pause", warn = true)
                }
                return
            }
            drops += 1
            val accepted = open.javaClass.getMethod("disconnect", BluetoothDevice::class.java).invoke(open, device)
            note(app, "link to the CarPlay iPhone dropped accepted=$accepted drop=$drops")
        } catch (error: NoSuchMethodException) {
            unavailable = true
            note(app, "cannot be dropped on this head unit (no disconnect); CarPlay music may pause", warn = true)
        } catch (error: Exception) {
            if (refused(error)) {
                // Missing BLUETOOTH_ADMIN or similar: it will be refused every time in this process.
                unavailable = true
                note(app, "drop not allowed for DiPlay (${rootCause(error).javaClass.simpleName}); CarPlay music may pause",
                    warn = true)
            } else {
                // A Bluetooth service restart: tried again when the car brings the link back.
                note(app, "drop failed this time (${rootCause(error).javaClass.simpleName}); tried again when the car" +
                    " brings the link back", warn = true)
            }
        }
    }

    /** Each further drop in a session waits longer, so a car that fights back is not hammered. */
    internal fun dropDelayMillis(dropsSoFar: Int): Long = DEBOUNCE_MILLIS shl dropsSoFar.coerceIn(0, 4)

    /** Whether a failed disconnect() was a permission refusal, which no retry can change. */
    internal fun refused(error: Throwable): Boolean = rootCause(error) is SecurityException

    private fun rootCause(error: Throwable): Throwable =
        if (error is InvocationTargetException) error.targetException ?: error else error
}
