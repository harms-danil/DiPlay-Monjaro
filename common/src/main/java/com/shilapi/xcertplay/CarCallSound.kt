package com.shilapi.xcertplay

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.shilapi.xcertplay.compat.HiddenApiExemptions
import com.shilapi.xcertplay.hud.CarPlayCallCard
import com.shilapi.xcertplay.hud.CarProfilePriority
import com.shilapi.xcertplay.hud.CarProfilePriority.CarProfile
import com.shilapi.xcertplay.hud.NavigationOutputs
import com.shilapi.xcertplay.network.GeelyHeadUnit
import com.shilapi.xcertplay.orchestration.CarPlayController
import com.shilapi.xcertplay.setup.GeelyEcarxHeadUnit
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.Executors

/**
 * Leaves a call's sound to CarPlay while the iPhone stays connected to the car ([CarBluetoothMode.CALLS_IN_CARPLAY]).
 *
 * The car's phone opens its voice channel within 2 s of nearly every call, and CarPlay music often stutters for up to
 * ten minutes after such a call (2026-12-17..23). Dropping the whole hands-free link is not an option: other
 * apps in the car choose a profile by the connected phone. So only the voice channel is closed, with the hands-free
 * client's own disconnectAudio (hidden, BLUETOOTH_ADMIN). Where the iPhone then plays the call is its decision:
 * should CarPlay stay silent in a connected call, the channel is opened again and that call stays in the car.
 */
internal object CarCallSound {
    private const val TAG = "DiPlay-CallSound"
    private const val CHECK_MILLIS = 1_000L

    /**
     * The rules, without Bluetooth; main thread. [drop] closes the car's voice channel, unless the check it is given
     * says by then that the call stays in the car; [giveBack] opens it. [carPlaySounds] is any sound but music,
     * [carPlayTalks] a call's own.
     */
    internal class Mover(
        private val enabled: () -> Boolean,
        private val call: () -> CarPlayCallCard?,
        private val sessionAlive: () -> Boolean,
        private val carPlaySounds: () -> Boolean,
        private val carPlayTalks: () -> Boolean,
        private val drop: (stays: () -> Boolean) -> Unit,
        private val giveBack: () -> Unit,
        private val note: (String) -> Unit,
    ) {
        private var inCar = false
        /** This opening of the channel was already answered with a drop: a slow close is not a new opening. */
        private var dropped = false
        private var drops = 0
        /** The call stays in the car; read on the worker too. */
        @Volatile private var left = false
        /** CarPlay is gone: a drop still waiting for Bluetooth would leave the driver without the call. */
        @Volatile private var ended = false
        /** How often the channel was asked to open again, until it opens. */
        private var returns = 0
        private var silent = 0
        /** Seconds CarPlay played the conversation since the last drop: silence after that is the driver's choice. */
        private var heard = 0
        private var withoutCall = 0
        private var talking = false

        /** The car's voice channel opened or closed. Returns whether [check] is to run each second from now. */
        fun onVoice(on: Boolean): Boolean {
            inCar = on
            if (on) {
                dropped = false
                returns = 0
                withoutCall = 0
                move()
            }
            return on || drops > 0
        }

        /** Once a second during a call; false when nothing is left to watch. */
        fun check(): Boolean {
            val current = call()
            if (current != null) ended = false
            if (current == null) {
                // A lost connection forgets the call long before the session is stopped.
                if (!sessionAlive()) sessionEnded()
                drops = 0
                left = false
                returns = 0
                silent = 0
                heard = 0
                talking = false
                // The iPhone's word about a new call may come after the sound.
                return inCar && ++withoutCall < CALL_WAIT_CHECKS
            }
            talking = current.phase == CarPlayCallCard.Phase.ACTIVE
            when {
                left -> askAgain()
                inCar -> move()
                drops == 0 || !talking || !enabled() -> silent = 0
                carPlaySounds() -> {
                    silent = 0
                    if (carPlayTalks()) heard += 1
                }
                ++silent >= SILENT_CHECKS && heard < HEARD_CHECKS -> {
                    note("CarPlay does not play this call; its sound goes back to the car")
                    back()
                }
            }
            return true
        }

        /** CarPlay ended: a conversation it was playing goes on in the car, not in the iPhone's earpiece. */
        fun sessionEnded() {
            ended = true
            // CarPlay's sound may stop a moment before the session does.
            val movedByDriver = heard >= HEARD_CHECKS && silent >= SILENT_CHECKS
            if (!talking || drops == 0 || left || inCar || movedByDriver) return
            note("CarPlay ended during a call; its sound goes back to the car")
            back()
        }

        private fun back() {
            left = true
            returns = 1
            silent = 0
            giveBack()
        }

        /** The channel was asked to open and did not: the driver hears nothing, so ask again. */
        private fun askAgain() {
            if (returns == 0 || inCar) return
            if (carPlaySounds()) {
                returns = 0
                return
            }
            if (++silent < SILENT_CHECKS) return
            silent = 0
            if (returns >= MAX_RETURNS) {
                returns = 0
                note("the car did not take the call's sound back")
                return
            }
            returns += 1
            giveBack()
        }

        private fun move() {
            // Without a CarPlay call the sound is not CarPlay's to take: another app's call, or the car's assistant.
            if (left || dropped || !enabled() || call() == null) return
            silent = 0
            heard = 0
            if (drops >= MAX_DROPS) {
                left = true
                note("the car took the call's sound back $MAX_DROPS times; left there for this call")
                return
            }
            drops += 1
            dropped = true
            ended = false
            drop { left || ended }
        }
    }

