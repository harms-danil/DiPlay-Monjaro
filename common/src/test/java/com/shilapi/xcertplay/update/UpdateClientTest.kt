package com.shilapi.xcertplay.update

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdateClientTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var server: HttpServer
    private lateinit var root: String

    @Before
    fun startServer() {
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        root = "http://${server.address.hostString}:${server.address.port}"
        server.executor = Executors.newSingleThreadExecutor()
        server.start()
    }

    @After
    fun stopServer() {
        server.stop(0)
    }

    @Test
    fun fetchTextReturnsTheBody() {
        val body = "[{\"tag_name\": \"v0.2.14\"}]"
        server.createContext("/releases") { exchange ->
            val bytes = body.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        assertEquals(body, UpdateClient.fetchText("$root/releases", "application/vnd.github+json", "DiPlay/test"))
    }

    @Test
    fun fetchTextUsesTheSuppliedNetworkConnectionFactory() {
        server.createContext("/selected-network") { exchange ->
            val bytes = "[]".toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        val selected = AtomicBoolean()

        UpdateClient.fetchText("$root/selected-network", null, "DiPlay/test") { url ->
            selected.set(true)
            url.openConnection()
        }

        assertTrue(selected.get())
    }

    @Test
    fun fetchTextFailsOnHttpErrors() {
        server.createContext("/releases") { exchange ->
            exchange.sendResponseHeaders(403, -1)
            exchange.close()
        }
        try {
            UpdateClient.fetchText("$root/releases", null, "DiPlay/test")
            throw AssertionError("expected an IOException")
        } catch (expected: java.io.IOException) {
            assertTrue(expected.message!!.contains("403"))
        }
    }

    @Test
    fun downloadWritesTheFileAndReportsProgress() {
        val payload = ByteArray(200 * 1024) { (it % 251).toByte() }
        server.createContext("/apk") { exchange ->
            exchange.sendResponseHeaders(200, payload.size.toLong())
            exchange.responseBody.use { it.write(payload) }
        }
        val destination = File(temporaryFolder.root, "update/DiPlay.apk")
        val reports = mutableListOf<Pair<Long, Long?>>()
        UpdateClient.download("$root/apk", destination) { written, total -> reports.add(written to total) }
        assertEquals(payload.toList(), destination.readBytes().toList())
        assertEquals(payload.size.toLong(), reports.last().first)
        assertEquals(payload.size.toLong(), reports.last().second)
    }

    @Test
    fun failedDownloadsLeaveNoPartialFile() {
        server.createContext("/apk") { exchange ->
            exchange.sendResponseHeaders(200, 1024L)
            exchange.responseBody.use { it.write(ByteArray(16)) }
            exchange.close()
        }
        val destination = File(temporaryFolder.root, "update/DiPlay.apk")
        try {
            UpdateClient.download("$root/apk", destination) { _, _ -> }
            throw AssertionError("expected an IOException")
        } catch (expected: java.io.IOException) {
            assertTrue(!destination.exists())
        }
    }
    private fun assertRefusedAsTooLarge(path: String, length: Long) {
        val chunk = ByteArray(1024 * 1024)
        server.createContext(path) { exchange ->
            exchange.sendResponseHeaders(200, length)
            exchange.responseBody.use { out -> repeat(70) { out.write(chunk) } }
        }
        val destination = File(temporaryFolder.root, "update/DiPlay.apk")
        try {
            UpdateClient.download("$root$path", destination) { _, _ -> }
            throw AssertionError("expected an IOException, got ${destination.length()} bytes")
        } catch (expected: java.io.IOException) {
            assertTrue(!destination.exists())
        }
    }

    @Test
    fun downloadRefusesABodyBeyondTheLimitWhenItsLengthIsKnown() = assertRefusedAsTooLarge("/big", 70L * 1024 * 1024)

    @Test
    fun downloadRefusesABodyBeyondTheLimitWhenItsLengthIsNotKnown() = assertRefusedAsTooLarge("/chunked", 0L)

    @Test
    fun anInterruptedDownloadContinuesWhereItStopped() {
        val payload = ByteArray(300 * 1024) { (it % 239).toByte() }
        val ranges = mutableListOf<String?>()
        var first = true
        server.createContext("/apk") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            ranges.add(range)
            if (first) {
                // The connection drops after a third of the file.
                first = false
                exchange.sendResponseHeaders(200, payload.size.toLong())
                exchange.responseBody.write(payload, 0, 100 * 1024)
                exchange.close()
                return@createContext
            }
            val start = range!!.removePrefix("bytes=").removeSuffix("-").toInt()
            exchange.responseHeaders.add("Content-Range", "bytes $start-${payload.size - 1}/${payload.size}")
            exchange.sendResponseHeaders(206, (payload.size - start).toLong())
            exchange.responseBody.use { it.write(payload, start, payload.size - start) }
        }
        val destination = File(temporaryFolder.root, "update/DiPlay.apk")
        val part = File(destination.path + UpdateClient.PART_SUFFIX)
        try {
            UpdateClient.downloadResumable("$root/apk", destination) { _, _ -> }
            throw AssertionError("expected an IOException")
        } catch (expected: java.io.IOException) {
            assertTrue(!destination.exists())
            assertTrue(part.length() > 0)
        }
        val reports = mutableListOf<Pair<Long, Long?>>()
        UpdateClient.downloadResumable("$root/apk", destination) { written, total -> reports.add(written to total) }
        assertEquals(payload.toList(), destination.readBytes().toList())
        assertTrue(!part.exists())
        assertEquals(null, ranges[0])
        assertEquals("bytes=${reports.first().first}-", ranges[1])
        assertEquals(payload.size.toLong() to payload.size.toLong(), reports.last())
    }

    @Test
    fun aServerThatIgnoresTheRangeSendsTheWholeFileAgain() {
        val payload = ByteArray(64 * 1024) { (it % 13).toByte() }
        server.createContext("/apk") { exchange ->
            exchange.sendResponseHeaders(200, payload.size.toLong())
            exchange.responseBody.use { it.write(payload) }
        }
        val destination = File(temporaryFolder.root, "update/DiPlay.apk")
        destination.parentFile!!.mkdirs()
        File(destination.path + UpdateClient.PART_SUFFIX).writeBytes(ByteArray(1000) { 7 })
        UpdateClient.downloadResumable("$root/apk", destination) { _, _ -> }
        assertEquals(payload.toList(), destination.readBytes().toList())
    }

    @Test
    fun aFullDiskIsNamedBeforeTheDownload() {
        val payload = ByteArray(64 * 1024)
        server.createContext("/apk") { exchange ->
            exchange.sendResponseHeaders(200, payload.size.toLong())
            runCatching { exchange.responseBody.use { it.write(payload) } }
        }
        val destination = File(temporaryFolder.root, "update/DiPlay.apk")
        try {
            // 64 KB plus the 8 MB kept free do not fit into 1 MB.
            UpdateClient.downloadResumable("$root/apk", destination, freeSpace = { 1024L * 1024 }) { _, _ -> }
            throw AssertionError("expected UpdateNoSpaceException")
        } catch (expected: UpdateNoSpaceException) {
            assertTrue(!File(destination.path + UpdateClient.PART_SUFFIX).exists())
        }
    }

    @Test
    fun githubsRateLimitIsRecognised() {
        server.createContext("/releases") { exchange ->
            exchange.responseHeaders.add("X-RateLimit-Remaining", "0")
            val body = "{\"message\":\"API rate limit exceeded\"}".toByteArray()
            exchange.sendResponseHeaders(403, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        try {
            UpdateClient.fetchText("$root/releases", null, "DiPlay/test")
            throw AssertionError("expected UpdateHttpException")
        } catch (expected: UpdateHttpException) {
            assertEquals(403, expected.status)
            assertTrue(expected.rateLimited)
            assertEquals(UpdateProblem.RATE_LIMIT, UpdateProblem.of(expected, internet = true))
        }
    }

    @Test
    fun theFullSizeIsReadFromContentRange() {
        assertEquals(200L, UpdateClient.contentRangeTotal("bytes 100-199/200"))
        assertEquals(null, UpdateClient.contentRangeTotal("bytes 100-199/*"))
        assertEquals(null, UpdateClient.contentRangeTotal(null))
    }
}
