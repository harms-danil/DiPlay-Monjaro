package com.shilapi.xcertplay

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class VoiceKeySiriTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @After fun ended() {
        VoiceKeySiri.sessionEnded()
        VoiceKeySiri.setEnabled(app, false)
    }

    @Test fun theBroadcastsAreEcarxVoiceKeyActions() {
        assertEquals("ecarx.intent.action.vr_pressed", VoiceKeySiri.PRESSED)
        assertEquals("ecarx.intent.action.vr_released", VoiceKeySiri.RELEASED)
    }

    @Test fun listensOnlyDuringASessionWithTheSwitchOn() {
        VoiceKeySiri.sessionStarted(app)
        assertFalse(VoiceKeySiri.listening)
        VoiceKeySiri.setEnabled(app, true)
        assertTrue(VoiceKeySiri.listening)
        VoiceKeySiri.sessionEnded()
        assertFalse(VoiceKeySiri.listening)
        VoiceKeySiri.sessionStarted(app)
        assertTrue(VoiceKeySiri.listening)
        VoiceKeySiri.setEnabled(app, false)
        assertFalse(VoiceKeySiri.listening)
    }

    @Test fun pressAsksForSiriAndARepeatWithin300MsIsIgnored() {
        assertEquals("refused: no CarPlay session for Siri", VoiceKeySiri.handle(app, VoiceKeySiri.PRESSED, nowMillis = 10_000))
        assertEquals("ignored: repeated within 300 ms", VoiceKeySiri.handle(app, VoiceKeySiri.PRESSED, nowMillis = 10_100))
        assertEquals("refused: no CarPlay session for Siri", VoiceKeySiri.handle(app, VoiceKeySiri.PRESSED, nowMillis = 10_500))
    }

    @Test fun releaseIsOnlyLogged() {
        assertEquals("released", VoiceKeySiri.handle(app, VoiceKeySiri.RELEASED, nowMillis = 20_000))
    }

    @Test fun anotherActionIsRefused() {
        assertEquals("refused: unknown action", VoiceKeySiri.handle(app, "cp.siri", nowMillis = 30_000))
    }
}
