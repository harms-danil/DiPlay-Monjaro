package com.shilapi.xcertplay.update

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.pm.PackageInfoCompat
import com.shilapi.xcertplay.UsbPermissionSetup
import com.shilapi.xcertplay.adb.AdbKeys
import com.shilapi.xcertplay.adb.LocalAdb
import java.io.File
import java.net.URI
import java.net.URLDecoder
import org.json.JSONObject

/**
 * Updates of the car build from the fork's own public GitHub releases instead of the upstream ones. The build sets
 * the repository as manifest meta-data (gradle.properties `diplayUpdateRepo`, or DIPLAY_UPDATE_REPO); without it
 * DiPlay checks the upstream releases as before. No token: the repository is public, and a token in the APK could
 * be read by anyone. Tags are `v<MAJOR>.<MINOR>.<BUILD>`, such as `v1.0.14`; older car builds were `0.2.22-geely`.
 * Files come only from that repository's release downloads on github.com.
 *
 * The APK installs through the head unit's own adbd when DiPlay already has access to it: a
 * detached script installs it, puts UsbAutoConfirmService back into the accessibility list
 * (Android 9 drops it on a package update, and the boot start needs it) and opens DiPlay again.
 */
internal object GeelyUpdates {
    private const val TAG = "DiPlay-Update"
    private const val REPO_KEY = "com.shilapi.xcertplay.UPDATE_REPO"
    private const val UPSTREAM_BASE_KEY = "com.shilapi.xcertplay.UPSTREAM_BASE"
    private val REPO = Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")
    private val RELEASE_TAG = Regex("v\\d{1,2}\\.\\d{1,2}\\.\\d{1,4}")
    private val BUILD = Regex("(\\d+)\\.(\\d+)\\.(\\d+)(?:-geely(?:\\.(\\d+))?)?")
    private const val INSTALL_DIRECTORY = "update"
    private const val CAR_BUILD = "-geely"
    private const val LOG = "install.log"
    // pm reads the file as the shell; the shell's own directory, as `adb install` uses.
    private const val TMP_APK = "/data/local/tmp/diplay-update.apk"

    @Volatile private var repo: String? = null
    @Volatile private var attached = false
    @Volatile private var installStartedAt = 0L
    private const val INSTALL_GUARD_MILLIS = 3 * 60 * 1000L

    /** The upstream DiPlay version this build is based on, from the manifest; null in a build without it. */
    @Volatile var upstreamBase: String? = null
        private set

