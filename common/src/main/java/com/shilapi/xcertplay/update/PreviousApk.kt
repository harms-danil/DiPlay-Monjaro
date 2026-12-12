package com.shilapi.xcertplay.update

import android.content.Context
import android.util.Log
import java.io.File

/**
 * One copy of the version that was installed before the last install, so the driver can go back one version without
 * the internet. The copy is the installed APK itself, taken right before an install. It waits as `.next` until
 * DiPlay starts on another version, and only then replaces the copy kept before: an install that pm refuses costs
 * nothing, and the head unit keeps one APK. Older versions come from GitHub.
 */
internal object PreviousApk {
    private const val TAG = "DiPlay-Update"
    private const val DIRECTORY = "previous-version"
    // A copy in progress: never offered, and removed by the next prepare or settle when a killed process left it.
    private const val PART = ".part"
    // A whole copy that waits for its install to go through.
    private const val NEXT = ".next"
    private val NAME = Regex("DiPlay-(.+)\\.apk")

    /** Copies the installed APK aside before an install; null when it cannot, which never stops the install. */
    fun prepare(context: Context): File? {
        val versionName = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            .getOrNull() ?: return null
        val application = context.applicationInfo
        val source = application.sourceDir ?: return null
        return prepare(File(source), application.splitSourceDirs, versionName, directory(context))
    }

    /** An install in [splits] is not copied: its base APK alone would not install. Two taps copy one after another. */
    @Synchronized
    internal fun prepare(source: File, splits: Array<String>?, versionName: String, directory: File): File? {
        if (!splits.isNullOrEmpty() || !source.isFile || '/' in versionName) return null
        directory.listFiles { file -> file.name.endsWith(PART) || file.name.endsWith(NEXT) }?.forEach { it.delete() }
        val part = File(directory, "DiPlay-$versionName.apk$PART")
        val next = File(directory, "DiPlay-$versionName.apk$NEXT")
        return try {
            directory.mkdirs()
            source.copyTo(part, overwrite = true)
            if (part.length() != source.length() || !part.renameTo(next)) throw java.io.IOException("incomplete copy")
            next
        } catch (failure: Exception) {
            Log.w(TAG, "could not copy the installed version aside", failure)
            part.delete()
            null
        }
    }

    /** The install could not start: nothing will replace the installed version. */
    @Synchronized
    fun discard(prepared: File) {
        prepared.delete()
    }

    /** At DiPlay's start: the waiting copy becomes the kept one once the installed version changed, or goes. */
    fun settle(context: Context) {
        val installed = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            .getOrNull() ?: return
        settle(directory(context), installed)
    }

    @Synchronized
    internal fun settle(directory: File, installedVersion: String) {
        val files = directory.listFiles() ?: return
        files.filter { it.name.endsWith(PART) }.forEach { it.delete() }
        val next = files.firstOrNull { it.name.endsWith(NEXT) }
        if (next == null) {
            // One copy is kept. Should two be found, the newest version stays.
            kept(directory).drop(1).forEach { it.delete() }
            return
        }
        if (next.name.removeSuffix(NEXT) == "DiPlay-$installedVersion.apk") {
            next.delete()
            return
        }
        // The old copy goes first: a start cut short here leaves only the waiting copy, which the next start keeps.
        files.filter { it != next && !it.name.endsWith(PART) }.forEach { it.delete() }
        val kept = File(directory, next.name.removeSuffix(NEXT))
        if (!next.renameTo(kept)) {
            Log.w(TAG, "could not keep the copy ${kept.name}; the next start tries again")
            return
        }
        Log.i(TAG, "kept a copy of ${kept.name}")
    }

    fun saved(context: Context, installedVersion: String): UpdateRelease? = saved(directory(context), installedVersion)

    /** The kept copy as a release for the list, when it is older than [installedVersion]. */
    internal fun saved(directory: File, installedVersion: String): UpdateRelease? {
        val file = kept(directory).firstOrNull() ?: return null
        val version = version(file)
        if (!GeelyUpdates.isOlder(version, installedVersion)) return null
        return UpdateRelease("v" + GeelyUpdates.shownVersion(version), file.name, "", "", saved = file)
    }

    /**
     * The list of previous versions with the [saved] copy in it: the same release from GitHub keeps its notes and
     * installs from the copy; otherwise the copy takes its place in version order, in place of the oldest release
     * when the list is full. Without GitHub the copy alone.
     */
    fun offer(saved: UpdateRelease?, online: Result<List<UpdateRelease>>, limit: Int = 5): Result<List<UpdateRelease>> {
        if (saved == null) return online
        val releases = online.getOrElse { failure ->
            Log.w(TAG, "previous versions failed; the saved copy is the list", failure)
            return Result.success(listOf(saved))
        }
        val same = releases.indexOfFirst { !GeelyUpdates.isOlder(it.tagName, saved.tagName) && !GeelyUpdates.isOlder(saved.tagName, it.tagName) }
        if (same >= 0) return Result.success(releases.mapIndexed { index, release -> if (index == same) release.copy(saved = saved.saved) else release })
        // The version the driver came from stays in a full list; the oldest one from GitHub makes room.
        val kept = releases.take(limit - 1)
        val at = kept.indexOfFirst { GeelyUpdates.isOlder(it.tagName, saved.tagName) }.takeIf { it >= 0 } ?: kept.size
        return Result.success(kept.take(at) + saved + kept.drop(at))
    }

    /** Whole kept copies, newest version first. */
    private fun kept(directory: File): List<File> =
        directory.listFiles { file -> file.isFile && NAME.matches(file.name) }.orEmpty()
            .sortedWith { a, b ->
                when {
                    GeelyUpdates.isOlder(version(b), version(a)) -> -1
                    GeelyUpdates.isOlder(version(a), version(b)) -> 1
                    else -> a.name.compareTo(b.name)
                }
            }

    private fun version(file: File): String = NAME.matchEntire(file.name)!!.groupValues[1]

    private fun directory(context: Context) = File(context.filesDir, DIRECTORY)
}
