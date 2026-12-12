package com.shilapi.xcertplay

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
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

/**
 * The home screen's Exit button sits in the header after "Home in the car" (icon only when compact), and
 * Disconnect stays under Choose iPhone, in full, compact, large-font and head-unit layouts.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [29], qualifiers = "ru-w960dp-h540dp")
class HomeExitButtonUiTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private var activity: DiPlayActivity? = null

    @After fun tearDown() {
        activity?.finish()
        context.getSharedPreferences("diplay", 0).edit().clear().commit()
        context.getSharedPreferences("xcertplay_airplay", 0).edit().clear().commit()
    }

    @Test fun exitSitsInTheHeaderOnTheFullHomeScreen() = checkHome("home-exit")

    @Config(qualifiers = "ru-w960dp-h400dp")
    @Test fun exitSitsInTheHeaderOnTheCompactHomeScreen() = checkHome("home-exit-compact", compact = true)

    /** Right-to-left (an Arabic system language shows the English text): the header row and the exit arrow mirror. */
    @Config(qualifiers = "ar-ldrtl-w1760dp-h656dp")
    @Test fun exitSitsInTheHeaderRightToLeft() = checkHome("home-exit-rtl")

    @Config(qualifiers = "ru-w960dp-h540dp")
    @Test fun exitSitsInTheHeaderWithALargeFont() {
        RuntimeEnvironment.setFontScale(1.3f)
        checkHome("home-exit-large-font")
    }

    /** The Monjaro's window (1760x656 dp at density 1, from its CarPlay size): the hero stays whole, Exit shows at the top. */
    @Config(qualifiers = "ru-w1760dp-h656dp")
    @Test fun exitShowsOnTheMonjaroWindow() = checkHeadUnit("home-exit-head-unit")

    /** The same window with a large font. */
    @Config(qualifiers = "ru-w1760dp-h656dp")
    @Test fun exitShowsOnTheMonjaroWindowWithALargeFont() {
        RuntimeEnvironment.setFontScale(1.3f)
        checkHeadUnit("home-exit-head-unit-large-font")
    }

    private fun checkHeadUnit(name: String) {
        val screen = open("home")
        layoutRoot(screen)
        val texts = texts(screen).map { it.text.toString() }
        assertTrue(screen.getString(R.string.your_phone_your_drive) in texts)
        assertTrue(screen.getString(R.string.your_maps_music_and_conversations_carplay_right_here_on_yo) in texts)
        val exit = descendants(screen.window.decorView).single { it.contentDescription == screen.getString(R.string.home_exit) }
        val root = screen.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        val at = IntArray(2).also(exit::getLocationInWindow)
        assertTrue("Exit bottom ${at[1] + exit.height} should fit the ${root.height} px window",
            at[1] + exit.height <= root.height)
        capture(screen, name)
    }

    /** HEVC now lives on the Display page beside the frame rate. */
    @Test fun displayPageHoldsTheHevcSwitch() {
        val screen = open("settings")
        ReflectionHelpers.setField(screen, "settingsCategory", SettingsCategory.DISPLAY)
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "render")
        layoutRoot(screen)
        val row = texts(screen).last { it.text == screen.getString(R.string.efficient_video) }
        row.requestRectangleOnScreen(Rect(0, 0, row.width, row.height + 200), true)
        layoutRoot(screen)
        capture(screen, "display-hevc")
        assertTrue(texts(screen).any { it.text == screen.getString(R.string.settings_hevc_short) })
    }

    private fun checkHome(name: String, compact: Boolean = false) {
        val screen = open("home")
        layoutRoot(screen)
        val buttons = descendants(screen.window.decorView).filterIsInstance<Button>().toList()
        val disconnect = buttons.single { it.text == screen.getString(R.string.disconnect) }
        val exit = descendants(screen.window.decorView).single { it.contentDescription == screen.getString(R.string.home_exit) }
        val choose = buttons.single { it.text == screen.getString(R.string.choose_iphone) }
        val carHome = buttons.single { it.text == screen.getString(R.string.car_home) }
        val card = disconnect.parent as ViewGroup
        assertEquals(card, choose.parent)
        assertEquals(card.indexOfChild(choose) + 1, card.indexOfChild(disconnect))
        val header = exit.parent as ViewGroup
        assertEquals(header, carHome.parent)
        assertEquals(header.indexOfChild(carHome) + 1, header.indexOfChild(exit))
        if (compact) assertTrue(exit is android.widget.ImageButton)
        else assertEquals(screen.getString(R.string.home_exit), (exit as Button).text.toString())
        assertEquals(View.VISIBLE, exit.visibility)
        assertTrue(exit.isEnabled)
        assertTrue("Exit should be on screen", exit.getGlobalVisibleRect(Rect()))
        disconnect.visibility = View.VISIBLE
        layoutRoot(screen)
        capture(screen, name)
        // The page scroll does not apply under Robolectric, so the card is captured too.
        drawToPng(card, "$name-card")
    }

    private fun open(page: String) = Robolectric.buildActivity(DiPlayActivity::class.java,
        Intent(context, DiPlayActivity::class.java).putExtra("page", page)).setup().get().also { activity = it }

    private fun texts(screen: DiPlayActivity) = descendants(screen.window.decorView).filterIsInstance<TextView>().toList()

    private fun capture(screen: DiPlayActivity, name: String) =
        drawToPng(screen.findViewById<ViewGroup>(android.R.id.content).getChildAt(0), name)

    private fun drawToPng(view: View, name: String) {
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

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }
}
