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
        assertEquals(listOf("cp.siri", "cp.play_pause", "cp.mute", "cp.map", "cp.home", "cp.maps", "cp.phone", "cp.music", "cp.app"),
            MConfigCommands.ALL)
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

    @Test fun screenCommandsWithoutASessionAreIgnoredForTheirSender() {
        val maps = MConfigCommands.handle(app, "cp.maps", nowMillis = 30_000)
        assertEquals("refused: no CarPlay session to open a screen", maps)
        assertEquals("ignored", MConfigCommands.answer(maps))
        assertEquals("requested", MConfigCommands.answer("applied: open maps:"))
        assertEquals("ignored", MConfigCommands.answer("ignored: repeated within 300 ms"))
        assertEquals("rejected", MConfigCommands.answer("refused: unknown command"))
    }

    @Test fun mplayActionsMeanTheSameCommands() {
        assertEquals("cp.music", MConfigCommands.MPLAY_ACTIONS["com.hevk.mplay.action.OPEN_CARPLAY_NOW_PLAYING"])
        assertEquals("cp.siri", MConfigCommands.MPLAY_ACTIONS["com.hevk.mplay.action.ACTIVATE_SIRI"])
        assertTrue(MConfigCommands.MPLAY_ACTIONS.values.all { it in MConfigCommands.ALL })
        assertEquals("refused: no CarPlay session to open a screen",
            MConfigCommands.handle(app, "com.hevk.mplay.action.OPEN_CARPLAY_HOME", nowMillis = 40_000))
        // The same command under its own name right after is a repeat.
        assertEquals("ignored: repeated within 300 ms", MConfigCommands.handle(app, "cp.home", nowMillis = 40_100))
    }

    @Test fun anAppNeedsAValidUrl() {
        assertTrue(MConfigCommands.validAppUrl("yandexmusic://"))
        assertTrue(MConfigCommands.validAppUrl("maps:"))
        assertFalse(MConfigCommands.validAppUrl(null))
        assertFalse(MConfigCommands.validAppUrl("not a url"))
        assertFalse(MConfigCommands.validAppUrl("://x"))
        assertFalse(MConfigCommands.validAppUrl("app:" + "x".repeat(MConfigCommands.MAX_URL_LENGTH)))
        assertEquals("refused: no valid url", MConfigCommands.handle(app, "cp.app", url = "bad url", nowMillis = 50_000))
        assertEquals("refused: no CarPlay session to open a screen",
            MConfigCommands.handle(app, "cp.app", url = "yandexmusic://", nowMillis = 50_000))
    }

    @Test fun theLogLinesSurviveTheReport() {
        for (event in listOf("listening: cp.siri, cp.play_pause, cp.mute, cp.map", "cp.siri → applied: Siri",
            "cp.mute → applied: music muted", "cp.map → applied: cluster map toggled", "stopped listening",
            "cp.app yandexmusic: → applied: open yandexmusic:", "cp.app → refused: no valid url",
            "com.hevk.mplay.action.OPEN_CARPLAY_MAPS as cp.maps → applied: open maps:",
            "cp.home → refused: no CarPlay session to open a screen")) {
            assertNotNull(event, DiagnosticRedactor.redact(ExperimentKeys.line(ExperimentKeys.MCONFIG_COMMANDS, event)))
        }
    }
}
