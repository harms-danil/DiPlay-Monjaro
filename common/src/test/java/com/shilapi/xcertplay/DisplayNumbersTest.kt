package com.shilapi.xcertplay

import android.app.Dialog
import android.hardware.display.DisplayManager
import android.os.Looper
import android.view.WindowManager
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowDisplayManager
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowWindowManagerImpl
import org.robolectric.shadow.api.Shadow

/** Each extra display shows its number for a while; the Geely cluster also shows where the HUD part starts. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class DisplayNumbersTest {

    private fun screen(id: Int?, height: Int = 720, apps: Boolean = true) =
        DisplayCheck.Screen(id, "Экран HDMI", 1920, height, 160, type = "HDMI", visibleToApps = apps)

    @Test fun theMonjaroGetsNumbersOnItsExtraDisplaysAndTheHudPartOnTheCluster() {
        val monjaro = DisplayCheck.Result(
            listOf(screen(0), screen(1), screen(2, height = 1080), screen(3), screen(4, apps = false), screen(null)),
            DisplayCheck.Adb.READ, geely = true,
        )

        assertEquals(
            listOf(DisplayNumbers.Target(1, null), DisplayNumbers.Target(2, 720), DisplayNumbers.Target(3, null)),
            DisplayNumbers.targets(monjaro),
        )
    }

    @Test fun noHudPartWithoutAGeelyClusterTallerThanTheDashboard() {
        val otherMake = DisplayCheck.Result(listOf(screen(2, height = 1080)), DisplayCheck.Adb.READ, geely = false)
        val shortCluster = DisplayCheck.Result(listOf(screen(2)), DisplayCheck.Adb.READ, geely = true)

        assertEquals(listOf(DisplayNumbers.Target(2, null)), DisplayNumbers.targets(otherMake))
        assertEquals(listOf(DisplayNumbers.Target(2, null)), DisplayNumbers.targets(shortCluster))
    }

    @Test fun withTheOverlayPermissionTheNumberIsAWindowLikeTheClusterMapAndGoesAway() {
        ShadowSettings.setCanDrawOverlays(true)
        val id = ShadowDisplayManager.addDisplay("w1920dp-h720dp")
        val app = RuntimeEnvironment.getApplication()
        val display = app.getSystemService(DisplayManager::class.java).getDisplay(id)
        val windows = Shadow.extract<ShadowWindowManagerImpl>(
            GeelyClusterMap.windowContext(app, display).getSystemService(WindowManager::class.java))
        var hidden = 0
        val numbers = DisplayNumbers(app) { hidden++ }
        val result = DisplayCheck.Result(listOf(screen(id)), DisplayCheck.Adb.OFF, geely = false)

        assertEquals(listOf(id), numbers.show(result))
        assertEquals(1, windows.views.size)
        assertEquals(null, ShadowDialog.getLatestDialog())
        // A second check while the numbers are up replaces them and starts the 10 s again.
        shadowOf(Looper.getMainLooper()).idleFor(DisplayNumbers.SHOW_MILLIS / 2, TimeUnit.MILLISECONDS)
        numbers.show(result)
        assertEquals(1, windows.views.size)
        shadowOf(Looper.getMainLooper()).idleFor(DisplayNumbers.SHOW_MILLIS - 1, TimeUnit.MILLISECONDS)
        assertEquals(1, windows.views.size)
        assertEquals(0, hidden)
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.MILLISECONDS)
        assertEquals(0, windows.views.size)
        assertEquals(1, hidden)
    }

    @Test fun dismissingRemovesTheNumbersAtOnceWithoutSayingTheyTimedOut() {
        ShadowSettings.setCanDrawOverlays(true)
        val id = ShadowDisplayManager.addDisplay("w1920dp-h1080dp")
        val app = RuntimeEnvironment.getApplication()
        val display = app.getSystemService(DisplayManager::class.java).getDisplay(id)
        val windows = Shadow.extract<ShadowWindowManagerImpl>(
            GeelyClusterMap.windowContext(app, display).getSystemService(WindowManager::class.java))
        var hidden = 0
        val numbers = DisplayNumbers(app) { hidden++ }

        numbers.show(DisplayCheck.Result(listOf(screen(id)), DisplayCheck.Adb.OFF, geely = false))
        numbers.dismiss()
        shadowOf(Looper.getMainLooper()).idleFor(DisplayNumbers.SHOW_MILLIS, TimeUnit.MILLISECONDS)

        assertEquals(0, windows.views.size)
        assertEquals(0, hidden)
    }

    @Test fun theNumberShowsOnTheDisplayAndGoesAwayByItself() {
        val id = ShadowDisplayManager.addDisplay("w1920dp-h720dp")
        val numbers = DisplayNumbers(RuntimeEnvironment.getApplication())

        val shown = numbers.show(DisplayCheck.Result(listOf(screen(id), screen(99)), DisplayCheck.Adb.OFF, geely = false))
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(listOf(id), shown)
        val dialog: Dialog = ShadowDialog.getLatestDialog()
        assertTrue(dialog.isShowing)
        shadowOf(Looper.getMainLooper()).idleFor(DisplayNumbers.SHOW_MILLIS, TimeUnit.MILLISECONDS)
        assertFalse(dialog.isShowing)
    }
}
