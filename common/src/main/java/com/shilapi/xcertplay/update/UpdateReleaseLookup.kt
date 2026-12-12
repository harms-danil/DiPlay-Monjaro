package com.shilapi.xcertplay.update

import java.net.URL
import java.net.URLConnection

internal object UpdateReleaseLookup {
    fun latest(
        installedVersion: String,
        userAgent: String,
        openConnection: (URL) -> URLConnection = { it.openConnection() },
    ): UpdateRelease? {
        val json = try {
            UpdateClient.fetchText(
                GeelyUpdates.releasesUrl(),
                "application/vnd.github+json",
                userAgent,
                openConnection,
            )
        } catch (limit: UpdateHttpException) {
            // The fork's car build asks GitHub's web page instead; its files never needed the API.
            val page = GeelyUpdates.latestPageUrl()
            if (!limit.rateLimited || page == null) throw limit
            val location = try {
                UpdateClient.redirectLocation(page, userAgent, openConnection)
            } catch (_: java.io.IOException) {
                throw limit
            }
            // Without a tag this proves nothing: report the limit, not "up to date", so a saved update stays.
            val release = GeelyUpdates.releaseFromLatestRedirect(location) ?: throw limit
            return release.takeIf { UpdateVersion.isNewer(it.tagName, installedVersion) }
        }
        val release = UpdateCatalog.parse(json) ?: return null
        return release.takeIf { UpdateVersion.isNewer(it.tagName, installedVersion) }
    }
}
