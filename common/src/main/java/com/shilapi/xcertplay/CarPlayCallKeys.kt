package com.shilapi.xcertplay

import android.content.Context
import android.util.Log
import com.shilapi.xcertplay.hud.NavigationOutputs
import com.shilapi.xcertplay.hud.CarOutputSettings
import com.shilapi.xcertplay.hud.CarPlayCallKeyPolicy
import com.shilapi.xcertplay.orchestration.CarPlayController

/**
 * The steering wheel's call keys during a CarPlay call (see [CarPlayCallKeyPolicy]): the call key answers,
 * the end-call key ends or declines the call. The keys come as key events, to the wheel key service or to
 * the CarPlay screen.
 */
internal object CarPlayCallKeys {
    private const val TAG = "DiPlay-CallKeys"

    /** Returns true when the key belongs to a CarPlay call and must not reach the car. */
    fun onKey(context: Context, keyCode: Int, down: Boolean, controller: CarPlayController? = currentController()): Boolean {
        if (!CarOutputSettings.carPlayCallControls(context)) return false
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
            CarPlayCallKeyPolicy.Action.ANSWER -> {
                val sent = controller?.answerCall() == true
                Log.i(TAG, "call key $keyCode: answer CarPlay call sent=$sent")
                ExperimentLog.event(context, ExperimentKeys.CALL_KEYS,
                    (if (sent) "applied" else "refused") + ": key $keyCode answer sent=$sent")
            }
            CarPlayCallKeyPolicy.Action.END -> {
                val sent = controller?.endCall() == true
                Log.i(TAG, "key $keyCode: end CarPlay call sent=$sent")
                ExperimentLog.event(context, ExperimentKeys.CALL_KEYS,
                    (if (sent) "applied" else "refused") + ": key $keyCode end call sent=$sent")
            }
        }
        return true
    }

    private fun currentController(): CarPlayController? = CarPlayBackgroundSession.snapshot()?.controller

    private fun CarPlayController?.hasSession(): Boolean = this?.activeAirPlaySessionToken() != null
}
