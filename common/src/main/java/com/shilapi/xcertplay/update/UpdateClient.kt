package com.shilapi.xcertplay.update

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLConnection

internal object UpdateClient {
    internal const val RELEASES_URL =
        "https://api.github.com/repos/shihabal3amri/DiPlay/releases?per_page=3"
    private const val CONNECT_TIMEOUT_MILLIS = 10_000
    private const val READ_TIMEOUT_MILLIS = 30_000
    // Far above the release APKs (under 20 MB at v0.2.21). It stops a body that never ends.
    internal const val MAXIMUM_DOWNLOAD_BYTES = 64L * 1024 * 1024
    private const val MAXIMUM_TEXT_BYTES = 4 * 1024 * 1024
    private const val BUFFER_BYTES = 64 * 1024
    internal const val PART_SUFFIX = ".part"
    // Room left on the disk after the APK, for the copy in Download and the install.
    private const val SPACE_MARGIN_BYTES = 8L * 1024 * 1024

    private fun httpFailure(url: String, connection: HttpURLConnection, status: Int) = UpdateHttpException(
        url, status,
        rateLimited = status == 429 || (status == 403 && connection.getHeaderField("X-RateLimit-Remaining") == "0"),
    )

    /** The full size from `Content-Range: bytes 100-199/200`, or null when the server does not say. */
    internal fun contentRangeTotal(value: String?): Long? =
        value?.substringAfterLast('/', "")?.trim()?.toLongOrNull()?.takeIf { it > 0 }

