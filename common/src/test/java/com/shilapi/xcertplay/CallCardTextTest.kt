package com.shilapi.xcertplay

import android.content.Context
import com.shilapi.xcertplay.hud.CarPlayCallCard
import com.shilapi.xcertplay.hud.CarPlayCallCard.Phase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class CallCardTextTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @After fun ended() {
        CallCardOutput.sessionEnded()
        CallCardOutput.source = CallCardOutput.DEFAULT_SOURCE
        CallCardSettings.setEnabled(context, false)
    }

    @Config(qualifiers = "ru")
    @Test fun phasesInRussian() {
        assertEquals(CallCardLines("Анна", "Входящий"), CallCardText.lines(context, CarPlayCallCard(Phase.RINGING, "Анна"), 0))
        assertEquals(CallCardLines("Анна", "Вызов…"), CallCardText.lines(context, CarPlayCallCard(Phase.DIALING, "Анна"), 0))
        assertEquals("Неизвестный", CallCardText.lines(context, CarPlayCallCard(Phase.RINGING, ""), 0).name)
    }

    @Config(qualifiers = "en")
    @Test fun phasesInEnglish() {
        assertEquals(CallCardLines("Anna", "Incoming"), CallCardText.lines(context, CarPlayCallCard(Phase.RINGING, "Anna"), 0))
        assertEquals(CallCardLines("Anna", "Calling…"), CallCardText.lines(context, CarPlayCallCard(Phase.DIALING, "Anna"), 0))
        assertEquals("Unknown", CallCardText.lines(context, CarPlayCallCard(Phase.DIALING, " "), 0).name)
    }

    @Test fun anActiveCallShowsItsTime() {
        val card = CarPlayCallCard(Phase.ACTIVE, "Anna", activeSinceMillis = 1_000)
        assertEquals("0:42", CallCardText.lines(context, card, 43_000).state)
        assertEquals("1:02:04", CallCardText.lines(context, card, 3_725_000).state)
        assertEquals("0:00", CallCardText.lines(context, card, 500).state)
    }

    @Test fun theOutputFollowsTheCallAndClearsWhenItEnds() {
        CallCardSettings.setEnabled(context, true)
        var shown: CallCardLines? = CallCardLines("stale", "stale")
        var call: CarPlayCallCard? = CarPlayCallCard(Phase.RINGING, "Anna")
        CallCardOutput.source = { call }
        CallCardOutput.sessionStarted(context) { shown = it }
        CallCardOutput.tick(context, nowMillis = 0)
        assertEquals("Anna", shown?.name)
        call = null
        CallCardOutput.tick(context, nowMillis = 1_000)
        assertNull(shown)
    }

    @Test fun aSessionThatEndsMidCallClearsTheCard() {
        CallCardSettings.setEnabled(context, true)
        var shown: CallCardLines? = null
        CallCardOutput.source = { CarPlayCallCard(Phase.ACTIVE, "Anna", activeSinceMillis = 0) }
        CallCardOutput.sessionStarted(context) { shown = it }
        CallCardOutput.tick(context, nowMillis = 5_000)
        assertEquals("0:05", shown?.state)
        CallCardOutput.sessionEnded()
        assertNull(shown)
    }

    @Test fun withTheSwitchOffNothingIsShown() {
        var shown: CallCardLines? = CallCardLines("stale", "stale")
        CallCardOutput.source = { CarPlayCallCard(Phase.RINGING, "Anna") }
        CallCardOutput.sessionStarted(context) { shown = it }
        CallCardOutput.tick(context, nowMillis = 0)
        assertNull(shown)
    }

    // The CarPlay screen can close and reopen while the session runs on: the new screen draws the card, and the
    // closed one is let go instead of being kept until the session ends.
    @Test fun aReopenedScreenTakesOverTheCardAndTheClosedOneIsReleased() {
        CallCardSettings.setEnabled(context, true)
        CallCardOutput.source = { CarPlayCallCard(Phase.RINGING, "Anna") }
        var old: CallCardLines? = null
        var new: CallCardLines? = null
        val oldScreen: (CallCardLines?) -> Unit = { old = it }
        val newScreen: (CallCardLines?) -> Unit = { new = it }
        CallCardOutput.sessionStarted(context, oldScreen)
        CallCardOutput.attachHost(newScreen)
        CallCardOutput.detachHost(oldScreen) // the closed screen's onDestroy comes after the new one attached
        CallCardOutput.tick(context, nowMillis = 0)
        assertNull(old)
        assertEquals("Anna", new?.name)
        CallCardOutput.detachHost(newScreen)
        new = null
        CallCardOutput.tick(context, nowMillis = 1_000)
        assertNull(new)
    }
}
