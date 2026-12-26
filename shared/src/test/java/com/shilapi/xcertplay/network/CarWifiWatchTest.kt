package com.shilapi.xcertplay.network

import org.junit.Assert.assertEquals
import org.junit.Test

class CarWifiWatchTest {
    private val second = 1_000_000_000L
    private var snapshot = CarWifiClientState.Snapshot(enabled = true, connected = true, supplicant = "COMPLETED",
        frequencyMHz = 5220, rssi = -70, uptimeSeconds = 100, linkMbps = 390)
    private var hotspot = "5745(wlan1)"
    private val lines = mutableListOf<String>()
    private val watch = CarWifiWatch({ lines += it }, { snapshot }, { hotspot })

    @Test fun theFirstPollWritesALineAndThenOnlyEachMinute() {
        watch.tick(0)
        watch.tick(5 * second)
        watch.tick(59 * second)
        watch.tick(60 * second)
        assertEquals(listOf(
            "car Wi-Fi during CarPlay: enabled=true connected=true supplicant=COMPLETED band=5GHz freq=5220 rssi=-70 " +
                "uptimeS=100 linkMbps=390 hotspotFreq=5745(wlan1)",
        ).single(), lines.first())
        assertEquals(2, lines.size)
    }

    // A dropped link to the iPhone's hotspot, or a hotspot that moved channel, is written at the next poll.
    @Test fun aChangeIsWrittenAtOnce() {
        watch.tick(0)
        snapshot = snapshot.copy(connected = false, supplicant = "SCANNING", frequencyMHz = null, rssi = null, linkMbps = null)
        watch.tick(5 * second)
        hotspot = "5180(wlan1)"
        watch.tick(10 * second)
        watch.tick(15 * second)
        assertEquals(3, lines.size)
        assertEquals("car Wi-Fi changed during CarPlay: enabled=true connected=false supplicant=SCANNING band=unknown " +
            "freq=unknown rssi=unknown uptimeS=100 hotspotFreq=5745(wlan1)", lines[1])
        assertEquals(true, lines[2].endsWith("hotspotFreq=5180(wlan1)"))
    }

    // The signal alone moves all the time: it waits for the minute line.
    @Test fun aSignalChangeAloneWaitsForTheMinute() {
        watch.tick(0)
        snapshot = snapshot.copy(rssi = -80, linkMbps = 72)
        watch.tick(5 * second)
        assertEquals(1, lines.size)
    }

    // The Monjaro's driver refuses the query (errno 95): the answer comes over ADB, a poll or more later.
    @Test fun aDriverThatDoesNotTellIsAskedOverAdb() {
        hotspot = "unknown(wlan1: driver frequency query errno=95)"
        val adb = HotspotChannelAdb({ "mReportedFrequency: 5745" })
        val watch = CarWifiWatch({ lines += it }, { snapshot }, { hotspot }, adb)
        watch.tick(0)
        val until = System.nanoTime() + 5_000_000_000L
        while (!adb.current(1).first().isDigit() && System.nanoTime() < until) Thread.sleep(5)
        watch.tick(5 * second)
        assertEquals(true, lines.first().endsWith("hotspotFreq=unknown(wlan1: driver frequency query errno=95); ADB not read yet") ||
            lines.first().endsWith("hotspotFreq=5745(ADB)"))
        assertEquals(true, lines.last().endsWith("hotspotFreq=5745(ADB)"))
        watch.close()
    }

    @Test fun onlyAKnownFrequencyOfOneHotspotIsTold() {
        val told = mutableListOf<Int>()
        val watch = CarWifiWatch({ lines += it }, { snapshot }, { hotspot }, onHotspotFrequency = { told += it })
        listOf("2412(wlan1)", "unknown(wlan1: driver frequency query errno=95)", "2412(ap0),5180(wlan1)", "5180(ADB)")
            .forEachIndexed { index, reading -> hotspot = reading; watch.tick(index * 5 * second) }
        assertEquals(listOf(2412, 5180), told)
        watch.close()
    }

    @Test fun everyPollReachesTheReturn() {
        val polls = mutableListOf<Pair<Boolean?, Long>>()
        val watch = CarWifiWatch({ lines += it }, { snapshot }, { hotspot }, null, { seen, at -> polls += seen.connected to at })
        watch.tick(0)
        snapshot = snapshot.copy(connected = false)
        watch.tick(5 * second)
        watch.tick(10 * second)
        assertEquals(listOf(true to 0L, false to 5 * second, false to 10 * second), polls)
        watch.close()
    }
}
