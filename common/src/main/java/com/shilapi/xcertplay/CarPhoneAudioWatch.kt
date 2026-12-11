package com.shilapi.xcertplay

import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import com.shilapi.xcertplay.orchestration.CarPlayController

/**
 * Logs the head unit's own Bluetooth hands-free link to the iPhone while a CarPlay session runs.
 *
 * On the Monjaro (2026-12-11) a CarPlay call played from DiPlay and from the car at once. The car is the
 * iPhone's hands-free unit (Bluetooth HFP client) besides CarPlay; when that link opens its voice channel
 * during a call, both paths carry the call. The log shows whether and when it does, so a fix can be
 * chosen from evidence.
 */
internal object CarPhoneAudioWatch {
    /** BluetoothHeadsetClient's broadcasts, hidden from the public SDK. */
    private const val CONNECTION_STATE_CHANGED = "android.bluetooth.headsetclient.profile.action.CONNECTION_STATE_CHANGED"
    private const val AUDIO_STATE_CHANGED = "android.bluetooth.headsetclient.profile.action.AUDIO_STATE_CHANGED"

    private var appContext: Context? = null
    private var controller: CarPlayController? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
            val previous = intent.getIntExtra(BluetoothProfile.EXTRA_PREVIOUS_STATE, -1)
            val what = if (intent.action == AUDIO_STATE_CHANGED) "voice channel" else "link"
            controller?.note("car phone (HFP) $what: ${stateName(previous)} -> ${stateName(state)}")
        }
    }

    @Synchronized
    fun start(context: Context, next: CarPlayController) {
        controller = next
        if (appContext != null) return
        val app = context.applicationContext ?: context
        runCatching {
            val filter = IntentFilter().apply {
                addAction(CONNECTION_STATE_CHANGED)
                addAction(AUDIO_STATE_CHANGED)
            }
            // The Bluetooth stack sends these from its own process.
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            else app.registerReceiver(receiver, filter)
            appContext = app
        }.onFailure { next.note("car phone (HFP) watch unavailable: ${it.javaClass.simpleName}") }
    }

    @Synchronized
    fun stop() {
        controller = null
        appContext?.let { runCatching { it.unregisterReceiver(receiver) } }
        appContext = null
    }

    internal fun stateName(state: Int): String = when (state) {
        BluetoothProfile.STATE_DISCONNECTED -> "off"
        BluetoothProfile.STATE_CONNECTING -> "opening"
        BluetoothProfile.STATE_CONNECTED -> "on"
        BluetoothProfile.STATE_DISCONNECTING -> "closing"
        else -> "unknown($state)"
    }
}
