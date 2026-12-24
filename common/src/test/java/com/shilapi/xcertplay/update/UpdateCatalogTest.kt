package com.shilapi.xcertplay.update

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class UpdateCatalogTest {
    private val releaseJson = """
        [
          {
            "tag_name": "v0.2.15",
            "draft": true,
            "assets": [
              {"name": "DiPlay-0.2.15.apk", "browser_download_url": "https://github.com/shihabal3amri/DiPlay/releases/download/v0.2.15/DiPlay-0.2.15.apk"},
              {"name": "SHA256SUMS.txt", "browser_download_url": "https://github.com/shihabal3amri/DiPlay/releases/download/v0.2.15/SHA256SUMS.txt"}
            ]
          },
          {
            "tag_name": "v0.2.14",
            "draft": false,
            "prerelease": true,
            "assets": [
              {"name": "DiPlay-0.2.14.apk", "browser_download_url": "https://github.com/shihabal3amri/DiPlay/releases/download/v0.2.14/DiPlay-0.2.14.apk"},
              {"name": "SHA256SUMS.txt", "browser_download_url": "https://github.com/shihabal3amri/DiPlay/releases/download/v0.2.14/SHA256SUMS.txt"}
            ]
          }
        ]
    """.trimIndent()

    @Test
    fun skipsDraftsAndReturnsTheFirstPublishedRelease() {
        val release = UpdateCatalog.parse(releaseJson)
        assertEquals("v0.2.14", release?.tagName)
        assertEquals("DiPlay-0.2.14.apk", release?.apkName)
        assertEquals(
            "https://github.com/shihabal3amri/DiPlay/releases/download/v0.2.14/DiPlay-0.2.14.apk",
            release?.apkUrl,
        )
        assertEquals(
            "https://github.com/shihabal3amri/DiPlay/releases/download/v0.2.14/SHA256SUMS.txt",
            release?.checksumsUrl,
        )
    }

    @Test
    fun returnsNullWithoutAnApkAsset() {
        val json = """
            [
              {"tag_name": "v0.2.14", "draft": false, "assets": [
                {"name": "source.zip", "browser_download_url": "https://example.com/source.zip"}
              ]}
            ]
        """.trimIndent()
        assertNull(UpdateCatalog.parse(json))
    }

    @Test
    fun returnsNullWithoutChecksums() {
        val json = """
            [
              {"tag_name": "v0.2.14", "draft": false, "assets": [
                {"name": "DiPlay-0.2.14.apk", "browser_download_url": "https://example.com/DiPlay-0.2.14.apk"}
              ]}
            ]
        """.trimIndent()
        assertNull(UpdateCatalog.parse(json))
    }

    @Test
    fun returnsNullForAnEmptyReleaseList() {
        assertNull(UpdateCatalog.parse("[]"))
    }
    private fun releaseWith(apkName: String = "DiPlay-0.2.22.apk", apkUrl: String, checksumsUrl: String = GITHUB + "SHA256SUMS.txt") = """
        [{"tag_name": "v0.2.22", "draft": false, "assets": [
          {"name": ${org.json.JSONObject.quote(apkName)}, "browser_download_url": ${org.json.JSONObject.quote(apkUrl)}},
          {"name": "SHA256SUMS.txt", "browser_download_url": ${org.json.JSONObject.quote(checksumsUrl)}}
        ]}]
    """.trimIndent()

    @Test
    fun acceptsTheAssetsOfARealRelease() {
        val release = UpdateCatalog.parse(releaseWith(apkUrl = GITHUB + "DiPlay-0.2.22.apk"))
        assertEquals("DiPlay-0.2.22.apk", release?.apkName)
    }

    @Test
    fun refusesAnApkNameThatLeavesTheDownloadFolder() {
        for (name in listOf("../../evil.apk", "..\\evil.apk", "/data/evil.apk", "sub/evil.apk", ".apk", "evil.apk\u0000.txt.apk")) {
            assertNull(name, UpdateCatalog.parse(releaseWith(apkName = name, apkUrl = GITHUB + "x.apk")))
        }
    }

    @Test
    fun refusesDownloadUrlsThatAreNotHttpsOnGithub() {
        for (url in listOf(
            "http://github.com/shihabal3amri/DiPlay/releases/download/v0.2.22/DiPlay-0.2.22.apk",
            "https://evil.example/DiPlay-0.2.22.apk",
            "https://github.com.evil.example/DiPlay-0.2.22.apk",
            "https://github.com@evil.example/DiPlay-0.2.22.apk",
            "https://evil.example/github.com/DiPlay-0.2.22.apk",
            "file:///sdcard/DiPlay-0.2.22.apk",
            "ftp://github.com/DiPlay-0.2.22.apk",
        )) {
            assertNull(url, UpdateCatalog.parse(releaseWith(apkUrl = url)))
            assertNull(url, UpdateCatalog.parse(releaseWith(apkUrl = GITHUB + "x.apk", checksumsUrl = url)))
        }
    }

    @After fun upstreamAgain() = GeelyUpdates.configure(null)

    private val forkJson = """
        [
          {"tag_name": "v1.0.15", "draft": false, "prerelease": true, "body": "test", "assets": [
            {"name": "DiPlay-1.0.15-geely.apk", "browser_download_url": "$FORK/v1.0.15/DiPlay-1.0.15-geely.apk"},
            {"name": "SHA256SUMS.txt", "browser_download_url": "$FORK/v1.0.15/SHA256SUMS.txt"}
          ]},
          {"tag_name": "v1.0.14", "draft": false, "prerelease": false,
           "body": "# DiPlay 1.0.14\r\n\r\n- Gestures on the CarPlay screen\r\n- MConfig+ commands\r\n\r\n---\r\nSHA-256: ab", "assets": [
            {"name": "DiPlay-1.0.14-geely.apk", "browser_download_url": "$FORK/v1.0.14/DiPlay-1.0.14-geely.apk"},
            {"name": "SHA256SUMS.txt", "browser_download_url": "$FORK/v1.0.14/SHA256SUMS.txt"}
          ]}
        ]
    """.trimIndent()

    private fun forkRelease(tag: String, draft: Boolean = false, prerelease: Boolean = false, checksums: Boolean = true): String {
        val version = tag.removePrefix("v")
        val sums = if (checksums) {
            """,{"name": "SHA256SUMS.txt", "browser_download_url": "$FORK/$tag/SHA256SUMS.txt"}"""
        } else ""
        return """{"tag_name": "$tag", "draft": $draft, "prerelease": $prerelease, "body": "- $tag notes", "assets": [""" +
            """{"name": "DiPlay-$version-geely.apk", "browser_download_url": "$FORK/$tag/DiPlay-$version-geely.apk"}$sums]}"""
    }

    /** The rollback list: a release without its files is skipped, not the end of the list. */
    @Test
    fun parseAllKeepsEveryPublishedReleaseWithItsFiles() {
        GeelyUpdates.configure("harms-danil/DiPlay-Monjaro")
        val json = listOf(
            forkRelease("v1.0.17", prerelease = true),
            forkRelease("v1.0.16"),
            forkRelease("v1.0.15", draft = true),
            forkRelease("v1.0.14", checksums = false),
            forkRelease("v1.0.13"),
        ).joinToString(",", "[", "]")
        val releases = UpdateCatalog.parseAll(json)
        assertEquals(listOf("v1.0.16", "v1.0.13"), releases.map { it.tagName })
        assertEquals("- v1.0.16 notes", releases.first().notes)
        assertEquals("$FORK/v1.0.13/SHA256SUMS.txt", releases.last().checksumsUrl)
    }

    @Test
    fun theForkSkipsPreReleasesAndKeepsTheNotesAboveTheLine() {
        GeelyUpdates.configure("harms-danil/DiPlay-Monjaro")
        val release = UpdateCatalog.parse(forkJson)
        assertEquals("v1.0.14", release?.tagName)
        assertEquals("$FORK/v1.0.14/DiPlay-1.0.14-geely.apk", release?.apkUrl)
        assertEquals("- Gestures on the CarPlay screen\n- MConfig+ commands", release?.notes)
    }

    @Test
    fun theForkTakesNoFilesFromAnotherRepository() {
        GeelyUpdates.configure("harms-danil/DiPlay-Monjaro")
        assertNull(UpdateCatalog.parse(releaseWith(apkUrl = GITHUB + "DiPlay-0.2.22.apk")))
    }

    @Test
    fun onlyRunawayNotesAreCut() {
        val long = List(60) { "- A change that takes a line of its own, number $it" }.joinToString("\n")
        assertEquals(long, UpdateCatalog.notes(long))
        val notes = UpdateCatalog.notes("x".repeat(50_000))
        assertEquals(20_000, notes.length)
        assertEquals('…', notes.last())
        assertEquals("", UpdateCatalog.notes(""))
        assertEquals("one", UpdateCatalog.notes("\n\none\n---\ntwo"))
    }

    private companion object {
        const val GITHUB = "https://github.com/shihabal3amri/DiPlay/releases/download/v0.2.22/"
        const val FORK = "https://github.com/harms-danil/DiPlay-Monjaro/releases/download"
    }
}
