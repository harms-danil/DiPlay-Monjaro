package com.shilapi.xcertplay.network

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HotspotChannelAdbTest {
    @Test fun readsAndroidsOwnReportAndIw() {
        assertEquals(5745, HotspotChannelAdb.frequency("  mReportedFrequency: 5745\n"))
        assertEquals(5220, HotspotChannelAdb.frequency("\t\tchannel 44 (5220 MHz), width: 80 MHz, center1: 5210 MHz"))
        assertEquals(2437, HotspotChannelAdb.frequency("mReportedFrequency: -1\nchannel 6 (2437.0 MHz)"))
    }

    @Test fun anUnsetFrequencyIsUnknown() {
        assertNull(HotspotChannelAdb.frequency("mReportedFrequency: -1"))
        assertNull(HotspotChannelAdb.frequency("mReportedFrequency: 0"))
        assertNull(HotspotChannelAdb.frequency(""))
    }

    @Test fun accessPointsInDifferentBandsAreUnknownUnlessAndroidReportsOne() {
        val both = "channel 6 (2437 MHz), width: 20 MHz\nchannel 36 (5180 MHz), width: 80 MHz"
        assertNull(HotspotChannelAdb.frequency(both))
        assertNull(HotspotChannelAdb.frequency("mReportedFrequency: -1\n$both"))
        assertEquals(5180, HotspotChannelAdb.frequency("mReportedFrequency: 5180\n$both"))
        assertEquals(5180, HotspotChannelAdb.frequency("channel 36 (5180 MHz)\nchannel 149 (5745 MHz)"))
    }

    @Test fun saysWhyItIsUnknown() {
        assertEquals("ADB no answer", HotspotChannelAdb({ null }).read())
        assertEquals("ADB: the car does not say", HotspotChannelAdb({ "" }).read())
    }

    @Test fun aReadRunsInTheBackgroundAndNotMoreOftenThanItsInterval() {
        val asked = AtomicInteger()
        val release = CountDownLatch(1)
        val done = CountDownLatch(1)
        val channel = HotspotChannelAdb({ asked.incrementAndGet(); release.await(5, TimeUnit.SECONDS); done.countDown(); "mReportedFrequency: 5745" })
        assertEquals("ADB not read yet", channel.current(0))
        assertEquals("ADB not read yet", channel.current(5_000_000_000L))
        release.countDown()
        assertTrue(done.await(5, TimeUnit.SECONDS))
        val until = System.nanoTime() + 5_000_000_000L
        while (channel.current(10_000_000_000L) != "5745, ADB" && System.nanoTime() < until) Thread.sleep(5)
        assertEquals("5745, ADB", channel.current(10_000_000_000L))
        assertEquals(1, asked.get())
        channel.close()
    }
}
