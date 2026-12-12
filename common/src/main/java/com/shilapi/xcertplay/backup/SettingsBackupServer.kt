package com.shilapi.xcertplay.backup

import com.shilapi.xcertplay.airplay.RtspMessage
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

data class SettingsBackupEndpoint(val port: Int, val token: String, val code: String = "") {
    fun url(address: String) = "http://$address:$port/b/$token/"

    /** What someone without a camera types; a browser adds the scheme. The page it opens asks for [code]. */
    fun typedAddress(address: String) = "$address:$port"
}

/**
 * One-request-per-connection HTTP transport that serves the settings backup page.
 *
 * Each connection is read on its own thread. A browser opens spare connections before it needs
 * them and may never use them; read in turn, one of those would hold up every request behind it
 * until it timed out. The requests themselves are still answered one at a time.
 */
/** A download written straight to the connection, for one too large to hold in memory. */
fun interface StreamedBody {
    fun writeTo(out: OutputStream)
}

class SettingsBackupServer(
    private val page: ByteArray,
    private val export: () -> ByteArray,
    private val import: (ByteArray) -> SettingsImportOutcome,
    /** The diagnostic report as text, or null when the page has none to offer. */
    private val report: (() -> ByteArray)? = null,
    /** The page that asks for the typed code, or null when the address cannot be typed. */
    private val codePage: ByteArray? = null,
    /**
     * A zip of the head unit's own button-service files for a developer, or null when this head unit has
     * none to offer. The page shows its link only when it is offered.
     */
    private val headUnitCode: (() -> ByteArray?)? = null,
    /**
     * The report followed by every file of the detailed log, or null while that log is off or empty.
     * It can be tens of megabytes, so it is written to the connection as it is read. The page shows
     * its link only when it is offered.
     */
    private val fullLog: (() -> StreamedBody?)? = null,
) {
    private var server: ServerSocket? = null
    private var thread: Thread? = null
    private var connections: ExecutorService? = null
    private val open: MutableSet<Socket> = Collections.newSetFromMap(ConcurrentHashMap())
    private val answering = Any()
    private var token: String = ""
    private var code: String = ""
    @Volatile private var wrongCodes = 0
    @Volatile private var closed = true
    /** Where the typed code leads on the page, for example "#report". */
    @Volatile var landing = ""
    /** False once too many wrong codes were typed. The link in the QR code keeps working. */
    val codeEntryOpen: Boolean get() = codePage != null && wrongCodes < MAX_WRONG_CODES
    /** Called on a connection thread when the last allowed wrong code was typed. */
    var onCodeEntryClosed: (() -> Unit)? = null
    var onImported: ((SettingsImportOutcome) -> Unit)? = null
    /** Called on the server thread when nobody used the page for [idleTimeoutMillis]. */
    var onIdle: (() -> Unit)? = null
    var idleTimeoutMillis = IDLE_TIMEOUT_MILLIS
    /** The port asked for when the address may be typed; any free one is taken when it is busy. */
    var typedPort = TYPED_PORT

    private fun listen(port: Int): ServerSocket? {
        val socket = ServerSocket()
        return try {
            socket.apply {
                reuseAddress = true
                // accept() wakes up regularly: closing a socket that another thread waits in accept() on
                // waits for that accept() on some JVMs (a test hung for its whole idle timeout on macOS).
                soTimeout = minOf(idleTimeoutMillis, ACCEPT_POLL_MILLIS)
                bind(InetSocketAddress(port), BACKLOG)
            }
        } catch (_: Exception) {
            runCatching { socket.close() }
            null
        }
    }

    fun start(): SettingsBackupEndpoint? {
        // A typed address is worth keeping the same: the browser remembers it, and next time only the
        // code has to be typed. The link in the QR code does not care which port it carries.
        val bound = (if (codePage != null) listen(typedPort) else null) ?: listen(0) ?: return null
        val random = ByteArray(8)
        SecureRandom().nextBytes(random)
        token = random.joinToString("") { "%02x".format(it) }
        // Not String.format: in some locales it writes other digits than the ones a keyboard types.
        code = SecureRandom().nextInt(CODE_SPACE).toString().padStart(CODE_DIGITS, '0')
        wrongCodes = 0
        server = bound
        connections = ThreadPoolExecutor(0, MAX_CONNECTIONS, 30L, TimeUnit.SECONDS, SynchronousQueue()) { task ->
            Thread(task, "settings-backup-connection").apply { isDaemon = true }
        }
        closed = false
        thread = Thread({ loop() }, "settings-backup").apply { isDaemon = true; start() }
        return SettingsBackupEndpoint(bound.localPort, token, if (codePage != null) code else "")
    }

    fun stop() {
        closed = true
        runCatching { server?.close() }
        server = null
        val accepting = thread
        thread = null
        connections?.shutdown()
        connections = null
        // A connection still waiting for its request would otherwise outlive the page by its timeout.
        // Walked in place: connection threads drop their own entry at any moment, and a copy taken
        // with toList() can fail when one goes between its size check and its read.
        for (socket in open) runCatching { socket.close() }
        // close() can leave the listener open until loop()'s accept() returns. Until then the port still
        // takes connections and the next start() cannot have it again, so wait for loop() to end (it
        // wakes at least every ACCEPT_POLL_MILLIS). Not from loop() itself, which stops on idle.
        if (accepting != null && accepting !== Thread.currentThread()) {
            runCatching { accepting.join(2L * ACCEPT_POLL_MILLIS) }
        }
    }

    private fun loop() {
        var lastConnection = System.nanoTime()
        while (!closed) {
            val socket = try {
                server?.accept()
            } catch (_: SocketTimeoutException) {
                // Anyone on the car's network can reach it, so it does not wait for them forever.
                if (closed) break
                if (System.nanoTime() - lastConnection < TimeUnit.MILLISECONDS.toNanos(idleTimeoutMillis.toLong())) continue
                stop()
                onIdle?.invoke()
                null
            } catch (_: Exception) {
                null
            } ?: break
            lastConnection = System.nanoTime()
            try {
                connections?.execute { handle(socket) } ?: socket.close()
            } catch (_: RejectedExecutionException) {
                // Every thread is busy: refuse this one, and the browser asks again.
                runCatching { socket.close() }
            }
        }
    }

    private fun handle(socket: Socket) {
        open.add(socket)
        if (closed) runCatching { socket.close() }
        try {
            serve(socket)
        } finally {
            open.remove(socket)
        }
    }

    private fun serve(socket: Socket) {
        socket.use {
            runCatching {
                it.soTimeout = 10_000
                it.tcpNoDelay = true
                val request = readRequest(it.getInputStream()) ?: return
                if (streamFullLog(request, it.getOutputStream())) return
                // A failure while preparing the answer is told to the browser; without an answer it
                // would show a connection that opened and then gave nothing.
                val (status, headers, body) = synchronized(answering) {
                    runCatching { respond(request) }.getOrElse { failed() }
                }
                it.getOutputStream().apply {
                    write(
                        RtspMessage.buildResponse(
                            request,
                            RtspMessage.Response(
                                protocol = "HTTP/1.1",
                                status = status,
                                headers = headers + ("Connection" to "close"),
                                body = body,
                            ),
                        ),
                    )
                    flush()
                }
            }
        }
    }

    private fun readRequest(input: InputStream): RtspMessage.Request? {
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (buffer.size() <= MAX_REQUEST) {
            val read = try { input.read(chunk) } catch (_: SocketTimeoutException) { break } ?: break
            if (read <= 0) break
            // A browser that tries HTTPS first on a typed address sends a TLS hello. Closing at once
            // lets it fall back to HTTP now, not after the read timeout.
            if (buffer.size() == 0 && chunk[0] == TLS_HANDSHAKE) return null
            buffer.write(chunk, 0, read)
            val parsed = RtspMessage.parseMessages(buffer.toByteArray())
            if (parsed.messages.isNotEmpty()) return parsed.messages.first()
        }
        return null
    }

    private fun respond(request: RtspMessage.Request): Triple<Int, Map<String, String>, ByteArray> {
        val path = request.path.substringBefore('?')
        if (codePage != null && path == "/" && request.method == "GET") {
            return Triple(200, mapOf("Content-Type" to "text/html; charset=utf-8", "Cache-Control" to "no-store"), codePage)
        }
        if (codePage != null && path == "/code" && request.method == "POST") return checkCode(request.body)
        val prefix = "/b/$token"
        val authorized = path == prefix || path.startsWith("$prefix/")
        if (!authorized) return notFound()
        val route = path.removePrefix("$prefix/").trimEnd('/')
        return when {
            route.isEmpty() && request.method == "GET" ->
                Triple(200, mapOf("Content-Type" to "text/html; charset=utf-8", "Cache-Control" to "no-store"), page)
            route == "export" && request.method == "GET" -> Triple(
                200,
                mapOf(
                    "Content-Type" to "application/json",
                    "Content-Disposition" to "attachment; filename=\"$EXPORT_FILE\"",
                    "Cache-Control" to "no-store",
                ),
                export(),
            )
            route == "report" && request.method == "GET" && report != null -> Triple(
                200,
                mapOf(
                    "Content-Type" to "text/plain; charset=utf-8",
                    "Content-Disposition" to "attachment; filename=\"$REPORT_FILE\"",
                    "Cache-Control" to "no-store",
                ),
                report(),
            )
            route == "extras" && request.method == "GET" -> Triple(
                200,
                mapOf("Content-Type" to "application/json", "Cache-Control" to "no-store"),
                "{\"headUnitCode\":${headUnitCode != null},\"fullLog\":${fullLog?.invoke() != null}}"
                    .toByteArray(Charsets.UTF_8),
            )
            route == HEAD_UNIT_CODE_FILE && request.method == "GET" && headUnitCode != null ->
                headUnitCode.invoke()?.let { zip ->
                    Triple(
                        200,
                        mapOf(
                            "Content-Type" to "application/zip",
                            "Content-Disposition" to "attachment; filename=\"$HEAD_UNIT_CODE_FILE\"",
                            "Cache-Control" to "no-store",
                        ),
                        zip,
                    )
                } ?: notFound()
            route == "import" && request.method == "POST" -> {
                val outcome = import(request.body)
                onImported?.invoke(outcome)
                Triple(
                    200,
                    mapOf("Content-Type" to "application/json", "Cache-Control" to "no-store"),
                    "{\"applied\":${outcome.applied},\"skipped\":${outcome.skipped},\"invalid\":${outcome.invalid}}"
                        .toByteArray(Charsets.UTF_8),
                )
            }
            else -> notFound()
        }
    }

    /**
     * Answers [FULL_LOG_ROUTE] under the page's token, and only that. False leaves the request to [respond],
     * which answers it with 404 while the detailed log is off or empty.
     *
     * The body is sent in chunks: its length is not known before it is written, and a download cut off
     * half-way then fails in the browser instead of looking like a whole, shorter file. The status line
     * goes out with the first chunk, so a failure before that is still a 500.
     */
    private fun streamFullLog(request: RtspMessage.Request, out: OutputStream): Boolean {
        val path = request.path.substringBefore('?').trimEnd('/')
        val offer = fullLog ?: return false
        if (request.method != "GET" || path != "/b/$token/$FULL_LOG_ROUTE") return false
        val body = synchronized(answering) { runCatching { offer() }.getOrNull() } ?: return false
        val head = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: text/plain; charset=utf-8\r\n")
            append("Content-Disposition: attachment; filename=\"${fullLogFileName(Date())}\"\r\n")
            append("Cache-Control: no-store\r\n")
            append("Transfer-Encoding: chunked\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(Charsets.US_ASCII)
        val chunked = ChunkedOutput(out, head)
        val written = runCatching { body.writeTo(chunked) }
        if (written.isFailure && !chunked.started) {
            val (status, headers, text) = failed()
            out.write(RtspMessage.buildResponse(request, RtspMessage.Response(protocol = "HTTP/1.1", status = status,
                headers = headers + ("Connection" to "close"), body = text)))
            out.flush()
            return true
        }
        // A failure half-way leaves the last chunk out, so the browser does not keep a cut-off file.
        if (written.isSuccess) chunked.finish()
        return true
    }

    private class ChunkedOutput(private val out: OutputStream, private val head: ByteArray) : OutputStream() {
        private val buffer = ByteArray(CHUNK_BYTES)
        private var used = 0
        var started = false
            private set

        override fun write(b: Int) {
            if (used == buffer.size) send()
            buffer[used++] = b.toByte()
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            var from = off
            var left = len
            while (left > 0) {
                if (used == buffer.size) send()
                val n = minOf(left, buffer.size - used)
                System.arraycopy(b, from, buffer, used, n)
                used += n
                from += n
                left -= n
            }
        }

        // The writer's own flushes do not cut chunks; only a full buffer or the end does.
        override fun flush() = Unit

        private fun send() {
            if (!started) { out.write(head); started = true }
            if (used == 0) return
            out.write("${Integer.toHexString(used)}\r\n".toByteArray(Charsets.US_ASCII))
            out.write(buffer, 0, used)
            out.write(CRLF)
            used = 0
        }

        fun finish() {
            send()
            out.write("0\r\n\r\n".toByteArray(Charsets.US_ASCII))
            out.flush()
        }
    }

    /**
     * A typed code is short enough to guess, so only a few wrong ones are allowed. After that no code
     * is accepted, not even the right one, until the page is opened again on the head unit.
     */
    private fun checkCode(body: ByteArray): Triple<Int, Map<String, String>, ByteArray> {
        val headers = mapOf("Content-Type" to "application/json", "Cache-Control" to "no-store")
        fun answer(status: Int, json: String) = Triple(status, headers, json.toByteArray(Charsets.UTF_8))
        if (wrongCodes >= MAX_WRONG_CODES) return answer(403, "{\"locked\":true}")
        val typed = String(body, 0, minOf(body.size, MAX_TYPED_BYTES), Charsets.UTF_8).filter { it in '0'..'9' }
        if (typed.length == CODE_DIGITS && tokenMatches(code, typed)) return answer(200, "{\"path\":\"/b/$token/$landing\"}")
        wrongCodes++
        if (wrongCodes < MAX_WRONG_CODES) return answer(403, "{\"left\":${MAX_WRONG_CODES - wrongCodes}}")
        onCodeEntryClosed?.invoke()
        return answer(403, "{\"locked\":true}")
    }

    private fun failed() = Triple(500, mapOf("Content-Type" to "text/plain", "Cache-Control" to "no-store"),
        "The head unit could not prepare this. Try again.".toByteArray(Charsets.UTF_8))

    private fun notFound() = Triple(404, mapOf("Content-Type" to "text/plain", "Cache-Control" to "no-store"), "Not found".toByteArray(Charsets.UTF_8))

    companion object {
        private const val BACKLOG = 4
        /** More than a browser opens to one host; the rest are refused rather than queued. */
        private const val MAX_CONNECTIONS = 16
        const val IDLE_TIMEOUT_MILLIS = 10 * 60_000
        private const val ACCEPT_POLL_MILLIS = 250
        private const val MAX_REQUEST = 2 shl 20
        const val EXPORT_FILE = "diplay-settings.json"
        const val REPORT_FILE = "diplay-report.txt"
        const val HEAD_UNIT_CODE_FILE = "diplay-head-unit-code.zip"
        const val FULL_LOG_ROUTE = "log"
        private const val CHUNK_BYTES = 32 * 1024
        private val CRLF = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte())

        /** For example diplay-log-2026-12-13_01-54.txt. */
        fun fullLogFileName(now: Date): String =
            "diplay-log-${SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(now)}.txt"
        const val CODE_DIGITS = 6
        private const val CODE_SPACE = 1_000_000
        /** Five tries in a million codes: one page opening is guessed about once in 200,000. */
        const val MAX_WRONG_CODES = 5
        private const val MAX_TYPED_BYTES = 64
        private const val TLS_HANDSHAKE: Byte = 0x16
        /** Short, the same four keys, and no browser refuses it. Unprivileged apps cannot use 80. */
        const val TYPED_PORT = 8888

        fun addressCandidates(preferredPrefix: String? = null): List<String> = runCatching {
            NetworkInterface.getNetworkInterfaces().toList().asSequence()
                .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .flatMap { iface -> iface.inetAddresses.toList().asSequence().map { iface to it } }
                .filter { (_, address) ->
                    address is Inet4Address && !address.isLoopbackAddress && !address.isLinkLocalAddress
                }
                .map { (iface, address) -> rank(iface.name, preferredPrefix) to (address as Inet4Address).hostAddress }
                .filter { it.second != null }
                .sortedBy { it.first }
                .map { it.second!! }
                .distinct()
                .toList()
        }.getOrDefault(emptyList())

        internal fun rank(name: String, preferredPrefix: String?): Int = when {
            preferredPrefix != null && name.startsWith(preferredPrefix) -> 0
            name.startsWith("ap") || name.startsWith("swlan") -> 1
            name.startsWith("p2p") -> 2
            name.startsWith("wlan") -> 3
            else -> 4
        }

        fun tokenMatches(expected: String, provided: String): Boolean =
            MessageDigest.isEqual(expected.toByteArray(Charsets.UTF_8), provided.toByteArray(Charsets.UTF_8))
    }
}
