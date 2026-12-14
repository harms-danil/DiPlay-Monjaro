package com.shilapi.xcertplay

import android.app.AlertDialog
import android.os.Looper
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Switch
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en", manifest = Config.NONE)
class BluetoothSuspendSettingsTest {
    private lateinit var activity: DiPlayActivity

    @Before fun setUp() {
        RuntimeEnvironment.getApplication().getSharedPreferences("xcertplay_airplay", 0).edit().clear().commit()
        activity = Robolectric.buildActivity(DiPlayActivity::class.java).get()
        activity.setTheme(android.R.style.Theme_Material_NoActionBar)
    }

    @Test fun theDelayChoiceShowsOnlyWhileThePauseIsOn() {
        assertFalse(labels(controls()).contains(activity.getString(R.string.bt_suspend_delay)))
        AirPlayPersistence.saveBtSuspendDuringCarplay(activity, true)
        assertTrue(labels(controls()).any { it.startsWith(activity.getString(R.string.bt_suspend_delay)) })
    }

    // The running session follows at once (Bluetooth back on), so neither a reconnect nor the bar.
    @Test fun turningThePauseOffAppliesToTheRunningSessionAtOnce() {
        AirPlayPersistence.saveBtSuspendDuringCarplay(activity, true)
        val session = mock(CarPlayController::class.java)
        var stops = 0
        CarPlayBackgroundSession.store(session, mock(AndroidMediaSink::class.java), 800, 480, Any(),
            CarPlaySessionDisplay(800, 480, Surface.ROTATION_0, false, false, 800, 480)) { stops++ }
        CarPlayBackgroundSession.active = true
        try {
            PendingReconnect.clear()
            switches(controls()).single {
                it.contentDescription == activity.getString(R.string.bt_suspend_during_carplay)
            }.performClick()
            assertFalse(AirPlayPersistence.loadBtSuspendDuringCarplay(activity))
            verify(session).bluetoothSuspendSettingChanged()
            assertFalse(PendingReconnect.isPending(session))
            assertSame(session, CarPlayBackgroundSession.snapshot()?.controller)
            assertEquals(0, stops)
        } finally {
            CarPlayBackgroundSession.clear()
            PendingReconnect.clear()
        }
    }

    // Without ADB access nothing pauses now: the setting stays on and the bar says it waits for the next connection.
    @Test fun turningThePauseOnWithoutAdbAccessShowsTheReconnectBar() {
        val session = mock(CarPlayController::class.java)
        var stops = 0
        CarPlayBackgroundSession.store(session, mock(AndroidMediaSink::class.java), 800, 480, Any(),
            CarPlaySessionDisplay(800, 480, Surface.ROTATION_0, false, false, 800, 480)) { stops++ }
        try {
            PendingReconnect.clear()
            activity.adbSwitchGrant = { _, _ -> com.shilapi.xcertplay.adb.LocalAdb.Access.UNREACHABLE }
            switches(controls()).single {
                it.contentDescription == activity.getString(R.string.bt_suspend_during_carplay)
            }.performClick()
            assertTrue(AirPlayPersistence.loadBtSuspendDuringCarplay(activity))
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
            assertEquals(0, stops)
        } finally {
            CarPlayBackgroundSession.clear()
            PendingReconnect.clear()
        }
    }

    @Test fun aNewDelayNeedsNoReconnect() {
        AirPlayPersistence.saveBtSuspendDuringCarplay(activity, true)
        val session = mock(CarPlayController::class.java)
        CarPlayBackgroundSession.store(session, mock(AndroidMediaSink::class.java), 800, 480, Any(),
            CarPlaySessionDisplay(800, 480, Surface.ROTATION_0, false, false, 800, 480)) { }
        try {
            PendingReconnect.clear()
            val title = activity.getString(R.string.bt_suspend_delay)
            descendants(controls()).filterIsInstance<android.widget.Button>()
                .single { it.text.startsWith(title) }.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val dialog = ShadowAlertDialog.getLatestAlertDialog()
            assertEquals(activity.getString(R.string.save), dialog.getButton(AlertDialog.BUTTON_POSITIVE).text.toString())
            shadowOf(dialog).clickOnItem(3)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(30, AirPlayPersistence.loadBtSuspendDelaySeconds(activity))
            assertFalse(PendingReconnect.isPending(session))
        } finally {
            CarPlayBackgroundSession.clear()
            PendingReconnect.clear()
        }
    }

    private fun controls() = LinearLayout(activity).also {
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "bluetoothSuspendControls",
            ReflectionHelpers.ClassParameter.from(LinearLayout::class.java, it))
    }
    private fun descendants(view: View): List<View> = buildList {
        add(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) addAll(descendants(view.getChildAt(index)))
    }
    private fun labels(view: View) = descendants(view).filterIsInstance<android.widget.TextView>().map { it.text.toString() }
    private fun switches(view: View) = descendants(view).filterIsInstance<Switch>()
}
