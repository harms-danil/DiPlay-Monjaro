package com.shilapi.xcertplay.hud

import android.view.KeyEvent

/**
 * The steering wheel's call keys during a CarPlay call. Outside a CarPlay call every key is left to the car,
 * so the Bluetooth phone keeps working as before.
 */
object CarPlayCallKeyPolicy {
    enum class Action { PASS, CONSUME, ANSWER, END }

    fun isAnswerKey(keyCode: Int): Boolean = keyCode == KeyEvent.KEYCODE_CALL

    fun isEndKey(keyCode: Int): Boolean = keyCode == KeyEvent.KEYCODE_ENDCALL

    /**
     * A key event while CarPlay runs ([session]) with [call] on the iPhone. The call key answers a ringing
     * call and is kept otherwise (the car's phone app would open over CarPlay); the end-call key ends or
     * declines the call. Both halves of a press are kept, the action runs on release.
     *
     * Wheels without call keys send only next and previous track. While a call rings those keys have
     * nothing to skip, so next answers and previous declines (#272).
     */
    fun onKey(keyCode: Int, down: Boolean, call: CarPlayCallCard?, session: Boolean): Action {
        if (!session || call == null) return Action.PASS
        val ringing = call.phase == CarPlayCallCard.Phase.RINGING
        return when {
            isAnswerKey(keyCode) -> when {
                down -> Action.CONSUME
                ringing -> Action.ANSWER
                else -> Action.CONSUME
            }
            isEndKey(keyCode) -> if (down) Action.CONSUME else Action.END
            ringing && keyCode == KeyEvent.KEYCODE_MEDIA_NEXT -> if (down) Action.CONSUME else Action.ANSWER
            ringing && keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS -> if (down) Action.CONSUME else Action.END
            else -> Action.PASS
        }
    }

    /** A press on the Monjaro's wheel that comes as the car's own signal or a media key, not as a call key. */
    enum class WheelPress { ROLLER, ROLLER_LONG, NEXT, PREVIOUS }

    /**
     * A whole wheel press while CarPlay runs ([session]) with [call] on the iPhone. While the call rings, the
     * roller or next answers, a long roller press or previous declines. In a call only a long roller press ends
     * it, so a stray press hangs up on nobody; the others do nothing. PASS leaves the press to the music.
     */
    fun onWheelPress(press: WheelPress, call: CarPlayCallCard?, session: Boolean): Action {
        if (!session || call == null) return Action.PASS
        val ringing = call.phase == CarPlayCallCard.Phase.RINGING
        return when (press) {
            WheelPress.ROLLER_LONG -> Action.END
            WheelPress.ROLLER, WheelPress.NEXT -> if (ringing) Action.ANSWER else Action.CONSUME
            WheelPress.PREVIOUS -> if (ringing) Action.END else Action.CONSUME
        }
    }
}
