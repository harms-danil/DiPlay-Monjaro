package com.shilapi.xcertplay

import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.update.GeelyUpdates
import com.shilapi.xcertplay.update.UpdateAvailability
import com.shilapi.xcertplay.update.UpdateRelease
import java.io.File
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** The rollback to a previous release, in About of the car build. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en-w900dp-h600dp-land")
class UpdateRollbackUiTest {
    @After fun clear() {
        GeelyUpdates.configure(null)
        UpdateAvailability.clearAllForTest(RuntimeEnvironment.getApplication())
    }

    @Test fun aboutOffersPreviousVersionsOnlyWithTheForksUpdates() {
        val screen = about(repository = "harms-danil/DiPlay-Monjaro")
        assertTrue(shown(screen, screen.getString(R.string.settings_rollback_open)))
        GeelyUpdates.configure(null)
        openAbout(screen)
        assertFalse(shown(screen, screen.getString(R.string.settings_rollback_open)))
    }

    @Test fun aChosenVersionShowsItsNotesTheRollbackNoteAndCanBeCancelled() {
        val screen = about(repository = "harms-danil/DiPlay-Monjaro")
        pick(screen, release("v1.0.16"))
        assertTrue(shown(screen, screen.getString(R.string.update_whats_new, "v1.0.16")))
        assertTrue(shown(screen, screen.getString(R.string.settings_rollback_note)))
        assertTrue(shown(screen, screen.getString(R.string.settings_rollback_download, "v1.0.16")))
        texts(screen).single { it.text == screen.getString(R.string.settings_rollback_cancel) }.performClick()
        assertNull(ReflectionHelpers.getField<UpdateRelease?>(screen, "rollbackRelease"))
        assertFalse(shown(screen, screen.getString(R.string.settings_rollback_note)))
        assertTrue(shown(screen, screen.getString(R.string.update_check)))
    }

    @Test fun longNotesScrollAndLeaveTheButtonsInPlace() {
        val screen = about(repository = "harms-danil/DiPlay-Monjaro")
        pick(screen, release("v1.0.16").copy(notes = List(60) { "- A change that takes a line of its own, number $it" }.joinToString("\n")))
        val notes = texts(screen).single { it.text.endsWith("• A change that takes a line of its own, number 59") }
        val scroll = notes.parent as LimitedScrollView
        val spec = { size: Int, mode: Int -> View.MeasureSpec.makeMeasureSpec(size, mode) }
        scroll.measure(spec(600, View.MeasureSpec.EXACTLY), spec(0, View.MeasureSpec.UNSPECIFIED))
        scroll.layout(0, 0, scroll.measuredWidth, scroll.measuredHeight)
        assertTrue("${scroll.height}", scroll.height <= 160 * screen.resources.displayMetrics.density)
        assertTrue(scroll.canScrollVertically(1))
    }

    /** An update started from its window is the update flow again, not the rollback. */
    @Test fun anUpdateStartedFromItsWindowLeavesTheRollback() {
        val screen = about(repository = "harms-danil/DiPlay-Monjaro")
        pick(screen, release("v1.0.16"))
        startUpdate(screen, release("v1.0.19"))
        assertNull(ReflectionHelpers.getField<UpdateRelease?>(screen, "rollbackRelease"))
        assertFalse(shown(screen, screen.getString(R.string.settings_rollback_note)))
    }

    /** A download or a list in flight would keep writing the row after another flow took it over. */
    @Test fun previousVersionsIsHiddenWhileTheRowIsBusy() {
        val screen = about(repository = "harms-danil/DiPlay-Monjaro")
        for (busy in listOf("CHECKING", "DOWNLOADING", "VERIFYING")) {
            ReflectionHelpers.setField(screen, "updateStage", stage(busy))
            openAbout(screen)
            assertFalse(busy, shown(screen, screen.getString(R.string.settings_rollback_open)))
        }
        ReflectionHelpers.setField(screen, "updateStage", stage("READY"))
        openAbout(screen)
        assertTrue(shown(screen, screen.getString(R.string.settings_rollback_open)))
    }

