package com.shilapi.xcertplay

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.hardware.usb.UsbManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/**
 * CarPlay runs in DiPlay's own task: one DiPlay in the running apps list and Recents, and launchers that show
 * DiPlay's task in a card or a picture-in-picture window (#463, #406, #1003) show CarPlay there.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class CarPlayScreenTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private var settings: ActivityController<DiPlayActivity>? = null
    private val screens = mutableListOf<ActivityController<out CarPlayHostActivity>>()
    private var bootstrapReady = false

    @Before fun setUp() {
        // The CarPlay screen must start without the private MFi identity used by real cars.
        bootstrapReady = ReflectionHelpers.getField(DiPlayBootstrap, "ready")
        ReflectionHelpers.setField(DiPlayBootstrap, "ready", true)
        app.getSharedPreferences("xcertplay_airplay", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("diplay", Context.MODE_PRIVATE).edit().clear().commit()
        CarPlayBackgroundSession.clear()
        ReflectionHelpers.setField(CarPlayScreen, "open", null)
        AirPlayPersistence.overlaySettingsListener = null
    }

    @After fun tearDown() {
        settings?.pause()?.stop()?.destroy()
        screens.forEach { if (!it.get().isDestroyed) it.pause().stop().destroy() }
        CarPlayBackgroundSession.clear()
        ReflectionHelpers.setField(CarPlayScreen, "open", null)
        AirPlayPersistence.overlaySettingsListener = null
        ReflectionHelpers.setField(DiPlayBootstrap, "ready", bootstrapReady)
    }

    @Test fun carPlayHasOneDeclarationInDiPlaysTask() {
        val screen = activityInfo(CarPlayHostActivity::class.java)

        assertEquals(activityInfo(DiPlayActivity::class.java).taskAffinity, screen.taskAffinity)
        assertEquals(app.packageName, screen.taskAffinity)
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TASK, screen.launchMode)
        // USB attachments start it from outside DiPlay.
        assertTrue(screen.exported)
        assertEquals(CarPlayHostActivity::class.java.name, CarPlayScreen.intent(app).component?.className)
    }

    @Test fun theLauncherIconOpensCarPlayInDiPlaysTask() {
        // The launcher icon while a session runs opens CarPlay, the path a card takes after a restart.
        ReflectionHelpers.setField(CarPlayBackgroundSession, "stopAction", { done: () -> Unit -> done() })
        settings = Robolectric.buildActivity(DiPlayActivity::class.java,
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)).create()
        val started = shadowOf(settings!!.get()).nextStartedActivity

        assertEquals(CarPlayHostActivity::class.java.name, started.component?.className)
        assertFalse(started.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test fun theOpenScreenRegistersUntilItCloses() {
        val screen = open(CarPlayHostActivity::class.java)

        assertSame(screen.get(), CarPlayScreen.current())
        screen.pause().stop().destroy()

        assertNull(CarPlayScreen.current())
    }

    @Test fun anIphonePlugInOpensTheScreenItself() {
        val usb = Intent(app, CarPlayHostActivity::class.java)
            .setAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val screen = Robolectric.buildActivity(CarPlayHostActivity::class.java, usb).create()
        screens += screen

        assertFalse(screen.get().isFinishing)
        assertSame(screen.get(), CarPlayScreen.current())
    }

    @Test fun theDiagnosticReportSaysWhereCarPlayRuns() {
        assertEquals("open=none", CarPlayScreen.report())
        val screen = open(CarPlayHostActivity::class.java)

        val report = CarPlayScreen.report()

        assertTrue(report, report.startsWith("open=CarPlayHostActivity task=${screen.get().taskId} "))
        assertTrue(report, report.contains(" multiWindow=false"))
    }

    private fun <T : CarPlayHostActivity> open(type: Class<T>): ActivityController<T> =
        Robolectric.buildActivity(type).setup().also { screens += it }

    private fun activityInfo(type: Class<*>): ActivityInfo =
        app.packageManager.getActivityInfo(ComponentName(app, type), 0)
}
