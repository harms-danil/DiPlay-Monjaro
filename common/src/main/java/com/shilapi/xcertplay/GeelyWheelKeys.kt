package com.shilapi.xcertplay

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import com.geely.lib.oneosapi.input.IInputListener
import com.geely.lib.oneosapi.input.IInputManager
import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import com.shilapi.xcertplay.network.GeelyHeadUnit
import com.shilapi.xcertplay.setup.GeelyEcarxHeadUnit

/**
 * Geely/Lynk steering-wheel media keys.
 *
 * The head unit maps the wheel's keys to vendor key codes and routes them only through its own input
 * stack - no standard Android KeyEvent is produced - so a media session or accessibility service
 * never sees them. Its input service (`com.geely.inputservice.InputService`) is exported and its
 * `registerListener` has no permission check, so we subscribe to the raw codes there (exactly how
 * the car's own `KeyInputController` does) and forward them to the active CarPlay session.
 *
 * With [AirPlayPersistence.loadCarBluetoothAudio] on, the car's own Bluetooth (AVRCP) control drives
 * the iPhone's music, so forwarding the media keys too would double-fire; only the microphone key is
 * registered then, for the long-press Siri shortcut.
 *
 * The microphone key's long press is answered by the car's HiCar app, which registers for the same
 * code and cannot be intercepted from here; disable HiCar over ADB if Siri should answer instead
 * (see docs/COMPATIBILITY.md).
 *
 * Silently does nothing off a Geely head unit. The service was found on the FX11 ([GeelyHeadUnit]); the
 * Monjaro KX11 ([GeelyEcarxHeadUnit]) is tried too, and the diagnostic report's wheel key lines say
 * whether it has the service, which key codes it registered and which keys arrived (2026-12-08: the
 * Monjaro's wheel skip keys did nothing in CarPlay).
 */
internal object GeelyWheelKeys {
    private const val TAG = "DiPlay-GeelyWheel"
    private const val INPUT_PACKAGE = "com.geely.inputservice"
    private const val INPUT_CLASS = "com.geely.inputservice.InputService"

    private const val RETRY_MILLIS = 3_000L

    private val handler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var bound = false
    private var manager: IInputManager? = null
    private var listener: IInputListener? = null

    /** Binds while a CarPlay session is active; safe to call repeatedly. */
    @Synchronized
    fun start(context: Context) {
        if (!GeelyHeadUnit.detected && !GeelyEcarxHeadUnit.detected(context)) return
        appContext = context.applicationContext
        if (bound) return
        bindLocked()
    }

    /** Unbinds when the CarPlay session ends. */
    @Synchronized
    fun stop() {
        listener?.let { registered ->
            val packageName = appContext?.packageName ?: return@let
            runCatching { manager?.unregisterListener(registered, packageName) }
        }
        listener = null
        manager = null
        handler.removeCallbacksAndMessages(null)
        val context = appContext
        if (bound && context != null) runCatching { context.unbindService(connection) }
        bound = false
    }

    private fun bindLocked() {
        val context = appContext ?: return
        val intent = Intent().setComponent(ComponentName(INPUT_PACKAGE, INPUT_CLASS))
        bound = runCatching { context.bindService(intent, connection, Context.BIND_AUTO_CREATE) }
            .getOrDefault(false)
        Log.i(TAG, "bind geely input service requested=$bound")
        WheelKeyLog.note("geely wheel: input service bind=$bound" +
            if (bound) "" else " inputPackages=${inputPackages(context)}")
        if (!bound) WheelKeyLog.note("geely wheel: ${ECARX_INPUT_PACKAGE} services=${services(context, ECARX_INPUT_PACKAGE)}")
    }

    /**
     * The Monjaro's own input stack (2026-12-11: its volume-knob press never reached DiPlay as a key or a
     * media button). Its services, whether each is exported and the permission it needs, show whether
     * DiPlay can subscribe there the way it does to com.geely.inputservice.
     */
    private const val ECARX_INPUT_PACKAGE = "ecarx.xsf.inputservice"

