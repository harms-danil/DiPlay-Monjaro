package com.shilapi.xcertplay

import android.app.AlertDialog
import android.os.Looper
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.media.AndroidMediaSink
import com.shilapi.xcertplay.orchestration.CarPlayController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.util.ReflectionHelpers

/** The car Bluetooth block of Connection: one choice of five modes, and the pause's delay. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en", manifest = Config.NONE)
class BluetoothSuspendSettingsTest {
    private lateinit var activity: DiPlayActivity

    @Before fun setUp() {
        RuntimeEnvironment.getApplication().getSharedPreferences("xcertplay_airplay", 0).edit().clear().commit()
        activity = Robolectric.buildActivity(DiPlayActivity::class.java).get()
        activity.setTheme(android.R.style.Theme_Material_NoActionBar)
    }

    // A car that had the pause on keeps it; every other car starts with the music profile off.
    @Test fun theModeStartsFromTheOldPauseSwitch() {
        assertEquals(CarBluetoothMode.MUSIC_OFF, AirPlayPersistence.loadCarBluetoothMode(activity))
        prefs().edit().putBoolean("bt_suspend_during_carplay", true).commit()
        assertEquals(CarBluetoothMode.SUSPEND, AirPlayPersistence.loadCarBluetoothMode(activity))
        AirPlayPersistence.saveCarBluetoothMode(activity, CarBluetoothMode.UNTOUCHED)
        assertEquals(CarBluetoothMode.UNTOUCHED, AirPlayPersistence.loadCarBluetoothMode(activity))
        assertFalse(prefs().getBoolean("bt_suspend_during_carplay", true))
        // The controller still reads the pause from its own key, and it wins over the stored mode.
        AirPlayPersistence.saveCarBluetoothMode(activity, CarBluetoothMode.SUSPEND)
        assertTrue(prefs().getBoolean("bt_suspend_during_carplay", false))
        AirPlayPersistence.saveCarBluetoothMode(activity, CarBluetoothMode.UNDO_PAUSE)
        assertEquals(CarBluetoothMode.UNDO_PAUSE, AirPlayPersistence.loadCarBluetoothMode(activity))
        assertTrue(com.shilapi.xcertplay.media.CarPauseUndo.enabled(activity))
        prefs().edit().putBoolean("bt_suspend_during_carplay", true).commit()
        assertEquals(CarBluetoothMode.SUSPEND, AirPlayPersistence.loadCarBluetoothMode(activity))
        assertFalse(com.shilapi.xcertplay.media.CarPauseUndo.enabled(activity))
    }

    // 1.6.4 to 1.6.6 had a mode that dropped the hands-free link; whoever chose it gets the default.
    @Test fun theRemovedCallsOffModeReadsAsMusicOff() {
        prefs().edit().putString("car_bluetooth_mode", "music_and_calls_off").commit()
        assertEquals(CarBluetoothMode.MUSIC_OFF, AirPlayPersistence.loadCarBluetoothMode(activity))
    }

    // Leaving the call sound to CarPlay needs neither ADB nor a reconnect, and leaves the Bluetooth pause alone.
    @Test fun leavingCallsToCarPlayAppliesAtOnce() {
        withSession { session, _ ->
            choose(CarBluetoothMode.CALLS_IN_CARPLAY)
            assertEquals(CarBluetoothMode.CALLS_IN_CARPLAY, AirPlayPersistence.loadCarBluetoothMode(activity))
            assertFalse(prefs().getBoolean("bt_suspend_during_carplay", true))
            assertTrue(text(R.string.car_bluetooth_mode_calls_in_carplay_short) in labels(controls()))
            verify(session, never()).bluetoothSuspendSettingChanged()
            assertFalse(PendingReconnect.isPending(session))
        }
    }

    // The fourth mode touches neither the Bluetooth pause nor needs a reconnect: the controller reads it at each pause.
    @Test fun undoingTheCarsPauseAppliesAtOnce() {
        withSession { session, _ ->
            choose(CarBluetoothMode.UNDO_PAUSE)
            assertEquals(CarBluetoothMode.UNDO_PAUSE, AirPlayPersistence.loadCarBluetoothMode(activity))
            assertTrue(text(R.string.car_bluetooth_mode_undo_pause_short) in labels(controls()))
            verify(session, never()).bluetoothSuspendSettingChanged()
            assertFalse(PendingReconnect.isPending(session))
        }
    }

    @Test fun theChoiceShowsTheModeAndItsNote() {
        val labels = labels(controls())
        assertTrue(labels.toString(), "${text(R.string.car_bluetooth_mode)} · ${text(R.string.car_bluetooth_mode_music_off)}" in labels)
        assertTrue(labels.toString(), text(R.string.car_bluetooth_mode_music_off_short) in labels)
        AirPlayPersistence.saveCarBluetoothMode(activity, CarBluetoothMode.UNTOUCHED)
        assertTrue(text(R.string.car_bluetooth_mode_untouched_short) in labels(controls()))
    }

    @Test fun theDelayChoiceShowsOnlyWhileThePauseIsChosen() {
        assertFalse(labels(controls()).any { it.startsWith(text(R.string.bt_suspend_delay)) })
        AirPlayPersistence.saveCarBluetoothMode(activity, CarBluetoothMode.SUSPEND)
        assertTrue(labels(controls()).any { it.startsWith(text(R.string.bt_suspend_delay)) })
    }

    // The running session follows at once (Bluetooth back on), so neither a reconnect nor the bar.
    @Test fun leavingThePauseAppliesToTheRunningSessionAtOnce() {
        AirPlayPersistence.saveCarBluetoothMode(activity, CarBluetoothMode.SUSPEND)
        withSession { session, stops ->
            choose(CarBluetoothMode.MUSIC_OFF)
            assertEquals(CarBluetoothMode.MUSIC_OFF, AirPlayPersistence.loadCarBluetoothMode(activity))
            verify(session).bluetoothSuspendSettingChanged()
            assertFalse(PendingReconnect.isPending(session))
            assertSame(session, CarPlayBackgroundSession.snapshot()?.controller)
            assertEquals(0, stops())
        }
    }

    // Between the two modes without the pause, the Bluetooth pause is not asked about at all.
    @Test fun leavingTheMusicAloneNeverTouchesThePause() {
        withSession { session, _ ->
            choose(CarBluetoothMode.UNTOUCHED)
            assertEquals(CarBluetoothMode.UNTOUCHED, AirPlayPersistence.loadCarBluetoothMode(activity))
            verify(session, never()).bluetoothSuspendSettingChanged()
            assertFalse(PendingReconnect.isPending(session))
        }
    }

    // Without ADB access nothing pauses now: the mode stays chosen and the bar says it waits for the next connection.
    @Test fun choosingThePauseWithoutAdbAccessShowsTheReconnectBar() {
        withSession { session, stops ->
            activity.adbSwitchGrant = { _, _ -> com.shilapi.xcertplay.adb.LocalAdb.Access.UNREACHABLE }
            choose(CarBluetoothMode.SUSPEND)
            assertEquals(CarBluetoothMode.SUSPEND, AirPlayPersistence.loadCarBluetoothMode(activity))
            // The ADB request runs on its own thread and answers on the main one.
            val deadline = System.currentTimeMillis() + 10_000
            while (ReflectionHelpers.getField<Boolean>(activity, "adbSwitchChangePending") &&
                System.currentTimeMillis() < deadline) {
                Thread.sleep(20)
                shadowOf(Looper.getMainLooper()).idle()
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(PendingReconnect.isPending(session))
            verify(session, never()).bluetoothSuspendSettingChanged()
            assertEquals(0, stops())
        }
    }

    @Test fun aNewDelayNeedsNoReconnect() {
        AirPlayPersistence.saveCarBluetoothMode(activity, CarBluetoothMode.SUSPEND)
        withSession { session, _ ->
            pick(text(R.string.bt_suspend_delay), 3)
            assertEquals(30, AirPlayPersistence.loadBtSuspendDelaySeconds(activity))
            assertFalse(PendingReconnect.isPending(session))
        }
    }

    private fun withSession(check: (CarPlayController, () -> Int) -> Unit) {
        val session = mock(CarPlayController::class.java)
        var stops = 0
        CarPlayBackgroundSession.store(session, mock(AndroidMediaSink::class.java), 800, 480, Any(),
            CarPlaySessionDisplay(800, 480, Surface.ROTATION_0, false, false, 800, 480)) { stops++ }
        CarPlayBackgroundSession.active = true
        try {
            PendingReconnect.clear()
            check(session) { stops }
        } finally {
            CarPlayBackgroundSession.clear()
            PendingReconnect.clear()
        }
    }

    private fun choose(mode: CarBluetoothMode) = pick(text(R.string.car_bluetooth_mode), mode.ordinal)

    private fun pick(title: String, index: Int) {
        descendants(controls()).filterIsInstance<Button>().single { it.text.startsWith("$title · ") }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertEquals(text(R.string.save), dialog.getButton(AlertDialog.BUTTON_POSITIVE).text.toString())
        shadowOf(dialog).clickOnItem(index)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun prefs() = RuntimeEnvironment.getApplication().getSharedPreferences("xcertplay_airplay", 0)
    private fun text(id: Int) = activity.getString(id)
    private fun controls() = LinearLayout(activity).also {
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "carBluetoothControls",
            ReflectionHelpers.ClassParameter.from(LinearLayout::class.java, it))
    }
    private fun descendants(view: View): List<View> = buildList {
        add(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) addAll(descendants(view.getChildAt(index)))
    }
    private fun labels(view: View) = descendants(view).filterIsInstance<android.widget.TextView>().map { it.text.toString() }
}
