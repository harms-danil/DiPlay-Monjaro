package com.shilapi.xcertplay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarAudioProbeTest {
    @Test fun theProbeOnlyReads() {
        val command = CarAudioProbe.command()
        listOf("settings put", "settings delete", "setprop", " su ", "rm ", ">").forEach {
            assertFalse(it, command.contains(it))
        }
        listOf("settings list system", "settings list global", "getprop", "dumpsys media.audio_flinger").forEach {
            assertTrue(it, command.contains(it))
        }
    }
}
