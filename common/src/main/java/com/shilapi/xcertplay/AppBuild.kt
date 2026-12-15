package com.shilapi.xcertplay

import android.content.Context
import android.content.pm.PackageManager

/**
 * Which build of DiPlay runs: version, version code and the commit it was built from. The 2026-12-15 log had
 * three builds in one day (an older one, a test build and 1.4.2) and showed none of them, so every log start
 * and the diagnostic report now name it.
 */
internal object AppBuild {
    private const val BUILD_COMMIT_KEY = "com.shilapi.xcertplay.BUILD_COMMIT"
    private const val COMMIT_CHARS = 8

    /** `version=1.4.3-geely code=1040003 commit=0123abcd`; unknown parts read `unknown`. */
    fun describe(context: Context): String {
        val manager = context.packageManager
        val info = runCatching { manager.getPackageInfo(context.packageName, 0) }.getOrNull()
        @Suppress("DEPRECATION")
        val code = info?.versionCode?.toString() ?: UNKNOWN
        val commit = runCatching {
            manager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA).metaData
                ?.getString(BUILD_COMMIT_KEY)
        }.getOrNull()
        return line(info?.versionName, code, commit)
    }

    internal fun line(versionName: String?, code: String, commit: String?): String =
        "version=${versionName?.takeIf { it.isNotBlank() } ?: UNKNOWN} code=$code " +
            "commit=${commit?.trim()?.takeIf { it.isNotEmpty() }?.take(COMMIT_CHARS) ?: UNKNOWN}"

    private const val UNKNOWN = "unknown"
}
