package com.shilapi.xcertplay

import android.app.AlertDialog
import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.update.GeelyUpdates
import com.shilapi.xcertplay.update.UpdateAvailability
import com.shilapi.xcertplay.update.UpdateChecksumException
import com.shilapi.xcertplay.update.UpdateCatalog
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

    @Test fun cachedUpdateAppearsBelowTheVersionAndOpensTheWindow() {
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
        pressWindow(activity, R.string.update_window_later)
        assertEquals(null, window(activity))
        press(update)
        assertTrue(window(activity) != null)
        assertEquals("home", ReflectionHelpers.getField<String>(activity, "page"))
        controller.pause().stop().destroy()
    }

    // 2026-12-23 requests: the window opens by itself once for a release; after that the bar offers it.
    @Test fun theWindowOpensOnceAndLaterLeavesTheBar() = withUpdate { activity ->
        assertEquals(activity.getString(R.string.update_window_title, "99.0.0"), title(activity))
        assertTrue(windowTexts(activity).toString(), "• The roller pauses the iPhone." in windowTexts(activity))
        assertTrue(activity.getString(R.string.update_bar_hint) in windowTexts(activity))
        pressWindow(activity, R.string.update_window_later)
        assertEquals(null, window(activity))
        assertTrue(UpdateAvailability.announced(application, "v99.0.0"))
        assertFalse("the bar is hidden by its own button only", UpdateAvailability.postponed(application, "v99.0.0"))

        val again = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        assertEquals("once for a release", null, window(again.get()))
        again.pause().stop().destroy()

        // On the home page and in Settings alike.
        assertTrue(bar(activity) != null)
        openSettings(activity)
        pressBar(activity, R.string.update_bar_now)
        assertTrue(window(activity) != null)
        pressWindow(activity, R.string.update_window_later)
        pressBar(activity, R.string.update_bar_hide)
        assertEquals(null, bar(activity))
        assertTrue(UpdateAvailability.postponed(application, "v99.0.0"))
        // Hidden on the home page too, where "update available" stays until the update is installed.
        ReflectionHelpers.setField(activity, "page", "home")
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "render")
        assertEquals(null, bar(activity))
        assertTrue(activity.getString(R.string.update_available_home) in texts(activity.window.decorView))

        // A newer release opens the window and brings the bar back.
        UpdateAvailability.save(application, carRelease("v99.0.1"))
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "onPause")
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "onResume")
        assertEquals(activity.getString(R.string.update_window_title, "99.0.1"), title(activity))
        assertTrue(bar(activity) != null)
    }

    // As long as the real CHANGELOG sections get: the whole text is in the window, and it scrolls to its last line.
    @Test @Config(qualifiers = "w1173dp-h437dp-land-hdpi") fun longChangesScrollToTheirEnd() = withUpdate { activity ->
        pressWindow(activity, R.string.update_window_later)
        val changes = List(40) { "- Change number $it takes the best part of a whole line in the update window." }.joinToString("\n")
        UpdateAvailability.save(application, carRelease("v99.0.1").copy(notes = UpdateCatalog.notes(changes)))
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "onPause")
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "onResume")
        val scroll = descendants(window(activity)!!).filterIsInstance<LimitedScrollView>().single()
        val text = scroll.getChildAt(0) as TextView
        assertTrue(text.text.toString(), text.text.endsWith("• Change number 39 takes the best part of a whole line in the update window."))
        val spec = { size: Int, mode: Int -> View.MeasureSpec.makeMeasureSpec(size, mode) }
        scroll.measure(spec(900, View.MeasureSpec.EXACTLY), spec(0, View.MeasureSpec.UNSPECIFIED))
        scroll.layout(0, 0, scroll.measuredWidth, scroll.measuredHeight)
        assertTrue(scroll.canScrollVertically(1))
        scroll.scrollTo(0, text.height)
        assertFalse(scroll.canScrollVertically(1))
        assertTrue("the last line is in view", text.layout.getLineBottom(text.lineCount - 1) <= scroll.scrollY + scroll.height)
    }

    // CarPlay came in front before the driver answered: that was not "Later".
    @Test fun aWindowNobodyAnsweredOpensAgain() = withUpdate { activity ->
        assertTrue(window(activity) != null)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "closeUpdateWindow")
        val again = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        assertTrue(window(again.get()) != null)
        again.pause().stop().destroy()
    }

    @Test fun nothingOpensWhileAnotherScreenIsInFront() {
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        val activity = controller.get()
        controller.pause()
        ReflectionHelpers.setField(activity, "availableUpdate", release())
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "announceUpdate")
        assertEquals(null, window(activity))
        controller.stop().destroy()
    }

    @Test fun theWindowDownloadsAndInstallsInPlace() = withUpdate { activity ->
        val apk = File.createTempFile("diplay", ".apk")
        val go = CountDownLatch(1)
        val more = CountDownLatch(1)
        activity.findUpdate = { carRelease() }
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
        // CarPlay runs, but the driver watches the window: nothing more to ask.
        activity.carPlayRunning = { true }

        pressWindow(activity, R.string.update_window_start)
        settle { activity.getString(R.string.update_downloading, 42) in windowTexts(activity) }
        val shown = window(activity)
        assertEquals(42, progress(activity).progress)
        assertFalse(progress(activity).isIndeterminate)
        more.countDown()
        settle { activity.getString(R.string.update_downloading, 43) in windowTexts(activity) }
        // The same views: the changes keep their scroll.
        assertSame(shown, window(activity))
        assertFalse("nothing to press twice", windowButton(activity, R.string.update_window_start).isEnabled)

        go.countDown()
        settle { install.isNotEmpty() }
        install.removeAt(0).run()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(apk), installed)
        assertTrue(activity.getString(R.string.update_installing_quietly) in windowTexts(activity))
        assertEquals("home", ReflectionHelpers.getField<String>(activity, "page"))
    }

    // Behind "Later" the download goes on; an install would restart CarPlay, so it waits for the bar's button.
    @Test fun aHiddenDownloadWaitsForTheDriverWhileCarPlayRuns() = withUpdate { activity ->
        val go = CountDownLatch(1)
        val apk = File.createTempFile("diplay", ".apk")
        activity.findUpdate = { carRelease() }
        activity.fetchUpdate = { _, listener -> listener.progress(7); go.await(10, TimeUnit.SECONDS); apk }
        val install = mutableListOf<Runnable>()
        activity.updateInstallWorker = { install += it }
        activity.carPlayRunning = { true }
        openSettings(activity)
        pressWindow(activity, R.string.update_window_start)
        settle { activity.getString(R.string.update_downloading, 7) in windowTexts(activity) }
        pressWindow(activity, R.string.update_window_later)
        assertTrue(activity.getString(R.string.update_downloading, 7) in barTexts(activity))
        assertFalse("not while it downloads", activity.getString(R.string.update_bar_hide) in barTexts(activity))
        pressBar(activity, R.string.update_bar_open)
        assertTrue(activity.getString(R.string.update_downloading, 7) in windowTexts(activity))
        pressWindow(activity, R.string.update_window_later)
        go.countDown()
        settle { activity.getString(R.string.update_ready) in barTexts(activity) }
        assertEquals(0, install.size)
        pressBar(activity, R.string.update_window_install)
        assertEquals(1, install.size)
    }

    @Test fun aHiddenDownloadInstallsByItselfWithoutCarPlay() = withUpdate { activity ->
        val go = CountDownLatch(1)
        val apk = File.createTempFile("diplay", ".apk")
        activity.findUpdate = { carRelease() }
        activity.fetchUpdate = { _, _ -> go.await(10, TimeUnit.SECONDS); apk }
        val install = mutableListOf<Runnable>()
        activity.updateInstallWorker = { install += it }
        activity.carPlayRunning = { false }
        pressWindow(activity, R.string.update_window_start)
        pressWindow(activity, R.string.update_window_later)
        go.countDown()
        settle { install.isNotEmpty() }
    }

    @Test fun aFailedDownloadSaysWhyAndTriesAgain() = withUpdate { activity ->
        var tries = 0
        activity.findUpdate = { carRelease() }
        activity.fetchUpdate = { _, _ -> tries += 1; throw UpdateChecksumException("DiPlay.apk") }
        pressWindow(activity, R.string.update_window_start)
        settle { activity.getString(R.string.update_bar_retry) in windowTexts(activity) }
        assertTrue(activity.getString(R.string.update_error_corrupt) in windowTexts(activity))
        pressWindow(activity, R.string.update_bar_retry)
        settle { tries == 2 && activity.getString(R.string.update_bar_retry) in windowTexts(activity) }
        // Hidden, the bar says the same.
        pressWindow(activity, R.string.update_window_later)
        openSettings(activity)
        assertTrue(activity.getString(R.string.update_error_corrupt) in barTexts(activity))
        pressBar(activity, R.string.update_bar_retry)
        settle { tries == 3 }
    }

    @Test fun aRefusedInstallSaysWhyAndTriesAgain() = withUpdate { activity ->
        val apk = File.createTempFile("diplay", ".apk")
        var checks = 0
        activity.findUpdate = { carRelease() }
        activity.fetchUpdate = { _, _ -> apk }
        activity.apkCheck = { _, _, _ -> checks += 1; GeelyUpdates.ApkProblem.OTHER_SIGNER }
        activity.updateInstallWorker = { it.run() }
        pressWindow(activity, R.string.update_window_start)
        settle { activity.getString(R.string.update_apk_other_signer) in windowTexts(activity) }
        pressWindow(activity, R.string.update_bar_retry)
        assertEquals(2, checks)
    }

    // The release was taken back meanwhile: the window has nothing left to offer.
    @Test fun aReleaseThatIsGoneClosesTheWindow() = withUpdate { activity ->
        activity.findUpdate = { null }
        pressWindow(activity, R.string.update_window_start)
        settle { window(activity) == null }
    }

    // The window takes over a download About started, instead of a button that does nothing.
    @Test fun theWindowFollowsAboutsDownload() = withUpdate { activity ->
        val go = CountDownLatch(1)
        var fetches = 0
        val apk = File.createTempFile("diplay", ".apk")
        activity.findUpdate = { carRelease() }
        activity.fetchUpdate = { _, listener -> fetches += 1; listener.progress(7); go.await(10, TimeUnit.SECONDS); apk }
        val install = mutableListOf<Runnable>()
        activity.updateInstallWorker = { install += it }
        ReflectionHelpers.setField(activity, "updateRelease", carRelease())
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "downloadUpdate")
        settle { ReflectionHelpers.getField<Int?>(activity, "updateProgress") == 7 }
        pressWindow(activity, R.string.update_window_start)
        assertTrue(activity.getString(R.string.update_downloading, 7) in windowTexts(activity))
        go.countDown()
        settle { install.isNotEmpty() }
        assertEquals(1, fetches)
    }

    // A rollback's install in progress keeps its row: the update must not mix into it.
    @Test fun updateAvailableDuringARollbackInstallShowsTheRollback() = withUpdate { activity ->
        val older = release().copy(tagName = "v1.0.1")
        ReflectionHelpers.setField(activity, "rollbackRelease", older)
        ReflectionHelpers.setField(activity, "updateRelease", older)
        ReflectionHelpers.setField(activity, "quietInstallRunning", true)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "openAvailableUpdate")
        assertEquals(SettingsCategory.ABOUT, ReflectionHelpers.getField<SettingsCategory>(activity, "settingsCategory"))
        assertEquals(older, ReflectionHelpers.getField<UpdateRelease?>(activity, "rollbackRelease"))
        assertEquals(older, ReflectionHelpers.getField<UpdateRelease?>(activity, "updateRelease"))
    }

    /** The car build, whose updates install over ADB without a dialog. */
    private fun withUpdate(check: (DiPlayActivity) -> Unit) {
        // The first screen of the process reads the source from the manifest, which a test build does not have.
        GeelyUpdates.attach(application)
        // The check each start makes would ask GitHub for real and replace the release below.
        UpdateAvailability.saveBackgroundChecksEnabled(application, false)
        GeelyUpdates.configure("harms-danil/DiPlay-Monjaro")
        UpdateAvailability.save(application, carRelease())
        val controller = Robolectric.buildActivity(DiPlayActivity::class.java).setup()
        try {
            check(controller.get())
        } finally {
            controller.pause().stop().destroy()
            GeelyUpdates.configure(null)
        }
    }

    private fun carRelease(tag: String = "v99.0.0"): UpdateRelease {
        val files = "https://github.com/harms-danil/DiPlay-Monjaro/releases/download/$tag"
        return UpdateRelease(tag, "DiPlay.apk", "$files/DiPlay.apk", "$files/SHA256SUMS.txt", "- The **roller** pauses the iPhone.")
    }

    private fun openSettings(activity: DiPlayActivity) {
        ReflectionHelpers.setField(activity, "page", "settings")
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "render")
    }

    private fun dialog(activity: DiPlayActivity): AlertDialog? =
        ReflectionHelpers.getField<Any?>(activity, "updateWindow")?.let { ReflectionHelpers.getField<AlertDialog>(it, "dialog") }

    private fun window(activity: DiPlayActivity): View? = dialog(activity)?.takeIf { it.isShowing }?.window?.decorView
        ?.let { root -> descendants(root).single { it.tag == "update_window" } }

    private fun title(activity: DiPlayActivity) = shadowOf(dialog(activity)).title.toString()

    private fun windowTexts(activity: DiPlayActivity) = texts(window(activity)!!)

    private fun progress(activity: DiPlayActivity) = descendants(window(activity)!!).filterIsInstance<ProgressBar>().single()

    private fun windowButton(activity: DiPlayActivity, text: Int) = button(window(activity)!!, activity.getString(text))

    private fun pressWindow(activity: DiPlayActivity, text: Int) = press(windowButton(activity, text))

    private fun bar(activity: DiPlayActivity) = descendants(activity.window.decorView).singleOrNull { it.tag == "update_bar" }

    private fun barTexts(activity: DiPlayActivity) = texts(bar(activity)!!)

    private fun pressBar(activity: DiPlayActivity, text: Int) = press(button(bar(activity)!!, activity.getString(text)))

    private fun texts(root: View) = descendants(root).filterIsInstance<TextView>()
        .filter { it.visibility == View.VISIBLE }.map { it.text.toString() }.toList()

    private fun button(root: View, text: String) = descendants(root).filterIsInstance<TextView>().single { it.text.toString() == text }

    private fun press(view: View) {
        view.performClick()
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
