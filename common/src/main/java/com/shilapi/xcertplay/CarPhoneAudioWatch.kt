package com.shilapi.xcertplay

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.core.content.IntentCompat
import com.shilapi.xcertplay.media.CarPhoneCallGate
import com.shilapi.xcertplay.orchestration.CarPlayController

/**
 * Follows the head unit's own Bluetooth hands-free link to the iPhone while a CarPlay session runs.
 *
 * On the Monjaro (2026-12-11) a CarPlay call played from DiPlay and from the car at once. The car is the
 * iPhone's hands-free unit (Bluetooth HFP client) besides CarPlay. The report showed its voice channel
 * open exactly while CarPlay rang (in-band ringtone on both), and for a whole call that CarPlay carried no
 * call audio for. With "Calls only through the car's phone" on, CarPlay's ringtone and call audio play as
 * silence while that voice channel is open ([CarPhoneCallGate]); the events are logged either way.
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
            val voice = intent.action == AUDIO_STATE_CHANGED
            controller?.note("car phone (HFP) ${if (voice) "voice channel" else "link"}: " +
                "${stateName(previous)} -> ${stateName(state)}")
            // Silence only while the car's phone has an open voice channel; when the link itself drops
            // (Bluetooth off, iPhone gone), CarPlay plays the call again even if no voice event follows.
            if (voice || state != BluetoothProfile.STATE_CONNECTED) {
                voiceOn = voice && state == BluetoothProfile.STATE_CONNECTED
                updateGate(AirPlayPersistence.loadCarPhoneCallsOnly(context))
                val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                controller?.let { CarCallSound.onVoice(context, it, device?.address, voiceOn) }
            }
        }
    }

    @Volatile private var voiceOn = false

    /** BluetoothProfile.HEADSET_CLIENT, hidden from the public SDK: the car as a phone's hands-free. */
    private const val HEADSET_CLIENT = 16

    /** Whether the car's phone is connected to any phone now; true when Android does not say. */
    fun linkConnected(): Boolean = runCatching {
        BluetoothAdapter.getDefaultAdapter()?.getProfileConnectionState(HEADSET_CLIENT) == BluetoothProfile.STATE_CONNECTED
    }.getOrDefault(true)

    /** The switch changed in Settings: apply it to a call in progress too. */
    fun settingChanged(enabled: Boolean) = updateGate(enabled)

    private fun updateGate(enabled: Boolean) {
        val silence = enabled && voiceOn
        if (CarPhoneCallGate.silenceCarPlayCall == silence) return
        CarPhoneCallGate.silenceCarPlayCall = silence
        controller?.note("car phone (HFP): CarPlay call sound ${if (silence) "silenced" else "restored"}")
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
        voiceOn = false
        CarPhoneCallGate.silenceCarPlayCall = false
        CarCallSound.stop()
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
