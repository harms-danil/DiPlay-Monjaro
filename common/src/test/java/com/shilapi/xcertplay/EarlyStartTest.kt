package com.shilapi.xcertplay

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.provider.Settings
import com.shilapi.xcertplay.host.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class EarlyStartTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Before fun reset() {
        app.getSharedPreferences("diplay_early_start", Context.MODE_PRIVATE).edit().clear().commit()
        AirPlayPersistence.saveAutoStartOnBoot(app, false)
        Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, 7)
    }

    @Test fun launchesOnlyWithBothSwitchesInsideTheWindow() {
        assertTrue(EarlyStart.shouldLaunch(enabled = true, autoStart = true, sinceBootMillis = 20_000, launchedThisBoot = false))
        assertFalse(EarlyStart.shouldLaunch(enabled = false, autoStart = true, sinceBootMillis = 20_000, launchedThisBoot = false))
        assertFalse(EarlyStart.shouldLaunch(enabled = true, autoStart = false, sinceBootMillis = 20_000, launchedThisBoot = false))
        assertTrue(EarlyStart.shouldLaunch(enabled = true, autoStart = true, sinceBootMillis = 180_000, launchedThisBoot = false))
        assertFalse(EarlyStart.shouldLaunch(enabled = true, autoStart = true, sinceBootMillis = 180_001, launchedThisBoot = false))
        assertFalse(EarlyStart.shouldLaunch(enabled = true, autoStart = true, sinceBootMillis = 20_000, launchedThisBoot = true))
    }

    @Test fun bootIdChangesWithBootCount() {
        assertEquals("count:7", EarlyStart.bootId(app))
        Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, 8)
        assertEquals("count:8", EarlyStart.bootId(app))
    }

    @Test fun aLaunchIsRememberedForThisBootOnly() {
        assertFalse(EarlyStart.launchedThisBoot(app))
        EarlyStart.markLaunched(app)
        assertTrue(EarlyStart.launchedThisBoot(app))
        Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, 8)
        assertFalse(EarlyStart.launchedThisBoot(app))
    }

    @Test fun withoutABootCountTheBootTimeIsUsed() {
        Settings.Global.putString(app.contentResolver, Settings.Global.BOOT_COUNT, null)
        val id = EarlyStart.bootId(app)
        assertTrue(id, id.startsWith("boot:"))
        assertNotEquals("count:7", id)
    }

    @Test fun bootReceiverSkipsAfterAnEarlyLaunch() {
        AirPlayPersistence.saveAutoStartOnBoot(app, true)
        EarlyStart.setEnabled(app, true)
        EarlyStart.markLaunched(app)
        assertFalse(bootLaunches())
    }

    // The boot diagnostic must not read as a boot launch that never finished.
    @Test fun aSkippedBootLaunchSaysEarlyStartOpenedDiPlay() {
        AirPlayPersistence.saveAutoStartOnBoot(app, true)
        EarlyStart.setEnabled(app, true)
        EarlyStart.markLaunched(app)
        bootLaunches()
        val report = StartupDiagnosticSnapshot.report(app)
        assertTrue(report, "launchResult=early-start-launched " in report)
    }

    @Test fun bootReceiverStillLaunchesWhenTheEarlyStartDidNot() {
        AirPlayPersistence.saveAutoStartOnBoot(app, true)
        EarlyStart.setEnabled(app, true)
        assertTrue(bootLaunches())
    }

    // BOOT_COMPLETED can come first, and the listener can connect later in the window: after access is granted,
    // or when Android restarts DiPlay's process after Exit. DiPlay must not open a second time.
    @Test fun theListenerDoesNotReopenDiPlayAfterTheBootLaunch() {
        AirPlayPersistence.saveAutoStartOnBoot(app, true)
        EarlyStart.setEnabled(app, true)
        assertTrue(bootLaunches())
        assertFalse(launches { EarlyStart.onListenerConnected(it, sinceBootMillis = 20_000) })
    }

    @Test fun theListenerLaunchesWhenNothingOpenedDiPlayThisBoot() {
        AirPlayPersistence.saveAutoStartOnBoot(app, true)
        EarlyStart.setEnabled(app, true)
        assertTrue(launches { EarlyStart.onListenerConnected(it, sinceBootMillis = 20_000) })
    }

    private fun bootLaunches(): Boolean = launches { BootReceiver().onReceive(it, Intent(Intent.ACTION_BOOT_COMPLETED)) }

    private fun launches(action: (Context) -> Unit): Boolean {
        var launched = false
        val context = object : ContextWrapper(app) {
            override fun startActivity(intent: Intent) { launched = true }
            override fun getApplicationContext(): Context = this
        }
        action(context)
        return launched
    }

    // The description sends the driver to the boot setting by the name Settings shows it under.
    @Config(qualifiers = "en")
    @Test fun theDescriptionNamesTheBootSettingAsSettingsShowsItInEnglish() = assertNamesTheBootSetting()

    @Config(qualifiers = "ru")
    @Test fun theDescriptionNamesTheBootSettingAsSettingsShowsItInRussian() = assertNamesTheBootSetting()

    private fun assertNamesTheBootSetting() {
        val context = RuntimeEnvironment.getApplication()
        val label = context.getString(R.string.open_after_the_car_starts)
        val text = EarlyStart.description(context)
        assertTrue(text, text.contains(label))
    }
}