    internal fun services(context: Context, packageName: String): String = runCatching {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(packageName, android.content.pm.PackageManager.GET_SERVICES)
        info.services.orEmpty().joinToString(",") { service ->
            service.name + "[exported=${service.exported}" + (service.permission?.let { " permission=$it" } ?: "") + "]"
        }.ifEmpty { "none" }
    }.getOrElse { if (it is android.content.pm.PackageManager.NameNotFoundException) "absent" else "unknown" }

    /** What the car has instead when its input service is missing: installed packages named for input or keys. */
    private fun inputPackages(context: Context): String = runCatching {
        @Suppress("DEPRECATION")
        context.packageManager.getInstalledPackages(0).map { it.packageName }
            .filter { name -> listOf("input", "keyevent", "steer", "wheel").any { name.lowercase().contains(it) } }
            .sorted().joinToString(",").ifEmpty { "none" }
    }.getOrDefault("unknown")

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val context = appContext ?: return
            val input = IInputManager.Stub.asInterface(service)
            val registered = object : IInputListener.Stub() {
                override fun onKeyCodeEvent(keyCode: Int, event: Int, softKeyFunction: Int) {}
                override fun onShortClick(keyCode: Int, softKeyFunction: Int) {
                    WheelKeyLog.note("geely wheel: key $keyCode func=$softKeyFunction")
                    forward(keyCode)
                }
                override fun onHoldingPressStarted(keyCode: Int, softKeyFunction: Int) {}
                override fun onHoldingPressStopped(keyCode: Int, softKeyFunction: Int) {}
                override fun onLongPressTriggered(keyCode: Int, softKeyFunction: Int) {
                    Log.i(TAG, "long press key=$keyCode func=$softKeyFunction")
                    // The microphone key's long press: Siri, once the car's HiCar app is disabled.
                    if (keyCode == GeelyWheelKeyCodes.KEY_VOICE_ASSIST) {
                        Log.i(TAG, "Siri requested=${CarPlayMediaKeys.onExternalSiriKey()}")
                    }
                }
                override fun onDoubleClick(keyCode: Int, softKeyFunction: Int) {}
            }
            synchronized(this@GeelyWheelKeys) {
                manager = input
                listener = registered
            }
            runCatching {
                // With CarPlay audio on the car's Bluetooth, the head unit's own AVRCP already drives
                // the iPhone's music, so forwarding play/pause and skip over iAP2 as well would
                // double-fire. Keep only the microphone key (long press -> Siri) then.
                val bluetoothAudio = AirPlayPersistence.loadCarBluetoothAudio(context)
                val codes = GeelyWheelKeyCodes.registeredCodes(bluetoothAudio)
                if (bluetoothAudio) {
                    Log.i(TAG, "car Bluetooth audio on: media keys pass to the head unit, only the Siri key is wired")
                }
                input.registerListener(registered, context.packageName, codes)
                codes
            }
                .onSuccess {
                    Log.i(TAG, "registered for wheel key codes=${it.joinToString()}")
                    WheelKeyLog.note("geely wheel: registered codes=${it.joinToString()}")
                }
                .onFailure {
                    Log.w(TAG, "registerListener failed", it)
                    WheelKeyLog.note("geely wheel: register failed ${it.javaClass.simpleName}: ${it.message?.take(120)}")
                }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            val retry: Boolean
            synchronized(this@GeelyWheelKeys) {
                manager = null
                listener = null
                retry = appContext != null
            }
            if (retry) {
                // The car service is persistent; rebind shortly after an unexpected drop.
                handler.postDelayed({
                    synchronized(this@GeelyWheelKeys) {
                        if (appContext != null && manager == null) {
                            bound = false
                            bindLocked()
                        }
                    }
                }, RETRY_MILLIS)
            }
        }
    }

    private fun forward(keyCode: Int) {
        val index = when (keyCode) {
            GeelyWheelKeyCodes.KEY_PLAY_PAUSE -> CarPlayMediaButton.PLAY_PAUSE
            GeelyWheelKeyCodes.KEY_NEXT -> CarPlayMediaButton.NEXT
            GeelyWheelKeyCodes.KEY_PREVIOUS -> CarPlayMediaButton.PREVIOUS
            else -> return
        }
        CarPlayMediaKeys.onExternalMediaKey(index)
    }
}
