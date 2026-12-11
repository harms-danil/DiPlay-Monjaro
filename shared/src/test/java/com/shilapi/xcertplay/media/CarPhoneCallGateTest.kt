package com.shilapi.xcertplay.media

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPhoneCallGateTest {
    @After fun reset() { CarPhoneCallGate.silenceCarPlayCall = false }

    @Test fun onlyTheRingtoneAndCallAudioGoSilentWhileTheCarPhoneHasTheCall() {
        CarPhoneCallGate.silenceCarPlayCall = true
        assertTrue(CarPhoneCallGate.silences("alert"))
        assertTrue(CarPhoneCallGate.silences("telephony"))
        assertFalse(CarPhoneCallGate.silences("media"))
        assertFalse(CarPhoneCallGate.silences("speech"))
    }

    @Test fun nothingGoesSilentOtherwise() {
        assertFalse(CarPhoneCallGate.silences("alert"))
        assertFalse(CarPhoneCallGate.silences("telephony"))
    }
}
