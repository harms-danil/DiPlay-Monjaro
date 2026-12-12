package com.shilapi.xcertplay

import com.shilapi.xcertplay.network.CarHotspotSavedCredentials
import com.shilapi.xcertplay.orchestration.ManualHotspotSecurity
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class CarHotspotRootSyncTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Before fun saved() {
        CarHotspotRootSync.resetForTest()
        AirPlayPersistence.saveManualHotspotSsid(app, "Monjaro")
        AirPlayPersistence.saveManualHotspotPassphrase(app, "12345678")
        AirPlayPersistence.saveManualHotspotSecurity(app, ManualHotspotSecurity.WPA2)
    }

    @Test fun aFailedReadTellsTheDriverWhatToDo() {
        assertEquals(CarHotspotRootSync.Failure.NO_ADB, CarHotspotRootSync.failure("refused: ADB UNAUTHORIZED"))
        assertEquals(CarHotspotRootSync.Failure.NO_ADB, CarHotspotRootSync.failure("refused: ADB timed out"))
        assertEquals(CarHotspotRootSync.Failure.NO_ROOT, CarHotspotRootSync.failure("refused: no root (su not found)"))
        assertEquals(CarHotspotRootSync.Failure.NO_ROOT, CarHotspotRootSync.failure("refused: no root (su refused)"))
        assertEquals(CarHotspotRootSync.Failure.NO_HOTSPOT, CarHotspotRootSync.failure("error: softap.conf not found"))
        assertEquals(CarHotspotRootSync.Failure.NO_HOTSPOT, CarHotspotRootSync.failure("error: softap.conf is empty"))
        assertEquals(CarHotspotRootSync.Failure.OTHER, CarHotspotRootSync.failure("error: softap.conf damaged (odd hex)"))
        assertEquals(CarHotspotRootSync.Failure.OTHER, CarHotspotRootSync.failure(null))
    }

    @Test fun theSameDetailsChangeNothing() {
        val (result, text) = CarHotspotRootSync.apply(app,
            CarHotspotSavedCredentials("Monjaro", "12345678", ManualHotspotSecurity.WPA2))
        assertEquals(CarHotspotRootSync.Result.SAME, result)
        assertEquals("same as DiPlay's", text)
    }

    @Test fun newDetailsReplaceDiPlaysAndTheLineNamesOnlyWhatChanged() {
        val (result, text) = CarHotspotRootSync.apply(app,
            CarHotspotSavedCredentials("Monjaro-2", "87654321", ManualHotspotSecurity.WPA2))
        assertEquals(CarHotspotRootSync.Result.UPDATED, result)
        assertEquals("updated DiPlay's hotspot details (network, key)", text)
        assertEquals("Monjaro-2", AirPlayPersistence.loadManualHotspotSsid(app))
        assertEquals("87654321", AirPlayPersistence.loadManualHotspotPassphrase(app))
        assertFalse(text.contains("Monjaro") || text.contains("8765"))
    }

    @Test fun detailsDiPlayCannotUseAreNotSaved() {
        val (result, _) = CarHotspotRootSync.apply(app,
            CarHotspotSavedCredentials("Monjaro", "short", ManualHotspotSecurity.WPA2))
        assertEquals(CarHotspotRootSync.Result.FAILED, result)
        assertEquals("12345678", AirPlayPersistence.loadManualHotspotPassphrase(app))
    }

    @Test fun theLogLinesSurviveTheReport() {
        for (event in listOf(
            "read at launch → same as DiPlay's (via su)",
            "read before connecting → updated DiPlay's hotspot details (network, key, security) (via root)",
            "read before connecting → refused: ADB NOT_APPROVED",
            "read at launch → refused: no root (su not found)",
            "read at launch → error: softap.conf version 7 not understood (via su)",
            "read at launch → error: a secured hotspot without a key (via su)",
        )) {
            assertNotNull(event, DiagnosticRedactor.redact(CarHotspotRootSync.logLine(event)))
        }
    }

    @Test fun onlyTheCarHotspotModeOnAndroid8To10() {
        AirPlayPersistence.saveWirelessHotspotMode(app, WirelessHotspotMode.MANUAL)
        assertTrue(CarHotspotRootSync.available(app, sdk = 28))
        assertFalse(CarHotspotRootSync.available(app, sdk = 30))
        assertFalse(CarHotspotRootSync.available(app, sdk = 25))
    }

    /** The Bluetooth auto-connect is posted right after the launch read starts: it must already see the read. */
    @Test fun theLaunchReadIsReservedBeforeItsThreadStarts() {
        AirPlayPersistence.saveWirelessHotspotMode(app, WirelessHotspotMode.MANUAL)
        assertFalse(CarHotspotRootSync.reading)
        assertNotNull(CarHotspotRootSync.claimLaunchRead(app))
        assertTrue(CarHotspotRootSync.reading)
        // One launch read per process.
        assertEquals(null, CarHotspotRootSync.claimLaunchRead(app))
        CarHotspotRootSync.resetForTest()
    }

    /** A launch read whose thread never started would hold every wireless connection for 16 s. */
    @Test fun aClaimGivenBackStopsConnectionsWaiting() {
        AirPlayPersistence.saveWirelessHotspotMode(app, WirelessHotspotMode.MANUAL)
        val claim = CarHotspotRootSync.claimLaunchRead(app)!!
        CarHotspotRootSync.release(claim)
        assertFalse(CarHotspotRootSync.reading)
        assertEquals(0L, claim.latch.count)
        // Still one launch read per process.
        assertEquals(null, CarHotspotRootSync.claimLaunchRead(app))
        CarHotspotRootSync.resetForTest()
    }
}