    @Test fun anUpdateStartedFromItsWindowDropsARollbackDownload() {
        val screen = about(repository = "harms-danil/DiPlay-Monjaro")
        pick(screen, release("v1.0.16"))
        ReflectionHelpers.setField(screen, "updateFile", File("DiPlay-1.0.16-geely.apk"))
        val generation = ReflectionHelpers.getField<Int>(screen, "updateGeneration")
        startUpdate(screen, release("v1.0.19"))
        assertNull(ReflectionHelpers.getField<File?>(screen, "updateFile"))
        assertTrue(ReflectionHelpers.getField<Int>(screen, "updateGeneration") > generation)
    }

    /** Looking at the list does not cost the driver an update that is ready to install. */
    @Test fun anEmptyFailedOrClosedListKeepsTheReadyUpdate() {
        val screen = about(repository = "harms-danil/DiPlay-Monjaro")
        ReflectionHelpers.setField(screen, "updateRelease", release("v1.0.19"))
        ReflectionHelpers.setField(screen, "updateFile", File("DiPlay-1.0.19-geely.apk"))
        ReflectionHelpers.setField(screen, "updateStage", stage("READY"))
        val install = screen.getString(R.string.update_install, "v1.0.19")

        ReflectionHelpers.callInstanceMethod<Int>(screen, "beginPreviousVersions")
        found(screen, emptyList())
        assertEquals("READY", ReflectionHelpers.getField<Any>(screen, "updateStage").toString())
        assertTrue(shown(screen, install))
        assertTrue(shown(screen, screen.getString(R.string.settings_rollback_none)))

        ReflectionHelpers.callInstanceMethod<Int>(screen, "beginPreviousVersions")
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "previousVersionsFailed",
            ClassParameter(Throwable::class.java, IOException("offline")))
        assertEquals("READY", ReflectionHelpers.getField<Any>(screen, "updateStage").toString())
        assertTrue(shown(screen, install))

