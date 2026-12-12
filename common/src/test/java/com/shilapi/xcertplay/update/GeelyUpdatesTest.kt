package com.shilapi.xcertplay.update

import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import java.io.File
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class GeelyUpdatesTest {
    @After fun upstreamAgain() = GeelyUpdates.configure(null)

    @Test fun olderComparesTheCarBuilds() {
        GeelyUpdates.configure("harms-danil/DiPlay-Monjaro")
        assertTrue(GeelyUpdates.isOlder("v1.0.16", "1.0.17-geely"))
        assertFalse(GeelyUpdates.isOlder("v1.0.17", "1.0.17-geely"))
        assertFalse(GeelyUpdates.isOlder("v1.0.18", "1.0.17-geely"))
        assertTrue(GeelyUpdates.isOlder("v1.0.9", "1.0.17-geely"))
        assertFalse(GeelyUpdates.isOlder("not a version", "1.0.17-geely"))
        // A new MAJOR.MINOR starts the build again at 0: 1.1.0 still offers the 1.0.x builds.
        assertTrue(GeelyUpdates.isOlder("v1.0.18", "1.1.0-geely"))
        assertFalse(GeelyUpdates.isOlder("v1.1.0", "1.0.18-geely"))
        assertFalse(GeelyUpdates.isOlder("v1.1.0", "1.1.0-geely"))
        assertEquals("https://api.github.com/repos/harms-danil/DiPlay-Monjaro/releases?per_page=20",
            GeelyUpdates.previousReleasesUrl())
        GeelyUpdates.configure(null)
        assertFalse(GeelyUpdates.isOlder("v1.0.16", "1.0.17-geely"))
        assertNull(GeelyUpdates.previousReleasesUrl())
    }

    @Test fun withoutARepositoryTheUpstreamSourceStays() {
        GeelyUpdates.configure("")
        assertFalse(GeelyUpdates.active)
        assertEquals(UpdateClient.RELEASES_URL, GeelyUpdates.releasesUrl())
        assertNull(GeelyUpdates.isNewer("v0.2.23", "0.2.22"))
        // A car build signs with another key: an upstream release would only fail to install.
        assertFalse(GeelyUpdates.isNewer("v0.2.23", "0.2.22-geely.1")!!)
        assertFalse(GeelyUpdates.isNewer("v0.2.23", "1.0.14-geely")!!)
        assertFalse(UpdateVersion.isNewer("v0.2.23", "0.2.22-geely.1"))
        assertTrue(GeelyUpdates.headers("https://api.github.com/repos/owner/builds/releases").isEmpty())
        GeelyUpdates.configure("not a repo")
        assertFalse(GeelyUpdates.active)
    }

    /** The driver reads 1.0.14; the package keeps -geely for updates and diagnostics. A test build keeps its suffix. */
    @Test fun theShownVersionDropsOnlyTheCarBuildSuffix() {
        assertEquals("1.0.14", GeelyUpdates.shownVersion("1.0.14-geely"))
        assertEquals("1.0.14", GeelyUpdates.shownVersion("1.0.14"))
        assertEquals("0.2.22-hud-test", GeelyUpdates.shownVersion("0.2.22-hud-test"))
    }

    @Test fun thePublicRepositoryIsAskedWithoutAToken() {
        GeelyUpdates.configure("harms-danil/DiPlay-Monjaro")
        assertEquals("https://api.github.com/repos/harms-danil/DiPlay-Monjaro/releases?per_page=10", GeelyUpdates.releasesUrl())
        val headers = GeelyUpdates.headers(GeelyUpdates.releasesUrl())
        assertNull(headers["Authorization"])
        assertEquals("2022-11-28", headers["X-GitHub-Api-Version"])
        assertTrue(GeelyUpdates.headers("https://github.com/harms-danil/DiPlay-Monjaro/releases/download/v1.0.14/a.apk").isEmpty())
    }

    @Test fun filesComeOnlyFromTheOwnRepositorysReleaseDownloads() {
        GeelyUpdates.configure("owner/builds")
        assertTrue(GeelyUpdates.isOwnAssetUrl("https://github.com/owner/builds/releases/download/v1.0.14/DiPlay.apk"))
        // GitHub may spell the repository in its own case.
        assertTrue(GeelyUpdates.isOwnAssetUrl("https://github.com/Owner/Builds/releases/download/v1.0.14/DiPlay.apk"))
        assertFalse(GeelyUpdates.isOwnAssetUrl("https://github.com/other/builds/releases/download/v1.0.14/DiPlay.apk"))
        assertFalse(GeelyUpdates.isOwnAssetUrl("http://github.com/owner/builds/releases/download/v1.0.14/DiPlay.apk"))
        assertFalse(GeelyUpdates.isOwnAssetUrl("https://evil.example/owner/builds/releases/download/v1.0.14/DiPlay.apk"))
        assertFalse(GeelyUpdates.isOwnAssetUrl("https://github.com:8443/owner/builds/releases/download/v1/DiPlay.apk"))
        assertFalse(GeelyUpdates.isOwnAssetUrl("https://user@github.com/owner/builds/releases/download/v1/DiPlay.apk"))
        assertFalse(GeelyUpdates.isOwnAssetUrl("https://github.com/owner/builds/releases/download/v1/DiPlay.apk?x=1"))
        assertFalse(GeelyUpdates.isOwnAssetUrl("https://github.com/owner/builds/releases/download/../../other/x.apk"))
        assertFalse(GeelyUpdates.isOwnAssetUrl("https://github.com/owner/builds/releases/download/%2e%2e/x.apk"))
        assertFalse(GeelyUpdates.isOwnAssetUrl("https://api.github.com/repos/owner/builds/releases/assets/7"))
        GeelyUpdates.configure(null)
        assertFalse(GeelyUpdates.isOwnAssetUrl("https://github.com/owner/builds/releases/download/v1.0.14/DiPlay.apk"))
    }

    @Test fun theForkVersionOrdersBuilds() {
        GeelyUpdates.configure("owner/builds")
        assertTrue(GeelyUpdates.isNewer("v1.0.15", "1.0.14-geely")!!)
        assertTrue(GeelyUpdates.isNewer("v1.1.0", "1.0.99-geely")!!)
        assertFalse(GeelyUpdates.isNewer("v1.0.14", "1.0.14-geely")!!)
        assertFalse(GeelyUpdates.isNewer("v1.0.13", "1.0.14-geely")!!)
        // The builds before the fork's own version: 0.2.22-geely.13 was build 013.
        assertTrue(GeelyUpdates.isNewer("v1.0.14", "0.2.22-geely.13")!!)
        assertTrue(GeelyUpdates.isNewer("v0.2.21-geely.2", "0.2.21-geely.1")!!)
        // Through the shared check too, so the cached banner and the background check agree.
        assertTrue(UpdateVersion.isNewer("v1.0.15", "1.0.14-geely"))
    }

    @Test fun aReleaseCachedFromAnotherSourceIsNotOffered() {
        assertTrue(GeelyUpdates.ownRelease("https://github.com/shihabal3amri/DiPlay/releases/download/v0.2.22/a.apk"))
        GeelyUpdates.configure("owner/builds")
        assertFalse(GeelyUpdates.ownRelease("https://github.com/shihabal3amri/DiPlay/releases/download/v0.2.22/a.apk"))
        // An older car build kept an API asset address of the private repository.
        assertFalse(GeelyUpdates.ownRelease("https://api.github.com/repos/owner/builds/releases/assets/7"))
        assertTrue(GeelyUpdates.ownRelease("https://github.com/owner/builds/releases/download/v1.0.15/a.apk"))
    }

    @Test fun filesDownloadFromTheBrowserAddress() {
        val asset = JSONObject()
            .put("url", "https://api.github.com/repos/owner/builds/releases/assets/7")
            .put("browser_download_url", "https://github.com/owner/builds/releases/download/v1/a.apk")
        GeelyUpdates.configure("owner/builds")
        assertEquals("https://github.com/owner/builds/releases/download/v1/a.apk", GeelyUpdates.assetUrl(asset))
    }

    @Test fun theScriptInstallsRestoresTheServiceAndReopensDiPlay() {
        val script = GeelyUpdates.script(
            "com.shihab.diplay", File("/sdcard/update/DiPlay-0.2.21-geely.2.apk"), "ab".repeat(32),
            File("/sdcard/update/install.log"),
        )
        val lines = script.lines()
        val install = lines.indexOfFirst {
            "pm install -r /data/local/tmp/diplay-update.apk" in it
        }
        val named = lines.indexOfFirst { it == "a='/sdcard/update/DiPlay-0.2.21-geely.2.apk'" }
        val copy = lines.indexOfFirst { it.startsWith("cp \"\$a\" /data/local/tmp/diplay-update.apk") }
        assertTrue(named >= 0 && copy > named)
        val check = lines.indexOfFirst { "sha256sum /data/local/tmp/diplay-update.apk" in it && "ab".repeat(32) in it }
        assertTrue(copy >= 0 && check > copy && install > check)
        val service = lines.indexOfFirst { "com.shihab.diplay/com.shilapi.xcertplay.UsbAutoConfirmService" in it }
        val reopen = lines.indexOfFirst { "am start -n 'com.shihab.diplay/com.shilapi.xcertplay.DiPlayActivity'" in it }
        assertTrue(install >= 0 && service > install && reopen > service)
    }

    @Test fun theRollbackScriptAllowsTheDowngradeAndTheUpdateScriptDoesNot() {
        val apk = File("/sdcard/update/DiPlay-1.0.16-geely.apk")
        val log = File("/sdcard/update/install.log")
        val lines = GeelyUpdates.script("com.shihab.diplay", apk, "ab".repeat(32), log, rollback = true).lines()
        val install = lines.indexOfFirst { "pm install -r -d /data/local/tmp/diplay-update.apk" in it }
        val check = lines.indexOfFirst { "sha256sum /data/local/tmp/diplay-update.apk" in it }
        val service = lines.indexOfFirst { "com.shihab.diplay/com.shilapi.xcertplay.UsbAutoConfirmService" in it }
        val reopen = lines.indexOfFirst { "am start -n 'com.shihab.diplay/com.shilapi.xcertplay.DiPlayActivity'" in it }
        assertTrue(check >= 0 && install > check && service > install && reopen > service)
        val update = GeelyUpdates.script("com.shihab.diplay", apk, "ab".repeat(32), log).lines()
            .single { "pm install" in it }
        assertFalse(update, " -d " in update)
    }

    /**
     * `cmd` hands its output descriptors to system_server, and SELinux does not let system_server append to a file on
     * shared storage: with the log as their output, pm, am and settings fail with "Failed transaction". Their output
     * goes through the shell instead, which writes the log itself.
     */
    @Test fun theSystemServerNeverWritesTheLogFileItself() {
        val apk = File("/sdcard/update/DiPlay-1.0.16-geely.apk")
        val log = File("/sdcard/update/install.log")
        for (rollback in listOf(false, true)) {
            val lines = GeelyUpdates.script("com.shihab.diplay", apk, "ab".repeat(32), log, rollback).lines()
            val system = lines.filter { "pm install" in it || "am start" in it || "UsbAutoConfirmService" in it }
            assertEquals(3, system.size)
            for (line in system) {
                assertFalse(line, "/sdcard/update/install.log" in line)
                assertTrue(line, "$(" in line)
            }
        }
    }

    /**
     * DiPlay speaks the first ADB protocol version, whose packets carry at most 4096 bytes: adbd drops a longer
     * `shell:` request without a word, and the install never starts.
     */
    @Test fun theDetachedInstallFitsInOneAdbPacket() {
        val dir = "/storage/emulated/0/Android/data/com.shihab.diplay.hudtest/files/update"
        for (rollback in listOf(false, true)) {
            val script = GeelyUpdates.script("com.shihab.diplay.hudtest", File("$dir/DiPlay-10.10.100-geely.12.apk"),
                "ab".repeat(32), File("$dir/install.log"), rollback)
            val request = "shell:" + GeelyUpdates.detached(script) + "\u0000"
            assertTrue("${request.toByteArray().size} bytes", request.toByteArray().size <= 4096)
        }
    }

    @Test fun aRollbackTakesOnlyAnOlderBuildOfThisPackageWithTheSameKey() {
        val pkg = "com.shihab.diplay"
        val key = setOf("ab".repeat(32))
        assertNull(GeelyUpdates.apkProblem(pkg, 1_000_017, key, pkg, 1_000_016, key, rollback = true))
        assertEquals(GeelyUpdates.ApkProblem.NOT_OLDER, GeelyUpdates.apkProblem(pkg, 1_000_017, key, pkg, 1_000_017, key, rollback = true))
        assertEquals(GeelyUpdates.ApkProblem.NOT_OLDER, GeelyUpdates.apkProblem(pkg, 1_000_017, key, pkg, 1_000_018, key, rollback = true))
        assertEquals(GeelyUpdates.ApkProblem.OTHER_SIGNER,
            GeelyUpdates.apkProblem(pkg, 1_000_017, key, pkg, 1_000_016, setOf("cd".repeat(32)), rollback = true))
        assertEquals(GeelyUpdates.ApkProblem.OTHER_PACKAGE,
            GeelyUpdates.apkProblem(pkg, 1_000_017, key, "$pkg.hudtest", 1_000_016, key, rollback = true))
        // The update path still refuses an older build.
        assertEquals(GeelyUpdates.ApkProblem.NOT_NEWER, GeelyUpdates.apkProblem(pkg, 1_000_017, key, pkg, 1_000_016, key))
    }

    @Test fun onlyANewerBuildOfThisPackageWithTheSameKeyIsInstalled() {
        val pkg = "com.shihab.diplay"
        val key = setOf("ab".repeat(32))
        assertNull(GeelyUpdates.apkProblem(pkg, 41_013, key, pkg, 1_000_014, key))
        // A tag that names another build than the APK holds would be reinstalled at every check.
        assertEquals(GeelyUpdates.ApkProblem.NOT_NEWER, GeelyUpdates.apkProblem(pkg, 1_000_014, key, pkg, 1_000_014, key))
        assertEquals(GeelyUpdates.ApkProblem.NOT_NEWER, GeelyUpdates.apkProblem(pkg, 1_000_014, key, pkg, 1_000_013, key))
        assertEquals(GeelyUpdates.ApkProblem.OTHER_PACKAGE,
            GeelyUpdates.apkProblem(pkg, 1_000_014, key, "$pkg.hudtest", 1_000_015, key))
        assertEquals(GeelyUpdates.ApkProblem.NOT_APK, GeelyUpdates.apkProblem(pkg, 1_000_014, key, null, null, emptySet()))
        assertEquals(GeelyUpdates.ApkProblem.OTHER_SIGNER,
            GeelyUpdates.apkProblem(pkg, 1_000_014, key, pkg, 1_000_015, setOf("cd".repeat(32))))
        // Unreadable signers leave the decision to pm, which refuses another key itself.
        assertNull(GeelyUpdates.apkProblem(pkg, 1_000_014, emptySet(), pkg, 1_000_015, emptySet()))
        assertNull(GeelyUpdates.apkProblem(pkg, 1_000_014, key, pkg, 1_000_015, emptySet()))
    }

    /** Android 9 fills an archive's `signatures` only for GET_SIGNATURES and leaves `signingInfo` null. */
    @Suppress("DEPRECATION")
    @Test fun anAndroid9ArchiveIsReadFromItsSignatures() {
        for (sdk in listOf(26, 28, 29, 33)) {
            assertTrue("sdk $sdk", GeelyUpdates.signatureFlags(sdk) and PackageManager.GET_SIGNATURES != 0)
        }
        assertTrue(GeelyUpdates.signatureFlags(28) and PackageManager.GET_SIGNING_CERTIFICATES != 0)
        val certificate = ByteArray(64) { it.toByte() }
        val archive = PackageInfo().apply { signatures = arrayOf(Signature(certificate)) }
        val expected = setOf(UpdateChecksums.sha256Hex(certificate.inputStream()))
        assertEquals(expected, GeelyUpdates.signers(archive, sdk = 28))
        assertEquals(expected, GeelyUpdates.signers(archive, sdk = 26))
        assertTrue(GeelyUpdates.signers(PackageInfo(), sdk = 28).isEmpty())
        // So a newer build with the same key passes on the car.
        assertNull(GeelyUpdates.apkProblem("com.shihab.diplay", 1_000_014, expected, "com.shihab.diplay", 1_000_015,
            GeelyUpdates.signers(archive, sdk = 28)))
    }
}
