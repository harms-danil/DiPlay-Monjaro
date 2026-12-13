package com.shilapi.xcertplay

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import java.nio.file.Files
import java.nio.file.Paths
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

/** The Experiments page and its rail item on the Monjaro window, a phone-size window, large text and right-to-left. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [29])
class ExperimentsPageUiTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private var activity: DiPlayActivity? = null

    @After fun tearDown() {
        activity?.finish()
        RuntimeEnvironment.setFontScale(1f)
        context.getSharedPreferences("diplay", 0).edit().clear().commit()
        context.getSharedPreferences("xcertplay_airplay", 0).edit().clear().commit()
    }

    @Test @Config(qualifiers = "ru-w1760dp-h656dp")
    fun fullMonjaroWindow() = capture("full-ru", 1f)

    @Test @Config(qualifiers = "ru-w1760dp-h656dp")
    fun fullMonjaroWindowLargeFont() = capture("full-ru-large-font", 1.3f)

    @Test @Config(qualifiers = "ru-w400dp-h800dp")
    fun compactWindowLargeFont() = capture("compact-ru-large-font", 1.3f)

    @Test @Config(qualifiers = "ar-ldrtl-w1760dp-h656dp")
    fun fullWindowArabicRtl() = capture("full-ar-rtl", 1.3f)

    private fun capture(name: String, fontScale: Float) {
        RuntimeEnvironment.setFontScale(fontScale)
        AirPlayPersistence.saveSpeechWithout8And16Khz(context, true)
        AirPlayPersistence.saveExternalController(context, true)
        // The 1.0.14 experiments, open with their own rows.
        ScreenGestureSettings.setEnabled(context, true)
        ScreenGestureSettings.setAction(context, ScreenGestureSlot.LONG_PRESS, ScreenGestureAction.DIM)
        MConfigCommands.setEnabled(context, true)
        val screen = Robolectric.buildActivity(DiPlayActivity::class.java,
            Intent(context, DiPlayActivity::class.java).putExtra("page", "settings")).setup().get().also { activity = it }
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "openSettingsCategory",
            ReflectionHelpers.ClassParameter(SettingsCategory::class.java, SettingsCategory.EXPERIMENTS))
        layoutRoot(screen)
        val root = screen.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        val turnOffAll = descendants(root).filterIsInstance<TextView>()
            .single { it.text == screen.getString(R.string.settings_experiments_turn_off_all) }
        assertTrue("Turn off all should be on the first screen", turnOffAll.getGlobalVisibleRect(Rect()))
        val on = Experiments.enabled(screen, com.shilapi.xcertplay.setup.CarMake.current(screen)).size
        assertTrue(descendants(root).filterIsInstance<TextView>()
            .any { it.text == screen.getString(R.string.settings_experiments_enabled, on) })
        draw(root, name)

        // The whole page, every group, at its full height.
        val page = descendants(root).filterIsInstance<ScrollView>()
            .filter { it !== ReflectionHelpers.getField<ScrollView?>(screen, "settingsRailScroll") }
            .maxBy { it.width }
            .getChildAt(0)
        draw(page, "$name-page")
        val rail = ReflectionHelpers.getField<ScrollView?>(screen, "settingsRailScroll")
        if (rail != null) {
            val badge = descendants(rail).filterIsInstance<TextView>()
                .single { it.tag == DiPlayActivity.EXPERIMENT_COUNT_BADGE_TAG }
            assertEquals(on.toString(), badge.text.toString())
            assertTrue("The rail badge should be visible", badge.getGlobalVisibleRect(Rect()))
        }
    }

    private fun draw(view: View, name: String) {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        try {
            view.draw(Canvas(bitmap))
            val output = Paths.get("build/reports/settings-details-ui/experiments-$name.png")
            Files.createDirectories(output.parent)
            Files.newOutputStream(output).use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
    }

    private fun layoutRoot(screen: DiPlayActivity) {
        val root = screen.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        val metrics = screen.resources.displayMetrics
        root.measure(View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, metrics.widthPixels, metrics.heightPixels)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }
}
