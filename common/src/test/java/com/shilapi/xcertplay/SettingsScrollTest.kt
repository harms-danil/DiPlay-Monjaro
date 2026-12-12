package com.shilapi.xcertplay

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import com.shilapi.xcertplay.host.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
@LooperMode(LooperMode.Mode.PAUSED)
class SettingsScrollTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private var controller: ActivityController<DiPlayActivity>? = null
    private val activity get() = requireNotNull(controller).get()

    @After fun tearDown() {
        CarPlayBackgroundSession.clear()
        controller?.pause()?.stop()?.destroy()
    }

    @Test fun samePageRenderKeepsScrollAndPageChangeStartsAtTop() {
        openSettings()
        val first = layoutRoot()
        first.scrollTo(0, 400)
        val savedY = first.scrollY
        assertTrue(savedY > 0)

        ReflectionHelpers.callInstanceMethod<Unit>(activity, "render")
        val second = layoutRoot()
        assertEquals(savedY, second.scrollY)

        ReflectionHelpers.setField(activity, "settingsCategory", SettingsCategory.ABOUT)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "render")
        val third = layoutRoot()
        assertEquals(0, third.scrollY)
    }

    @Test fun rendersBeforeTheNextLayoutKeepTheScroll() {
        openSettings()
        val first = layoutRoot()
        first.scrollTo(0, 400)
        val savedY = first.scrollY
        assertTrue(savedY > 0)

        // A result arriving behind CarPlay: a stopped window dispatches pre-draw but skips layout.
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "render")
        activity.window.decorView.viewTreeObserver.dispatchOnPreDraw()
        // Back from CarPlay: onNewIntent and onResume both render before the next frame.
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "render")
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "render")

        assertEquals(savedY, layoutRoot().scrollY)
    }

    private fun openSettings() {
        controller = Robolectric.buildActivity(
            DiPlayActivity::class.java,
            Intent(context, DiPlayActivity::class.java).putExtra("page", "settings"),
        ).setup()
        val description = activity.getString(R.string.settings_open_category, activity.getString(R.string.settings_advanced))
        var target = descendants(activity.window.decorView).firstOrNull { it.contentDescription == description }
        if (target == null) {
            activity.onBackPressedDispatcher.onBackPressed()
            target = descendants(activity.window.decorView).first { it.contentDescription == description }
        }
        target.performClick()
    }

    private fun layoutRoot(): ScrollView {
        val decor = activity.window.decorView
        decor.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
        )
        decor.layout(0, 0, 1080, 600)
        return descendants(decor).filterIsInstance<ScrollView>().first()
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }
}
