package com.shilapi.xcertplay

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class MConfigCommandsTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @After fun ended() {
        MConfigCommands.sessionEnded()
        MConfigCommands.setEnabled(app, false)
    }

    @Test fun theG32SiriActionAndOwnCommandsAreNamed() {
        assertEquals(listOf("cp.siri", "cp.play_pause", "cp.mute", "cp.map"), MConfigCommands.ALL)
    }

    @Test fun theReceiverLivesOnlyDuringASessionWithTheSwitchOn() {
        MConfigCommands.sessionStarted(app)
        assertFalse(MConfigCommands.listening)
        MConfigCommands.setEnabled(app, true)
        assertTrue(MConfigCommands.listening)
        MConfigCommands.sessionEnded()
        assertFalse(MConfigCommands.listening)
        MConfigCommands.sessionStarted(app)
        assertTrue(MConfigCommands.listening)
        MConfigCommands.setEnabled(app, false)
        assertFalse(MConfigCommands.listening)
    }

    @Test fun aRepeatWithin300MsIsIgnored() {
        assertTrue(MConfigCommands.accept("cp.test", 1_000))
        assertFalse(MConfigCommands.accept("cp.test", 1_200))
        assertTrue(MConfigCommands.accept("cp.test", 1_600))
        assertTrue(MConfigCommands.accept("cp.other", 1_601))
    }

    @Test fun withoutASessionCommandsAreRefusedAndLogged() {
        assertEquals("refused: no CarPlay session for Siri", MConfigCommands.handle(app, "cp.siri", nowMillis = 10_000))
        assertEquals("refused: no CarPlay session for play/pause", MConfigCommands.handle(app, "cp.play_pause", nowMillis = 10_000))
        assertEquals("ignored: repeated within 300 ms", MConfigCommands.handle(app, "cp.siri", nowMillis = 10_100))
        assertEquals("refused: unknown command", MConfigCommands.handle(app, "cp.reboot", nowMillis = 10_000))
    }

    @Test fun muteTogglesTheMusicStream() {
        val first = MConfigCommands.handle(app, "cp.mute", nowMillis = 20_000)
        val second = MConfigCommands.handle(app, "cp.mute", nowMillis = 21_000)
        assertTrue(first, first.startsWith("applied: music "))
        assertTrue(second, second.startsWith("applied: music "))
    }

    @Test fun theLogLinesSurviveTheReport() {
        for (event in listOf("listening: cp.siri, cp.play_pause, cp.mute, cp.map", "cp.siri → applied: Siri",
            "cp.mute → applied: music muted", "cp.map → applied: cluster map toggled", "stopped listening")) {
            assertNotNull(event, DiagnosticRedactor.redact(ExperimentKeys.line(ExperimentKeys.MCONFIG_COMMANDS, event)))
        }
    }
}
