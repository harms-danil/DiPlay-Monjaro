package com.shilapi.xcertplay

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.Switch
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.io.FileOutputStream

/** The picture settings that only the menu over CarPlay had before 1.13.0. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "ru-w1760dp-h720dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PictureSettingsUiTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private var activity: DiPlayActivity? = null

    @After fun tearDown() {
        activity?.finish()
        CarPlayBackgroundSession.clear()
        CarPlayBackgroundSession.safeAreaRequested = false
        PendingReconnect.clear()
    }

    @Test fun theSwitchesSaveWhatTheySay() {
        val screen = open(SettingsCategory.DISPLAY)
        val outside = AirPlayPersistence.loadSafeAreaDrawOutside(context)
        switch(screen, R.string.draw_outside_safe_area).performClick()
        assertEquals(!outside, AirPlayPersistence.loadSafeAreaDrawOutside(context))
        val bars = AirPlayPersistence.loadTemporarySystemBars(context)
        switch(screen, R.string.temporary_system_bars).performClick()
        assertEquals(!bars, AirPlayPersistence.loadTemporarySystemBars(context))
        switch(screen, R.string.hevc_software_decoder).performClick()
        assertTrue(AirPlayPersistence.loadHevcSoftwareDecoderEnabled(context))
        assertTrue(texts(screen).any { it == screen.getString(R.string.settings_safe_area_text) })
        switch(screen, R.string.rect_fill_disable_safe_area).performClick()
        assertTrue(AirPlayPersistence.loadMainDisplayDisableSafeArea(context))
        assertTrue("the safe area says it is not used", texts(screen).any { it == screen.getString(R.string.settings_safe_area_unused) })
    }

    @Test fun theSafeAreaNeedsARunningCarPlay() {
        val screen = open(SettingsCategory.DISPLAY)
        button(screen, R.string.settings_safe_area_open).performClick()
        assertFalse(CarPlayBackgroundSession.safeAreaRequested)
        assertEquals(screen.getString(R.string.settings_safe_area_no_session), ShadowToast.getTextOfLatestToast())
        CarPlayBackgroundSession.active = true
        button(screen, R.string.settings_safe_area_open).performClick()
        assertTrue(CarPlayBackgroundSession.safeAreaRequested)
    }

    @Test fun theDisplayPage() = draw(open(SettingsCategory.DISPLAY), "settings-display.png")

    @Test fun theVehiclePage() {
        val screen = open(SettingsCategory.VEHICLE)
        assertTrue(texts(screen).any { it == screen.getString(R.string.settings_car_make_description) })
        draw(screen, "settings-vehicle.png")
    }

    @Test fun aCarOtherThanTheDetectedOneIsPointedOut() {
        val other = context.getString(R.string.settings_car_make_detected_other)
        val geely = context.getString(R.string.settings_car_make_detected_geely)
        com.shilapi.xcertplay.setup.CarMake.save(context, com.shilapi.xcertplay.setup.CarMake.GEELY)
        texts(open(SettingsCategory.VEHICLE)).let { assertTrue(other in it); assertFalse(geely in it) }
        org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build::class.java, "MODEL", "ECARX KX11")
        com.shilapi.xcertplay.setup.CarMake.save(context, com.shilapi.xcertplay.setup.CarMake.OTHER)
        texts(open(SettingsCategory.VEHICLE)).let { assertTrue(geely in it); assertFalse(other in it) }
    }

    private fun open(category: SettingsCategory): DiPlayActivity {
        AirPlayPersistence.saveHevcEnabled(context, true)
        val screen = Robolectric.buildActivity(DiPlayActivity::class.java,
            Intent(context, DiPlayActivity::class.java).putExtra("page", "settings")).setup().get().also { activity = it }
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "openSettingsCategory",
            ReflectionHelpers.ClassParameter(SettingsCategory::class.java, category))
        return screen
    }

    private fun root(screen: DiPlayActivity) = screen.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
    private fun texts(screen: DiPlayActivity) = views(root(screen)).filterIsInstance<TextView>().map { it.text.toString() }.toList()
    private fun switch(screen: DiPlayActivity, title: Int) = views(root(screen)).filterIsInstance<Switch>()
        .single { it.contentDescription == screen.getString(title) }
    private fun button(screen: DiPlayActivity, text: Int) = views(root(screen)).filterIsInstance<Button>()
        .single { it.text == screen.getString(text) }

    /** The whole page, taller than the screen: every row is on the picture. */
    private fun draw(screen: DiPlayActivity, name: String) {
        val destination = System.getenv("DIPLAY_SCREENSHOT_DIR") ?: return
        val root = root(screen)
        val height = 5200
        repeat(3) {
            root.measure(View.MeasureSpec.makeMeasureSpec(1760, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 1760, height)
        }
        val bitmap = Bitmap.createBitmap(1760, height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val file = File(destination, name)
        check(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs())
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private fun views(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(views(view.getChildAt(index)))
    }
}
