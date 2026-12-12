package com.shilapi.xcertplay.update

import java.io.File
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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

    @Test fun aPreparedCopyIsKeptUnderItsVersionAndReplacesTheOldOne() {
        File(directory, "DiPlay-1.0.16-geely.apk").writeText("A")
        val prepared = PreviousApk.prepare(source("B"), null, "1.0.17-geely", directory)!!
        assertTrue(PreviousApk.keep(prepared))
        assertEquals(listOf("DiPlay-1.0.17-geely.apk"), names())
        assertEquals("B", File(directory, "DiPlay-1.0.17-geely.apk").readText())
    }

    @Test fun aDiscardedCopyLeavesTheKeptOne() {
        PreviousApk.keep(PreviousApk.prepare(source("A"), null, "1.0.16-geely", directory)!!)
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
        assertEquals(listOf("DiPlay-1.0.17-geely.apk.part"), names())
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

    /** A rollback that cannot start must not cost the copy it needed; the system installer takes over an update. */
    @Test fun theRollbackKeepsTheCopyOnlyWhenTheInstallStarts() {
        assertTrue(PreviousApk.keepAfter(started = true, rollback = true))
        assertFalse(PreviousApk.keepAfter(started = false, rollback = true))
        assertTrue(PreviousApk.keepAfter(started = false, rollback = false))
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

    @Test fun withoutTheInternetTheCopyIsTheList() {
        val saved = saved("1.0.17")
        assertEquals(listOf(saved), PreviousApk.offer(saved, Result.failure(IOException("offline"))).getOrThrow())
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
