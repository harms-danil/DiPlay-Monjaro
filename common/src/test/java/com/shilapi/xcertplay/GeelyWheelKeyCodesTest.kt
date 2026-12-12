package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Test

class GeelyWheelKeyCodesTest {
    @Test fun theMediaKeysAndTheMicrophoneKeyAreWired() {
        assertEquals(
            listOf(
                GeelyWheelKeyCodes.KEY_PLAY_PAUSE,
                GeelyWheelKeyCodes.KEY_NEXT,
                GeelyWheelKeyCodes.KEY_PREVIOUS,
                GeelyWheelKeyCodes.KEY_VOICE_ASSIST,
            ),
            GeelyWheelKeyCodes.ALL.toList(),
        )
    }
}
