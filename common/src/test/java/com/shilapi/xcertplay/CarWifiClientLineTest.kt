package com.shilapi.xcertplay

import android.content.Context
import android.net.wifi.SupplicantState
import android.net.wifi.WifiManager
import com.shilapi.xcertplay.network.CarWifiClientState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowWifiInfo

/** The car's Wi-Fi client around the hotspot start: one line the diagnostic report keeps, without the network's name. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarWifiClientLineTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test fun theLineHasEveryFieldInOrder() {
        val snapshot = CarWifiClientState.Snapshot(enabled = true, connected = true, supplicant = "COMPLETED",
            frequencyMHz = 5745, rssi = -52, uptimeSeconds = 74)
        assertEquals("car Wi-Fi before hotspot start: enabled=true connected=true supplicant=COMPLETED " +
            "band=5GHz freq=5745 rssi=-52 uptimeS=74", CarWifiClientState.line("before hotspot start", snapshot))
        assertEquals("car Wi-Fi after hotspot ready +5s: enabled=true connected=false supplicant=SCANNING " +
            "band=unknown freq=unknown rssi=unknown uptimeS=80 hotspotFreq=unknown(wlan1: driver reader unavailable)",
            CarWifiClientState.line("after hotspot ready +5s",
                snapshot.copy(connected = false, supplicant = "SCANNING", frequencyMHz = null, rssi = null, uptimeSeconds = 80),
                "unknown(wlan1: driver reader unavailable)"))
    }

    @Test fun theLinkSpeedFollowsWhenKnown() {
        val snapshot = CarWifiClientState.Snapshot(enabled = true, connected = true, supplicant = "COMPLETED",
            frequencyMHz = 2437, rssi = -60, uptimeSeconds = 5, linkMbps = 144)
        assertEquals("car Wi-Fi during CarPlay: enabled=true connected=true supplicant=COMPLETED band=2.4GHz freq=2437 " +
            "rssi=-60 uptimeS=5 linkMbps=144", CarWifiClientState.line("during CarPlay", snapshot))
    }

    @Test fun bandsFollowTheFrequency() {
        assertEquals("2.4GHz", CarWifiClientState.band(2437))
        assertEquals("5GHz", CarWifiClientState.band(5180))
        assertEquals("6GHz", CarWifiClientState.band(5955))
        assertEquals("unknown", CarWifiClientState.band(null))
        assertEquals("unknown", CarWifiClientState.band(60_000))
    }

    @Test fun aConnectedClientIsReadWithoutItsNameOrAddress() {
        val wifi = context.getSystemService(Context.WIFI_SERVICE) as WifiManager
        wifi.isWifiEnabled = true
        val info = ShadowWifiInfo.newInstance()
        shadowOf(info).apply {
            setSSID("iPhone Dmitry")
            setBSSID("aa:bb:cc:dd:ee:ff")
            setNetworkId(3)
            setFrequency(5745)
            setRssi(-52)
            setSupplicantState(SupplicantState.COMPLETED)
        }
        shadowOf(wifi).setConnectionInfo(info)

        val line = CarWifiClientState.line(context, "before hotspot start")

        assertTrue(line, line.startsWith("car Wi-Fi before hotspot start: enabled=true connected=true " +
            "supplicant=COMPLETED band=5GHz freq=5745 rssi=-52 uptimeS="))
        assertFalse(line.contains("iPhone"))
        assertFalse(line.contains("aa:bb", ignoreCase = true))
        assertFalse(line.contains("ssid", ignoreCase = true))
        // The report keeps it whole.
        assertEquals(line, DiagnosticRedactor.redact(line))
    }

    @Test fun aClientThatIsOffSaysSo() {
        (context.getSystemService(Context.WIFI_SERVICE) as WifiManager).isWifiEnabled = false
        val snapshot = CarWifiClientState.read(context)
        assertEquals(false, snapshot.enabled)
        assertEquals(false, snapshot.connected)
        assertEquals(null, snapshot.frequencyMHz)
    }

    @Test fun theHotspotFrequencySaysWhyItIsUnknown() {
        val frequency = CarWifiClientState.hotspotFrequency(context)
        assertTrue(frequency, frequency.startsWith("unknown(") || frequency.matches(Regex("\\d+\\(.+\\).*")))
        val line = CarWifiClientState.line(context, "after hotspot ready +0s", withHotspot = true)
        assertTrue(line, line.contains(" hotspotFreq="))
        assertEquals(line, DiagnosticRedactor.redact(line))
    }

    @Test fun linesFromOutsideAWindowReachTheSessionLog() {
        val lines = mutableListOf<String>()
        SessionLogLines.sink = { lines += it }
        try {
            SessionLogLines.append(context, "DiPlay opened: car hotspot auto-enable: Car hotspot is on")
        } finally {
            SessionLogLines.sink = null
        }
        assertEquals(listOf("DiPlay opened: car hotspot auto-enable: Car hotspot is on"), lines)
    }

    /** A return during CarPlay: Wi-Fi the driver switched off stays off, and StartSession's own memory is not touched. */
    @Test fun aReturnNeitherSwitchesWifiOnNorCountsForTheNextStart() {
        val wifi = context.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val companion = com.shilapi.xcertplay.network.CarHotspotCompanion
        wifi.isWifiEnabled = false
        assertFalse(companion.returnWifi(context, 25_000, { false }, {}))
        assertFalse(wifi.isWifiEnabled)

        wifi.isWifiEnabled = true
        shadowOf(wifi).setConnectionInfo(ShadowWifiInfo.newInstance().also { shadowOf(it).setNetworkId(-1) })
        var polls = 0
        val lines = mutableListOf<String>()
        assertFalse(companion.returnWifi(context, 25_000, { ++polls > 2 }, { lines += it }))
        assertTrue(lines.toString(), lines.last().startsWith("car Wi-Fi return: not connected cancelled=true"))

        // Switched off by the driver while the search goes on.
        polls = 0
        assertFalse(companion.returnWifi(context, 25_000, { if (++polls == 2) wifi.isWifiEnabled = false; false }, { lines += it }))
        assertTrue(lines.toString(), lines.last().startsWith("car Wi-Fi return: not connected cancelled=true"))
        wifi.isWifiEnabled = true

        val remembered = context.getSharedPreferences("diplay_car_hotspot", Context.MODE_PRIVATE)
        remembered.edit().putBoolean("rejoin_last_joined", false).commit()
        val info = ShadowWifiInfo.newInstance()
        shadowOf(info).apply { setNetworkId(3); setSupplicantState(SupplicantState.ASSOCIATING) }
        shadowOf(wifi).setConnectionInfo(info)
        polls = 0
        assertFalse("still joining", companion.returnWifi(context, 25_000, { ++polls > 2 }, { lines += it }))
        shadowOf(info).setSupplicantState(SupplicantState.COMPLETED)
        shadowOf(wifi).setConnectionInfo(info)
        assertTrue(companion.returnWifi(context, 25_000, { false }, { lines += it }))
        assertFalse(companion.holdStartSession(context))
        assertEquals(lines.last(), DiagnosticRedactor.redact(lines.last()))
    }
}
