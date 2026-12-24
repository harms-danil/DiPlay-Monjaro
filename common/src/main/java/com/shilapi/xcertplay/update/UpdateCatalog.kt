package com.shilapi.xcertplay.update

import java.io.File
import java.net.URI
import org.json.JSONArray
import org.json.JSONObject

/** The published release that a newer build can be downloaded from. */
internal data class UpdateRelease(
    val tagName: String,
    val apkName: String,
    val apkUrl: String,
    val checksumsUrl: String,
    /** What is new, from the release description; empty when it has none. */
    val notes: String = "",
    /** This release's APK kept on the head unit by [PreviousApk]: it installs without a download. */
    val saved: File? = null,
)

internal object UpdateCatalog {
    internal const val CHECKSUMS_FILE = "SHA256SUMS.txt"
    /** The release notes DiPlay shows stop at this line; scripts/publish-release.sh puts the install details below it. */
    internal const val NOTES_END = "---"
    /** Far above any description: only a runaway one is cut. scripts/publish-release.sh reads this line. */
    private const val MAXIMUM_NOTES = 20_000
    private const val DOWNLOAD_HOST = "github.com"
    // The name becomes a file in the cache folder, so it can hold no path.
    private val APK_NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]*\\.apk")

    private fun isDownloadUrl(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        return uri.scheme.equals("https", ignoreCase = true) && uri.host.equals(DOWNLOAD_HOST, ignoreCase = true) &&
            uri.rawUserInfo == null && uri.port == -1
    }

    /**
     * What is new in a release: its description up to the [NOTES_END] line, without a leading title line (`# …`),
     * at most [MAXIMUM_NOTES] characters.
     */
    internal fun notes(body: String): String {
        val lines = body.replace("\r", "").lines()
            .takeWhile { it.trim() != NOTES_END }
            .dropWhile { it.isBlank() }
        val text = lines.drop(if (lines.firstOrNull()?.startsWith("# ") == true) 1 else 0)
            .joinToString("\n").trim()
        return if (text.length <= MAXIMUM_NOTES) text else text.take(MAXIMUM_NOTES - 1).trimEnd() + "…"
    }

    /**
     * Returns the first published release that carries an APK and its checksums, or null. Upstream publishes its
     * public previews as pre-releases; the fork marks a test build as a pre-release, and its car build skips those.
     */
    internal fun parse(json: String): UpdateRelease? {
        val releases = JSONArray(json)
        for (index in 0 until releases.length()) {
            val release = releases.optJSONObject(index) ?: continue
            if (!published(release)) continue
            return read(release)
        }
        return null
    }

    /**
     * Every published release that carries an APK and its checksums, in GitHub's order, newest first. Unlike [parse],
     * a release without its files is skipped: the rollback list still offers the others.
     */
    internal fun parseAll(json: String): List<UpdateRelease> {
        val releases = JSONArray(json)
        return (0 until releases.length()).mapNotNull { index ->
            releases.optJSONObject(index)?.takeIf(::published)?.let(::read)
        }
    }

    private fun published(release: JSONObject): Boolean =
        !release.optBoolean("draft") && !(GeelyUpdates.active && release.optBoolean("prerelease"))

    /** The release's APK and checksums, or null when it lacks either. */
    private fun read(release: JSONObject): UpdateRelease? {
        val assets = release.optJSONArray("assets") ?: return null
        var apkName = ""
        var apkUrl = ""
        var checksumsUrl = ""
        for (assetIndex in 0 until assets.length()) {
            val asset = assets.optJSONObject(assetIndex) ?: continue
            val name = asset.optString("name")
            val url = GeelyUpdates.assetUrl(asset)
            // The fork's car build takes files only from its own repository's releases.
            if (if (GeelyUpdates.active) !GeelyUpdates.isOwnAssetUrl(url) else !isDownloadUrl(url)) continue
            if (APK_NAME.matches(name)) {
                apkName = name
                apkUrl = url
            }
            if (name.equals(CHECKSUMS_FILE, ignoreCase = true)) checksumsUrl = url
        }
        if (apkUrl.isEmpty() || checksumsUrl.isEmpty()) return null
        return UpdateRelease(release.optString("tag_name"), apkName, apkUrl, checksumsUrl, notes(release.optString("body")))
    }
}