    internal fun fetchText(
        url: String,
        accept: String?,
        userAgent: String,
        openConnection: (URL) -> URLConnection = { it.openConnection() },
    ): String {
        val connection = openConnection(URL(url)) as? HttpURLConnection
            ?: throw IOException("Request to $url did not open an HTTP connection")
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
            connection.readTimeout = READ_TIMEOUT_MILLIS
            connection.useCaches = false
            accept?.let { connection.setRequestProperty("Accept", it) }
            GeelyUpdates.headers(url).forEach { (name, value) -> connection.setRequestProperty(name, value) }
            connection.setRequestProperty("User-Agent", userAgent)
            val statusCode = connection.responseCode
            val stream = if (statusCode in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { readUtf8Limited(url, it) }.orEmpty()
            if (statusCode !in 200..299) throw httpFailure(url, connection, statusCode)
            return body
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Where [url] redirects, without following it, or null when it answers without a redirect. GitHub's web pages
     * answer `releases/latest` with a redirect to the newest release's tag.
     */
    internal fun redirectLocation(
        url: String,
        userAgent: String,
        openConnection: (URL) -> URLConnection = { it.openConnection() },
    ): String? {
        val connection = openConnection(URL(url)) as? HttpURLConnection
            ?: throw IOException("Request to $url did not open an HTTP connection")
        try {
            connection.instanceFollowRedirects = false
            connection.requestMethod = "GET"
            connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
            connection.readTimeout = READ_TIMEOUT_MILLIS
            connection.useCaches = false
            connection.setRequestProperty("User-Agent", userAgent)
            val statusCode = connection.responseCode
            if (statusCode in 300..399) {
                val location = connection.getHeaderField("Location") ?: return null
                return URL(URL(url), location).toString()
            }
            if (statusCode in 200..299 || statusCode == 404) return null
            throw httpFailure(url, connection, statusCode)
        } finally {
            connection.disconnect()
        }
    }

    internal fun download(
        url: String,
        destination: File,
        openConnection: (URL) -> URLConnection = { it.openConnection() },
        onProgress: (Long, Long?) -> Unit,
    ) {
        destination.parentFile?.mkdirs()
        val connection = openConnection(URL(url)) as? HttpURLConnection
            ?: throw IOException("Request to $url did not open an HTTP connection")
        try {
            connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
            connection.readTimeout = READ_TIMEOUT_MILLIS
            connection.useCaches = false
            GeelyUpdates.headers(url).forEach { (name, value) -> connection.setRequestProperty(name, value) }
            val statusCode = connection.responseCode
            if (statusCode !in 200..299) throw httpFailure(url, connection, statusCode)
            val total = connection.contentLengthLong.takeIf { it > 0 }
            if (total != null && total > MAXIMUM_DOWNLOAD_BYTES) throw UpdateTooLargeException(url)
            var written = 0L
            connection.inputStream.use { input ->
                destination.outputStream().use { output ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        written += read
                        if (written > MAXIMUM_DOWNLOAD_BYTES) throw UpdateTooLargeException(url)
                        onProgress(written, total)
                    }
                }
            }
            if (total != null && written != total) throw IOException("Incomplete download from $url")
        } catch (failure: Throwable) {
            destination.delete()
            throw failure
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Like [download], but the bytes go to `<destination>.part`, which stays after a network failure: the next call
     * asks for the rest with a Range request and appends it. A server that ignores the range sends the whole file,
     * which then replaces the part. Only a complete file is renamed to [destination].
     */
    internal fun downloadResumable(
        url: String,
        destination: File,
        openConnection: (URL) -> URLConnection = { it.openConnection() },
        freeSpace: (File) -> Long = { it.usableSpace },
        onProgress: (Long, Long?) -> Unit,
    ) {
        val directory = destination.absoluteFile.parentFile ?: throw IOException("No folder for $destination")
        directory.mkdirs()
        destination.delete()
        val part = File(destination.path + PART_SUFFIX)
        val existing = if (part.isFile) part.length() else 0L
        val connection = openConnection(URL(url)) as? HttpURLConnection
            ?: throw IOException("Request to $url did not open an HTTP connection")
        try {
            connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
            connection.readTimeout = READ_TIMEOUT_MILLIS
            connection.useCaches = false
            GeelyUpdates.headers(url).forEach { (name, value) -> connection.setRequestProperty(name, value) }
            if (existing > 0) connection.setRequestProperty("Range", "bytes=$existing-")
            val statusCode = connection.responseCode
            if (statusCode == 416) {
                // The part is longer than the file now behind the link: start over at the next try.
                part.delete()
                throw IOException("Download from $url cannot continue at byte $existing")
            }
            if (statusCode !in 200..299) throw httpFailure(url, connection, statusCode)
            val append = statusCode == 206 && existing > 0
            val start = if (append) existing else 0L
            val total = if (append) {
                contentRangeTotal(connection.getHeaderField("Content-Range"))
                    ?: connection.contentLengthLong.takeIf { it > 0 }?.plus(existing)
            } else {
                connection.contentLengthLong.takeIf { it > 0 }
            }
            if (total != null && total > MAXIMUM_DOWNLOAD_BYTES) throw UpdateTooLargeException(url)
            if (total != null) {
                val needed = total - start + SPACE_MARGIN_BYTES
                val free = freeSpace(directory)
                if (free < needed) throw UpdateNoSpaceException(needed, free)
            }
            var written = start
            if (start > 0) onProgress(written, total)
            connection.inputStream.use { input ->
                FileOutputStream(part, append).use { output ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        written += read
                        if (written > MAXIMUM_DOWNLOAD_BYTES) throw UpdateTooLargeException(url)
                        onProgress(written, total)
                    }
                }
            }
            if (total != null && written != total) throw IOException("Incomplete download from $url")
            if (!part.renameTo(destination)) throw IOException("Could not finish the download of $url")
        } catch (failure: Throwable) {
            // A network failure keeps the part for the next try; anything else would fail again the same way.
            if (!UpdateRetry.retryable(failure)) part.delete()
            throw failure
        } finally {
            connection.disconnect()
        }
    }

    private fun readUtf8Limited(url: String, stream: InputStream): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAXIMUM_TEXT_BYTES) throw IOException("Response from $url is too large")
            output.write(buffer, 0, read)
        }
        return output.toString("UTF-8")
    }
}
