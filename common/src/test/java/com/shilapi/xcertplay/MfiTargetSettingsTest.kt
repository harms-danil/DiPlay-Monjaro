package com.shilapi.xcertplay

import android.app.AlertDialog
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.orchestration.MfiTarget
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.util.ReflectionHelpers

/** With the CH341 removed CarPlay cannot connect, so its own menu cannot switch back to Local (#696). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 33], qualifiers = "en", manifest = Config.NONE)
class MfiTargetSettingsTest {
    private lateinit var controller: ActivityController<DiPlayActivity>
    private lateinit var activity: DiPlayActivity
    private lateinit var page: LinearLayout

    @Before fun setUp() {
        controller = Robolectric.buildActivity(DiPlayActivity::class.java)
        activity = controller.get()
        activity.setTheme(android.R.style.Theme_Material_NoActionBar)
        activity.getSharedPreferences("xcertplay_airplay", 0).edit().clear().commit()
        CarPlayBackgroundSession.clear()
        controller.setup().visible()
    }

    @After fun tearDown() {
        controller.pause().stop().destroy()
        CarPlayBackgroundSession.clear()
    }

    @Test fun connectionSetupOffersTheBuiltInCertificateWhileTheCh341IsMissing() {
        AirPlayPersistence.saveMfiTarget(activity, MfiTarget.USB_CH341)
        render(SettingsCategory.CONNECTION)
        assertTrue(views(page).filterIsInstance<TextView>().any { it.text == activity.getString(R.string.settings_mfi_ch341_missing) })
        views(page).filterIsInstance<Button>().single { it.text == activity.getString(R.string.settings_mfi_use_built_in) }.performClick()

        assertEquals(MfiTarget.LOCAL, AirPlayPersistence.loadMfiTarget(activity))
        render(SettingsCategory.CONNECTION)
        assertTrue(views(page).filterIsInstance<TextView>().none { it.text == activity.getString(R.string.settings_mfi_ch341_missing) })
    }

    @Test fun theBuiltInCertificateWithoutAnAdapterShowsNoChoice() {
        AirPlayPersistence.saveMfiTarget(activity, MfiTarget.LOCAL)
        render(SettingsCategory.ADVANCED)
        assertTrue(views(page).filterIsInstance<Button>().none {
            it.text.startsWith(activity.getString(R.string.mfi_certificate_signing_target))
        })
        render(SettingsCategory.CONNECTION)
        assertTrue(views(page).filterIsInstance<Button>().none {
            it.text.startsWith(activity.getString(R.string.mfi_certificate_signing_target))
        })
    }

    @Test fun advancedSwitchesFromCh341BackToBuiltInWithoutConnecting() {
        AirPlayPersistence.saveMfiTarget(activity, MfiTarget.USB_CH341)
        render(SettingsCategory.ADVANCED)
        assertEquals("${activity.getString(R.string.mfi_certificate_signing_target)} · ${activity.getString(R.string.usb_ch341)}",
            targetButton().text.toString())
        assertTrue(views(page).filterIsInstance<TextView>().any {
            it.text == activity.getString(R.string.settings_mfi_target_short)
        })

        val app = shadowOf(activity.application)
        while (app.nextStartedActivity != null || app.nextStartedService != null) Unit
        targetButton().performClick()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertEquals(activity.getString(R.string.local_offline), dialog.listView.adapter.getItem(0))
        dialog.listView.performItemClick(null, 0, 0)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(MfiTarget.LOCAL, AirPlayPersistence.loadMfiTarget(activity))
        // Saving the choice starts nothing: no CarPlay window, no session service, no session.
        assertEquals(null, app.nextStartedActivity)
        assertEquals(null, app.nextStartedService)
        assertTrue(!CarPlayBackgroundSession.hasSession())
        // No adapter plugged in: once on the built-in certificate, the choice is not needed any more.
        page = ReflectionHelpers.getField<ScrollView>(activity, "rootScroll").getChildAt(0) as LinearLayout
        assertTrue(views(page).filterIsInstance<Button>().none {
            it.text.startsWith(activity.getString(R.string.mfi_certificate_signing_target))
        })
    }

    @Test fun expertTargetsSetOutsideTheTwoChoicesAreNotOverwritten() {
        AirPlayPersistence.saveMfiTarget(activity, MfiTarget.REMOTE)
        render(SettingsCategory.ADVANCED)

        assertTrue(views(page).filterIsInstance<Button>().none {
            it.text.startsWith(activity.getString(R.string.mfi_certificate_signing_target))
        })
        assertEquals(MfiTarget.REMOTE, AirPlayPersistence.loadMfiTarget(activity))
    }

    private fun render(category: SettingsCategory) {
        ReflectionHelpers.setField(activity, "page", "settings")
        ReflectionHelpers.setField(activity, "settingsCategory", category)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "render")
        page = ReflectionHelpers.getField<ScrollView>(activity, "rootScroll").getChildAt(0) as LinearLayout
    }

    private fun targetButton() = views(page).filterIsInstance<Button>().single {
        it.text.startsWith(activity.getString(R.string.mfi_certificate_signing_target) + " · ")
    }

    private fun views(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(views(view.getChildAt(index)))
    }
}
