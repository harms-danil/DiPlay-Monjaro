package com.shilapi.xcertplay.hud

import android.view.KeyEvent
import com.shilapi.xcertplay.hud.CarPlayCallKeyPolicy.Action
import com.shilapi.xcertplay.iap2.message.Iap2Messages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayCallStateTest {
    private var now = 1_000L
    private val state = CarPlayCallState { now }

    private fun update(uuid: String, status: Int, name: String? = null, remote: String? = null) =
        Iap2Messages.buildRaw(CarPlayCallState.CALL_STATE_UPDATE) {
            remote?.let { string(0, it) }
            name?.let { string(1, it) }
            u8(2, status)
            u8(3, 1)
            string(4, uuid)
        }

    @Test
    fun followsAnIncomingCallFromRingingToEnded() {
        assertTrue(state.accept(update("a", status = 2, name = "Mum")))
        assertEquals(CarPlayCallCard(CarPlayCallCard.Phase.RINGING, "Mum"), state.current())

        now = 5_000L
        assertTrue(state.accept(update("a", status = 4, name = "Mum")))
        assertEquals(CarPlayCallCard(CarPlayCallCard.Phase.ACTIVE, "Mum", 5_000L), state.current())

        // A repeated update keeps the time the call connected and changes nothing on the card.
        now = 9_000L
        assertFalse(state.accept(update("a", status = 4, name = "Mum")))
        assertTrue(state.accept(update("a", status = 0)))
        assertNull(state.current())
    }

    @Test
    fun anOutgoingCallDialsThenConnects() {
        state.accept(update("b", status = 1, remote = "+971500000000"))
        assertEquals(CarPlayCallCard(CarPlayCallCard.Phase.DIALING, "+971500000000"), state.current())
        state.accept(update("b", status = 3, name = "Office"))
        assertEquals(CarPlayCallCard(CarPlayCallCard.Phase.DIALING, "Office"), state.current())
        state.accept(update("b", status = 4))
        // The name sticks when a later update leaves it out.
        assertEquals(CarPlayCallCard(CarPlayCallCard.Phase.ACTIVE, "Office", 1_000L), state.current())
    }

    @Test
    fun aWaitingCallRingsOverTheActiveOneAndTheActiveOneReturns() {
        state.accept(update("a", status = 4, name = "Mum"))
        state.accept(update("b", status = 2, name = "Boss"))
        assertEquals(CarPlayCallCard.Phase.RINGING, state.current()?.phase)
        assertEquals("Boss", state.current()?.name)

        state.accept(update("b", status = 6))
        assertEquals(CarPlayCallCard(CarPlayCallCard.Phase.ACTIVE, "Mum", 1_000L), state.current())
    }

    @Test
    fun otherMessagesAndClearLeaveNoCall() {
        assertFalse(state.accept(Iap2Messages.buildRaw(ClusterSongState.NOW_PLAYING_UPDATE) { u8(2, 2) }))
        assertNull(state.current())
        state.accept(update("a", status = 2, name = "Mum"))
        state.clear()
        assertNull(state.current())
    }

}

class CarPlayCallKeyPolicyTest {
    private val ringing = CarPlayCallCard(CarPlayCallCard.Phase.RINGING, "Mum")
    private val active = CarPlayCallCard(CarPlayCallCard.Phase.ACTIVE, "Mum", 1L)

    private fun press(key: Int, call: CarPlayCallCard?, session: Boolean = true) =
        CarPlayCallKeyPolicy.onKey(key, true, call, session) to CarPlayCallKeyPolicy.onKey(key, false, call, session)

    @Test
    fun theCallKeyAnswersARingingCarPlayCall() {
        assertEquals(Action.CONSUME to Action.ANSWER, press(KeyEvent.KEYCODE_CALL, ringing))
        // During the call it must not open the car's phone app over CarPlay, and does not hang up.
        assertEquals(Action.CONSUME to Action.CONSUME, press(KeyEvent.KEYCODE_CALL, active))
    }

    @Test
    fun theEndCallKeyEndsOrDeclines() {
        assertEquals(Action.CONSUME to Action.END, press(KeyEvent.KEYCODE_ENDCALL, ringing))
        assertEquals(Action.CONSUME to Action.END, press(KeyEvent.KEYCODE_ENDCALL, active))
    }

    @Test
    fun trackKeysAnswerAndDeclineOnlyWhileACallRings() {
        // #272: some wheels have only previous/next for calls.
        assertEquals(Action.CONSUME to Action.ANSWER, press(KeyEvent.KEYCODE_MEDIA_NEXT, ringing))
        assertEquals(Action.CONSUME to Action.END, press(KeyEvent.KEYCODE_MEDIA_PREVIOUS, ringing))
        assertEquals(Action.PASS to Action.PASS, press(KeyEvent.KEYCODE_MEDIA_NEXT, active))
        assertEquals(Action.PASS to Action.PASS, press(KeyEvent.KEYCODE_MEDIA_PREVIOUS, null))
    }

    private fun wheel(press: CarPlayCallKeyPolicy.WheelPress, call: CarPlayCallCard?, session: Boolean = true) =
        CarPlayCallKeyPolicy.onWheelPress(press, call, session)

    // The Monjaro's roller: a short press answers, a long one declines or hangs up; a short one never hangs up.
    @Test
    fun theRollerAnswersShortAndEndsLong() {
        val dialing = CarPlayCallCard(CarPlayCallCard.Phase.DIALING, "Mum")
        assertEquals(Action.ANSWER, wheel(CarPlayCallKeyPolicy.WheelPress.ROLLER, ringing))
        assertEquals(Action.END, wheel(CarPlayCallKeyPolicy.WheelPress.ROLLER_LONG, ringing))
        assertEquals(Action.CONSUME, wheel(CarPlayCallKeyPolicy.WheelPress.ROLLER, active))
        assertEquals(Action.END, wheel(CarPlayCallKeyPolicy.WheelPress.ROLLER_LONG, active))
        assertEquals(Action.CONSUME, wheel(CarPlayCallKeyPolicy.WheelPress.ROLLER, dialing))
        assertEquals(Action.END, wheel(CarPlayCallKeyPolicy.WheelPress.ROLLER_LONG, dialing))
    }

    @Test
    fun theWheelTrackKeysAnswerAndDeclineAndDoNothingInACall() {
        assertEquals(Action.ANSWER, wheel(CarPlayCallKeyPolicy.WheelPress.NEXT, ringing))
        assertEquals(Action.END, wheel(CarPlayCallKeyPolicy.WheelPress.PREVIOUS, ringing))
        assertEquals(Action.CONSUME, wheel(CarPlayCallKeyPolicy.WheelPress.NEXT, active))
        assertEquals(Action.CONSUME, wheel(CarPlayCallKeyPolicy.WheelPress.PREVIOUS, active))
    }

    @Test
    fun withoutACallOrASessionAWheelPressIsForTheMusic() {
        CarPlayCallKeyPolicy.WheelPress.values().forEach {
            assertEquals(Action.PASS, wheel(it, null))
            assertEquals(Action.PASS, wheel(it, ringing, session = false))
        }
    }

    @Test
    fun withoutACarPlayCallTheCarKeepsItsKeys() {
        assertEquals(Action.PASS to Action.PASS, press(KeyEvent.KEYCODE_CALL, null))
        assertEquals(Action.PASS to Action.PASS, press(KeyEvent.KEYCODE_CALL, ringing, session = false))
        assertEquals(Action.PASS to Action.PASS, press(KeyEvent.KEYCODE_VOLUME_UP, ringing))
    }
}
