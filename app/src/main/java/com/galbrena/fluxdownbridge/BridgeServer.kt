package com.galbrena.fluxdownbridge

import android.util.Log
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.Base64
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

internal class BridgeServer private constructor(
    token: String,
    private val launcher: (String) -> RootLauncher.Result,
    private val requestLoggerEnabled: () -> Boolean,
    private val requestLogger: (String) -> Unit,
) {
    constructor(
        token: String,
        launcher: (String) -> RootLauncher.Result = RootLauncher::openFluxDown,
    ) : this(
        token,
        launcher,
        { Log.isLoggable(TAG, Log.DEBUG) },
        { Log.d(TAG, it) },
    )

    companion object {
        const val PORT = 17800
        private const val TAG = "FluxDownBridge"

        internal fun withRequestLogger(
            token: String,
            requestLoggerEnabled: () -> Boolean,
            requestLogger: (String) -> Unit,
            launcher: (String) -> RootLauncher.Result = RootLauncher::openFluxDown,
        ) = BridgeServer(token, launcher, requestLoggerEnabled, requestLogger)
        private const val MAX_ACTIVE = 12
        private const val MAX_PENDING = 50
        private const val TIMEOUT_NS = 3_000_000_000L
        private const val MAX_HEADER = 32 * 1024
        private const val MAX_BODY = 2 * 1024 * 1024
        private const val BATCH_DWELL_MS = 250L
        private const val ASYNC_BATCH_MIN_ITEMS = 40
        private const val MAX_BATCH_ITEMS = 1024
        private const val MAX_STATUS_BYTES = 64 * 1024
        private val LOOPBACK = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        private val SCHEMES = setOf("http", "https", "ftp", "magnet", "ed2k")
        private val NO_CONTENT = Response(204, "")
        private val PONG = Response(200, result(true, "pong")
            .put("app", "FluxDown Android Bridge").put("version", BuildConfig.VERSION_NAME).toString())
        private val READY = Response(200, result(true, "ready").toString())
        private val SENT = Response(200, result(true, "sent to FluxDown").toString())
        private val UNAUTHORIZED = Response(401, result(false, "remote_auth_failed").toString())
        private val BAD_REQUEST = Response(400, result(false, "invalid request").toString())
        private val NOT_FOUND = Response(404, result(false, "not found").toString())
        private val BUSY = Response(503, result(false, "handoff queue full").put("code", "queue_full").toString())

        private fun result(success: Boolean, message: String) =
            JSONObject().put("success", success).put("message", message)
    }

    @Volatile private var tokenBytes = token.toByteArray()
    @Volatile private var session: Session? = null
    internal val localPort: Int get() = session?.port ?: -1
    internal val queuedClientCount: Int get() = session?.pending ?: 0
    internal val activeClientCount: Int get() = session?.active ?: 0

    fun updateToken(newToken: String) {
        tokenBytes = newToken.toByteArray()
    }

    @Synchronized
    fun start(port: Int = PORT) {
        if (session != null) return
        val server = ServerSocketChannel.open()
        var selector: Selector? = null
        try {
            server.configureBlocking(false)
            server.socket().reuseAddress = true
            server.bind(InetSocketAddress(LOOPBACK, port), MAX_PENDING)
            selector = Selector.open()
            server.register(selector, SelectionKey.OP_ACCEPT)
            val started = Session(server, selector)
            session = started
            started.loop.start()
        } catch (error: Throwable) {
            session = null
            selector?.close()
            server.close()
            throw error
        }
    }

    @Synchronized
    fun stop() {
        val current = session ?: return
        session = null
        current.server.close()
        current.selector.wakeup()
        try {
            current.loop.join(500)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    // Only the selector thread owns channels, admission counts and buffers. Workers
    // return completed handoffs to that same loop; idle listeners have no timer.
    private inner class Session(val server: ServerSocketChannel, val selector: Selector) {
        val port = server.socket().localPort
        @Volatile var pending = 0
        @Volatile var active = 0
        private val running get() = session === this
        private val clients = ArrayList<Client>(MAX_ACTIVE + MAX_PENDING)
        private val waiting = ArrayDeque<Client>()
        private val receipts = BridgeDeliveryReceipts()
        // Exactly one turn per live batch. Only shutdown can reject a turn:
        // admission reserves capacity before the first enqueue or 202 reply.
        private val sender = ThreadPoolExecutor(
            1, 1, 10, TimeUnit.SECONDS, ArrayBlockingQueue(BridgeDeliveryReceipts.MAX_LIVE_BATCHES),
            { work -> Thread(work, "fluxdown-send").apply { isDaemon = true } },
            { work, _ -> (work as Delivery).finish("failed") },
        ).apply { allowCoreThreadTimeOut(true) }
        private val finished = ConcurrentLinkedQueue<() -> Unit>()
        private val scratch = ByteBuffer.allocate(4096)
        private val workers = ThreadPoolExecutor(
            1, MAX_ACTIVE, 10, TimeUnit.SECONDS, ArrayBlockingQueue(MAX_ACTIVE),
            { work -> Thread(work, "fluxdown-client").apply { isDaemon = true } },
        ).apply { allowCoreThreadTimeOut(true) }
        val loop = thread(start = false, isDaemon = true, name = "fluxdown-bridge") {
            try {
                while (running) {
                    while (true) (finished.poll() ?: break).invoke()
                    expireClients()
                    while (active < MAX_ACTIVE && waiting.isNotEmpty()) waiting.removeFirst().resumeDownload()
                    if (!running) break
                    selector.select(nextTimeoutMillis())
                    val keys = selector.selectedKeys().iterator()
                    while (running && keys.hasNext()) {
                        val key = keys.next()
                        keys.remove()
                        if (!key.isValid) continue
                        if (key.isAcceptable) accept() else (key.attachment() as Client).process()
                    }
                }
            } finally {
                workers.shutdownNow()
                sender.shutdownNow().forEach { (it as Delivery).finish("failed") }
                for (client in clients) client.channel.close()
                selector.close()
                server.close()
                workers.awaitTermination(250, TimeUnit.MILLISECONDS)
                sender.awaitTermination(150, TimeUnit.MILLISECONDS)
            }
        }

        private fun accept() {
            val channel = try {
                server.accept() ?: return
            } catch (error: IOException) {
                if (running) Log.w(TAG, "accept failed: ${error.javaClass.simpleName}")
                return
            }
            if (pending >= MAX_PENDING || !running) {
                channel.close()
                return
            }
            val client = Client(channel)
            clients.add(client)
            pending++
            client.process()
        }

        private fun expireClients() {
            val now = System.nanoTime()
            for (index in clients.lastIndex downTo 0) {
                val client = clients[index]
                if (client.deadline != 0L && now - client.deadline >= 0) client.expire()
            }
        }

        private fun nextTimeoutMillis(): Long {
            var earliest = Long.MAX_VALUE
            for (i in clients.indices) {
                val deadline = clients[i].deadline
                if (deadline != 0L && deadline < earliest) earliest = deadline
            }
            if (earliest == Long.MAX_VALUE) return 0 // select(0) blocks until an event.
            return ((earliest - System.nanoTime() + 999_999) / 1_000_000).coerceAtLeast(1)
        }

        private fun post(action: () -> Unit) {
            finished.add(action)
            selector.wakeup()
        }

        private inner class Delivery(
            val protocols: List<String>,
            val batch: BridgeDeliveryReceipts.Batch,
        ) : Runnable {
            private var nextTurn = 0L
            private val completed = AtomicBoolean(false)

            override fun run() {
                try {
                    if (batch.sent > 0) {
                        try {
                            TimeUnit.NANOSECONDS.sleep(nextTurn - System.nanoTime())
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            return finish("failed")
                        }
                    }
                    if (!running) return finish("failed")
                    val failure = launchFailure(protocols[batch.sent])
                    if (failure != null) return finish(failure)
                    if (batch.sent + 1 == protocols.size) return finish(null, markSent = true)
                    receipts.sent(batch)
                    nextTurn = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(BATCH_DWELL_MS)
                    sender.execute(this)
                } catch (error: Throwable) {
                    if (error is InterruptedException) Thread.currentThread().interrupt()
                    finish("uncertain")
                    if (error is Error) throw error
                }
            }

            fun finish(failure: String?, markSent: Boolean = false) {
                if (!completed.compareAndSet(false, true)) return
                val finalSent = if (markSent) protocols.size else batch.sent
                try {
                    // Publish activity counts before exposing the terminal receipt status.
                    recordDelivery(finalSent, protocols.size, failure)
                } finally {
                    receipts.finish(batch, failure, markSent = markSent)
                }
            }
        }

        private inner class Client(val channel: SocketChannel) {
            var deadline = System.nanoTime() + TIMEOUT_NS
            private var key: SelectionKey? = null
            private var started = 0L
            private var admitted = false
            private var queued = false
            private var input: ByteBuffer? = null
            private var request: Request? = null
            private var output: ByteBuffer? = null

            private fun watch(ops: Int) {
                if (key == null) key = channel.register(selector, ops, this) else key?.interestOps(ops)
            }

            private fun promote() {
                pending--
                active++
                admitted = true
            }

            fun process() {
                try {
                    if (key == null) channel.configureBlocking(false)
                    if (output != null) return write()
                    val buffer = input ?: scratch.apply { clear() }
                    val offset = buffer.position()
                    val count = channel.read(buffer)
                    if (count < 0) return reply(BAD_REQUEST)
                    if (count == 0) return watch(SelectionKey.OP_READ)
                    if (started == 0L) {
                        started = System.nanoTime()
                        deadline = started + TIMEOUT_NS
                        if (active < MAX_ACTIVE) promote()
                    } else if (System.nanoTime() - deadline >= 0) return reply(BAD_REQUEST)
                    val head = request
                    if (head == null) readHeader(buffer, offset)
                    else if (!buffer.hasRemaining()) dispatch(head, buffer.array(), 0)
                } catch (_: IOException) {
                    close()
                }
            }

            private fun readHeader(buffer: ByteBuffer, offset: Int) {
                val size = buffer.position()
                // The delimiter can straddle reads. Never rescan the whole prefix.
                for (i in maxOf(0, offset - 3)..size - 4) {
                    if (buffer.array()[i] != '\r'.code.toByte() || buffer.getInt(i) != 0x0d0a0d0a) continue
                    val head = parseHeader(String(buffer.array(), 0, i, Charsets.ISO_8859_1))
                        ?: return reply(BAD_REQUEST)
                    request = head
                    val bodyStart = i + 4
                    val available = size - bodyStart
                    if (head.route == Route.STATUS && head.length > MAX_STATUS_BYTES) return reply(BAD_REQUEST)
                    // Even at capacity, inspect the bounded header so liveness, readiness
                    // and receipt lookups never have to wait behind a Root command.
                    if (!admitted && (head.route.isDownload || (head.route != Route.STATUS && head.length > 0))) {
                        if (active == MAX_ACTIVE) {
                            // Retain only bytes already read. Do not allocate a 2 MiB body
                            // for every waiting socket, or restart the read deadline.
                            input = ByteBuffer.wrap(buffer.array().copyOfRange(bodyStart, size))
                            queued = true
                            watch(0)
                            waiting.addLast(this)
                            return
                        }
                        promote()
                    }
                    return receiveBody(head, buffer.array(), bodyStart, available)
                }
                if (size == MAX_HEADER) return reply(BAD_REQUEST)
                // The shared first read never escapes the loop callback.
                if (buffer === scratch || !buffer.hasRemaining()) {
                    val capacity = if (buffer.hasRemaining()) buffer.capacity() else buffer.capacity() * 2
                    input = ByteBuffer.allocate(capacity).put(buffer.array(), 0, size)
                }
                watch(SelectionKey.OP_READ)
            }

            fun resumeDownload() {
                queued = false
                promote()
                val prefix = checkNotNull(input).array()
                receiveBody(checkNotNull(request), prefix, 0, prefix.size)
            }

            private fun receiveBody(head: Request, bytes: ByteArray, offset: Int, available: Int) {
                if (available >= head.length) return dispatch(head, bytes, offset)
                input = ByteBuffer.allocate(head.length).put(bytes, offset, available)
                watch(SelectionKey.OP_READ)
            }

            private fun dispatch(head: Request, bytes: ByteArray, offset: Int) {
                input = null
                val route = head.route
                if (route == Route.PREFLIGHT) return reply(NO_CONTENT)
                val authorized = when (route) {
                    Route.INFO, Route.DOWNLOAD, Route.BATCH, Route.STATUS ->
                        head.token != null && MessageDigest.isEqual(head.token.toByteArray(), tokenBytes)
                    else -> false
                }
                if (route != Route.STATUS) {
                    BridgeActivityState.requestReceived(when (route) {
                        Route.PING -> RequestKind.PING
                        Route.INFO -> if (authorized) RequestKind.READY else RequestKind.AUTH_FAILED
                        Route.DOWNLOAD, Route.BATCH -> RequestKind.DOWNLOAD
                        else -> RequestKind.UNKNOWN
                    })
                }
                when (route) {
                    Route.PING -> return reply(PONG)
                    Route.INFO -> return reply(if (authorized) READY else UNAUTHORIZED)
                    Route.STATUS -> return reply(if (!authorized) UNAUTHORIZED else statusResponse(bytes, offset, head.length))
                    Route.UNKNOWN -> return reply(NOT_FOUND)
                    else -> Unit
                }
                val batch = route == Route.BATCH
                if (!authorized) {
                    BridgeActivityState.dispatchFinished(BridgeDispatchOutcome.AUTH_FAILED, total = if (batch) 0 else 1)
                    return reply(UNAUTHORIZED)
                }
                deadline = 0
                key?.interestOps(0)
                val body = if (offset == 0 && bytes.size == head.length) bytes
                    else bytes.copyOfRange(offset, offset + head.length)
                // execute() creates a new core worker even when another is idle. Grow
                // with admitted clients, not request count. A blocked synchronous
                // launch still owns its slot, so a peer can always get a worker.
                if (workers.corePoolSize != active) workers.corePoolSize = active
                workers.execute {
                    if (!running) return@execute
                    val response = download(body, batch, head.client.equals("extension", true), receipts, { running }) { items, receipt ->
                        sender.execute(Delivery(items, receipt))
                    }
                    if (running) post { reply(response) }
                }
            }

            private fun statusResponse(bytes: ByteArray, offset: Int, length: Int): Response {
                val ids = try {
                    JSONObject(String(bytes, offset, length, Charsets.UTF_8)).optJSONArray("transactionIds")
                } catch (_: JSONException) {
                    return BAD_REQUEST
                }
                if (ids == null || ids.length() !in 1..256) return BAD_REQUEST
                val statuses = JSONObject()
                for (i in 0 until ids.length()) {
                    val id = ids.opt(i) as? String ?: return BAD_REQUEST
                    if (id.isBlank() || id.length > 128) return BAD_REQUEST
                    statuses.put(id, receipts.status(id))
                }
                return Response(200, result(true, "status")
                    .put("data", JSONObject().put("statuses", statuses)).toString())
            }

            fun expire() {
                if (queued) {
                    waiting.remove(this)
                    queued = false
                    reply(BUSY)
                } else if (started == 0L || output != null) close() else reply(BAD_REQUEST)
            }

            private fun reply(response: Response) {
                val head = request
                if ((head != null || started != 0L) && requestLoggerEnabled()) {
                    val elapsed = (System.nanoTime() - started) / 1_000_000
                    requestLogger("request method=${head?.route?.method ?: "unknown"} path=${head?.route?.path ?: "unknown"}" +
                        " status=${response.status} durationMs=$elapsed activeClients=$active")
                }
                output = response.encode(head?.origin)
                deadline = System.nanoTime() + TIMEOUT_NS
                try {
                    write()
                } catch (_: IOException) {
                    close()
                }
            }

            private fun write() {
                val bytes = checkNotNull(output)
                channel.write(bytes)
                if (bytes.hasRemaining()) watch(SelectionKey.OP_WRITE) else close()
            }

            private fun close() {
                if (admitted) active-- else pending--
                clients.remove(this)
                channel.close()
            }
        }
    }

    private fun download(
        body: ByteArray,
        batch: Boolean,
        extension: Boolean,
        receipts: BridgeDeliveryReceipts,
        running: () -> Boolean,
        enqueue: (List<String>, BridgeDeliveryReceipts.Batch) -> Unit,
    ): Response {
        var total = if (batch) 0 else 1
        var index = 0
        val protocols = try {
            val json = JSONObject(String(body, Charsets.UTF_8))
            if (batch) {
                val items = json.optJSONArray("items")
                require(items != null && items.length() > 0) { "items array required" }
                total = items.length()
                require(total <= MAX_BATCH_ITEMS) { "batch exceeds $MAX_BATCH_ITEMS items" }
                List(total) { i ->
                    index = i + 1
                    buildProtocolUri(requireNotNull(items.optJSONObject(i)) { "item $index is not an object" })
                }
            } else listOf(buildProtocolUri(json))
        } catch (error: Exception) {
            BridgeActivityState.dispatchFinished(BridgeDispatchOutcome.INVALID_REQUEST, 0, total)
            val reason = if (error is IllegalArgumentException) error.message ?: "invalid item" else "invalid request body"
            if (!batch) return Response(400, result(false, reason).toString())
            val message = if (index == 0) reason else "0/$total item(s) sent; item $index failed: $reason"
            return batchResponse(false, message, 0, total, index)
        }

        if (batch && (extension || total >= ASYNC_BATCH_MIN_ITEMS)) {
            val fingerprint = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(body))
            val admission = receipts.admit(fingerprint, total) ?: return BUSY
            val data = JSONObject().put("transactionIds", JSONArray(admission.batch.ids))
            if (admission.fresh) data.put("pendingCount", total)
            val accepted = Response(202, result(true, "accepted for handoff").put("data", data).toString())
            if (admission.fresh) enqueue(protocols, admission.batch)
            return accepted
        }

        var sent = 0
        var lastFailure: String? = null
        for (protocol in protocols) {
            if (sent > 0) {
                try {
                    Thread.sleep(BATCH_DWELL_MS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    lastFailure = "failed"
                    break
                }
            }
            if (!running()) {
                lastFailure = "failed"
                break
            }
            val failure = launchFailure(protocol)
            if (failure != null) {
                lastFailure = failure
                break
            }
            sent++
        }
        val success = sent == total
        val failure = if (success) null else lastFailure ?: "failed"
        recordDelivery(sent, total, failure)
        val uncertain = failure == "uncertain"
        val errorCode = if (uncertain) "launch_uncertain" else null
        val failureReason = if (uncertain) "root launch outcome uncertain; check FluxDown before retrying" else "root launch failed"
        if (!batch) {
            if (success) return SENT
            val bodyJson = result(false, failureReason).apply { if (errorCode != null) put("code", errorCode) }
            return Response(400, bodyJson.toString())
        }
        if (success) return batchResponse(true, "$sent item(s) sent to FluxDown", sent, total)
        return batchResponse(false, "$sent/$total item(s) sent; item ${sent + 1} failed: $failureReason", sent, total, sent + 1, errorCode)
    }

    private fun launchFailure(protocol: String): String? = try {
        val result = launcher(protocol)
        when {
            result.ok() -> null
            result.code == 124 || result.code < 0 -> "uncertain"
            else -> "failed"
        }
    } catch (error: Exception) {
        if (error is InterruptedException) Thread.currentThread().interrupt()
        "uncertain"
    }

    private fun recordDelivery(sent: Int, total: Int, failure: String? = null) {
        val outcome = when {
            sent == total -> BridgeDispatchOutcome.SENT
            failure == "uncertain" -> BridgeDispatchOutcome.LAUNCH_UNCERTAIN
            else -> BridgeDispatchOutcome.LAUNCH_FAILED
        }
        BridgeActivityState.dispatchFinished(outcome, sent, total)
    }

    private fun batchResponse(
        success: Boolean,
        message: String,
        sent: Int,
        total: Int,
        failed: Int = 0,
        code: String? = null,
    ): Response {
        val json = result(success, message).put("sent", sent).put("total", total)
        if (failed > 0) json.put("failedIndex", failed)
        if (code != null) json.put("code", code)
        return Response(if (success) 200 else 400, json.toString())
    }

    private fun buildProtocolUri(item: JSONObject): String {
        fun field(key: String) = if (item.isNull(key)) "" else item.optString(key, "")
        val url = field("url").trim()
        require(url.isNotEmpty()) { "missing url" }
        val scheme = runCatching { URI(url).scheme.orEmpty().lowercase() }.getOrDefault("")
        require(scheme in SCHEMES) { "unsupported URL scheme: $scheme" }
        require(field("audioUrl").isEmpty()) { "separate audioUrl is not supported by protocol handoff" }
        fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
        return buildString {
            append("fluxdown://download?url=").append(encode(url))
            fun parameter(key: String, value: String) {
                if (value.isNotEmpty()) append('&').append(key).append('=').append(encode(value))
            }
            parameter("filename", field("filename"))
            parameter("cookies", field("cookies"))
            parameter("referrer", field("referrer"))
            item.optJSONObject("headers")?.takeIf { it.length() > 0 }?.let { parameter("headers", it.toString()) }
        }
    }

    private enum class Route(val method: String, val path: String, val isDownload: Boolean = false) {
        PREFLIGHT("OPTIONS", "*"), PING("GET", "/ping"), INFO("GET", "/api/v1/info"),
        STATUS("POST", "/download/status"),
        DOWNLOAD("POST", "/download", true), BATCH("POST", "/download/batch", true),
        UNKNOWN("unknown", "unknown"),
    }

    private class Request(
        val route: Route,
        val origin: String?,
        val token: String?,
        val client: String?,
        val length: Int,
    )

    private fun parseHeader(raw: String): Request? {
        val lineEnd = raw.indexOf("\r\n").let { if (it < 0) raw.length else it }
        val methodEnd = raw.indexOf(' ')
        if (methodEnd !in 1 until lineEnd) return null
        val targetEnd = raw.indexOf(' ', methodEnd + 1)
        if (targetEnd !in methodEnd + 2 until lineEnd) return null
        val method = raw.substring(0, methodEnd)
        if (!isToken(method, 0, method.length)) return null
        val target = raw.substring(methodEnd + 1, targetEnd)
        if (target.any { it.code < 0x21 || it.code == 0x7f }) return null
        val version = raw.substring(targetEnd + 1, lineEnd)
        if (version != "HTTP/1.1" && version != "HTTP/1.0") return null
        val path = target.substringBefore('?')
        val route = if (method == "OPTIONS") Route.PREFLIGHT else
            Route.entries.firstOrNull { it.method == method && it.path == path } ?: Route.UNKNOWN
        var length: Int? = null
        var token: String? = null
        var client: String? = null
        var origin: String? = null
        var start = lineEnd + 2
        while (start < raw.length) {
            val end = raw.indexOf("\r\n", start).let { if (it < 0) raw.length else it }
            if (end == start) return null
            var colon = start
            while (colon < end && raw[colon] != ':') colon++
            if (colon !in start + 1 until end) return null
            if (!isToken(raw, start, colon)) return null
            val name = raw.substring(start, colon)
            val value = trimOws(raw, colon + 1, end)
            if (value.any { (it.code < 0x20 && it != '\t') || it.code == 0x7f }) return null
            when {
                name.equals("Transfer-Encoding", true) -> return null
                name.equals("Content-Length", true) -> {
                    val size = contentLength(value, MAX_BODY) ?: return null
                    if (length != null && length != size) return null
                    length = size
                }
                name.equals("X-FluxDown-Token", true) -> {
                    if (token != null && token != value) return null
                    token = value
                }
                name.equals("X-FluxDown-Client", true) -> {
                    if (client != null && client != value) return null
                    client = value
                }
                name.equals("Origin", true) -> {
                    if (origin != null && origin != value) return null
                    origin = value
                }
            }
            start = end + 2
        }
        return Request(route, origin, token, client, length ?: 0)
    }

    private fun isToken(text: String, start: Int, end: Int): Boolean {
        if (start >= end) return false
        for (i in start until end) {
            val ch = text[i]
            val valid = ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' ||
                ch in "!#$%&'*+-.^_`|~"
            if (!valid) return false
        }
        return true
    }

    private fun trimOws(text: String, start: Int, end: Int): String {
        var first = start
        var last = end
        while (first < last && (text[first] == ' ' || text[first] == '\t')) first++
        while (last > first && (text[last - 1] == ' ' || text[last - 1] == '\t')) last--
        return text.substring(first, last)
    }

    private class Response(val status: Int, body: String) {
        private val bytes = body.toByteArray()
        private val prefix = buildString {
            val reason = when (status) {
                200 -> "OK"
                202 -> "Accepted"
                204 -> "No Content"
                400 -> "Bad Request"
                401 -> "Unauthorized"
                503 -> "Service Unavailable"
                else -> "Not Found"
            }
            append("HTTP/1.1 $status $reason\r\nContent-Type: application/json; charset=utf-8\r\n")
            if (status != 204) append("Content-Length: ${bytes.size}\r\n")
            append("Cache-Control: no-store\r\nConnection: close\r\nAccess-Control-Allow-Origin: ")
        }.toByteArray()
        @Volatile private var wildcard: ByteArray? = null

        // Only the selector encodes replies. One write for the entire common response.
        fun encode(origin: String?): ByteBuffer {
            if (origin == null) wildcard?.let { return ByteBuffer.wrap(it) }
            val value = origin?.toByteArray(Charsets.ISO_8859_1) ?: STAR
            val buffer = ByteBuffer.allocate(prefix.size + value.size + SUFFIX.size + bytes.size)
            buffer.put(prefix).put(value).put(SUFFIX).put(bytes).flip()
            if (origin == null) wildcard = buffer.array()
            return buffer
        }

        companion object {
            private val STAR = "*".toByteArray()
            private val SUFFIX = ("\r\nAccess-Control-Allow-Methods: GET, POST, OPTIONS\r\n" +
                "Access-Control-Allow-Headers: Content-Type, X-FluxDown-Token, X-FluxDown-Client\r\n" +
                "Vary: Origin\r\n\r\n").toByteArray()
        }
    }
}

internal fun contentLength(value: String, limit: Int): Int? {
    if (value.any { it !in '0'..'9' }) return null
    return value.toIntOrNull()?.takeIf { it <= limit }
}
