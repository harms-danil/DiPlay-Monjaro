package com.shilapi.xcertplay

import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import com.shilapi.xcertplay.hud.NavigationOutputs
import com.shilapi.xcertplay.hud.CarOutputSettings
import com.shilapi.xcertplay.hud.CarPlayCallKeyPolicy
import com.shilapi.xcertplay.network.GeelyHeadUnit
import com.shilapi.xcertplay.orchestration.CarPlayController
import com.shilapi.xcertplay.setup.GeelyEcarxHeadUnit

/**
 * The steering wheel's call keys during a CarPlay call (see [CarPlayCallKeyPolicy]): the call key answers,
 * the end-call key ends or declines the call. The keys come as key events, to the wheel key service or to
 * the CarPlay screen; the Monjaro's come as its own signals ([GeelyCarKeys]) and as media keys to DiPlay's media
 * session ([onWheelMediaKey]).
 */
internal object CarPlayCallKeys {
    private const val TAG = "DiPlay-CallKeys"
    /** One press can come twice, as the car's signal and as its media key: the same action is sent once. */
    private const val SAME_PRESS_MILLIS = 1_500L

    private var lastAction: CarPlayCallKeyPolicy.Action? = null
    private var lastSession: Any? = null
    private var lastAtMillis = 0L
    /** The last wheel press that belonged to a call. */
    private var lastPress: CarPlayCallKeyPolicy.WheelPress? = null
    private var lastPressSession: Any? = null
    private var lastPressAtMillis = 0L

    /**
     * On with its switch, and always while the car's phone is off for this iPhone (Geely only): nothing else can
     * answer from the wheel then.
     */
    private fun enabled(context: Context): Boolean = CarOutputSettings.carPlayCallControls(context) ||
        AirPlayPersistence.loadCarBluetoothMode(context) == CarBluetoothMode.CALLS_OFF &&
        (GeelyHeadUnit.detected || GeelyEcarxHeadUnit.detected(context))

    /** Returns true when the key belongs to a CarPlay call and must not reach the car. */
    fun onKey(context: Context, keyCode: Int, down: Boolean, controller: CarPlayController? = currentController()): Boolean {
        if (!enabled(context)) return false
        // The roller's long press reaches the screen as a play/pause key.
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && GeelyCarKeys.longRollerIsPlayPause) {
            return if (down) NavigationOutputs.carPlayCall() != null && controller.hasSession()
            else onWheelMediaKey(context, keyCode, controller)
        }
        val call = NavigationOutputs.carPlayCall()
        val session = controller.hasSession()
        val action = CarPlayCallKeyPolicy.onKey(keyCode, down, call, session)
        val half = if (down) "down" else "up"
        when (action) {
            CarPlayCallKeyPolicy.Action.PASS -> {
                // Only the keys this feature could take: a call key, or any key while the iPhone has a call.
                if (call != null || CarPlayCallKeyPolicy.isAnswerKey(keyCode) || CarPlayCallKeyPolicy.isEndKey(keyCode)) {
                    // Not the word for it: the redactor drops any line that contains "pass".
                    ExperimentLog.detail(context, ExperimentKeys.CALL_KEYS) {
                        "key $keyCode $half left to the car call=${call?.phase ?: "none"} session=$session"
                    }
                }
                return false
            }
            CarPlayCallKeyPolicy.Action.CONSUME ->
                ExperimentLog.detail(context, ExperimentKeys.CALL_KEYS) { "key $keyCode $half kept from the car call=${call?.phase}" }
            CarPlayCallKeyPolicy.Action.ANSWER, CarPlayCallKeyPolicy.Action.END -> act(context, action, "key $keyCode", controller)
        }
        return true
    }

    /**
     * A whole wheel press the car reported in its own way. True when it belongs to a CarPlay call; music must
     * then leave it alone.
     */
    fun onWheelPress(context: Context, press: CarPlayCallKeyPolicy.WheelPress, controller: CarPlayController?): Boolean {
        if (!enabled(context)) return false
        val call = NavigationOutputs.carPlayCall()
        when (val action = CarPlayCallKeyPolicy.onWheelPress(press, call, controller.hasSession())) {
            CarPlayCallKeyPolicy.Action.PASS -> return false
            CarPlayCallKeyPolicy.Action.CONSUME ->
                ExperimentLog.detail(context, ExperimentKeys.CALL_KEYS) { "wheel $press does nothing call=${call?.phase}" }
            else -> act(context, action, "wheel $press", controller)
        }
        synchronized(this) {
            lastPress = press
            lastPressSession = controller?.activeAirPlaySessionToken()
            lastPressAtMillis = SystemClock.elapsedRealtime()
        }
        return true
    }

    /** The car signalled a new press that no call took: its media key is for the music, however soon it comes. */
    fun onNewMusicPress() = synchronized(this) { lastPress = null }

    /** A media key press to DiPlay's media session or, for the roller's long press, to the CarPlay screen. */
    fun onWheelMediaKey(context: Context, keyCode: Int, controller: CarPlayController?): Boolean {
        val press = when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_NEXT -> CarPlayCallKeyPolicy.WheelPress.NEXT
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> CarPlayCallKeyPolicy.WheelPress.PREVIOUS
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> when {
                !GeelyCarKeys.longRollerIsPlayPause -> return false
                // The short press that just answered, passed on by the car's media centre: not a hang-up.
                GeelyCarKeys.rollerJustPressed() -> CarPlayCallKeyPolicy.WheelPress.ROLLER
                else -> CarPlayCallKeyPolicy.WheelPress.ROLLER_LONG
            }
            else -> return false
        }
        if (onWheelPress(context, press, controller)) return true
        // The car sends the key about 100 ms after its signal: a call that press just ended is gone by now, and the
        // key must not reach the music.
        val session = controller?.activeAirPlaySessionToken() ?: return false
        return synchronized(this) {
            press == lastPress && session === lastPressSession &&
                SystemClock.elapsedRealtime() - lastPressAtMillis < SAME_PRESS_MILLIS
        }
    }

    private fun act(context: Context, action: CarPlayCallKeyPolicy.Action, source: String, controller: CarPlayController?) {
        val session = controller?.activeAirPlaySessionToken()
        val now = SystemClock.elapsedRealtime()
        synchronized(this) {
            if (action == lastAction && session === lastSession && now - lastAtMillis < SAME_PRESS_MILLIS) return
            lastAction = action
            lastSession = session
            lastAtMillis = now
        }
        val answer = action == CarPlayCallKeyPolicy.Action.ANSWER
        val sent = (if (answer) controller?.answerCall() else controller?.endCall()) == true
        val what = if (answer) "answer" else "end call"
        Log.i(TAG, "$source: $what sent=$sent")
        ExperimentLog.event(context, ExperimentKeys.CALL_KEYS,
            (if (sent) "applied" else "refused") + ": $source $what sent=$sent")
        SessionLogLines.append(context, "Wheel keys: $source: $what on the iPhone sent=$sent")
    }

    private fun currentController(): CarPlayController? = CarPlayBackgroundSession.snapshot()?.controller

    private fun CarPlayController?.hasSession(): Boolean = this?.activeAirPlaySessionToken() != null
}
