package com.shilapi.xcertplay

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import java.nio.file.Files
import java.nio.file.Paths
import org.junit.After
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
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.util.ReflectionHelpers

/** The car hotspot switches keep one short line and open their longer explanation from an "i" button. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [29], qualifiers = "ru-w960dp-h540dp")
class SettingsDetailsButtonUiTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private var activity: DiPlayActivity? = null

    @After fun tearDown() {
        activity?.finish()
        context.getSharedPreferences("diplay", 0).edit().clear().commit()
        context.getSharedPreferences("xcertplay_airplay", 0).edit().clear().commit()
    }

    @Test fun theHotspotSwitchesOpenTheirDetailsFromAnInfoButton() {
        AirPlayPersistence.saveWirelessEnabled(context, true)
        AirPlayPersistence.saveWirelessHotspotMode(context, WirelessHotspotMode.MANUAL)
        val screen = Robolectric.buildActivity(DiPlayActivity::class.java,
            Intent(context, DiPlayActivity::class.java).putExtra("page", "settings")).setup().get().also { activity = it }
        ReflectionHelpers.setField(screen, "settingsCategory", SettingsCategory.CONNECTION)
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")
        layoutRoot(screen)

        val title = screen.getString(R.string.settings_hotspot_block_forwarding)
        assertFalse(title.contains("экспериментально"))
        // The hotspot card: auto hotspot, hotspot off on exit, iPhone internet on cellular, car Wi-Fi rejoin.
        val hotspot = listOf(R.string.auto_car_hotspot_title, R.string.settings_hotspot_off_on_exit,
            R.string.settings_hotspot_block_forwarding, R.string.settings_hotspot_rejoin_wifi)
            .map { detailsButtonOf(screen, screen.getString(it)) }

        val first = hotspot[2]
        val last = hotspot.last()
        last.requestRectangleOnScreen(Rect(0, 0, last.width, last.height + 120), true)
        layoutRoot(screen)
        assertTrue("Both i buttons should be on screen",
            first.getGlobalVisibleRect(Rect()) && last.getGlobalVisibleRect(Rect()))
        capture(screen.findViewById<ViewGroup>(android.R.id.content).getChildAt(0), "hotspot-card")

        first.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertTrue(dialog.isShowing)
        assertEquals(screen.getString(R.string.settings_hotspot_block_forwarding_details),
            dialog.findViewById<TextView>(android.R.id.message).text.toString())
        dialog.window!!.decorView.let { decor ->
            decor.measure(View.MeasureSpec.makeMeasureSpec(1400, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.AT_MOST))
            decor.layout(0, 0, decor.measuredWidth, decor.measuredHeight)
            capture(decor, "hotspot-details-dialog")
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
    }

    /** Overview's quick settings: opening after the car starts replaces location reporting. A screenshot for review. */
    @Test fun overviewQuickSettingsShowOpeningAfterTheCarStarts() {
        val screen = Robolectric.buildActivity(DiPlayActivity::class.java,
            Intent(context, DiPlayActivity::class.java).putExtra("page", "settings")).setup().get().also { activity = it }
        layoutRoot(screen)
        val titles = descendants(screen.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
        assertTrue(screen.getString(R.string.open_after_the_car_starts) in titles)
        assertFalse(screen.getString(R.string.report_location_to_iphone) in titles)
        val row = descendants(screen.window.decorView).filterIsInstance<TextView>()
            .first { it.text == screen.getString(R.string.open_after_the_car_starts) }
        row.requestRectangleOnScreen(Rect(0, 0, row.width, row.height + 200), true)
        layoutRoot(screen)
        capture(screen.findViewById<ViewGroup>(android.R.id.content).getChildAt(0), "overview-quick-settings")
    }

    /** The home-screen icon sits on the Display page, with one short line and its details behind "i". */
    @Test fun displayPageShowsTheHomeScreenIconWithDetails() {
        val screen = Robolectric.buildActivity(DiPlayActivity::class.java,
            Intent(context, DiPlayActivity::class.java).putExtra("page", "settings")).setup().get().also { activity = it }
        ReflectionHelpers.setField(screen, "settingsCategory", SettingsCategory.DISPLAY)
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")
        layoutRoot(screen)
        val title = screen.getString(R.string.settings_launcher_bubble)
        assertFalse(title.contains("экспериментально"))
        val row = descendants(screen.window.decorView).filterIsInstance<TextView>()
            .last { it.text == title }
        row.requestRectangleOnScreen(Rect(0, 0, row.width, row.height + 200), true)
        layoutRoot(screen)
        capture(screen.findViewById<ViewGroup>(android.R.id.content).getChildAt(0), "display-home-icon")
        assertTrue(screen.getString(R.string.settings_launcher_bubble_short) in
            descendants(screen.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList())
    }

    private fun capture(view: View, name: String) {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        try {
            view.draw(Canvas(bitmap))
            val output = Paths.get("build/reports/settings-details-ui/$name.png")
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

    /** The "i" button in the row whose title is [title]: the title sits in the row's text column. */
    private fun detailsButtonOf(screen: DiPlayActivity, title: String): View {
        val label = descendants(screen.window.decorView).filterIsInstance<TextView>().single { it.text == title }
        return descendants(label.parent.parent as View)
            .single { it.contentDescription == screen.getString(R.string.settings_more_details) }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }
}
