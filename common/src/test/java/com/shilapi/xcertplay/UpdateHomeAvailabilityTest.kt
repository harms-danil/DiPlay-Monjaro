package com.shilapi.xcertplay

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.update.GeelyUpdates
import com.shilapi.xcertplay.update.UpdateAvailability
import com.shilapi.xcertplay.update.UpdateChecksumException
import com.shilapi.xcertplay.update.UpdateRelease
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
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

    // 2026-12-23 request: the bar's button updates right there instead of opening About.
    @Test fun updateNowOnTheBarDownloadsAndInstallsInPlace() = withBar { activity ->
        val apk = File.createTempFile("diplay", ".apk")
        val go = CountDownLatch(1)
        val more = CountDownLatch(1)
        activity.findUpdate = { release() }
        activity.fetchUpdate = { _, listener ->
            listener.progress(42)
            more.await(10, TimeUnit.SECONDS)
            listener.progress(43)
            go.await(10, TimeUnit.SECONDS)
            apk
        }
        val installed = mutableListOf<File>()
        activity.apkCheck = { _, _, _ -> null }
        activity.quietInstall = { _, file, _ -> installed += file; true }
        val install = mutableListOf<Runnable>()
        activity.updateInstallWorker = { install += it }

        assertTrue(activity.getString(R.string.update_bar_hint) in barTexts(activity))
        press(activity, R.string.update_bar_now)
        settle { activity.getString(R.string.update_downloading, 42) in barTexts(activity) }
        // A further percent changes the text only: open notes keep their place.
        val shown = bar(activity)
        more.countDown()
        settle { activity.getString(R.string.update_downloading, 43) in barTexts(activity) }
        assertSame(shown, bar(activity))
        assertEquals("home", ReflectionHelpers.getField<String>(activity, "page"))
        // Nothing to press twice while it downloads; the notes stay reachable.
        assertFalse(activity.getString(R.string.update_bar_now) in barTexts(activity))
        assertFalse(activity.getString(R.string.update_bar_later) in barTexts(activity))
        assertTrue(activity.getString(R.string.update_bar_notes_show) in barTexts(activity))

        go.countDown()
        settle { install.isNotEmpty() }
        install.removeAt(0).run()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(apk), installed)
        assertTrue(activity.getString(R.string.update_installing_quietly) in barTexts(activity))
        assertEquals("home", ReflectionHelpers.getField<String>(activity, "page"))
    }

    @Test fun aFailedDownloadSaysWhyOnTheBarAndTriesAgain() = withBar { activity ->
        var tries = 0
        activity.findUpdate = { release() }
        activity.fetchUpdate = { _, _ -> tries += 1; throw UpdateChecksumException("DiPlay.apk") }
        press(activity, R.string.update_bar_now)
        settle { activity.getString(R.string.update_bar_retry) in barTexts(activity) }
        assertTrue(barTexts(activity).toString(), activity.getString(R.string.update_error_corrupt) in barTexts(activity))
        press(activity, R.string.update_bar_retry)
        settle { tries == 2 && activity.getString(R.string.update_bar_retry) in barTexts(activity) }
        assertEquals(2, tries)
    }

    @Test fun aRefusedInstallSaysWhyOnTheBarAndTriesAgain() = withBar { activity ->
        val apk = File.createTempFile("diplay", ".apk")
        var checks = 0
        activity.findUpdate = { release() }
        activity.fetchUpdate = { _, _ -> apk }
        activity.apkCheck = { _, _, _ -> checks += 1; GeelyUpdates.ApkProblem.OTHER_SIGNER }
        activity.updateInstallWorker = { it.run() }
        press(activity, R.string.update_bar_now)
        settle { activity.getString(R.string.update_apk_other_signer) in barTexts(activity) }
        press(activity, R.string.update_bar_retry)
        assertEquals(2, checks)
    }

    // The bar takes over a download About started, instead of a button that does nothing.
    @Test fun updateNowDuringAboutsDownloadFollowsIt() = withBar { activity ->
        val go = CountDownLatch(1)
        var fetches = 0
        val apk = File.createTempFile("diplay", ".apk")
        activity.findUpdate = { release() }
        activity.fetchUpdate = { _, listener -> fetches += 1; listener.progress(7); go.await(10, TimeUnit.SECONDS); apk }
        val install = mutableListOf<Runnable>()
        activity.updateInstallWorker = { install += it }
        ReflectionHelpers.setField(activity, "updateRelease", release())
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "downloadUpdate")
        settle { ReflectionHelpers.getField<Int?>(activity, "updateProgress") == 7 }
        press(activity, R.string.update_bar_now)
        assertTrue(activity.getString(R.string.update_downloading, 7) in barTexts(activity))
        go.countDown()
        settle { install.isNotEmpty() }
        assertEquals(1, fetches)
    }

    // About's own Download only downloads, also after an attempt from the bar.
    @Test fun openingAboutEndsTheBarsAttempt() = withBar { activity ->
        activity.findUpdate = { release() }
        activity.fetchUpdate = { _, _ -> throw UpdateChecksumException("DiPlay.apk") }
        press(activity, R.string.update_bar_now)
        settle { activity.getString(R.string.update_bar_retry) in barTexts(activity) }
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "openAvailableUpdate",
            ReflectionHelpers.ClassParameter(UpdateRelease::class.java, release()))
        assertFalse(ReflectionHelpers.getField<Boolean>(activity, "updateFromBar"))
    }

    // A rollback's install in progress keeps its row: the update must not mix into it.
    @Test fun openingAboutDuringARollbackInstallLeavesItAlone() = withBar { activity ->
        val older = release().copy(tagName = "v1.0.1")
        ReflectionHelpers.setField(activity, "rollbackRelease", older)
        ReflectionHelpers.setField(activity, "updateRelease", older)
        ReflectionHelpers.setField(activity, "quietInstallRunning", true)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "openAvailableUpdate",
            ReflectionHelpers.ClassParameter(UpdateRelease::class.java, release()))
        assertEquals(older, ReflectionHelpers.getField<UpdateRelease?>(activity, "rollbackRelease"))
        assertEquals(older, ReflectionHelpers.getField<UpdateRelease?>(activity, "updateRelease"))
    }

    @Test fun whatsNewOpensTheNotesOnTheBar() = withBar { activity ->
        assertFalse(barTexts(activity).any { "The roller" in it })
        press(activity, R.string.update_bar_notes_show)
        assertTrue(barTexts(activity).toString(), "• The roller pauses the iPhone." in barTexts(activity))
        press(activity, R.string.update_bar_notes_hide)
        assertFalse(barTexts(activity).any { "The roller" in it })
        assertEquals("home", ReflectionHelpers.getField<String>(activity, "page"))
    }

    /** The car build, whose updates install over ADB without a dialog. */
    private fun withBar(check: (DiPlayActivity) -> Unit) {
        // The first screen of the process reads the source from the manifest, which a test build does not have.
        GeelyUpdates.attach(application)
        // The check each start makes would ask GitHub for real and replace the release below.
        UpdateAvailability.saveBackgroundChecksEnabled(application, false)
        GeelyUpdates.configure("harms-danil/DiPlay-Monjaro")
        val files = "https://github.com/harms-danil/DiPlay-Monjaro/releases/download/v99.0.0"
        UpdateAvailability.save(application, release().copy(notes = "- The **roller** pauses the iPhone.",
            apkUrl = "$files/DiPlay.apk", checksumsUrl = "$files/SHA256SUMS.txt"))
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        try {
            check(controller.get())
        } finally {
            controller.pause().stop().destroy()
            GeelyUpdates.configure(null)
        }
    }

    private fun bar(activity: DiPlayActivity) = descendants(activity.window.decorView).single { it.tag == "update_bar" }

    private fun barTexts(activity: DiPlayActivity) =
        descendants(bar(activity)).filterIsInstance<TextView>().map { it.text.toString() }.toList()

    private fun press(activity: DiPlayActivity, text: Int) {
        descendants(bar(activity)).filterIsInstance<TextView>().single { it.text == activity.getString(text) }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun settle(done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!done() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertTrue(done())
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
