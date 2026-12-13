package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Test

class GeelyMuteKeyTest {
    private fun line(name: String) =
        "12-13 21:20:01.123  1201  1201 D XSFInputServiceLog: [2.21.210916G]<InputService [main-2]> --- onKeyPressed: $name"

    @Test fun theKnobsPressPausesAndTheWheelsMuteKeyOnlyMutes() {
        assertEquals(MuteKey.KNOB, GeelyMuteKey.fromLog(line("ECarXMuteAction")).key)
        assertEquals(MuteKey.WHEEL_MUTE, GeelyMuteKey.fromLog(line("ECarXRMuteAction")).key)
    }

    @Test fun theLastPressedKeyDecides() {
        val log = listOf(line("ECarXRMuteAction"), "… onKeyReleased: ECarXRMuteAction", line("ECarXMuteAction"))
            .joinToString("\n")
        assertEquals(GeelyMuteKey.Found(MuteKey.KNOB, "ECarXMuteAction"), GeelyMuteKey.fromLog(log))
    }

    @Test fun aKeyWithoutAnActionIsLoggedByItsCode() {
        assertEquals(MuteKey.KNOB, GeelyMuteKey.fromLog(line("91")).key)
        assertEquals(MuteKey.WHEEL_MUTE, GeelyMuteKey.fromLog(line("200164")).key)
    }

    @Test fun anotherKeyOrNoLogLeavesTheKeyUnknown() {
        assertEquals(GeelyMuteKey.Found(MuteKey.UNKNOWN, "ECarXRVolumeUpAction"),
            GeelyMuteKey.fromLog(line("ECarXRVolumeUpAction")))
        assertEquals(MuteKey.UNKNOWN, GeelyMuteKey.fromLog("").key)
        assertEquals(MuteKey.UNKNOWN, GeelyMuteKey.fromLog(null).key)
    }
}
