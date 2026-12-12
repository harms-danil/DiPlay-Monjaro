package com.shilapi.xcertplay.update

import android.content.Context
import android.util.Log
import java.io.File

/**
 * One copy of the version that was installed before the last install, so the driver can go back one version without
 * the internet. The copy is the installed APK itself, taken right before an install replaces it, and it replaces the
 * copy kept before: the head unit stores one APK at most. Older versions come from GitHub.
 */
internal object PreviousApk {
    private const val TAG = "DiPlay-Update"
    private const val DIRECTORY = "previous-version"
    // A copy in progress: never offered, and removed by the next prepare when a killed process left it behind.
    private const val PART = ".part"
    private val NAME = Regex("DiPlay-(.+)\\.apk")

    /** Copies the installed APK aside before an install; null when it cannot, which never stops the install. */
    fun prepare(context: Context): File? {
        val versionName = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            .getOrNull() ?: return null
        val application = context.applicationInfo
        val source = application.sourceDir ?: return null
        return prepare(File(source), application.splitSourceDirs, versionName, directory(context))
    }

    /** An install in [splits] is not copied: its base APK alone would not install. */
    internal fun prepare(source: File, splits: Array<String>?, versionName: String, directory: File): File? {
        if (!splits.isNullOrEmpty() || !source.isFile || '/' in versionName) return null
        directory.listFiles { file -> file.name.endsWith(PART) }?.forEach { it.delete() }
        val part = File(directory, "DiPlay-$versionName.apk$PART")
        return try {
            directory.mkdirs()
            source.copyTo(part, overwrite = true)
        } catch (failure: Exception) {
            Log.w(TAG, "could not copy the installed version aside", failure)
            part.delete()
            null
        }
    }

    /** The [prepared] copy becomes the one kept copy; every other file in its folder goes. */
    fun keep(prepared: File): Boolean {
        val directory = prepared.parentFile ?: return false
        val kept = File(directory, prepared.name.removeSuffix(PART))
        if (!prepared.renameTo(kept)) {
            Log.w(TAG, "could not keep the copy ${kept.name}")
            prepared.delete()
            return false
        }
        directory.listFiles()?.filter { it != kept }?.forEach { it.delete() }
        Log.i(TAG, "kept a copy of ${kept.name}")
        return true
    }

    fun discard(prepared: File) {
        prepared.delete()
    }

    /**
     * Whether the copy stays once the install was asked for. A rollback that could not start keeps the copy it may
     * have been installing; an update that adbd did not start goes on in the system installer.
     */
    fun keepAfter(started: Boolean, rollback: Boolean): Boolean = started || !rollback

    fun saved(context: Context, installedVersion: String): UpdateRelease? = saved(directory(context), installedVersion)

    /** The kept copy as a release for the list, when it is older than [installedVersion]. */
    internal fun saved(directory: File, installedVersion: String): UpdateRelease? {
        val file = directory.listFiles()?.firstOrNull { it.isFile && NAME.matches(it.name) } ?: return null
        val version = NAME.matchEntire(file.name)?.groupValues?.get(1) ?: return null
        if (!GeelyUpdates.isOlder(version, installedVersion)) return null
        return UpdateRelease("v" + GeelyUpdates.shownVersion(version), file.name, "", "", saved = file)
    }

    /**
     * The list of previous versions with the [saved] copy in it: the same release from GitHub keeps its notes and
     * installs from the copy; otherwise the copy takes its place in version order. Without GitHub the copy alone.
     */
    fun offer(saved: UpdateRelease?, online: Result<List<UpdateRelease>>, limit: Int = 5): Result<List<UpdateRelease>> {
        if (saved == null) return online
        val releases = online.getOrElse { return Result.success(listOf(saved)) }
        val same = releases.indexOfFirst { !GeelyUpdates.isOlder(it.tagName, saved.tagName) && !GeelyUpdates.isOlder(saved.tagName, it.tagName) }
        if (same >= 0) return Result.success(releases.mapIndexed { index, release -> if (index == same) release.copy(saved = saved.saved) else release })
        val at = releases.indexOfFirst { GeelyUpdates.isOlder(it.tagName, saved.tagName) }.takeIf { it >= 0 } ?: releases.size
        return Result.success((releases.take(at) + saved + releases.drop(at)).take(limit))
    }

    private fun directory(context: Context) = File(context.filesDir, DIRECTORY)
}