    /** An ordinary incoming call takes three: the ring and twice after the answer (2026-12-23 20:28). */
    internal const val MAX_DROPS = 6
    internal const val MAX_RETURNS = 3
    internal const val SILENT_CHECKS = 3
    internal const val HEARD_CHECKS = 2
    internal const val CALL_WAIT_CHECKS = 3

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val worker = Executors.newSingleThreadExecutor { task -> Thread(task, "diplay-call-sound").apply { isDaemon = true } }
    // Both on the main thread.
    private var mover: Mover? = null
    private var session: CarPlayController? = null
    private val check = object : Runnable {
        override fun run() {
            if (mover?.check() == true) main.postDelayed(this, CHECK_MILLIS)
        }
    }

    /** Whether Settings leaves a call's sound to CarPlay on this head unit. */
    fun enabled(context: Context): Boolean =
        AirPlayPersistence.loadCarBluetoothMode(context) == CarBluetoothMode.CALLS_IN_CARPLAY &&
            (GeelyHeadUnit.detected || GeelyEcarxHeadUnit.detected(context))

    /** The car's voice channel to [device] opened or closed during a CarPlay session. Main thread. */
    fun onVoice(context: Context, controller: CarPlayController, device: String?, on: Boolean) {
        val app = context.applicationContext ?: context
        val phone = GeelyBluetoothMusic.sessionIphone(app)
        session = controller
        if (phone == null && on && enabled(app)) note(app, "the CarPlay iPhone is not known; the call's sound stays in the car")
        // Another phone's call stays where it is.
        if (phone == null || !phone.equals(device, ignoreCase = true)) return
        val current = mover ?: Mover(
            enabled = { enabled(app) },
            call = { NavigationOutputs.carPlayCall() },
            sessionAlive = { session?.activeAirPlaySessionToken() != null },
            carPlaySounds = { CarPlayBackgroundSession.snapshot()?.sink?.speaks() == true },
            carPlayTalks = { CarPlayBackgroundSession.snapshot()?.sink?.playsCall() == true },
            drop = { stays -> onLink(app, phone, "disconnectAudio", "closed; the call is left to CarPlay", stays) },
            giveBack = { onLink(app, phone, "connectAudio", "opened again") },
            note = { note(app, it) },
        ).also { mover = it }
        val watch = current.onVoice(on)
        main.removeCallbacks(check)
        if (watch) main.postDelayed(check, CHECK_MILLIS)
    }

    /** The session ended. */
    fun stop() {
        main.post {
            main.removeCallbacks(check)
            mover?.sessionEnded()
            mover = null
            session = null
        }
    }

    // Not through the controller: a stopping session's own lines no longer reach the session log.
    private fun note(app: Context, text: String) {
        Log.i(TAG, text)
        SessionLogLines.append(app, "Car call sound: $text")
    }

    private fun onLink(app: Context, phone: String, method: String, done: String, skip: () -> Boolean = { false }) =
        worker.execute {
            val line = try {
                val calls = CarProfilePriority.openProfile(app, CarProfile.CALLS)
                // Opening the profile takes up to seconds; the call may stay in the car by now.
                if (calls == null) "voice channel not changed: no calls profile"
                else try {
                    val device = calls.connectedDevices.orEmpty().firstOrNull { it.address.equals(phone, ignoreCase = true) }
                    if (skip()) "voice channel not closed: the call stays in the car now"
                    else if (device == null) "voice channel not changed: the iPhone is not connected"
                    else "voice channel $done accepted=${member(calls, method).invoke(calls, device)}"
                } finally {
                    CarProfilePriority.closeProfile(calls, CarProfile.CALLS)
                }
            } catch (error: Exception) {
                val cause = if (error is InvocationTargetException) error.targetException ?: error else error
                "voice channel not changed: $method ${cause.javaClass.simpleName}"
            }
            note(app, line)
        }

    /** A hidden BluetoothHeadsetClient member, retried with an exemption as Android 9 may hide it. */
    private fun member(calls: BluetoothProfile, name: String): java.lang.reflect.Method = try {
        calls.javaClass.getMethod(name, BluetoothDevice::class.java)
    } catch (missing: NoSuchMethodException) {
        if (!HiddenApiExemptions.add("Landroid/bluetooth/BluetoothHeadsetClient;->$name")) throw missing
        calls.javaClass.getMethod(name, BluetoothDevice::class.java)
    }
}
