package com.shilapi.xcertplay.update

import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URL
import java.util.concurrent.Executors
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** GitHub's API allows 60 checks an hour per address; a mobile network's shared address often has none left. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class UpdateReleaseLookupTest {
    private lateinit var server: HttpServer
    @Volatile private var location: String? = "https://github.com/harms-danil/DiPlay-Monjaro/releases/tag/v1.0.15"
    @Volatile private var apiStatus = 403
    @Volatile private var webStatus = 302
    private val webRequests = mutableListOf<String>()
    @Volatile private var apiBody: String? = null
    private val apiRequests = mutableListOf<String>()

    @Before fun start() {
        GeelyUpdates.configure("harms-danil/DiPlay-Monjaro")
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.executor = Executors.newSingleThreadExecutor()
        server.createContext("/api") { exchange ->
            synchronized(apiRequests) { apiRequests.add(exchange.requestURI.toString()) }
            val listed = apiBody
            if (listed == null) exchange.responseHeaders.add("X-RateLimit-Remaining", "0")
            val body = (listed ?: "{\"message\":\"API rate limit exceeded\"}").toByteArray()
            exchange.sendResponseHeaders(if (listed == null) apiStatus else 200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/web") { exchange ->
            synchronized(webRequests) { webRequests.add(exchange.requestURI.path) }
            val target = location
            if (target == null) {
                exchange.sendResponseHeaders(404, -1)
            } else {
                exchange.responseHeaders.add("Location", target)
                exchange.sendResponseHeaders(webStatus, -1)
            }
            exchange.close()
        }
        server.createContext("/followed") { exchange ->
            synchronized(webRequests) { webRequests.add(exchange.requestURI.path) }
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        server.start()
    }

    @After fun stop() {
        server.stop(0)
        GeelyUpdates.configure(null)
    }

    /** api.github.com and github.com, both answered by the local server. */
    private val connections: (URL) -> java.net.URLConnection = { url ->
        val base = "http://${server.address.hostString}:${server.address.port}"
        val prefix = if (url.host == "api.github.com") "/api" else "/web"
        URL(base + prefix + url.path + (url.query?.let { "?$it" } ?: "")).openConnection()
    }

    private fun published(tag: String): String {
        val download = "https://github.com/harms-danil/DiPlay-Monjaro/releases/download/$tag/"
        val apk = "DiPlay-${tag.removePrefix("v")}-geely.apk"
        return """{"tag_name": "$tag", "draft": false, "prerelease": false, "body": "", "assets": [""" +
            """{"name": "$apk", "browser_download_url": "$download$apk"},""" +
            """{"name": "SHA256SUMS.txt", "browser_download_url": "${download}SHA256SUMS.txt"}]}"""
    }

    @Test fun previousListsUpToFiveOlderReleasesNewestFirst() {
        apiBody = (19 downTo 13).joinToString(",", "[", "]") { published("v1.0.$it") }
        val previous = UpdateReleaseLookup.previous("1.0.18-geely", "DiPlay-test", connections)
        assertEquals(listOf("v1.0.17", "v1.0.16", "v1.0.15", "v1.0.14", "v1.0.13"), previous.map { it.tagName })
        assertTrue(UpdateReleaseLookup.previous("1.0.13-geely", "DiPlay-test", connections).isEmpty())
        val request = synchronized(apiRequests) { apiRequests.first() }
        assertTrue(request, request.startsWith("/api/repos/harms-danil/DiPlay-Monjaro/releases") && "per_page=20" in request)
    }

    /** A redirect names one release only, so the list has no web-page fallback. */
    @Test fun previousUnderARateLimitIsTheRateLimit() {
        val failure = runCatching { UpdateReleaseLookup.previous("1.0.18-geely", "DiPlay-test", connections) }.exceptionOrNull()
        assertTrue("$failure", failure is UpdateHttpException && failure.rateLimited)
        assertTrue(synchronized(webRequests) { webRequests.isEmpty() })
    }

    @Test fun aRateLimitFallsBackToTheLatestReleasePage() {
        val release = UpdateReleaseLookup.latest("1.0.14-geely", "DiPlay-test", connections)!!
        assertEquals("v1.0.15", release.tagName)
        assertEquals("DiPlay-1.0.15-geely.apk", release.apkName)
        assertEquals("https://github.com/harms-danil/DiPlay-Monjaro/releases/download/v1.0.15/DiPlay-1.0.15-geely.apk",
            release.apkUrl)
        assertEquals("https://github.com/harms-danil/DiPlay-Monjaro/releases/download/v1.0.15/SHA256SUMS.txt",
            release.checksumsUrl)
        assertTrue(GeelyUpdates.isOwnAssetUrl(release.apkUrl) && GeelyUpdates.isOwnAssetUrl(release.checksumsUrl))
        assertEquals(listOf("/web/harms-danil/DiPlay-Monjaro/releases/latest"), synchronized(webRequests) { webRequests.toList() })
        // The installed build or an older one is no update.
        assertNull(UpdateReleaseLookup.latest("1.0.15-geely", "DiPlay-test", connections))
    }

    /** "Up to date" would clear a saved update, so a page that names no tag of ours stays the rate limit. */
    @Test fun aRedirectWithoutAnOwnTagStaysTheRateLimit() {
        val noTag = listOf(
            null,
            "https://github.com/harms-danil/DiPlay-Monjaro/releases",
            "https://github.com/someone/else/releases/tag/v9.0.0",
            "https://github.com/harms-danil/DiPlay-Monjaro/releases/tag/v1.0.15%2F..%2Fx",
            "https://github.com/harms-danil/DiPlay-Monjaro/releases/tag/v1.0.15-hotfix",
        )
        for (target in noTag) {
            location = target
            assertRateLimited(target)
        }
        location = "https://github.com/harms-danil/DiPlay-Monjaro/releases/tag/v1.0.15"
        webStatus = 200
        assertRateLimited("a page with no redirect")
    }

    @Test fun aFailingPageStaysTheRateLimit() {
        webStatus = 500
        assertRateLimited("a server error")
        webStatus = 403
        assertRateLimited("a refused page")
    }

    /** Followed, the redirect would end on the release page and its tag would be lost. */
    @Test fun theRedirectIsReadNotFollowed() {
        val base = "http://${server.address.hostString}:${server.address.port}"
        location = "$base/followed/tag"
        assertEquals("$base/followed/tag", UpdateClient.redirectLocation("$base/web/latest", "DiPlay-test"))
        assertEquals(listOf("/web/latest"), synchronized(webRequests) { webRequests.toList() })
    }

    private fun assertRateLimited(case: String?) {
        val failure = runCatching { UpdateReleaseLookup.latest("1.0.14-geely", "DiPlay-test", connections) }
            .exceptionOrNull()
        assertTrue("$case: $failure", failure is UpdateHttpException && failure.rateLimited && failure.status == 403)
    }

    @Test fun otherFailuresAndTheUpstreamSourceStayErrors() {
        apiStatus = 404
        val notFound = runCatching { UpdateReleaseLookup.latest("1.0.14-geely", "DiPlay-test", connections) }
        assertEquals(404, (notFound.exceptionOrNull() as UpdateHttpException).status)
        apiStatus = 403
        GeelyUpdates.configure(null)
        val upstream = runCatching { UpdateReleaseLookup.latest("0.2.22", "DiPlay-test", connections) }
        assertTrue((upstream.exceptionOrNull() as UpdateHttpException).rateLimited)
        assertTrue(synchronized(webRequests) { webRequests.isEmpty() })
    }
}
