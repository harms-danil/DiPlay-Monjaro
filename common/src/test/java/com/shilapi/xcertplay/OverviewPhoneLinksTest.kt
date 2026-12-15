package com.shilapi.xcertplay

import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.orchestration.MfiTarget
import org.junit.Assert.assertEquals
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** Overview with the side menu: no category links, what is linked to the car now, and what needs attention. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-w1280dp-h720dp-land")
class OverviewPhoneLinksTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private var activity: DiPlayActivity? = null

    @Before fun setUp() = clear()

    @After fun tearDown() {
        activity?.finish()
        AppAppearanceRuntime.resetForTest()
        clear()
    }

    private fun clear() {
        for (name in listOf("diplay", "xcertplay_airplay", "diplay_last_problem")) context.getSharedPreferences(name, 0).edit().clear().commit()
    }

    private fun open(): DiPlayActivity = Robolectric.buildActivity(
        DiPlayActivity::class.java,
        Intent(context, DiPlayActivity::class.java).putExtra("page", "settings"),
    ).setup().get().also { activity = it }

    private fun texts(screen: DiPlayActivity): List<String> =
        descendants(screen.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }

    private fun iphone(): UsbDevice = ReflectionHelpers.newInstance(UsbDevice::class.java).apply {
        ReflectionHelpers.setField(this, "mName", "/dev/bus/usb/001/002")
        ReflectionHelpers.setField(this, "mVendorId", 0x05ac)
        ReflectionHelpers.setField(this, "mProductId", 0x12a8)
        ReflectionHelpers.setField(this, "mInterfaces", emptyArray<android.hardware.usb.UsbInterface>())
    }

    @Test fun theSideMenuReplacesTheCategoryLinks() {
        val screen = open()
        val shown = texts(screen)
        // With the side menu Overview is tiles: the quick settings are there, without their heading.
        assertTrue(shown.toString(), screen.getString(R.string.connect_when_diplay_opens) in shown)
        assertFalse(shown.toString(), screen.getString(R.string.settings_your_setup) in shown)
    }

    @Test fun anIphoneOnACableShowsOnlyWhileItIsIn() {
        val usb = context.getSystemService(UsbManager::class.java)
        val device = iphone()
        val screen = open()
        val line = screen.getString(R.string.settings_phone_usb_connected)
        assertFalse(texts(screen).toString(), line in texts(screen))

        shadowOf(usb).addOrUpdateUsbDevice(device, false)
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "refreshPhoneLinks")
        assertTrue(texts(screen).toString(), line in texts(screen))

        shadowOf(usb).removeUsbDevice(device)
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "refreshPhoneLinks")
        assertFalse(texts(screen).toString(), line in texts(screen))
    }

    @Test fun nothingNeedsAttentionOnACleanSetup() {
        val screen = open()
        assertFalse(screen.getString(R.string.settings_attention_title) in texts(screen))
        assertFalse(screen.getString(R.string.settings_attention_report) in texts(screen))
    }

    @Test fun aMissingCh341AdapterNeedsAttentionAndOneTapFixesIt() {
        AirPlayPersistence.saveMfiTarget(context, MfiTarget.USB_CH341)
        val screen = open()
        assertTrue(texts(screen).toString(), screen.getString(R.string.settings_attention_title) in texts(screen))
        assertTrue(screen.getString(R.string.settings_attention_ch341) in texts(screen))

        descendants(screen.window.decorView).filterIsInstance<TextView>()
            .first { it.text == screen.getString(R.string.settings_attention_use_built_in) }.performClick()
        assertEquals(MfiTarget.LOCAL, AirPlayPersistence.loadMfiTarget(context))
        assertFalse(screen.getString(R.string.settings_attention_title) in texts(screen))
    }

    // CarPlay pauses for the head unit's music only with notification access (the other players' sessions).
    @Test fun audioFocusWithoutNotificationAccessNeedsAttention() {
        AirPlayPersistence.saveAudioFocusEnabled(context, true)
        val screen = open()
        assertTrue(texts(screen).toString(), screen.getString(R.string.settings_attention_media_pause) in texts(screen))
        // Robolectric has no notification access screen: the button opens Connection with "Permissions and help"
        // unfolded, so the ADB command is on screen.
        descendants(screen.window.decorView).filterIsInstance<TextView>()
            .first { it.text == screen.getString(R.string.settings_attention_open_connection) }.performClick()
        val adb = screen.getString(R.string.settings_early_start_adb, EarlyStart.listener(context).flattenToString())
        val command = descendants(screen.window.decorView).filterIsInstance<TextView>().first { it.text.toString() == adb }
        assertTrue(command.isShown)
    }

    @Test fun earlyStartWithoutAccessSaysItOnce() {
        AirPlayPersistence.saveAudioFocusEnabled(context, true)
        AirPlayPersistence.saveAutoStartOnBoot(context, true)
        EarlyStart.setEnabled(context, true)
        val screen = open()
        assertTrue(texts(screen).toString(), screen.getString(R.string.settings_attention_early_start) in texts(screen))
        assertFalse(screen.getString(R.string.settings_attention_media_pause) in texts(screen))
    }

    @Test fun withNotificationAccessNothingIsAsked() {
        AirPlayPersistence.saveAudioFocusEnabled(context, true)
        android.provider.Settings.Secure.putString(context.contentResolver, "enabled_notification_listeners",
            EarlyStart.listener(context).flattenToString())
        try {
            val screen = open()
            assertFalse(texts(screen).toString(), screen.getString(R.string.settings_attention_media_pause) in texts(screen))
        } finally {
            android.provider.Settings.Secure.putString(context.contentResolver, "enabled_notification_listeners", "")
            // NotificationManagerCompat keeps the last list it read: read the empty one, so later tests see no access.
            androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(context)
        }
    }

    @Test fun theLastConnectionProblemOffersAReport() {
        context.getSharedPreferences("diplay_last_problem", 0).edit()
            .putString("problem", "usb:none").putLong("at", System.currentTimeMillis()).commit()
        val screen = open()
        val line = LastConnectionProblem.homeLine(context)!!
        assertTrue(texts(screen).toString(), line in texts(screen))
        assertTrue(screen.getString(R.string.settings_attention_report) in texts(screen))
    }
}
