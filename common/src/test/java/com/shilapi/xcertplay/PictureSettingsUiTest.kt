package com.shilapi.xcertplay

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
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
        PendingReconnect.clear()
    }

    @Test fun theSwitchesSaveWhatTheySay() {
        val screen = open(SettingsCategory.DISPLAY)
        val bars = AirPlayPersistence.loadTemporarySystemBars(context)
        switch(screen, R.string.temporary_system_bars).performClick()
        assertEquals(!bars, AirPlayPersistence.loadTemporarySystemBars(context))
        switch(screen, R.string.hevc_software_decoder).performClick()
        assertTrue(AirPlayPersistence.loadHevcSoftwareDecoderEnabled(context))
        assertFalse(texts(screen).any { it == screen.getString(R.string.rect_fill_disable_safe_area) })
    }

    /** The car's Android 9 has no way to pick a software decoder. */
    @Test @Config(sdk = [28]) fun android9HasNoSoftwareHevcRow() {
        AirPlayPersistence.saveHevcEnabled(context, true)
        val screen = open(SettingsCategory.DISPLAY)
        assertTrue(texts(screen).any { it == screen.getString(R.string.efficient_video) })
        assertFalse(texts(screen).any { it == screen.getString(R.string.hevc_software_decoder) })
    }

    @Test @Config(sdk = [28]) fun theDisplayPage() = draw(open(SettingsCategory.DISPLAY), "settings-display.png")

    @Test fun theVehiclePage() {
        val screen = open(SettingsCategory.VEHICLE)
        assertTrue(texts(screen).any { it == screen.getString(R.string.settings_gesture_fingers_hint) })
        draw(screen, "settings-vehicle.png")
    }

    @Test fun everyNoteSitsTheSameGapUnderItsButton() = checkNoteGaps(1760)

    @Test @Config(qualifiers = "ru-w600dp-h1024dp-mdpi") fun soItDoesOnANarrowScreenWithLargeText() {
        RuntimeEnvironment.setFontScale(1.3f)
        checkNoteGaps(600)
    }

    private fun checkNoteGaps(width: Int) {
        val display = open(SettingsCategory.DISPLAY).also { layOut(it, width) }
        val usual = gap(display, R.string.settings_interface_size_short)
        for (note in listOf(R.string.settings_picture_note, R.string.settings_carplay_dock_short,
            R.string.settings_black_corners_short)) assertEquals(display.getString(note), usual, gap(display, note))
        draw(display, "note-gaps-$width-display.png", width)
        display.finish()
        val vehicle = open(SettingsCategory.VEHICLE).also { layOut(it, width) }
        for (note in listOf(R.string.settings_car_button_short, R.string.settings_gesture_fingers_hint))
            assertEquals(vehicle.getString(note), usual, gap(vehicle, note))
        draw(vehicle, "note-gaps-$width-vehicle.png", width)
        vehicle.finish()
        val reports = open(SettingsCategory.DIAGNOSTICS).also { layOut(it, width) }
        assertEquals("under a row of buttons", usual, gap(reports, R.string.reports_save_to_downloads_diplay))
        draw(reports, "note-gaps-$width-diagnostics.png", width)
    }

    @Test fun aNoteHasTheSameGapToTheNextButton() {
        val display = open(SettingsCategory.DISPLAY).also(::layOut)
        val root = root(display) as ViewGroup
        fun below(note: Int): Int {
            val line = box(root, note(display, note))
            return buttons(root).filter { it.top >= line.bottom }.minOf { it.top } - line.bottom
        }
        assertEquals(below(R.string.settings_picture_note), below(R.string.settings_carplay_dock_short))
    }

    @Test fun anInfoButtonIsNotCutAndTheLastNoteAddsNothingToItsCard() {
        val vehicle = open(SettingsCategory.VEHICLE).also(::layOut)
        val note = note(vehicle, R.string.settings_car_button_short)
        val row = note.parent as ViewGroup
        assertTrue("drawn over the row's padding", !row.clipToPadding && !(row.parent as ViewGroup).clipToPadding)
        val button = row.getChildAt(1) as android.widget.ImageButton
        val middle = (button.top + button.bottom) / 2
        val icon = button.drawable.intrinsicHeight / 2
        assertTrue("the icon is within the row", middle - icon >= 0 && middle + icon <= row.height)
        val usual = toCardEdge(vehicle, R.string.settings_gesture_fingers_hint)
        assertEquals(usual, toCardEdge(vehicle, R.string.settings_car_button_short))
        vehicle.finish()
        // The Location card ends with a row of columns, once something can show the turn hints.
        shadowOf(context.packageManager).installPackage(android.content.pm.PackageInfo().apply { packageName = GeelyHudBroadcasts.MHUD_PACKAGE })
        val location = open(SettingsCategory.NAVIGATION).also(::layOut)
        assertEquals(usual, toCardEdge(location, R.string.settings_turn_hints_short))
    }

    @Test fun theChosenGestureAndCornersAreSaved() {
        val vehicle = open(SettingsCategory.VEHICLE)
        choose(vehicle, R.string.settings_gesture_fingers_label, R.string.settings_gesture_double_tap_option)
        assertEquals(AirPlayPersistence.QUICK_MENU_DOUBLE_TAP, AirPlayPersistence.loadSettingsGestureFingers(context))
        vehicle.finish()
        val display = open(SettingsCategory.DISPLAY)
        choose(display, R.string.black_corner_overlay, R.string.black_corner_overlay_like_panel)
        assertEquals(CarPlayBlackCornerOverlay.LIKE_CAR_PANEL_DP, AirPlayPersistence.loadBlackCornerRadiusDp(context))
    }

    private fun choose(screen: DiPlayActivity, title: Int, option: Int) {
        val button = views(root(screen)).filterIsInstance<android.widget.Button>()
            .single { it.text.startsWith(screen.getString(title) + " · ") }
        button.performClick()
        val dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
        shadowOf(dialog).clickOnItem(shadowOf(dialog).items.indexOf(screen.getString(option)))
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("${screen.getString(title)} · ${screen.getString(option)}", button.text.toString())
    }

    private fun note(screen: DiPlayActivity, text: Int) = views(root(screen)).filterIsInstance<TextView>()
        .single { it.text.startsWith(screen.getString(text)) }

    private fun box(root: ViewGroup, view: View) = android.graphics.Rect(0, 0, view.width, view.height)
        .also { root.offsetDescendantRectToMyCoords(view, it) }

    private fun buttons(root: ViewGroup) = views(root).filterIsInstance<android.widget.Button>()
        .filter { it !is Switch }.map { box(root, it) }.toList()

    /** From the button above a note to its text. */
    private fun gap(screen: DiPlayActivity, note: Int): Int {
        val root = root(screen) as ViewGroup
        val line = box(root, note(screen, note))
        return line.top - buttons(root).filter { it.bottom <= line.top && it.right > line.left }.maxOf { it.bottom }
    }

    /** From the text of a card's last note to the edge of the card. */
    private fun toCardEdge(screen: DiPlayActivity, note: Int): Int {
        val root = root(screen) as ViewGroup
        val text = note(screen, note)
        val card = generateSequence(text.parent as View) { it.parent as? View }.first { it.background != null }
        return box(root, card).bottom - box(root, text).bottom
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
    /** At the car's width and taller than any page. */
    private fun layOut(screen: DiPlayActivity): View = layOut(screen, 1760)
    private fun layOut(screen: DiPlayActivity, width: Int): View = root(screen).also { root ->
        repeat(3) {
            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(PAGE_HEIGHT, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, width, PAGE_HEIGHT)
        }
    }

    /** The whole page, taller than the screen: every row is on the picture. */
    private fun draw(screen: DiPlayActivity, name: String, width: Int = 1760) {
        val destination = System.getenv("DIPLAY_SCREENSHOT_DIR") ?: return
        val root = layOut(screen, width)
        val height = PAGE_HEIGHT
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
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

    private companion object {
        const val PAGE_HEIGHT = 5200
    }
}
