package com.shilapi.xcertplay.update

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.UnknownHostException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdateDownloaderTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var server: HttpServer
    private lateinit var root: String
    private val payload = ByteArray(120 * 1024) { (it % 251).toByte() }
    private val apkRequests = AtomicInteger()
    @Volatile private var dropFirst = 0
    @Volatile private var served: ByteArray = payload

    @Before
    fun startServer() {
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        root = "http://${server.address.hostString}:${server.address.port}"
        server.executor = Executors.newSingleThreadExecutor()
        server.createContext("/sums") { exchange ->
            val body = "${UpdateChecksums.sha256Hex(payload.inputStream())}  DiPlay-1.0.14-geely.apk\n".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/apk") { exchange ->
            val bytes = served
            val number = apkRequests.incrementAndGet()
            val start = exchange.requestHeaders.getFirst("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            if (start > 0) {
                exchange.responseHeaders.add("Content-Range", "bytes $start-${bytes.size - 1}/${bytes.size}")
                exchange.sendResponseHeaders(206, (bytes.size - start).toLong())
            } else {
                exchange.sendResponseHeaders(200, bytes.size.toLong())
            }
            if (number <= dropFirst) {
                exchange.responseBody.write(bytes, start, 10 * 1024)
                exchange.close()
                return@createContext
            }
            exchange.responseBody.use { it.write(bytes, start, bytes.size - start) }
        }
        server.start()
    }

    @After
    fun stopServer() {
        server.stop(0)
    }

    private val release get() = UpdateRelease("v1.0.14", "DiPlay-1.0.14-geely.apk", "$root/apk", "$root/sums")

    private class Recorder : UpdateDownloader.Listener {
        val retries = mutableListOf<Int>()
        var verified = 0
        override fun retrying(next: Int, attempts: Int, waitSeconds: Int) { retries.add(next) }
        override fun verifying() { verified++ }
    }

    private fun downloader(sleeps: MutableList<Long> = mutableListOf()) = UpdateDownloader(
        File(temporaryFolder.root, "update"), { it.openConnection() }, sleep = { sleeps.add(it) },
    )

    @Test
    fun dropsAreRetriedAndTheDownloadContinues() {
        dropFirst = 2
        val sleeps = mutableListOf<Long>()
        val recorder = Recorder()
        val apk = downloader(sleeps).fetch(release, recorder)
        assertEquals(payload.toList(), apk.readBytes().toList())
        assertEquals(listOf(2, 3), recorder.retries)
        assertEquals(listOf(15_000L, 15_000L), sleeps)
    }

    @Test
    fun aDamagedFileIsDownloadedOnceMoreFromTheStart() {
        served = payload.copyOf().also { it[5] = (it[5] + 1).toByte() }
        try {
            downloader().fetch(release, Recorder())
            throw AssertionError("expected UpdateChecksumException")
        } catch (expected: UpdateChecksumException) {
            assertEquals(2, apkRequests.get())
            assertEquals(UpdateProblem.CORRUPT, UpdateProblem.of(expected, internet = true))
        }
        served = payload
        val apk = downloader().fetch(release, Recorder())
        assertEquals(payload.toList(), apk.readBytes().toList())
    }

    @Test
    fun aVerifiedDownloadIsNotFetchedAgainAndOtherReleasesAreRemoved() {
        val old = File(temporaryFolder.root, "update/v1.0.13").apply { mkdirs() }
        File(old, "DiPlay-1.0.13-geely.apk").writeText("old")
        downloader().fetch(release, Recorder())
        downloader().fetch(release, Recorder())
        assertEquals(1, apkRequests.get())
        assertFalse(old.exists())
    }

    /** A release whose SHA256SUMS.txt lists another file is refused before a single APK byte. */
    @Test
    fun anApkMissingFromTheChecksumsIsRefusedBeforeDownloading() {
        val other = UpdateRelease("v1.0.14", "DiPlay-1.0.14-other.apk", "$root/apk", "$root/sums")
        try {
            downloader().fetch(other, Recorder())
            throw AssertionError("expected UpdateUnlistedException")
        } catch (expected: UpdateUnlistedException) {
            assertEquals(0, apkRequests.get())
        }
        assertFalse(UpdateRetry.retryable(UpdateUnlistedException("x")))
        assertEquals(UpdateProblem.OTHER, UpdateProblem.of(UpdateUnlistedException("x"), internet = true))
    }

    @Test
    fun theTagBecomesASafeFolderName() {
        assertEquals("v1.0.14", UpdateDownloader.folder("v1.0.14"))
        assertEquals("_.._evil", UpdateDownloader.folder("/../evil"))
        assertEquals("release", UpdateDownloader.folder(".."))
    }

    @Test
    fun onlyNetworkFailuresAreRetried() {
        assertTrue(UpdateRetry.retryable(IOException("Connection reset")))
        assertTrue(UpdateRetry.retryable(UpdateHttpException("u", 503, rateLimited = false)))
        assertFalse(UpdateRetry.retryable(UpdateHttpException("u", 404, rateLimited = false)))
        assertFalse(UpdateRetry.retryable(UpdateHttpException("u", 403, rateLimited = true)))
        assertFalse(UpdateRetry.retryable(UpdateNoSpaceException(10, 1)))
        assertFalse(UpdateRetry.retryable(IOException("write failed: ENOSPC (No space left on device)")))
        var calls = 0
        try {
            UpdateRetry.run(sleep = {}) { calls++; throw IOException("down") }
        } catch (expected: IOException) {
            assertEquals(5, calls)
        }
    }

    @Test
    fun problemsAreNamedForTheDriver() {
        assertEquals(UpdateProblem.NO_INTERNET, UpdateProblem.of(IOException("x"), internet = false))
        assertEquals(UpdateProblem.NO_INTERNET, UpdateProblem.of(UnknownHostException("api.github.com"), internet = true))
        assertEquals(UpdateProblem.GITHUB_UNREACHABLE, UpdateProblem.of(java.net.SocketTimeoutException(), internet = true))
        assertEquals(UpdateProblem.GITHUB_UNREACHABLE, UpdateProblem.of(UpdateHttpException("u", 502, false), internet = true))
        assertEquals(UpdateProblem.LOW_SPACE, UpdateProblem.of(IOException("write failed: ENOSPC"), internet = true))
        assertEquals(UpdateProblem.OTHER, UpdateProblem.of(UpdateHttpException("u", 404, false), internet = true))
    }
}
