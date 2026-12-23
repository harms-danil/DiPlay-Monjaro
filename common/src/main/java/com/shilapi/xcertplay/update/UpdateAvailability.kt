package com.shilapi.xcertplay.update

import android.content.Context

/** Durable metadata only. APK downloads always remain an explicit foreground action. */
internal object UpdateAvailability {
    private const val PREFERENCES = "diplay_update_availability"
    private const val TAG = "tag"
    private const val APK_NAME = "apk_name"
    private const val APK_URL = "apk_url"
    private const val CHECKSUMS_URL = "checksums_url"
    private const val NOTES = "notes"
    private const val LAST_ATTEMPT_MILLIS = "last_attempt_millis"
    private const val BACKGROUND_CHECKS = "background_checks"
    private const val LAST_RESULT = "last_result"
    private const val LAST_RESULT_MILLIS = "last_result_millis"
    private const val LAST_INSTALL = "last_install"
    private const val LAST_INSTALL_MILLIS = "last_install_millis"
    private const val POSTPONED_TAG = "postponed_tag"
    private const val ANNOUNCED_TAG = "announced_tag"

    /** The background check runs every hour; a little less here, so a run that comes early is not skipped. */
    internal const val CHECK_INTERVAL_MILLIS = 55L * 60 * 1000

    private fun preferences(context: Context) =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun backgroundChecksEnabled(context: Context): Boolean =
        preferences(context).getBoolean(BACKGROUND_CHECKS, true)

    fun saveBackgroundChecksEnabled(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean(BACKGROUND_CHECKS, enabled).apply()
    }

    /** The driver answered the update window: it does not open by itself for that release again. */
    fun announce(context: Context, tagName: String) {
        preferences(context).edit().putString(ANNOUNCED_TAG, tagName).apply()
    }

    fun announced(context: Context, tagName: String): Boolean =
        preferences(context).getString(ANNOUNCED_TAG, null) == tagName

    /** "Hide" on the update bar: that release is not offered by the bar again; a newer one is. */
    fun postpone(context: Context, tagName: String) {
        preferences(context).edit().putString(POSTPONED_TAG, tagName).apply()
    }

    fun postponed(context: Context, tagName: String): Boolean =
        preferences(context).getString(POSTPONED_TAG, null) == tagName

    fun available(context: Context, installedVersion: String): UpdateRelease? {
        val values = preferences(context)
        val release = UpdateRelease(
            tagName = values.getString(TAG, null) ?: return null,
            apkName = values.getString(APK_NAME, null) ?: return null,
            apkUrl = values.getString(APK_URL, null) ?: return null,
            checksumsUrl = values.getString(CHECKSUMS_URL, null) ?: return null,
            notes = values.getString(NOTES, null).orEmpty(),
        )
        if (GeelyUpdates.ownRelease(release.apkUrl) && UpdateVersion.isNewer(release.tagName, installedVersion)) return release
        clear(context)
        return null
    }

    /** Saves [release] and returns it as kept, which is what the screen should show. */
    fun save(context: Context, release: UpdateRelease): UpdateRelease {
        val values = preferences(context)
        // The rate-limit fallback finds a release without its notes; keep what an API check saved for the same tag.
        val savedNotes = values.getString(NOTES, null)
        if (release.notes.isEmpty() && values.getString(TAG, null) == release.tagName && !savedNotes.isNullOrEmpty()) {
            return release.copy(notes = savedNotes)
        }
        values.edit()
            .putString(TAG, release.tagName)
            .putString(APK_NAME, release.apkName)
            .putString(APK_URL, release.apkUrl)
            .putString(CHECKSUMS_URL, release.checksumsUrl)
            .putString(NOTES, release.notes)
            .apply()
        return release
    }

    fun clear(context: Context) {
        preferences(context).edit()
            .remove(TAG)
            .remove(APK_NAME)
            .remove(APK_URL)
            .remove(CHECKSUMS_URL)
            .remove(NOTES)
            .apply()
    }

    fun shouldCheck(context: Context, nowMillis: Long): Boolean {
        val lastAttempt = preferences(context).getLong(LAST_ATTEMPT_MILLIS, 0L)
        return lastAttempt <= 0L || nowMillis < lastAttempt || nowMillis - lastAttempt >= CHECK_INTERVAL_MILLIS
    }

    fun recordAttempt(context: Context, nowMillis: Long) {
        preferences(context).edit().putLong(LAST_ATTEMPT_MILLIS, nowMillis).apply()
    }

    fun recordResult(context: Context, nowMillis: Long, result: String) {
        preferences(context).edit().putString(LAST_RESULT, result).putLong(LAST_RESULT_MILLIS, nowMillis).apply()
    }

    fun recordInstall(context: Context, nowMillis: Long, outcome: String) {
        preferences(context).edit().putString(LAST_INSTALL, outcome).putLong(LAST_INSTALL_MILLIS, nowMillis).apply()
    }

    /** One diagnostic line. Ages are relative so the report needs no clock or locale. */
    fun report(context: Context, nowMillis: Long): String {
        val values = preferences(context)
        fun age(key: String) = values.getLong(key, 0L).takeIf { it > 0L }
            ?.let { "${(nowMillis - it).coerceAtLeast(0L) / 60_000} min ago" } ?: "never"
        return "Update check: background=${if (backgroundChecksEnabled(context)) "on" else "off"}; " +
            "lastSuccess=${age(LAST_ATTEMPT_MILLIS)}; cachedRelease=${values.getString(TAG, null) ?: "none"}; " +
            "lastResult=${values.getString(LAST_RESULT, null) ?: "none"} (${age(LAST_RESULT_MILLIS)}); " +
            "lastInstall=${values.getString(LAST_INSTALL, null) ?: "none"} (${age(LAST_INSTALL_MILLIS)})"
    }

    internal fun clearAllForTest(context: Context) {
        preferences(context).edit().clear().commit()
    }
}
