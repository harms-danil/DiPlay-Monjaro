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

/** The home screen's Exit button sits right under Disconnect, in full, compact and large-font layouts. */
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

    @Test fun exitFollowsDisconnectOnTheFullHomeScreen() = checkHome("home-exit")

    @Config(qualifiers = "ru-w960dp-h400dp")
    @Test fun exitFollowsDisconnectOnTheCompactHomeScreen() = checkHome("home-exit-compact")

    @Config(qualifiers = "ru-w960dp-h540dp")
    @Test fun exitFollowsDisconnectWithALargeFont() {
        RuntimeEnvironment.setFontScale(1.3f)
        checkHome("home-exit-large-font")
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

    private fun checkHome(name: String) {
        val screen = open("home")
        layoutRoot(screen)
        val buttons = descendants(screen.window.decorView).filterIsInstance<Button>().toList()
        val disconnect = buttons.single { it.text == screen.getString(R.string.disconnect) }
        val exit = buttons.single { it.text == screen.getString(R.string.home_exit) }
        val card = disconnect.parent as ViewGroup
        assertEquals(card, exit.parent)
        assertEquals(card.indexOfChild(disconnect) + 1, card.indexOfChild(exit))
        assertEquals(View.VISIBLE, exit.visibility)
        assertTrue(exit.isEnabled)
        scrollTo(exit)
        layoutRoot(screen)
        assertTrue("Exit should be on screen", exit.getGlobalVisibleRect(Rect()))
        capture(screen, name)
        // The page scroll does not apply under Robolectric, so the whole card is captured too.
        drawToPng(card, "$name-card")
    }

    /** Scrolls the page so [view]'s bottom sits near the bottom of its scroll container. */
    private fun scrollTo(view: View) {
        var top = 0
        var current: View = view
        while (true) {
            val parent = current.parent as? View ?: return
            top += current.top
            if (parent is android.widget.ScrollView) {
                parent.scrollTo(0, (top + view.height + 24 - parent.height).coerceAtLeast(0))
                return
            }
            current = parent
        }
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
