package com.galbrena.fluxdownbridge

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Random
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class BridgeConnectivityProbeTest {
    private val server = BridgeServer("probe-token").also { it.start(0) }

    @After fun close() = server.stop()

    @Test fun verifiesListenerAndCurrentToken() {
        assertEquals(
            BridgeConnectivityProbe.Result.READY,
            BridgeConnectivityProbe.check("probe-token", server.localPort),
        )
    }

    @Test fun distinguishesTokenMismatchFromUnavailableListener() {
        assertEquals(
            BridgeConnectivityProbe.Result.TOKEN_MISMATCH,
            BridgeConnectivityProbe.check("wrong-token", server.localPort),
        )
    }

    @Test fun reportsUnavailableListenerWhenPortIsClosed() {
        val closedPort = ServerSocket(0).use { it.localPort }
        assertEquals(
            BridgeConnectivityProbe.Result.LISTENER_UNAVAILABLE,
            BridgeConnectivityProbe.check("probe-token", closedPort),
        )
    }

    @Test fun rejectsAnUnrelatedListenerOnTheExpectedPort() {
        val fixture = ServerSocket(0)
        val worker = thread(isDaemon = true) {
            fixture.accept().use { socket ->
                val input = socket.getInputStream().bufferedReader()
                input.readLine()
                while (input.readLine()?.isNotEmpty() == true) { }
                val body = """{"success":false}"""
                socket.getOutputStream().apply {
                    write("HTTP/1.1 200 OK\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body".toByteArray())
                    flush()
                }
            }
        }
        try {
            assertEquals(
                BridgeConnectivityProbe.Result.INVALID_RESPONSE,
                BridgeConnectivityProbe.check("probe-token", fixture.localPort),
            )
            worker.join(2_000)
            assertFalse(worker.isAlive)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun nonBridgePingRepliesAreRejectedAsInvalidWithoutForwardingToken() {
        val cases = buildList {
            for (status in NON_BRIDGE_STATUSES) {
                add(
                    "ping status $status" to
                        rawHttpResponse("HTTP/1.1 $status Test", """{"success":true}"""),
                )
            }
            for ((label, body) in INVALID_JSON_BODIES) {
                add("ping 200 with $label body" to rawHttpResponse("HTTP/1.1 200 OK", body))
            }
            add(
                "ping success with wrong message" to
                    rawHttpResponse("HTTP/1.1 200 OK", """{"success":true,"message":"ready","app":"FluxDown Android Bridge"}"""),
            )
            add(
                "ping missing app identity" to
                    rawHttpResponse("HTTP/1.1 200 OK", """{"success":true,"message":"pong"}"""),
            )
            add(
                "ping wrong app identity" to
                    rawHttpResponse("HTTP/1.1 200 OK", """{"success":true,"message":"pong","app":"Other App"}"""),
            )
            add(
                "ping oversized cumulative headers" to buildString {
                    append("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n")
                    repeat(4) { append("X-Pad-$it: ").append("a".repeat(9 * 1024)).append("\r\n") }
                    val pong = """{"success":true,"message":"pong","app":"FluxDown Android Bridge"}"""
                    append("Content-Length: ").append(pong.length).append("\r\n\r\n").append(pong)
                }.toByteArray(Charsets.US_ASCII),
            )
            add(
                "ping oversized body" to
                    rawHttpResponse("HTTP/1.1 200 OK", "x".repeat(64 * 1024 + 1)),
            )
            for ((label, statusLine) in MALFORMED_STATUS_LINES) {
                add("ping with $label status line" to rawHttpResponse(statusLine, """{"success":true}"""))
            }
            add("ping with malformed header" to BAD_HEADER_PING)
            val pong = """{"success":true,"message":"pong","app":"FluxDown Android Bridge"}"""
            for (length in listOf("+${pong.length}", "0\r\nContent-Length: ${pong.length}", "${pong.length + 1}")) {
                add("bad ping framing $length" to "HTTP/1.1 200 OK\r\nContent-Length: $length\r\n\r\n$pong".toByteArray())
            }
            for (version in listOf("HTTP/x", "HTTP/1", "HTTP/1.1.1")) {
                add("bad version $version" to rawHttpResponse("$version 200 OK", pong))
            }
            for (success in listOf("\"true\"", "1", "null", "false")) {
                add("bad success $success" to rawHttpResponse("HTTP/1.1 200 OK", """{"success":$success,"message":"pong"}"""))
            }
        }
        assertTrue("non-bridge ping matrix must include broad cases", cases.size >= 20)
        for ((label, reply) in cases) {
            ScriptedResponder(
                listOf(ScriptedReply.Bytes(reply), ScriptedReply.Bytes(VALID_INFO_REPLY)),
            ).use { responder ->
                assertEquals(
                    label,
                    BridgeConnectivityProbe.Result.INVALID_RESPONSE,
                    BridgeConnectivityProbe.check("probe-token", responder.port),
                )
                val requests = responder.requests.toList()
                assertEquals("$label: probe must short-circuit after an invalid ping", 1, requests.size)
                val request = requests.single()
                assertEquals("$label: ping path", "/ping", request.path)
                assertNull("$label: token must not be sent to a non-bridge listener", request.token)
            }
        }
    }

    @Test
    fun nonBridgeInfoRepliesMapToInvalidOrMismatchWithoutExtraRequests() {
        val cases = buildList {
            for (status in NON_BRIDGE_STATUSES.filter { it != 401 }) {
                add(
                    ReplyCase(
                        "info status $status",
                        rawHttpResponse("HTTP/1.1 $status Test", """{"success":true}"""),
                        BridgeConnectivityProbe.Result.INVALID_RESPONSE,
                    ),
                )
            }
            for ((label, body) in INVALID_JSON_BODIES) {
                add(
                    ReplyCase(
                        "info 200 with $label body",
                        rawHttpResponse("HTTP/1.1 200 OK", body),
                        BridgeConnectivityProbe.Result.INVALID_RESPONSE,
                    ),
                )
            }
            for ((label, statusLine) in MALFORMED_STATUS_LINES) {
                add(
                    ReplyCase(
                        "info with $label status line",
                        rawHttpResponse(statusLine, """{"success":true}"""),
                        BridgeConnectivityProbe.Result.INVALID_RESPONSE,
                    ),
                )
            }
            for ((label, body) in listOf(
                "empty" to "",
                "failure json" to """{"success":false}""",
                "success json" to """{"success":true}""",
                "success with pong message" to """{"success":true,"message":"pong"}""",
                "non-json" to "not-json",
            )) {
                add(
                    ReplyCase(
                        "info 401 with $label body",
                        rawHttpResponse("HTTP/1.1 401 Unauthorized", body),
                        BridgeConnectivityProbe.Result.TOKEN_MISMATCH,
                    ),
                )
            }
            add(
                ReplyCase(
                    "info with malformed header",
                    BAD_HEADER_INFO,
                    BridgeConnectivityProbe.Result.INVALID_RESPONSE,
                ),
            )
            add(
                ReplyCase(
                    "info ready",
                    VALID_INFO_REPLY,
                    BridgeConnectivityProbe.Result.READY,
                ),
            )
            add(
                ReplyCase(
                    "info success with pong message",
                    rawHttpResponse("HTTP/1.1 200 OK", """{"success":true,"message":"pong"}"""),
                    BridgeConnectivityProbe.Result.INVALID_RESPONSE,
                ),
            )
        }
        for (case in cases) {
            ScriptedResponder(
                listOf(
                    ScriptedReply.Bytes(VALID_PING_REPLY),
                    ScriptedReply.Bytes(case.reply),
                    ScriptedReply.Bytes(VALID_INFO_REPLY),
                ),
            ).use { responder ->
                assertEquals(
                    case.label,
                    case.expected,
                    BridgeConnectivityProbe.check("probe-token", responder.port),
                )
                val requests = responder.requests.toList()
                assertEquals("${case.label}: probe must stop after info", 2, requests.size)
                assertEquals("${case.label}: ping path", "/ping", requests[0].path)
                assertNull("${case.label}: ping must be unauthenticated", requests[0].token)
                assertEquals("${case.label}: info path", "/api/v1/info", requests[1].path)
                assertEquals("${case.label}: info token", "probe-token", requests[1].token)
            }
        }
    }

    @Test
    fun disconnectedRepliesReportUnavailableAtEitherStep() {
        ScriptedResponder(
            listOf(ScriptedReply.Close, ScriptedReply.Bytes(VALID_INFO_REPLY)),
        ).use { responder ->
            assertEquals(
                BridgeConnectivityProbe.Result.LISTENER_UNAVAILABLE,
                BridgeConnectivityProbe.check("probe-token", responder.port),
            )
            val requests = responder.requests.toList()
            assertEquals("disconnect after ping request must not continue", 1, requests.size)
            val request = requests.single()
            assertEquals("/ping", request.path)
            assertNull(request.token)
        }

        ScriptedResponder(
            listOf(
                ScriptedReply.Bytes(VALID_PING_REPLY),
                ScriptedReply.Close,
                ScriptedReply.Bytes(VALID_INFO_REPLY),
            ),
        ).use { responder ->
            assertEquals(
                BridgeConnectivityProbe.Result.LISTENER_UNAVAILABLE,
                BridgeConnectivityProbe.check("probe-token", responder.port),
            )
            val requests = responder.requests.toList()
            assertEquals("disconnect during info must stop the probe", 2, requests.size)
            assertEquals("/ping", requests[0].path)
            assertNull(requests[0].token)
            assertEquals("/api/v1/info", requests[1].path)
            assertEquals("probe-token", requests[1].token)
        }
    }

    @Test
    fun seededBridgeTokenCandidatesDriveReadyOrMismatchDeterministically() {
        val random = Random(SEED)
        val configuredToken = randomToken(random, 1, 43)
        val probeServer = BridgeServer(configuredToken).also { it.start(0) }
        try {
            assertEquals(
                BridgeConnectivityProbe.Result.READY,
                BridgeConnectivityProbe.check(configuredToken, probeServer.localPort),
            )
            val mismatches = buildList {
                repeat(16) {
                    add("+" + randomToken(random, 1, 40))
                }
                add("")
                add(configuredToken + "+suffix")
                add("+" + configuredToken)
            }
            mismatches.forEachIndexed { index, candidate ->
                assertTrue("candidate must differ from configured token", candidate != configuredToken)
                assertEquals(
                    "candidateIndex=$index length=${candidate.length}",
                    BridgeConnectivityProbe.Result.TOKEN_MISMATCH,
                    BridgeConnectivityProbe.check(candidate, probeServer.localPort),
                )
            }
        } finally {
            probeServer.stop()
        }
    }

    @Test
    fun slowDripAcrossHeaderOrBodyRespectsTotalDeadline() {
        val budgetMs = 400L
        val budgetNanos = java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(budgetMs)
        val pong = """{"success":true,"message":"pong","app":"FluxDown Android Bridge"}"""

        // 1. Overlong status line maps to INVALID_RESPONSE (not LISTENER_UNAVAILABLE).
        val overlong = "HTTP/1.1 200 " + "x".repeat(20 * 1024) + "\r\nContent-Length: 2\r\n\r\n{}"
        ScriptedResponder(listOf(ScriptedReply.Bytes(overlong.toByteArray(Charsets.US_ASCII)))).use { responder ->
            assertEquals(
                BridgeConnectivityProbe.Result.INVALID_RESPONSE,
                BridgeConnectivityProbe.check("probe-token", responder.port),
            )
        }

        // 2. Delay right before the status-line newline must still tighten header soTimeout.
        assertTimesOutWithinBudget("status-line tail delay", budgetNanos, budgetMs) { out ->
            out.write("HTTP/1.1 200 OK\r".toByteArray(Charsets.US_ASCII))
            out.flush()
            Thread.sleep(250)
            out.write("\nContent-Length: ${pong.length}\r\n\r\n".toByteArray(Charsets.US_ASCII))
            out.flush()
            Thread.sleep(300)
        }

        // 3. Slow chunked body after fast headers must hit the same deadline.
        assertTimesOutWithinBudget("slow body drip", budgetNanos, budgetMs) { out ->
            out.write("HTTP/1.1 200 OK\r\nContent-Length: ${pong.length}\r\n\r\n".toByteArray(Charsets.US_ASCII))
            out.flush()
            for (byte in pong.toByteArray(Charsets.UTF_8)) {
                out.write(byte.toInt())
                out.flush()
                Thread.sleep(40)
            }
        }

        // 4. Budget is shared across /ping and /api/v1/info (250ms + 250ms > 400ms).
        val twoStep = ServerSocket(0, 2, InetAddress.getByName("127.0.0.1"))
        val worker = thread(isDaemon = true) {
            runCatching {
                repeat(2) { step ->
                    twoStep.accept().use { socket ->
                        readRequest(socket)
                        Thread.sleep(250)
                        val body = if (step == 0) pong else """{"success":true,"message":"ready"}"""
                        socket.getOutputStream().apply {
                            write(rawHttpResponse("HTTP/1.1 200 OK", body))
                            flush()
                        }
                    }
                }
            }
        }
        try {
            val started = System.nanoTime()
            val result = BridgeConnectivityProbe.check("probe-token", twoStep.localPort, budgetNanos)
            val elapsedMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            assertEquals("shared deadline must fail", BridgeConnectivityProbe.Result.LISTENER_UNAVAILABLE, result)
            assertTrue("shared deadline exceeded budget: ${elapsedMs}ms", elapsedMs < 850)
        } finally {
            runCatching { twoStep.close() }
            worker.join(2_000)
        }
    }

    private fun assertTimesOutWithinBudget(
        label: String,
        budgetNanos: Long,
        budgetMs: Long,
        respond: (java.io.OutputStream) -> Unit,
    ) {
        val serverSocket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val worker = thread(isDaemon = true) {
            runCatching {
                serverSocket.accept().use { socket ->
                    readRequest(socket)
                    respond(socket.getOutputStream())
                }
            }
        }
        try {
            val started = System.nanoTime()
            val result = BridgeConnectivityProbe.check("probe-token", serverSocket.localPort, budgetNanos)
            val elapsedMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            assertEquals(label, BridgeConnectivityProbe.Result.LISTENER_UNAVAILABLE, result)
            assertTrue("$label exceeded ${budgetMs}ms budget: ${elapsedMs}ms", elapsedMs < 850)
        } finally {
            runCatching { serverSocket.close() }
            worker.join(2_000)
        }
    }
}

private const val SEED = 0x5EED_2026L
private const val TOKEN_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

private val NON_BRIDGE_STATUSES = listOf(
    100, 199, 201, 204, 299, 300, 301, 302, 399, 400, 401, 403, 404, 429, 499, 500, 503, 599,
)

private val INVALID_JSON_BODIES = listOf(
    "empty" to "",
    "plain text" to "pong",
    "html" to "<html><body>ok</body></html>",
    "empty object" to "{}",
    "failure boolean" to """{"success":false}""",
    "null success" to """{"success":null}""",
    "string success" to """{"success":"true"}""",
    "numeric success" to """{"success":1}""",
    "missing success" to """{"message":"pong"}""",
    "broken json" to """{"success":true""",
    "json array" to "[true]",
    "json null" to "null",
)

private val MALFORMED_STATUS_LINES = listOf(
    "empty" to "",
    "no status code" to "HTTP/1.1",
    "non-numeric code" to "HTTP/1.1 OK",
    "short code" to "HTTP/1.1 20 OK",
    "long code" to "HTTP/1.1 2000 OK",
    "non-http version" to "NOTHTTP 200 OK",
    "code only" to "200 OK",
    "double space" to "HTTP/1.1  200 OK",
)

private val VALID_PING_REPLY =
    rawHttpResponse("HTTP/1.1 200 OK", """{"success":true,"message":"pong","app":"FluxDown Android Bridge","version":"2.0.0"}""")
private val VALID_INFO_REPLY =
    rawHttpResponse("HTTP/1.1 200 OK", """{"success":true,"message":"ready"}""")
private val BAD_HEADER_PING =
    "HTTP/1.1 200 OK\r\ninvalid-header\r\n\r\n{\"success\":true}".toByteArray(Charsets.US_ASCII)
private val BAD_HEADER_INFO =
    "HTTP/1.1 200 OK\r\n: invalid\r\n\r\n{\"success\":true}".toByteArray(Charsets.US_ASCII)

private class ReplyCase(
    val label: String,
    val reply: ByteArray,
    val expected: BridgeConnectivityProbe.Result,
)

private data class RecordedRequest(val path: String, val token: String?)

private fun rawHttpResponse(statusLine: String, body: String): ByteArray {
    val bodyBytes = body.toByteArray(Charsets.UTF_8)
    val head = buildString {
        append(statusLine).append("\r\n")
        append("Content-Type: application/json\r\n")
        append("Content-Length: ").append(bodyBytes.size).append("\r\n")
        append("Connection: close\r\n\r\n")
    }.toByteArray(Charsets.US_ASCII)
    return head + bodyBytes
}

private fun randomToken(random: Random, minLength: Int, maxLength: Int): String {
    val length = minLength + random.nextInt(maxLength - minLength + 1)
    return buildString(length) {
        repeat(length) { append(TOKEN_ALPHABET[random.nextInt(TOKEN_ALPHABET.length)]) }
    }
}

private sealed interface ScriptedReply {
    class Bytes(val payload: ByteArray) : ScriptedReply
    data object Close : ScriptedReply
}

private class ScriptedResponder(private val replies: List<ScriptedReply>) : Closeable {
    private val listener = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val port: Int = listener.localPort
    val requests = CopyOnWriteArrayList<RecordedRequest>()
    private val worker = thread(isDaemon = true, name = "probe-scripted-responder") {
        try {
            for (reply in replies) {
                listener.accept().use { socket ->
                    socket.soTimeout = 2_000
                    requests += readRequest(socket)
                    if (reply is ScriptedReply.Bytes) {
                        socket.getOutputStream().apply {
                            write(reply.payload)
                            flush()
                        }
                    }
                }
            }
        } catch (_: IOException) {
            // Closing the fixture listener unblocks any pending accept.
        } finally {
            runCatching { listener.close() }
        }
    }

    override fun close() {
        runCatching { listener.close() }
        worker.join(2_000)
    }
}

private fun readRequest(socket: Socket): RecordedRequest {
    val reader = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
    val requestLine = reader.readLine().orEmpty()
    var token: String? = null
    while (true) {
        val line = reader.readLine() ?: break
        if (line.isEmpty()) break
        val colon = line.indexOf(':')
        if (colon > 0 && line.substring(0, colon).trim().equals("X-FluxDown-Token", ignoreCase = true)) {
            token = line.substring(colon + 1).trim()
        }
    }
    val path = requestLine.split(' ').getOrNull(1) ?: ""
    return RecordedRequest(path, token)
}
