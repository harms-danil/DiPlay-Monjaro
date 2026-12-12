package com.shilapi.xcertplay.update

import android.util.Log
import java.io.File
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/** One copy of the version installed before the last install, for a rollback without the internet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class PreviousApkTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var directory: File

    @Before fun fork() {
        GeelyUpdates.configure("harms-danil/DiPlay-Monjaro")
        directory = folder.newFolder("previous-version")
    }

    @After fun upstreamAgain() = GeelyUpdates.configure(null)

    @Test fun aCopyIsKeptOnceTheInstalledVersionChanged() {
        File(directory, "DiPlay-1.0.16-geely.apk").writeText("A")
        PreviousApk.prepare(source("B"), null, "1.0.17-geely", directory)!!
        assertEquals("DiPlay-1.0.16-geely.apk", PreviousApk.saved(directory, "1.0.18-geely")!!.apkName)
        PreviousApk.settle(directory, "1.0.18-geely")
        assertEquals(listOf("DiPlay-1.0.17-geely.apk"), names())
        assertEquals("B", File(directory, "DiPlay-1.0.17-geely.apk").readText())
    }

    /** pm can refuse after adbd started the install: the copy the driver was rolling back to must outlive that. */
    @Test fun aFailedInstallKeepsTheOldCopy() {
        File(directory, "DiPlay-1.0.17-geely.apk").writeText("A")
        PreviousApk.prepare(source("B"), null, "1.0.18-geely", directory)!!
        PreviousApk.settle(directory, "1.0.18-geely")
        assertEquals(listOf("DiPlay-1.0.17-geely.apk"), names())
        assertEquals("A", File(directory, "DiPlay-1.0.17-geely.apk").readText())
    }

    @Test fun aDiscardedCopyLeavesTheKeptOne() {
        PreviousApk.prepare(source("A"), null, "1.0.16-geely", directory)!!
        PreviousApk.settle(directory, "1.0.17-geely")
        PreviousApk.discard(PreviousApk.prepare(source("B"), null, "1.0.17-geely", directory)!!)
        assertEquals(listOf("DiPlay-1.0.16-geely.apk"), names())
        assertEquals("A", File(directory, "DiPlay-1.0.16-geely.apk").readText())
    }

    /** One base APK of an install in splits would not install alone. */
    @Test fun anApkInSplitsOrMissingIsNotCopied() {
        assertNull(PreviousApk.prepare(source("A"), arrayOf("/data/app/split_config.apk"), "1.0.17-geely", directory))
        assertNull(PreviousApk.prepare(File(folder.root, "missing.apk"), null, "1.0.17-geely", directory))
        assertEquals(emptyList<String>(), names())
    }

    @Test fun aHalfWrittenCopyIsNeverOfferedAndTheNextPrepareRemovesIt() {
        File(directory, "DiPlay-1.0.16-geely.apk.part").writeText("half")
        assertNull(PreviousApk.saved(directory, "1.0.18-geely"))
        PreviousApk.prepare(source("B"), null, "1.0.17-geely", directory)
        assertEquals(listOf("DiPlay-1.0.17-geely.apk.next"), names())
        File(directory, "DiPlay-1.0.15-geely.apk.part").writeText("half")
        PreviousApk.settle(directory, "1.0.18-geely")
        assertEquals(listOf("DiPlay-1.0.17-geely.apk"), names())
    }

    /** The head unit keeps one copy: should two be found, the newest version stays and is the one offered. */
    @Test fun twoKeptCopiesBecomeTheNewestOne() {
        File(directory, "DiPlay-1.0.16-geely.apk").writeText("B")
        File(directory, "DiPlay-1.0.15-geely.apk").writeText("A")
        File(directory, "DiPlay-1.0.9-geely.apk").writeText("C")
        assertEquals("v1.0.16", PreviousApk.saved(directory, "1.0.18-geely")!!.tagName)
        PreviousApk.settle(directory, "1.0.18-geely")
        assertEquals(listOf("DiPlay-1.0.16-geely.apk"), names())
    }

    @Test fun theSavedCopyIsOfferedOnlyWhenOlder() {
        val copy = File(directory, "DiPlay-1.0.17-geely.apk").apply { writeText("A") }
        val saved = PreviousApk.saved(directory, "1.0.18-geely")!!
        assertEquals("v1.0.17", saved.tagName)
        assertEquals(copy, saved.saved)
        assertNull(PreviousApk.saved(directory, "1.0.17-geely"))
        GeelyUpdates.configure(null)
        assertNull(PreviousApk.saved(directory, "1.0.18-geely"))
    }

    @Test fun theSameReleaseOnlineKeepsItsNotesAndTheCopy() {
        val saved = saved("1.0.17")
        val offered = PreviousApk.offer(saved, Result.success(listOf(online("v1.0.17"), online("v1.0.16")))).getOrThrow()
        assertEquals(listOf("v1.0.17", "v1.0.16"), offered.map { it.tagName })
        assertEquals("- Notes of v1.0.17", offered[0].notes)
        assertEquals(saved.saved, offered[0].saved)
        assertNull(offered[1].saved)
    }

    @Test fun aCopyThatIsNotOnlineTakesItsPlaceInVersionOrder() {
        val online = listOf("v1.0.18", "v1.0.16", "v1.0.15", "v1.0.14", "v1.0.13").map(::online)
        val offered = PreviousApk.offer(saved("1.0.17"), Result.success(online)).getOrThrow()
        assertEquals(listOf("v1.0.18", "v1.0.17", "v1.0.16", "v1.0.15", "v1.0.14"), offered.map { it.tagName })
    }

    /** The version the driver actually came from stays in a full list; the oldest one from GitHub makes room. */
    @Test fun theCopyStaysInAFullListInsteadOfTheOldestOnlineVersion() {
        val online = listOf("v1.0.15", "v1.0.14", "v1.0.13", "v1.0.12", "v1.0.11").map(::online)
        val offered = PreviousApk.offer(saved("1.0.10"), Result.success(online)).getOrThrow()
        assertEquals(listOf("v1.0.15", "v1.0.14", "v1.0.13", "v1.0.12", "v1.0.10"), offered.map { it.tagName })
    }

    @Test fun withoutTheInternetTheCopyIsTheList() {
        val saved = saved("1.0.17")
        assertEquals(listOf(saved), PreviousApk.offer(saved, Result.failure(IOException("offline"))).getOrThrow())
    }

    /** The copy hides the failure from the list, not from the log. */
    @Test fun aGitHubFailureBehindTheCopyIsLogged() {
        val failure = IOException("offline")
        PreviousApk.offer(saved("1.0.17"), Result.failure(failure))
        assertTrue(ShadowLog.getLogsForTag("DiPlay-Update").any { it.type == Log.WARN && it.throwable == failure })
    }

    @Test fun withoutTheInternetOrACopyTheFailureStays() {
        val failure = IOException("offline")
        assertEquals(failure, PreviousApk.offer(null, Result.failure(failure)).exceptionOrNull())
        assertEquals(emptyList<UpdateRelease>(), PreviousApk.offer(null, Result.success(emptyList())).getOrThrow())
    }

    private fun source(bytes: String) = folder.newFile().apply { writeText(bytes) }

    private fun names() = directory.list()!!.sorted()

    private fun saved(version: String): UpdateRelease {
        File(directory, "DiPlay-$version-geely.apk").writeText("A")
        return PreviousApk.saved(directory, "1.0.19-geely")!!
    }

    private fun online(tag: String): UpdateRelease {
        val download = "https://github.com/harms-danil/DiPlay-Monjaro/releases/download/$tag/"
        val apk = "DiPlay-${tag.removePrefix("v")}-geely.apk"
        return UpdateRelease(tag, apk, download + apk, download + "SHA256SUMS.txt", "- Notes of $tag")
    }
}
