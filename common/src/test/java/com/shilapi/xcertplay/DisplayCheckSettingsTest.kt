package com.shilapi.xcertplay

import android.content.Intent
import android.hardware.display.DisplayManager
import android.view.WindowManager
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.setup.CarMake
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBuild
import org.robolectric.shadows.ShadowDisplayManager
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowWindowManagerImpl

/** The display check lives on the Display page and shows each Monjaro screen after one press. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-w1000dp-h700dp")
class DisplayCheckSettingsTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Test fun theCheckIsOnTheDisplayPageAndNamesEveryMonjaroScreen() {
        Settings.Global.putInt(context.contentResolver, Settings.Global.ADB_ENABLED, 1)
        CarMake.save(context, CarMake.GEELY)
        val screen = openDisplaySettings()
        screen.displayCheckDump = { DisplayCheck.Dump(DisplayCheck.Adb.READ, DUMPSYS) }

        assertTrue(texts(screen).any { it.text.toString() == screen.getString(R.string.settings_display_check) })
        texts(screen).single { it.text.toString() == screen.getString(R.string.settings_display_check_run) }.performClick()
        waitFor(screen) { texts(screen).any { it.text.contains(screen.getString(R.string.settings_display_check_center)) } }

        val shown = texts(screen).joinToString("\n") { it.text.toString() }
        assertTrue(shown, "Centre screen: display 0 \"Built-in Screen\", 1920×720, 160 dpi" in shown)
        assertTrue(shown, "Cluster: display 2 \"Cluster\", 1920×1080, 160 dpi" in shown)
        assertTrue(shown, "Passenger screen: not found" in shown)
        assertFalse(shown, "Shown on the centre screen" in shown)
        assertTrue(shown, "HUD: no display of its own; DiPlay draws it on the cluster (display 2) from row 720 down" in shown)
        assertTrue(shown, screen.getString(R.string.settings_display_check_with_adb) in shown)
        assertTrue(shown, "hidden from apps" in shown)
    }

    @Test fun aMonjaroKx11GetsItsPassengerScreenAndTheDisplayShownOnTheCentreScreen() {
        Settings.Global.putInt(context.contentResolver, Settings.Global.ADB_ENABLED, 1)
        CarMake.save(context, CarMake.GEELY)
        ShadowBuild.setModel("KX11")
        val screen = openDisplaySettings()
        screen.displayCheckDump = { DisplayCheck.Dump(DisplayCheck.Adb.READ, MONJARO_KX11) }

        texts(screen).single { it.text.toString() == screen.getString(R.string.settings_display_check_run) }.performClick()
        waitFor(screen) { texts(screen).any { it.text.contains(screen.getString(R.string.settings_display_check_center)) } }

        val summary = texts(screen).single { it.text.startsWith("Centre screen:") }.text.toString()
        assertEquals(listOf(
            "Centre screen: display 0 \"Built-in Screen\", 1920×720, 160 dpi",
            "Cluster: display 2 \"HDMI Screen\", 1920×1080, 320 dpi",
            "Passenger screen: display 3 \"HDMI Screen\", 1920×720, 160 dpi",
            "HUD: no display of its own; DiPlay draws it on the cluster (display 2) from row 720 down",
            "Shown on the centre screen: display 1 \"HDMI Screen\", 1920×720, 213 dpi",
        ), summary.lines())
    }

    @Test fun anotherGeelyWithTheSameNumbersGetsNoPassengerScreen() {
        Settings.Global.putInt(context.contentResolver, Settings.Global.ADB_ENABLED, 1)
        CarMake.save(context, CarMake.GEELY)
        ShadowBuild.setModel("CS11_A4")
        val screen = openDisplaySettings()
        screen.displayCheckDump = { DisplayCheck.Dump(DisplayCheck.Adb.READ, MONJARO_KX11) }

        texts(screen).single { it.text.toString() == screen.getString(R.string.settings_display_check_run) }.performClick()
        waitFor(screen) { texts(screen).any { it.text.contains(screen.getString(R.string.settings_display_check_center)) } }

        val shown = texts(screen).joinToString("\n") { it.text.toString() }
        assertTrue(shown, "Cluster: display 2" in shown)
        assertTrue(shown, "Passenger screen: not found" in shown)
        assertFalse(shown, "Shown on the centre screen" in shown)
    }

    @Test fun withoutAdbTheCheckSaysItSawOnlyTheAppsDisplays() {
        Settings.Global.putInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0)
        val screen = openDisplaySettings()
        var asked = false
        screen.displayCheckDump = { asked = true; DisplayCheck.Dump(DisplayCheck.Adb.READ, DUMPSYS) }

        texts(screen).single { it.text.toString() == screen.getString(R.string.settings_display_check_run) }.performClick()
        waitFor(screen) { texts(screen).any { it.text.contains(screen.getString(R.string.settings_display_check_apps_only)) } }

        assertFalse("no ADB call with debugging off", asked)
        val shown = texts(screen).joinToString("\n") { it.text.toString() }
        assertTrue(shown, "Centre screen: display 0" in shown)
    }

    @Test fun withoutAdbTheTypeAndroidGivesKeepsAMadeDisplayFromAMonjaroRole() {
        Settings.Global.putInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0)
        CarMake.save(context, CarMake.GEELY)
        ShadowBuild.setModel("KX11")
        // Display types: 5 is VIRTUAL (an emulator's or an app's), 2 is a real panel (HDMI, EXTERNAL from Android 10).
        val ids = listOf(5, 2, 2).map { type -> ShadowDisplayManager.addDisplay("w1920dp-h720dp-mdpi", type) }
        assertEquals(listOf(1, 2, 3), ids)
        val screen = openDisplaySettings()
        screen.showDisplayNumbers = { emptyList() }

        texts(screen).single { it.text.toString() == screen.getString(R.string.settings_display_check_run) }.performClick()
        waitFor(screen) { texts(screen).any { it.text.contains(screen.getString(R.string.settings_display_check_apps_only)) } }

        val shown = texts(screen).joinToString("\n") { it.text.toString() }
        assertTrue(shown, "Passenger screen: display 3" in shown)
        assertFalse(shown, "Shown on the centre screen" in shown)
    }

    @Test fun adbThatHasNotApprovedDiPlaySaysSoInsteadOfAskingToTurnItOn() {
        Settings.Global.putInt(context.contentResolver, Settings.Global.ADB_ENABLED, 1)
        val screen = openDisplaySettings()
        screen.displayCheckDump = { DisplayCheck.Dump(DisplayCheck.Adb.NOT_APPROVED) }

        texts(screen).single { it.text.toString() == screen.getString(R.string.settings_display_check_run) }.performClick()
        waitFor(screen) { texts(screen).any { it.text.contains(screen.getString(R.string.settings_display_check_adb_not_approved)) } }

        assertFalse(texts(screen).any { it.text.contains(screen.getString(R.string.settings_display_check_apps_only)) })
    }

    @Test fun onAnotherMakeDisplay2IsNotCalledTheClusterAndTheHudIsNotClaimed() {
        Settings.Global.putInt(context.contentResolver, Settings.Global.ADB_ENABLED, 1)
        CarMake.save(context, CarMake.OTHER)
        val screen = openDisplaySettings()
        screen.displayCheckDump = { DisplayCheck.Dump(DisplayCheck.Adb.READ, DUMPSYS.replace("\"Cluster\"", "\"HDMI Screen\"")) }

        texts(screen).single { it.text.toString() == screen.getString(R.string.settings_display_check_run) }.performClick()
        waitFor(screen) { texts(screen).any { it.text.contains(screen.getString(R.string.settings_display_check_center)) } }

        val shown = texts(screen).joinToString("\n") { it.text.toString() }
        assertTrue(shown, "Cluster: not found" in shown)
        assertTrue(shown, "HUD: not found" in shown)
        assertTrue(shown, "display 2 \"HDMI Screen\"" in shown)
    }

    @Test fun aRunningCheckDisablesItsButtonAndIgnoresAnotherPress() {
        Settings.Global.putInt(context.contentResolver, Settings.Global.ADB_ENABLED, 1)
        val screen = openDisplaySettings()
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        screen.displayCheckDump = {
            calls.incrementAndGet()
            release.await(5, TimeUnit.SECONDS)
            DisplayCheck.Dump(DisplayCheck.Adb.READ, DUMPSYS)
        }

        texts(screen).single { it.text.toString() == screen.getString(R.string.settings_display_check_run) }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val running = texts(screen).single { it.text.toString() == screen.getString(R.string.settings_display_check_running) }
        assertFalse(running.isEnabled)
        running.performClick()
        release.countDown()
        waitFor(screen) { texts(screen).any { it.text.toString() == screen.getString(R.string.settings_display_check_run) && it.isEnabled } }

        assertEquals(1, calls.get())
    }

    @Test fun theCheckPutsNumbersOnTheDisplaysAndSaysWhereToLookForTheHud() {
        Settings.Global.putInt(context.contentResolver, Settings.Global.ADB_ENABLED, 1)
        CarMake.save(context, CarMake.GEELY)
        val screen = openDisplaySettings()
        screen.displayCheckDump = { DisplayCheck.Dump(DisplayCheck.Adb.READ, DUMPSYS) }
        var asked: DisplayCheck.Result? = null
        screen.showDisplayNumbers = { result -> asked = result; listOf(2) }

        texts(screen).single { it.text.toString() == screen.getString(R.string.settings_display_check_run) }.performClick()
        waitFor(screen) { texts(screen).any { it.text.contains(screen.getString(R.string.settings_display_check_numbers_shown, "2", 10)) } }

        assertEquals(DisplayCheck.Adb.READ, asked?.adb)
        assertTrue(texts(screen).any { it.text.contains(screen.getString(R.string.settings_display_check_numbers_hud, 2, 720)) })
    }

    @Test fun closingTheScreenTakesTheNumbersOffTheDisplays() {
        ShadowSettings.setCanDrawOverlays(true)
        val id = ShadowDisplayManager.addDisplay("w1920dp-h720dp")
        val controller = Robolectric.buildActivity(
            DiPlayActivity::class.java,
            Intent(context, DiPlayActivity::class.java).putExtra("page", "settings"),
        ).setup()
        val screen = controller.get()
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(id)
        val windows = Shadow.extract<ShadowWindowManagerImpl>(
            GeelyClusterMap.windowContext(context, display).getSystemService(WindowManager::class.java))
        val before = windows.views.size

        assertEquals(listOf(id), screen.showDisplayNumbers(DisplayCheck.Result(
            listOf(DisplayCheck.Screen(id, "HDMI", 1920, 720, 160, visibleToApps = true)), DisplayCheck.Adb.OFF, geely = false)))
        assertEquals(before + 1, windows.views.size)
        controller.pause().stop().destroy()

        assertEquals(before, windows.views.size)
    }

    private fun openDisplaySettings(): DiPlayActivity {
        val screen = Robolectric.buildActivity(
            DiPlayActivity::class.java,
            Intent(context, DiPlayActivity::class.java).putExtra("page", "settings"),
        ).setup().get()
        descendants(screen.window.decorView).first { candidate ->
            candidate.contentDescription == screen.getString(R.string.settings_open_category,
                screen.getString(R.string.settings_display))
        }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        return screen
    }

    /** The check runs on a worker thread and posts its result to the main thread. */
    private fun waitFor(screen: DiPlayActivity, done: () -> Boolean) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
        throw AssertionError("display check did not finish: " + texts(screen).joinToString(" | ") { it.text })
    }

    private fun texts(screen: DiPlayActivity) = descendants(screen.window.decorView).filterIsInstance<TextView>()

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }

    private companion object {
        val DUMPSYS = """
            Logical Displays: size=2
              Display 0:
                mDisplayId=0
                mBaseDisplayInfo=DisplayInfo{"Built-in Screen", uniqueId "local:0", app 1920 x 720, real 1920 x 720, density 160 (160.0 x 160.0) dpi, type BUILT_IN, state ON, FLAG_SECURE}
              Display 2:
                mDisplayId=2
                mBaseDisplayInfo=DisplayInfo{"Cluster", uniqueId "local:2", app 1920 x 1080, real 1920 x 1080, density 160 (160.0 x 160.0) dpi, type BUILT_IN, state ON}
        """.trimIndent()

        /** A Monjaro KX11's four displays as its `dumpsys display` gives them (Android 9), in English, shortened. */
        val MONJARO_KX11 = """
            Logical Displays: size=4
              Display 0:
                mDisplayId=0
                mBaseDisplayInfo=DisplayInfo{"Built-in Screen", uniqueId "local:0", app 1920 x 720, real 1920 x 720, density 160 (160.0 x 160.0) dpi, type BUILT_IN, state ON, FLAG_SECURE}
              Display 1:
                mDisplayId=1
                mBaseDisplayInfo=DisplayInfo{"HDMI Screen", uniqueId "local:1", app 1920 x 720, real 1920 x 720, density 213 (213.0 x 213.0) dpi, type HDMI, state ON, FLAG_PRESENTATION}
              Display 2:
                mDisplayId=2
                mBaseDisplayInfo=DisplayInfo{"HDMI Screen", uniqueId "local:2", app 1920 x 1080, real 1920 x 1080, density 320 (320.0 x 320.0) dpi, type HDMI, state ON, FLAG_PRESENTATION}
              Display 3:
                mDisplayId=3
                mBaseDisplayInfo=DisplayInfo{"HDMI Screen", uniqueId "local:3", app 1920 x 720, real 1920 x 720, density 160 (160.0 x 160.0) dpi, type HDMI, state ON, FLAG_PRESENTATION}
        """.trimIndent()
    }
}
