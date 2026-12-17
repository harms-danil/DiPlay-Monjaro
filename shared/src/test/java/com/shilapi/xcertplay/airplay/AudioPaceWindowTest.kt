package com.shilapi.xcertplay.airplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioPaceWindowTest {
    private val second = 1_000_000_000L

    /** [seconds] of AAC packets (1024 samples each) at [hz], then a /feedback answer at the 48 kHz wall clock. */
    private fun run(pace: AudioPaceWindow, startRtp: Long, seconds: Int, hz: Int, startNs: Long): String? {
        var rtp = startRtp
        val packets = seconds * hz / 1024
        repeat(packets) {
            rtp += 1024
            pace.observeRtp(rtp.toInt())
        }
        return pace.onFeedback(102, "media", startRtp + seconds * 48_000L, startNs + seconds * second)
    }

    @Test fun noLineBeforeAudioOrBeforeTheWindow() {
        val pace = AudioPaceWindow()
        assertNull(pace.onFeedback(102, "media", 0, 0))
        pace.observeRtp(1024)
        assertNull(pace.onFeedback(102, "media", 0, 0))
        assertNull(pace.onFeedback(102, "media", 48_000, second))
    }

    // Drive 17.12 after the call: the iPhone sent about 37 000 samples a second while DiPlay played 48 000.
    @Test fun aSlowSenderShowsBesideTheReportedClock() {
        val pace = AudioPaceWindow()
        pace.observeRtp(0)
        assertNull(pace.onFeedback(102, "media", 0, 0))
        val line = run(pace, 0, 15, 36_864, 0)
        assertEquals("Audio: pace type=102 audioType=media windowMs=15000 sentHz=36864 reportedHz=48000 " +
            "packets=540 feedbacks=1", line)
    }

    // A new timestamp base after a call is not audio sent: the window starts again instead of showing 0 or millions.
    @Test fun aTimestampJumpStartsANewWindow() {
        val pace = AudioPaceWindow()
        pace.observeRtp(5_000_000)
        assertNull(pace.onFeedback(102, "media", 0, 0))
        pace.observeRtp(1024)
        assertEquals("Audio: pace type=102 audioType=media rtp jump, new window",
            pace.onFeedback(102, "media", 1024, second))
        val line = run(pace, 1024, 15, 48_000, second)!!
        assertEquals(true, line.contains("sentHz=47991 reportedHz=48000"))
    }

    @Test fun theWindowWrapsWithTheRtpClock() {
        val pace = AudioPaceWindow()
        val start = 0xffff_0000L
        pace.observeRtp(start.toInt())
        assertNull(pace.onFeedback(102, "media", start, 0))
        val line = run(pace, start, 15, 48_000, 0)!!
        assertEquals(true, line.contains("sentHz=47991 reportedHz=48000"))
    }
}