        ReflectionHelpers.callInstanceMethod<Int>(screen, "beginPreviousVersions")
        found(screen, listOf(release("v1.0.17")))
        ShadowDialog.getLatestDialog().cancel()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("READY", ReflectionHelpers.getField<Any>(screen, "updateStage").toString())
        assertEquals(File("DiPlay-1.0.19-geely.apk"), ReflectionHelpers.getField<File?>(screen, "updateFile"))
        assertTrue(shown(screen, install))
    }

    @Test fun theRollbackDownloadNamesTheVersion() {
        val screen = about(repository = "harms-danil/DiPlay-Monjaro")
        pick(screen, release("v1.0.16"))
        assertTrue(shown(screen, screen.getString(R.string.settings_rollback_download, "v1.0.16")))
        assertFalse(shown(screen, screen.getString(R.string.update_download)))
    }

    @Test fun aSavedVersionIsMarkedInTheList() {
        val screen = about(repository = "harms-danil/DiPlay-Monjaro")
        ReflectionHelpers.callInstanceMethod<Int>(screen, "beginPreviousVersions")
        found(screen, listOf(release("v1.0.17").copy(saved = File("DiPlay-1.0.17-geely.apk")), release("v1.0.16")))
        val items = shadowOf(ShadowAlertDialog.getLatestAlertDialog()).items.map { it.toString() }
        assertEquals(listOf(screen.getString(R.string.settings_rollback_saved, "1.0.17"), "1.0.16"), items)
    }

    /** The copy on the head unit needs no download, so the rollback works without the internet. */
    @Test fun aSavedVersionInstallsWithoutADownload() {
        val screen = about(repository = "harms-danil/DiPlay-Monjaro")
        val copy = File("DiPlay-1.0.17-geely.apk")
        pick(screen, release("v1.0.17").copy(saved = copy))
        assertEquals("READY", ReflectionHelpers.getField<Any>(screen, "updateStage").toString())
        assertEquals(copy, ReflectionHelpers.getField<File?>(screen, "updateFile"))
        assertTrue(shown(screen, screen.getString(R.string.update_install, "v1.0.17")))
        assertTrue(shown(screen, screen.getString(R.string.settings_rollback_note)))
        assertFalse(shown(screen, screen.getString(R.string.settings_rollback_download, "v1.0.17")))
    }

    /** The saved copy is private to DiPlay: there is no APK for the driver to take to a computer. */
    @Test fun withoutAdbTheSavedCopyAsksOnlyForAdb() {
        val screen = about(repository = "harms-danil/DiPlay-Monjaro")
        val saved = release("v1.0.17").copy(saved = File("DiPlay-1.0.17-geely.apk"))
        fun text(release: UpdateRelease) =
            ReflectionHelpers.callInstanceMethod<String>(screen, "rollbackNeedsAdbText", ClassParameter(UpdateRelease::class.java, release))
        assertEquals(screen.getString(R.string.settings_rollback_needs_adb_saved), text(saved))
        assertEquals(screen.getString(R.string.settings_rollback_needs_adb), text(release("v1.0.16")))
    }

    /** Checking the APK and copying 24 MB take seconds: the row says so and offers nothing that would start another flow. */
    @Test fun theInstallSaysItIsPreparingAndHidesTheRowsButtons() {
        val screen = about(repository = "harms-danil/DiPlay-Monjaro")
        val work = mutableListOf<Runnable>()
        screen.updateInstallWorker = { work += it }
        pick(screen, release("v1.0.17").copy(saved = File("DiPlay-1.0.17-geely.apk")))
        tapInstall(screen, "v1.0.17")
        assertTrue(shown(screen, screen.getString(R.string.settings_update_preparing)))
        assertFalse(shown(screen, screen.getString(R.string.update_install, "v1.0.17")))
        assertFalse(shown(screen, screen.getString(R.string.settings_rollback_open)))
        assertFalse(shown(screen, screen.getString(R.string.settings_rollback_cancel)))
        assertEquals(1, work.size)
    }

    /** The installed version is copied before adbd starts; a rollback adbd did not start drops its copy. */
    @Test fun aRollbackAdbDidNotStartDropsItsCopyAndAsksForAdb() {
        val screen = installedAs("1.0.18-geely")
        val order = steps(screen, started = false)
        val work = mutableListOf<Runnable>()
        screen.updateInstallWorker = { work += it }
        pick(screen, release("v1.0.17").copy(saved = File("DiPlay-1.0.17-geely.apk")))
        tapInstall(screen, "v1.0.17")
        work.removeAt(0).run()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("check rollback", "install rollback with [DiPlay-1.0.18-geely.apk.next]"), order)
        assertEquals(emptyList<String>(), copies(screen))
        assertTrue(shown(screen, screen.getString(R.string.settings_rollback_needs_adb_saved)))
        assertTrue(shown(screen, screen.getString(R.string.update_install, "v1.0.17")))
        assertTrue(shown(screen, screen.getString(R.string.settings_rollback_open)))
    }

    /** An update adbd did not start goes on in the system installer, which can still replace this version. */
    @Test fun anUpdateAdbDidNotStartKeepsItsCopyForTheSystemInstaller() {
        val screen = installedAs("1.0.18-geely")
        val order = steps(screen, started = false)
        val work = mutableListOf<Runnable>()
        screen.updateInstallWorker = { work += it }
        ready(screen, release("v1.0.19"))
        tapInstall(screen, "v1.0.19")
        work.removeAt(0).run()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("check update", "install update with [DiPlay-1.0.18-geely.apk.next]"), order)
        assertEquals(listOf("DiPlay-1.0.18-geely.apk.next"), copies(screen))
        assertFalse(shown(screen, screen.getString(R.string.settings_update_preparing)))
        // The system installer's own check of the public copy.
        assertEquals(1, work.size)
    }

    @Test fun anInstallAdbStartedKeepsItsCopyAndTheRowWaits() {
        val screen = installedAs("1.0.18-geely")
        steps(screen, started = true)
        val work = mutableListOf<Runnable>()
        screen.updateInstallWorker = { work += it }
        ready(screen, release("v1.0.19"))
        tapInstall(screen, "v1.0.19")
        work.removeAt(0).run()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("DiPlay-1.0.18-geely.apk.next"), copies(screen))
        assertTrue(shown(screen, screen.getString(R.string.update_installing_quietly)))
        assertFalse(shown(screen, screen.getString(R.string.update_install, "v1.0.19")))
        assertFalse(shown(screen, screen.getString(R.string.settings_rollback_open)))
    }

    @Test fun aRefusedApkIsNeitherCopiedNorInstalled() {
        val screen = installedAs("1.0.18-geely")
        val order = mutableListOf<String>()
        screen.apkCheck = { _, _, _ -> order += "check"; GeelyUpdates.ApkProblem.NOT_OLDER }
        screen.quietInstall = { _, _, _ -> order += "install"; true }
        screen.updateInstallWorker = { it.run() }
        pick(screen, release("v1.0.17").copy(saved = File("DiPlay-1.0.17-geely.apk")))
        tapInstall(screen, "v1.0.17")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("check"), order)
        assertEquals(emptyList<String>(), copies(screen))
        assertTrue(shown(screen, screen.getString(R.string.settings_rollback_not_older)))
        assertTrue(shown(screen, screen.getString(R.string.update_install, "v1.0.17")))
    }

    /** DiPlay as installed: its version and an APK that PreviousApk can copy. */
    private fun installedAs(versionName: String): DiPlayActivity {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application.packageManager).getInternalMutablePackageInfo(application.packageName).versionName = versionName
        application.applicationInfo.sourceDir = File(application.filesDir, "base.apk").apply { writeText("installed") }.path
        File(application.filesDir, "previous-version").deleteRecursively()
        return about(repository = "harms-danil/DiPlay-Monjaro")
    }

    /** Records the check and the start through adbd, with the copies waiting when adbd is asked. */
    private fun steps(screen: DiPlayActivity, started: Boolean): List<String> {
        val order = mutableListOf<String>()
        fun kind(rollback: Boolean) = if (rollback) "rollback" else "update"
        screen.apkCheck = { _, _, rollback -> order += "check ${kind(rollback)}"; null }
        screen.quietInstall = { _, _, rollback -> order += "install ${kind(rollback)} with ${copies(screen)}"; started }
        return order
    }

    private fun copies(screen: DiPlayActivity) = File(screen.filesDir, "previous-version").list().orEmpty().sorted()

    private fun ready(screen: DiPlayActivity, release: UpdateRelease) {
        ReflectionHelpers.setField(screen, "updateRelease", release)
        ReflectionHelpers.setField(screen, "updateFile", File(screen.cacheDir, release.apkName))
        ReflectionHelpers.setField(screen, "updateStage", stage("READY"))
        openAbout(screen)
    }

    private fun tapInstall(screen: DiPlayActivity, tag: String) =
        texts(screen).single { it.text == screen.getString(R.string.update_install, tag) }.performClick()

    private fun found(screen: DiPlayActivity, releases: List<UpdateRelease>) =
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "previousVersionsFound", ClassParameter(List::class.java, releases))

    private fun stage(name: String): Any =
        Class.forName("com.shilapi.xcertplay.DiPlayActivity\$UpdateStage").enumConstants!!.single { it.toString() == name }

    private fun about(repository: String?): DiPlayActivity {
        val screen = Robolectric.buildActivity(
            DiPlayActivity::class.java,
            Intent(RuntimeEnvironment.getApplication(), DiPlayActivity::class.java).putExtra("page", "settings"),
        ).setup().get()
        // After setup: the activity attaches the source from its manifest first.
        GeelyUpdates.configure(repository)
        openAbout(screen)
        return screen
    }

    private fun openAbout(screen: DiPlayActivity) = ReflectionHelpers.callInstanceMethod<Unit>(screen, "openSettingsCategory",
        ClassParameter(SettingsCategory::class.java, SettingsCategory.ABOUT))

    private fun pick(screen: DiPlayActivity, release: UpdateRelease) =
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "pickRollback", ClassParameter(UpdateRelease::class.java, release))

    private fun release(tag: String): UpdateRelease {
        val download = "https://github.com/harms-danil/DiPlay-Monjaro/releases/download/$tag/"
        val apk = "DiPlay-${tag.removePrefix("v")}-geely.apk"
        return UpdateRelease(tag, apk, download + apk, download + "SHA256SUMS.txt", "- Notes of $tag")
    }

    private fun shown(screen: DiPlayActivity, text: String) = texts(screen).any { it.text.toString() == text }

    private fun texts(screen: DiPlayActivity) = descendants(screen.window.decorView).filterIsInstance<TextView>()

    private fun startUpdate(screen: DiPlayActivity, update: UpdateRelease) {
        screen.findUpdate = { throw IOException("offline") }
        ReflectionHelpers.callInstanceMethod<Unit>(screen, "updateNow", ClassParameter(UpdateRelease::class.java, update))
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }
}
