package com.shilapi.xcertplay.media

import android.content.Context

/**
 * Pause the iPhone's music while a call runs and play it again when the call ends.
 *
 * On the Geely Monjaro (2026-12-08) the iPhone stopped sending music for a call but kept playing it, so
 * the driver lost the part of the song the call covered. It does so for a CarPlay call and for one made
 * from the car's own phone app. The iPhone reports the call in `modesChanged` (app state 2, phoneCall);
 * DiPlay sends an explicit pause then, and an explicit play after the call only if it paused the music
 * itself and the music is still paused.
 *
 * On by default since the Monjaro confirmed it (2026-12-11); the Audio settings switch turns it off.
 */
class CallMusicPause {
    enum class Action { PAUSE, PLAY }

    /** Whether the last call state said a call runs. */
    @Volatile var callActive = false
        private set
    private var pausedByCall = false

    /**
     * The action for a new call state, or null. [playing] is the iPhone's last reported play state;
     * [enabled] is the setting, read at the moment the call starts.
     */
    @Synchronized
    fun onCallState(active: Boolean, playing: Boolean, enabled: Boolean): Action? {
        if (active == callActive) return null
        callActive = active
        return if (active) {
            if (enabled && playing) {
                pausedByCall = true
                Action.PAUSE
            } else null
        } else {
            val resume = pausedByCall && !playing
            pausedByCall = false
            if (resume) Action.PLAY else null
        }
    }

    /** The session ended: never resume into a new session. */
    @Synchronized
    fun reset() {
        callActive = false
        pausedByCall = false
    }

    companion object {
        private const val PREFS = "diplay_call_music"
        private const val KEY_ENABLED = "pause_during_call"
        private const val PHONE_CALL_APP_STATE = 2

        fun enabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

        fun setEnabled(context: Context, enabled: Boolean) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()

        /**
         * Whether a `modesChanged` command says a call runs: the phoneCall app state has an owner
         * (entity 1 is the iPhone, 2 the car). Null when the command carries no phoneCall state.
         */
        fun callActive(params: Map<String, Any?>): Boolean? {
            val states = params["appStates"] as? List<*> ?: return null
            val call = states.firstNotNullOfOrNull { state ->
                (state as? Map<*, *>)?.takeIf { number(it["appStateID"]) == PHONE_CALL_APP_STATE }
            } ?: return null
            val entity = number(call["entity"]) ?: return null
            return entity != 0
        }

        private fun number(value: Any?): Int? = when (value) {
            is Number -> value.toInt()
            is String -> value.toIntOrNull()
            else -> null
        }
    }
}