    fun attach(context: Context) {
        if (attached) return
        val metaData = runCatching {
            context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA).metaData
        }.getOrNull()
        configure(metaData?.getString(REPO_KEY))
        upstreamBase = metaData?.getString(UPSTREAM_BASE_KEY)?.takeIf { it.isNotBlank() }
        attached = true
        if (active) {
            reportLastInstall(context)
            PreviousApk.settle(context)
        }
    }

    internal fun configure(repository: String?) {
        repo = repository?.takeIf { REPO.matches(it) }
    }

    val active: Boolean get() = repo != null

    /** The fork on GitHub as the driver reads it, `owner/name`; null in a build without the fork's updates. */
    val repository: String? get() = repo

    /** Ten releases, so a few drafts and pre-releases on top do not hide the newest published one. */
    fun releasesUrl(): String =
        repo?.let { "https://api.github.com/repos/$it/releases?per_page=10" } ?: UpdateClient.RELEASES_URL

    /** Twenty releases for the rollback list: five older published ones survive drafts and pre-releases on top. */
    fun previousReleasesUrl(): String? = repo?.let { "https://api.github.com/repos/$it/releases?per_page=20" }

    /** The version the driver reads: the car build's `-geely` only tells updates and diagnostics which build runs. */
    fun shownVersion(versionName: String): String = versionName.removeSuffix(CAR_BUILD)

    /** GitHub's web page that redirects to the newest published release that is not a pre-release. */
    fun latestPageUrl(): String? = repo?.let { "https://github.com/$it/releases/latest" }

    /**
     * The release that [latestPageUrl] redirected to, found without the API: GitHub's web pages do not count against
     * the API's 60 checks an hour, which a mobile network's shared address often has used up. The files are named
     * as scripts/publish-release.sh names them; the release notes need the API, so this release has none. Null when
     * the redirect names no tag of this repository, as when it has no release yet.
     */
    internal fun releaseFromLatestRedirect(location: String?): UpdateRelease? {
        val own = repo ?: return null
        val prefix = "https://github.com/$own/releases/tag/"
        if (location == null || !location.startsWith(prefix, ignoreCase = true)) return null
        val tag = runCatching { URLDecoder.decode(location.substring(prefix.length), "UTF-8") }.getOrNull() ?: return null
        if (!RELEASE_TAG.matches(tag)) return null
        val apkName = "DiPlay-${tag.removePrefix("v")}$CAR_BUILD.apk"
        val download = "https://github.com/$own/releases/download/$tag/"
        return UpdateRelease(tag, apkName, download + apkName, download + UpdateCatalog.CHECKSUMS_FILE)
    }

    /** Only the API version header; the public repository needs no token. */
    fun headers(url: String): Map<String, String> =
        if (active && url.startsWith("https://api.github.com/", ignoreCase = true)) {
            mapOf("X-GitHub-Api-Version" to "2022-11-28")
        } else {
            emptyMap()
        }

    /** Whether a cached release came from this source; one found by an older build may be upstream's. */
    fun ownRelease(apkUrl: String): Boolean = if (active) isOwnAssetUrl(apkUrl) else true

    fun assetUrl(asset: JSONObject): String = asset.optString("browser_download_url")

    /**
     * A release download of the fork's own repository: https on github.com, no user, port, query or fragment, and no
     * dot segment, encoded or not. GitHub writes the repository with its own spelling, which may differ in case.
     */
    fun isOwnAssetUrl(url: String): Boolean {
        val own = repo ?: return false
        return runCatching {
            val uri = URI(url)
            val path = URLDecoder.decode(uri.rawPath.orEmpty(), "UTF-8")
            uri.scheme == "https" && uri.host.equals("github.com", ignoreCase = true) && uri.rawUserInfo == null &&
                uri.port == -1 && uri.rawQuery == null && uri.rawFragment == null && "/." !in path && "\\" !in path &&
                path.startsWith("/$own/releases/download/", ignoreCase = true)
        }.getOrDefault(false)
    }

    /**
     * Null when the upstream comparison applies. A car build (`-geely`) without its own source never
     * takes an upstream release: it is signed with another key and numbered differently, so the install
     * would only fail, and the update would be offered again at every check.
     */
    fun isNewer(remote: String, installed: String): Boolean? {
        if (!active) return if (CAR_BUILD in installed) false else null
        val target = build(remote) ?: return false
        val current = build(installed) ?: return true
        return compareValuesBy(target, current, { it[0] }, { it[1] }, { it[2] }, { it[3] }) > 0
    }

    /** Whether [remote] is an older build of this fork than [installed]; false without the fork's own source. */
    fun isOlder(remote: String, installed: String): Boolean {
        if (!active) return false
        val target = build(remote) ?: return false
        val current = build(installed) ?: return false
        return compareValuesBy(target, current, { it[0] }, { it[1] }, { it[2] }, { it[3] }) < 0
    }

    /** Why a downloaded APK must not be installed over this one. */
    internal enum class ApkProblem(val diagnostic: String) {
        NOT_APK("the downloaded file is not a readable APK"),
        OTHER_PACKAGE("the APK is another app"),
        NOT_NEWER("the APK's build is not newer than the installed one"),
        NOT_OLDER("the APK's build is not older than the installed one"),
        OTHER_SIGNER("the APK is signed with another key than the installed DiPlay"),
    }

    /**
     * Why [apkPackage] must not be installed over this one, or null when it may. A tag that names another build than
     * the APK holds would otherwise be reinstalled at every check: `pm install -r` accepts the same versionCode, and the
     * installed version name never reaches the tag. Android refuses another signer anyway; checking first names it.
     * Signers are SHA-256 hashes of the current signing certificates. An empty set could not be read: then `pm`
     * decides, and it refuses another signer itself. A [rollback] takes only an older build instead.
     */
    internal fun apkProblem(
        installedPackage: String, installedCode: Long, installedSigners: Set<String>,
        apkPackage: String?, apkCode: Long?, apkSigners: Set<String>, rollback: Boolean = false,
    ): ApkProblem? = when {
        apkPackage == null || apkCode == null -> ApkProblem.NOT_APK
        apkPackage != installedPackage -> ApkProblem.OTHER_PACKAGE
        rollback && apkCode >= installedCode -> ApkProblem.NOT_OLDER
        !rollback && apkCode <= installedCode -> ApkProblem.NOT_NEWER
        installedSigners.isNotEmpty() && apkSigners.isNotEmpty() && apkSigners != installedSigners -> ApkProblem.OTHER_SIGNER
        else -> null
    }

    /** [apkProblem] for this app and [apk]. Blocking: run it off the main thread. */
    fun apkProblem(context: Context, apk: File, rollback: Boolean = false): ApkProblem? {
        val manager = context.packageManager
        val installed = runCatching { manager.getPackageInfo(context.packageName, signatureFlags()) }.getOrNull()
            ?: return null
        val archive = runCatching { manager.getPackageArchiveInfo(apk.absolutePath, signatureFlags()) }.getOrNull()
        return apkProblem(context.packageName, PackageInfoCompat.getLongVersionCode(installed), signers(installed),
            archive?.packageName, archive?.let { PackageInfoCompat.getLongVersionCode(it) }, archive?.let(::signers).orEmpty(),
            rollback)
    }

    /**
     * Android 9 collects an archive's certificates only for GET_SIGNATURES, so GET_SIGNING_CERTIFICATES alone leaves
     * `signingInfo` null there. Both flags read an archive on every version and an installed app alike.
     */
    @Suppress("DEPRECATION")
    @SuppressLint("InlinedApi") // GET_SIGNING_CERTIFICATES only when sdk >= P, as in signers().
    internal fun signatureFlags(sdk: Int = Build.VERSION.SDK_INT): Int =
        if (sdk >= Build.VERSION_CODES.P) PackageManager.GET_SIGNATURES or PackageManager.GET_SIGNING_CERTIFICATES
        else PackageManager.GET_SIGNATURES

    /** The current signers: a rotated key's history would never equal an archive's single signer. */
    @Suppress("DEPRECATION")
    // signingInfo is read only when sdk >= P; sdk is Build.VERSION.SDK_INT except in tests, which lint cannot see.
    @SuppressLint("NewApi")
    internal fun signers(info: PackageInfo, sdk: Int = Build.VERSION.SDK_INT): Set<String> {
        val current = if (sdk >= Build.VERSION_CODES.P) info.signingInfo?.apkContentsSigners else null
        return (current ?: info.signatures).orEmpty().map { UpdateChecksums.sha256Hex(it.toByteArray().inputStream()) }.toSet()
    }

    private fun build(value: String): List<Int>? = BUILD.find(value)?.groupValues?.let { groups ->
        listOf(groups[1].toInt(), groups[2].toInt(), groups[3].toInt(), groups[4].toIntOrNull() ?: 0)
    }

    /**
     * Starts the install through adbd, or returns false when DiPlay has no approved access to it and
     * the system installer has to ask instead. A [rollback] installs an older build with `pm install -d`, which Android
     * allows for a debuggable package such as the car build. Blocking: run it off the main thread.
     */
    @Synchronized
    fun installQuietly(context: Context, apk: File, rollback: Boolean = false): Boolean {
        if (!active) return false
        // A second tap while the first install runs would start another one.
        if (System.currentTimeMillis() - installStartedAt < INSTALL_GUARD_MILLIS) return true
        var adb: LocalAdb? = null
        return try {
            val directory = File(context.getExternalFilesDir(null) ?: return false, INSTALL_DIRECTORY)
            if (!directory.isDirectory && !directory.mkdirs()) return false
            // The app's external files are readable by the adbd shell, its private cache is not. Any app
            // with storage access can write there on Android 9, so the script goes inline instead of in a
            // file, and the shell checks its own copy against the hash of the private file before installing.
            val copy = if (apk.parentFile == directory) apk else apk.copyTo(File(directory, apk.name), overwrite = true)
            val hash = UpdateChecksums.sha256Hex(apk)
            val log = File(directory, LOG).apply { delete() }
            val local = LocalAdb(AdbKeys.load(context)).also { adb = it }
            if (local.connect(mayAsk = false) != LocalAdb.Access.READY) return false
            // Detached: installing the package ends this process, and adbd closes the stream with it.
            val started = local.shell(detached(script(context.packageName, copy, hash, log, rollback))) != null
            if (started) installStartedAt = System.currentTimeMillis()
            started
        } catch (failure: Exception) {
            Log.w(TAG, "quiet install failed to start", failure)
            false
        } finally {
            adb?.close()
        }
    }

    /** The package manager's refusal once the started install failed, or null while it runs or after it worked. */
    fun installFailure(context: Context): String? {
        val log = context.getExternalFilesDir(null)?.let { File(File(it, INSTALL_DIRECTORY), LOG) } ?: return null
        val lines = runCatching { log.readLines() }.getOrNull() ?: return null
        val status = lines.firstOrNull { it.startsWith("pm=") }?.removePrefix("pm=") ?: return null
        if (status == "0") return null
        installStartedAt = 0L
        return lines.lastOrNull { it.startsWith("Failure") || it.startsWith("Error") } ?: "pm=$status"
    }

    /**
     * Runs [script] in its own session, so it outlives this process, which the install ends. The request goes to adbd
     * in one packet of the first ADB protocol version, at most 4096 bytes: a longer one is dropped without a word.
     */
    internal fun detached(script: String): String {
        val body = quote(script)
        return "(command -v setsid >/dev/null && setsid sh -c $body || nohup sh -c $body) </dev/null >/dev/null 2>&1 &"
    }

    /**
     * pm, settings and am run through `cmd`, which hands its output descriptors to system_server. SELinux does not let
     * system_server append to a file on shared storage, so their output goes through the shell into the log. The log
     * and the APK are named once: the whole script travels twice in one ADB packet, see [detached].
     */
    internal fun script(packageName: String, apk: File, sha256: String, log: File, rollback: Boolean = false): String {
        val accessibility = UsbPermissionSetup.command(UsbPermissionSetup.Permission.ACCESSIBILITY, packageName)
        return """
            sleep 1
            l=${quote(log.absolutePath)}
            a=${quote(apk.absolutePath)}
            echo "install ${apk.name}" > "${'$'}l"
            rm -f $TMP_APK
            cp "${'$'}a" $TMP_APK
            if [ "${'$'}(sha256sum $TMP_APK | cut -d' ' -f1)" = "$sha256" ]; then
              out=${'$'}(pm install -r ${if (rollback) "-d " else ""}$TMP_APK 2>&1); status=${'$'}?
              printf '%s\n' "${'$'}out" "pm=${'$'}status" >> "${'$'}l"
            else
              echo "Failure [checksum of the copied APK does not match]" >> "${'$'}l"
              echo "pm=checksum" >> "${'$'}l"
            fi
            rm -f $TMP_APK
            sleep 3
            out=${'$'}( ( $accessibility ) 2>&1); status=${'$'}?
            printf '%s\n' "${'$'}out" "accessibility=${'$'}status" >> "${'$'}l"
            out=${'$'}(am start -n ${quote("$packageName/com.shilapi.xcertplay.DiPlayActivity")} 2>&1)
            printf '%s\n' "${'$'}out" >> "${'$'}l"
            rm -f "${'$'}a"
        """.trimIndent() + "\n"
    }

    // The new version logs how its own install went, once.
    private fun reportLastInstall(context: Context) {
        val directory = context.getExternalFilesDir(null)?.let { File(it, INSTALL_DIRECTORY) } ?: return
        val log = File(directory, LOG)
        if (!log.isFile) return
        runCatching {
            Log.i(TAG, "last install: " + log.readText().lines().filter { it.isNotBlank() }.joinToString(" | "))
            log.renameTo(File(directory, "$LOG.last"))
        }
    }

    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
