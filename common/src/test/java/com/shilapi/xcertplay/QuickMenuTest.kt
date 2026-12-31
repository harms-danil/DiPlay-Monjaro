package com.shilapi.xcertplay

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import java.nio.file.Files
import java.nio.file.Paths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The quick menu with everything a Monjaro's session can put into it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QuickMenuTest {
    @Test @Config(sdk = [29], qualifiers = "ru-w1760dp-h656dp-land") fun allOfItIsOnTheCarsScreen() = verify(scrolls = false)

    @Test @Config(sdk = [29], qualifiers = "ru-w880dp-h328dp-land") fun itScrollsWithTheCarsLargeInterface() = verify(scrolls = true)

    @Test @Config(sdk = [29], qualifiers = "ru-w320dp-h600dp") fun itsButtonsFitANarrowScreen() = verify(scrolls = true)

    @Test @Config(sdk = [29], qualifiers = "ar-ldrtl-w320dp-h600dp") fun itsButtonsFitANarrowScreenRightToLeft() = verify(scrolls = true)

    private fun menu(activity: Activity, look: HudLook, night: Boolean) = QuickMenu(activity, DiPlayPalette.DARK, QuickMenu.Actions(
        status = "CarPlay",
        mapPlaces = GeelyClusterMap.Place.entries, mapPlace = GeelyClusterMap.Place.HUD, moveMap = {},
        hudLook = look, setHudLook = {}, betweenDials = true, setBetweenDials = {}, mapReshaped = true,
        sidePanelShown = false, sidePanel = {}, dimmed = false, dim = {}, night = night, dayNight = {},
        fullScreen = false, toggleFullScreen = {}, reconnect = {}, settings = {}, disconnect = {}, close = {}))

    // A light map stays as bright as it was: without a word the choice seems not to work.
    @Test @Config(sdk = [29], qualifiers = "ru-w1760dp-h656dp-land") fun aDarkenedLookOnALightMapNamesTheNightLook() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        for (look in HudLook.entries) for (night in listOf(true, false)) {
            val told = views(menu(activity, look, night)).filterIsInstance<TextView>()
                .any { activity.getString(R.string.quick_menu_hud_look_light) in it.text }
            assertEquals("$look, night $night", look != HudLook.FULL && !night, told)
        }
    }

    private fun verify(scrolls: Boolean) {
        RuntimeEnvironment.setFontScale(1.3f)
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val menu = menu(activity, HudLook.ROUTE, night = false)
        val metrics = activity.resources.displayMetrics
        menu.measure(View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.EXACTLY))
        menu.layout(0, 0, metrics.widthPixels, metrics.heightPixels)
        val panel = menu.getChildAt(0) as ScrollView
        assertEquals("${panel.getChildAt(0).height} in ${panel.height}", scrolls, panel.getChildAt(0).height > panel.height)
        assertTrue(panel.top >= 0 && panel.bottom <= metrics.heightPixels)
        val names = HudLook.entries.map { it.label } + listOf(R.string.settings_cluster_place_whole, R.string.settings_cluster_place_dials,
            R.string.quick_menu_map_hud, R.string.quick_menu_map_cluster, R.string.quick_menu_map_off)
        for (name in names.map(activity::getString)) {
            val button = views(menu).filterIsInstance<Button>().single { it.text.toString() == name }
            val words = button.layout.run { (0 until lineCount).map { button.text.substring(getLineStart(it), getLineEnd(it)).trim() } }
            assertTrue("no word is broken: $words", words.joinToString(" ") == name)
        }
        System.getenv("DIPLAY_SCREENSHOT_DIR")?.let { folder ->
            val bitmap = Bitmap.createBitmap(menu.width, menu.height, Bitmap.Config.ARGB_8888)
            menu.draw(Canvas(bitmap))
            val name = activity.resources.configuration.let { "quick-menu-${it.locales[0].language}-${it.screenWidthDp}.png" }
            Files.newOutputStream(Files.createDirectories(Paths.get(folder)).resolve(name)).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun views(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(views(view.getChildAt(index)))
    }
}
