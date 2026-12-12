package com.shilapi.xcertplay

/**
 * The Geely/Lynk steering-wheel key codes DiPlay subscribes to: the media keys and the microphone key.
 */
internal object GeelyWheelKeyCodes {
    // KeyCode.KEYCODE_R_MEDIA_* in the head unit's com.geely.lib.oneosapi.input.
    const val KEY_PLAY_PAUSE = 200085
    const val KEY_NEXT = 200087
    const val KEY_PREVIOUS = 200088
    // KEYCODE_R_VOICE_ASSIST: the steering-wheel microphone key (long press used to open HiCar).
    const val KEY_VOICE_ASSIST = 200231

    val ALL = intArrayOf(KEY_PLAY_PAUSE, KEY_NEXT, KEY_PREVIOUS, KEY_VOICE_ASSIST)
}
