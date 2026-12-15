package com.shilapi.xcertplay

import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.update.UpdateAvailability
import com.shilapi.xcertplay.update.UpdateRelease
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
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-w900dp-h600dp-land")
class UpdateHomeAvailabilityTest {
    private val application: Application = RuntimeEnvironment.getApplication()

    @After fun clear() = UpdateAvailability.clearAllForTest(application)

    @Test fun cachedUpdateAppearsBelowTheVersionAndOpensTheExistingDownloadFlow() {
        val release = release()
        UpdateAvailability.save(application, release)
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()
        val text = activity.getString(R.string.update_available_home)
        val update = descendants(activity.window.decorView).filterIsInstance<TextView>()
            .single { it.text == text }

        assertTrue(update.isClickable)
        assertTrue(update.isFocusable)
        assertEquals(DiPlayPalette.DARK.warning, update.currentTextColor)
        update.performClick()

        assertEquals(SettingsCategory.ABOUT, ReflectionHelpers.getField<SettingsCategory>(activity, "settingsCategory"))
        assertTrue(descendants(activity.window.decorView).filterIsInstance<TextView>().any {
            it.text == activity.getString(R.string.update_download)
        })
        controller.pause().stop().destroy()
    }

    @Test fun theUpdateBarOffersNowOrLaterAndLaterHidesItForThatRelease() {
        val release = release()
        UpdateAvailability.save(application, release)
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()
        fun bar() = descendants(activity.window.decorView).singleOrNull { it.tag == "update_bar" }
        val title = activity.getString(R.string.update_bar_title, release.tagName.removePrefix("v"))
        assertTrue(descendants(bar()!!).filterIsInstance<TextView>().any { it.text == title })

        descendants(bar()!!).filterIsInstance<TextView>()
            .single { it.text == activity.getString(R.string.update_bar_later) }.performClick()
        assertEquals(null, bar())
        assertTrue(UpdateAvailability.postponed(application, release.tagName))
        // The home page's own "update available" stays: the way to it after "Later".
        assertTrue(descendants(activity.window.decorView).filterIsInstance<TextView>().any {
            it.text == activity.getString(R.string.update_available_home)
        })
        controller.pause().stop().destroy()
    }

    @Test fun updateNowOnTheBarOpensTheDownloadFlow() {
        UpdateAvailability.save(application, release())
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()
        descendants(activity.window.decorView).filterIsInstance<TextView>()
            .first { it.text == activity.getString(R.string.update_bar_now) }.performClick()
        assertEquals(SettingsCategory.ABOUT, ReflectionHelpers.getField<SettingsCategory>(activity, "settingsCategory"))
        controller.pause().stop().destroy()
    }

    @Config(sdk = [29], qualifiers = "en-w400dp-h900dp-port")
    @Test fun cachedUpdateKeepsAnArmLengthTargetInCompactHome() {
        val release = release()
        UpdateAvailability.save(application, release)
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()
        val update = descendants(activity.window.decorView).filterIsInstance<TextView>().single {
            it.text == activity.getString(R.string.update_available_home)
        }

        assertTrue(update.minHeight >= (48 * activity.resources.displayMetrics.density).toInt())
        assertTrue(update.isClickable)
        controller.pause().stop().destroy()
    }

    @Test fun anUpdateFoundWhileDiPlayWasInTheBackgroundShowsWhenHomeReturns() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()
        val text = activity.getString(R.string.update_available_home)
        fun shown() = descendants(activity.window.decorView).filterIsInstance<TextView>().any { it.text == text }
        assertFalse(shown())

        // The check after opening finds a release while CarPlay is in front.
        controller.pause().stop()
        UpdateAvailability.save(application, release())
        controller.start().resume()

        assertTrue(shown())
        controller.pause().stop().destroy()
    }

    private fun release() = UpdateRelease(
        tagName = "v99.0.0",
        apkName = "DiPlay.apk",
        apkUrl = "https://example.com/DiPlay.apk",
        checksumsUrl = "https://example.com/SHA256SUMS.txt",
    )

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) {
            yieldAll(descendants(view.getChildAt(index)))
        }
    }
}
