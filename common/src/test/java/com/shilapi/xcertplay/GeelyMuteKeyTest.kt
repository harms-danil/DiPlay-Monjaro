package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Test

class GeelyMuteKeyTest {
    private val mutedAt = 1_797_338_336_900L

    /** A line as `logcat -v epoch` prints it, [millis] since 1970. */
    private fun line(name: String, millis: Long = mutedAt - 120) =
        "         %d.%03d  1201  1201 D XSFInputServiceLog: [2.21.210916G]<InputService [main-2]> --- onKeyPressed: %s"
            .format(millis / 1000, millis % 1000, name)

    private fun key(text: String?) = GeelyMuteKey.fromLog(text, mutedAt).key

    @Test fun theKnobsPressPausesAndTheWheelsMuteKeyOnlyMutes() {
        assertEquals(MuteKey.KNOB, key(line("ECarXMuteAction")))
        assertEquals(MuteKey.WHEEL_MUTE, key(line("ECarXRMuteAction")))
        assertEquals(GeelyMuteKey.Found(MuteKey.WHEEL_MUTE, "ECarXRMuteAction 120ms before the mute"),
            GeelyMuteKey.fromLog(line("ECarXRMuteAction"), mutedAt))
    }

    @Test fun theLastPressedKeyDecides() {
        val log = listOf("--------- beginning of main", line("ECarXRMuteAction", mutedAt - 2_500),
            line("ECarXMuteAction", mutedAt - 40)).joinToString("\n")
        assertEquals(MuteKey.KNOB, key(log))
    }

    /** The 2026-12-15 drive: an earlier knob press must not decide for a later press of the wheel's mute key. */
    @Test fun anOldPressIsSomeEarlierPress() {
        val old = GeelyMuteKey.fromLog(line("ECarXMuteAction", mutedAt - GeelyMuteKey.PRESS_BEFORE_MUTE_MILLIS - 1), mutedAt)
        assertEquals(MuteKey.UNKNOWN, old.key)
        assertEquals("last key ECarXMuteAction 3001ms before the mute", old.detail)
        assertEquals(MuteKey.UNKNOWN, key(line("ECarXRMuteAction", mutedAt + GeelyMuteKey.PRESS_AFTER_MUTE_MILLIS + 1)))
        assertEquals(MuteKey.WHEEL_MUTE, key(line("ECarXRMuteAction", mutedAt + 200)))
    }

    @Test fun aKeyWithoutAnActionIsLoggedByItsCode() {
        assertEquals(MuteKey.KNOB, key(line("91")))
        assertEquals(MuteKey.WHEEL_MUTE, key(line("200164")))
    }

    @Test fun anotherKeyOrNoLogLeavesTheKeyUnknown() {
        assertEquals(MuteKey.UNKNOWN, key(line("ECarXRVolumeUpAction")))
        assertEquals(GeelyMuteKey.Found(MuteKey.UNKNOWN, "no key in 1 service lines"),
            GeelyMuteKey.fromLog("  1797338336.100  1201  1201 D XSFInputServiceLog: --- onKeyReleased: x", mutedAt))
        assertEquals(MuteKey.UNKNOWN, key(""))
        assertEquals(MuteKey.UNKNOWN, key(null))
    }
}
