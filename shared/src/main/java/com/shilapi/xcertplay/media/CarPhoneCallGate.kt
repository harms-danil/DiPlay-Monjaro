package com.shilapi.xcertplay.media

/**
 * "Calls only through the car's phone": while the head unit's own Bluetooth hands-free link to the iPhone
 * has its voice channel open, DiPlay plays CarPlay's ringtone and call audio as silence, so the call is
 * heard once, from the car's phone (Monjaro, 2026-12-11: the ringtone came from both at once). The
 * microphone and everything else in CarPlay stay as they are. Set from the head unit's Bluetooth events.
 */
object CarPhoneCallGate {
    private val CALL_AUDIO_TYPES = setOf("alert", "telephony")

    @Volatile
    var silenceCarPlayCall: Boolean = false

    /** Whether a CarPlay stream of [audioType] plays as silence right now. */
    fun silences(audioType: String): Boolean = silenceCarPlayCall && audioType in CALL_AUDIO_TYPES
}
