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
import com.shilapi.xcertplay.compat.HiddenApiExemptions
import com.shilapi.xcertplay.hud.CarProfilePriority
import com.shilapi.xcertplay.hud.CarProfilePriority.CarProfile
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * On the Geely/ECARX head unit the car's own Bluetooth music (A2DP sink) stays connected to the iPhone
 * while CarPlay plays. Each time the iPhone starts playing, the car's player, holding no audio focus, sends
 * it a pause over AVRCP (Android 9's A2dpSinkStreamHandler: SRC_PLAY without focus → sendAvrcpPause), and
 * CarPlay music stops about half a second after it started: 13 times of 13 on 2026-12-15 while that link was up,
 * never while it was down.
 *
 * Dropping the link alone (1.6.0–1.6.2) did not last: the head unit brings it back on its own a few seconds
 * later (3–30 s, once 90 s), and each return while music plays pauses it again. So while a CarPlay session is connected the car's music profile
 * for that iPhone is turned off ([CarProfilePriority]), which Android 9 checks on every connection in both
 * directions, and the link is dropped once. After the session the previous value goes back, and the car connects
 * the music link again on its own; a head unit switched off mid-session gets it back at its next boot
 * ([restoreAtBoot]), even when DiPlay is not opened then.
 * Calls (HFP) and the pairing stay. Should the profile not turn off, each return is still dropped, up to
 * [MAX_DROPS_PER_SESSION] times. Wired sessions are covered too, as a bonded iPhone keeps the link over the
 * cable as well.
 *
 * The iPhone is the one chosen in DiPlay; without one, the one the wireless start talked to over Bluetooth;
 * without that, the one the session names in its `disableBluetooth` command (`deviceID`), as wireless CarPlay
 * asks the car to let go of it. Each step goes to the session log ("Car Bluetooth music: …"): until 1.5 it
 * went to logcat only, and no report could tell whether it ran.
 */
internal object GeelyBluetoothMusic {
    private const val TAG = "DiPlay-GeelyBtMusic"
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
    /** Whether the music profile is off for the session's iPhone; main thread. */
    private var profileOff = false
    /** Session count, so a late background write is skipped once its session has ended; main thread. */
    private var generation = 0
    @Volatile private var liveGeneration = -1
    /** Whether the live session also keeps the calls profile off (the music-and-calls mode); main thread writes. */
    @Volatile private var callsLive = false
    private val worker = Executors.newSingleThreadExecutor { task -> Thread(task, "diplay-car-music").apply { isDaemon = true } }
    /** The iPhone the running session named in `disableBluetooth`; set on the main thread, cleared when it ends. */
    @Volatile private var sessionPhone: String? = null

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
            if (liveGeneration < 0) return@post
            // A start that found no iPhone registered nothing: start now with whatever address is known by now.
            if (receiver == null) {
                start()
            } else if (phoneAndSource(app)?.second == SOURCE_REQUEST) {
                note(app, "the iPhone comes from CarPlay's request")
                main.removeCallbacks(drop)
                proxy?.let { protect(it) }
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
        main.post {
            if (CarPlayGlance.snapshot().connected) onConnected(true)
            // Left off by a session the head unit's power cut short.
            if (liveGeneration < 0) restoreAfterSession()
        }
        note(appContext.applicationContext ?: appContext, "watching (Geely head unit)")
    }

    /**
     * At every boot, whether or not DiPlay opens: a session the head unit's power cut short left the music
     * profile off, and without this the car's Bluetooth music would stay off until the next CarPlay session.
     * Attaches only when something is left to put back. With auto-start off nothing keeps the process alive after
     * the receiver returns; should Android end it first, the entry stays and the next session or boot tries again.
     */
    fun restoreAtBoot(context: Context) {
        if (CarProfilePriority.anyPending(context)) attach(context)
    }

    /** Whether a state change of [device] means the car's music link to [phone] is (coming) up. */
    fun linkUp(state: Int, device: String?, phone: String?): Boolean =
        phone != null && device.equals(phone, ignoreCase = true) &&
            (state == BluetoothProfile.STATE_CONNECTED || state == BluetoothProfile.STATE_CONNECTING)

    private fun onConnected(next: Boolean) {
        if (next == connected) return
        connected = next
        val app = context ?: return
        generation += 1
        if (!next) {
            liveGeneration = -1
            callsLive = false
            sessionPhone = null
            release("CarPlay ended")
        } else if (wanted(app)) {
            liveGeneration = generation
            callsLive = callsWanted(app)
            start()
        } else {
            liveGeneration = -1
            note(app, "left alone: Settings has ${AirPlayPersistence.loadCarBluetoothMode(app).name.lowercase()}")
        }
    }

    /** Whether Settings asks for the music profile to be off while CarPlay runs. */
    private fun wanted(app: Context) = AirPlayPersistence.loadCarBluetoothMode(app).let {
        it == CarBluetoothMode.MUSIC_OFF || it == CarBluetoothMode.CALLS_OFF
    }

    /** Whether Settings asks for the calls profile to be off too. */
    private fun callsWanted(app: Context) = AirPlayPersistence.loadCarBluetoothMode(app) == CarBluetoothMode.CALLS_OFF

    /**
     * Settings changed the mode: a running session follows at once. Turned on, the profile goes off as at the
     * session's start; turned off, it goes back now. Any thread; nothing before the first session attached this.
     */
    fun settingChanged() {
        main.post {
            val app = context ?: return@post
            if (!connected) return@post
            val on = wanted(app)
            if (on && liveGeneration >= 0) {
                // Between the two modes that keep the music profile off: only the calls profile follows.
                val calls = callsWanted(app)
                if (calls == callsLive) return@post
                callsLive = calls
                if (calls) {
                    note(app, "calls profile turned off in Settings during CarPlay")
                    phone(app)?.let { phone -> blockCallsInBackground(app, phone, generation) }
                } else {
                    note(app, "calls profile turned back on in Settings during CarPlay")
                    restoreCallsInBackground(app)
                }
                return@post
            }
            if (on == liveGeneration >= 0) return@post
            // A new generation, so the other state's late callbacks and writes are skipped.
            generation += 1
            if (on) {
                note(app, "turned on in Settings during CarPlay")
                liveGeneration = generation
                callsLive = callsWanted(app)
                start()
            } else {
                liveGeneration = -1
                callsLive = false
                release("turned off in Settings during CarPlay; the profiles go back")
            }
        }
    }

    private fun start() {
        val app = context ?: return
        drops = 0
        profileOff = false
        if (unavailable) {
            note(app, "not dropped: this head unit refused it earlier in this process; only the profiles are turned off",
                warn = true)
        }
        val source = phoneAndSource(app)?.second
        if (source == null) {
            note(app, "no iPhone known yet (none chosen in DiPlay, no Bluetooth start, no CarPlay request); left alone")
            return
        }
        val what = if (callsLive) "the music and calls links" else "the link"
        note(app, "dropping $what to the CarPlay iPhone while CarPlay runs (iPhone from: $source)")
        val adapter = BluetoothAdapter.getDefaultAdapter() ?: return
        val stateReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
                if (connected && linkUp(state, device?.address, phone(app))) {
                    val delay = dropDelayMillis(drops)
                    val despite = if (profileOff) " although its music profile is off" else ""
                    if (drops < MAX_DROPS_PER_SESSION) {
                        note(app, "the car brings the link back (state $state)$despite; dropping it in $delay ms")
                    }
                    main.removeCallbacks(drop)
                    main.postDelayed(drop, delay)
                }
            }
        }
        ContextCompat.registerReceiver(app, stateReceiver, IntentFilter(ACTION_STATE), ContextCompat.RECEIVER_EXPORTED)
        receiver = stateReceiver
        val session = generation
        val listener = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, connectedProxy: BluetoothProfile) {
                main.post {
                    // An earlier session's proxy, reconnected after Bluetooth came back, is being closed by its own
                    // restore: never adopt it.
                    if (!connected || generation != session || proxy != null) {
                        if (proxy !== connectedProxy) adapter.closeProfileProxy(profile, connectedProxy)
                        return@post
                    }
                    proxy = connectedProxy
                    protect(connectedProxy)
                }
            }

            override fun onServiceDisconnected(profile: Int) {
                main.post { if (generation == session) proxy = null }
            }
        }
        val asked = try {
            adapter.getProfileProxy(app, listener, CarProfilePriority.PROFILE_A2DP_SINK)
        } catch (error: SecurityException) {
            note(app, "Bluetooth music profile not readable (SecurityException)", warn = true)
            false
        }
        if (!asked) note(app, "no Bluetooth music profile on this head unit")
    }

    /** Stops watching the link and puts the profile back, for the end of a session or of the mode in it. */
    private fun release(reason: String) {
        val app = context
        if (receiver != null && app != null) note(app, "$reason; links dropped: $drops")
        main.removeCallbacks(drop)
        profileOff = false
        receiver?.let { registered -> runCatching { context?.unregisterReceiver(registered) } }
        receiver = null
        val open = proxy
        proxy = null
        if (app == null) {
            open?.let { CarProfilePriority.closeProfile(it) }
            return
        }
        // Queued behind this session's own writes, so nothing turns the profile off after this.
        restoreInBackground(app, open)
    }

    /**
     * Puts back what is left off, on [worker], through [open] (closed afterwards) or a profile opened for it. What
     * Bluetooth that is off kept from going back waits for Bluetooth to come on.
     */
    private fun restoreInBackground(app: Context, open: BluetoothProfile?) = onWorker(app, "music profile restore") {
        // Off at the start counts too: Bluetooth that came on while the profile was awaited missed this restore.
        val offAtStart = BluetoothAdapter.getDefaultAdapter()?.isEnabled != true
        notes(app, CarProfilePriority.restorePending(app, open, CarProfile.MUSIC, ::sessionPhoneNow))
        notes(app, CarProfilePriority.restorePending(app, null, CarProfile.CALLS, ::sessionCallsPhoneNow))
        val offNow = BluetoothAdapter.getDefaultAdapter()?.isEnabled != true
        if (CarProfilePriority.anyPending(app) && (offAtStart || offNow)) {
            main.post { if (liveGeneration < 0) awaitBluetoothOn(app) }
        }
    }

    /** Runs [task] on [worker]; an exception is logged by its class name and does not end the process. */
    private fun onWorker(app: Context, what: String, task: () -> Unit) = worker.execute {
        try {
            task()
        } catch (error: Exception) {
            main.post {
                note(app, "$what failed (${error.javaClass.simpleName}); tried again at the next boot or CarPlay session",
                    warn = true)
            }
        }
    }

    /** The running session's iPhone, read under the lease's lock: a session that started meanwhile keeps it off. */
    private fun sessionPhoneNow(): String? = if (liveGeneration >= 0) context?.let { phone(it) } else null

    /** The same for the calls profile, which only the music-and-calls mode keeps off. */
    private fun sessionCallsPhoneNow(): String? = if (callsLive) sessionPhoneNow() else null

    /**
     * Turns the calls profile off for [phone] while session [session] keeps it off, through a profile opened for
     * it (or ADB), and drops the calls link once; the iPhone then rings in CarPlay only.
     */
    private fun blockCallsInBackground(app: Context, phone: String, session: Int) = onWorker(app, "calls profile change") {
        val calls = CarProfilePriority.openProfile(app, CarProfile.CALLS)
        try {
            notes(app, CarProfilePriority.restore(app, calls, CarProfile.CALLS) { phone })
            val (outcome, lines) = CarProfilePriority.block(app, calls, phone, CarProfile.CALLS) {
                liveGeneration == session && callsLive
            }
            val unrecorded = outcome is CarProfilePriority.Block.AlreadyOff && !outcome.ours
            notes(app, lines.map { it to (outcome is CarProfilePriority.Block.Failed || unrecorded) })
            // Re-checked: a switch to another mode meanwhile must not drop a link it keeps.
            if (calls != null && outcome !is CarProfilePriority.Block.Failed && liveGeneration == session && callsLive) {
                dropCalls(app, calls, phone)
            }
        } finally {
            calls?.let { CarProfilePriority.closeProfile(it, CarProfile.CALLS) }
        }
    }

    /** Puts the calls profile back now, the music profile staying off. */
    private fun restoreCallsInBackground(app: Context) = onWorker(app, "calls profile restore") {
        notes(app, CarProfilePriority.restorePending(app, null, CarProfile.CALLS, ::sessionCallsPhoneNow))
    }

    /**
     * On [worker]: drops the car's calls link to [phone] once, when it is up and carries no call's sound: a call on
     * the cabin speakers keeps it, and the profile being off keeps the car from bringing it back once it drops.
     */
    private fun dropCalls(app: Context, calls: BluetoothProfile, phone: String) {
        val line = try {
            val device = calls.connectedDevices.orEmpty().firstOrNull { it.address.equals(phone, ignoreCase = true) }
            if (device == null) "calls link to the CarPlay iPhone not up now"
            else {
                val audio = callAudioState(calls, device)
                if (audio in 1..2) "calls link kept: a call's sound is in the car now (audio=$audio); it is not brought back once it drops"
                else {
                    val accepted = callsMethod(calls, "disconnect", BluetoothDevice::class.java).invoke(calls, device)
                    "calls link to the CarPlay iPhone dropped accepted=$accepted (audio=${audio ?: "unknown"})"
                }
            }
        } catch (error: Exception) {
            "calls link not dropped (${rootCause(error).javaClass.simpleName}); the car keeps it until it reconnects"
        }
        main.post { note(app, line) }
    }

    /**
     * The car's call sound through BluetoothHeadsetClient's hidden getAudioState: 0 none, 1 coming up, 2 on;
     * null when unknown, which drops the link anyway (CarPlay carries the call's sound).
     */
    private fun callAudioState(calls: BluetoothProfile, device: BluetoothDevice): Int? = runCatching {
        callsMethod(calls, "getAudioState", BluetoothDevice::class.java).invoke(calls, device) as? Int
    }.getOrNull()

    /** A hidden BluetoothHeadsetClient member, retried with an exemption as Android 9 may hide it. */
    private fun callsMethod(calls: BluetoothProfile, name: String, vararg types: Class<*>): java.lang.reflect.Method = try {
        calls.javaClass.getMethod(name, *types)
    } catch (missing: NoSuchMethodException) {
        if (!HiddenApiExemptions.add("Landroid/bluetooth/BluetoothHeadsetClient;->$name")) throw missing
        calls.javaClass.getMethod(name, *types)
    }

    /**
     * Turns the car's music profile off for the session's iPhone (and puts back another iPhone's), then drops the
     * link once. Each Bluetooth or ADB call runs on [worker]; the main thread only drops and logs.
     */
    private fun protect(open: BluetoothProfile) {
        val app = context ?: return
        val phone = phone(app)
        if (phone != null && connected) {
            val session = generation
            onWorker(app, "music profile change") {
                notes(app, CarProfilePriority.restore(app, open, CarProfile.MUSIC) { phone })
                val (outcome, lines) = CarProfilePriority.block(app, open, phone, CarProfile.MUSIC) { liveGeneration == session }
                main.post {
                    val unrecorded = outcome is CarProfilePriority.Block.AlreadyOff && !outcome.ours
                    lines.forEach { note(app, it, warn = outcome is CarProfilePriority.Block.Failed || unrecorded) }
                    if (generation == session && outcome !is CarProfilePriority.Block.Failed) profileOff = true
                }
            }
            // Outside the music-and-calls mode a calls profile left off (head unit switched off mid-session) goes back.
            if (callsLive) blockCallsInBackground(app, phone, session) else restoreCallsInBackground(app)
        }
        dropLink()
    }

    private fun notes(app: Context, lines: List<Pair<String, Boolean>>) {
        if (lines.isEmpty()) return
        main.post { lines.forEach { (line, failed) -> note(app, line, warn = failed) } }
    }

    /**
     * Without a session (DiPlay's start, the head unit's boot): puts back what an earlier session left off. Bluetooth
     * that is not on yet has no profile to write through and connects nothing, so this waits for it.
     */
    private fun restoreAfterSession() {
        val app = context ?: return
        if (!CarProfilePriority.anyPending(app)) return
        val adapter = BluetoothAdapter.getDefaultAdapter() ?: return
        if (!adapter.isEnabled) {
            awaitBluetoothOn(app)
            return
        }
        restoreInBackground(app, null)
    }

    private var bluetoothOnReceiver: BroadcastReceiver? = null // main thread

    private fun awaitBluetoothOn(app: Context) {
        if (bluetoothOnReceiver != null) return
        val waiting = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1) != BluetoothAdapter.STATE_ON) return
                runCatching { app.unregisterReceiver(this) }
                bluetoothOnReceiver = null
                if (liveGeneration < 0) restoreAfterSession()
            }
        }
        bluetoothOnReceiver = waiting
        ContextCompat.registerReceiver(app, waiting, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED)
        // Already on (it came on before the receiver was in place): no broadcast is coming.
        if (BluetoothAdapter.getDefaultAdapter()?.isEnabled == true) {
            runCatching { app.unregisterReceiver(waiting) }
            bluetoothOnReceiver = null
            if (liveGeneration < 0) restoreAfterSession()
        }
    }

    /**
     * For DiPlay's Exit, which ends the process: puts back what DiPlay turned off and waits, at most 12 s. Blocking;
     * call off the main thread, after the session stopped. Returns a short outcome for Exit's summary.
     */
    fun restoreAndWait(context: Context): String {
        val app = context.applicationContext ?: context
        // The process ends next: a session change still queued must not turn the profile off again.
        liveGeneration = -1
        callsLive = false
        val task = worker.submit<String> {
            if (!CarProfilePriority.anyPending(app)) return@submit "untouched"
            val lines = CarProfile.values().flatMap { CarProfilePriority.restorePending(app, null, it) { null } }
            // From here, not through a post to the main thread, which may not run before Exit ends the process.
            lines.forEach { (line, failed) -> note(app, line, warn = failed) }
            if (CarProfilePriority.anyPending(app)) "left off (${lines.lastOrNull()?.first ?: "not restored"})" else "back"
        }
        return runCatching { task.get(12, TimeUnit.SECONDS) }.getOrElse { "not confirmed (${it.javaClass.simpleName})" }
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
