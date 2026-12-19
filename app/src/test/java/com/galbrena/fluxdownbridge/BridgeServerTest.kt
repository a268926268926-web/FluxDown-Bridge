package com.galbrena.fluxdownbridge

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.net.Socket
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList

class BridgeServerTest {
    private val launches = CopyOnWriteArrayList<String>()
    private var failLaunch = 0
    private val server = BridgeServer("old-token") { uri ->
        launches.add(uri)
        if (launches.size == failLaunch) RootLauncher.Result(1, "fixture failure")
        else RootLauncher.Result(0, "OK")
    }.also { it.start(0) }

    @Before fun resetActivity() = BridgeActivityState.reset()

    @After fun close() {
        server.stop()
        BridgeActivityState.reset()
    }

    private fun assertLatestResult(outcome: BridgeDispatchOutcome, sent: Int, total: Int) {
        val snapshot = BridgeActivityState.snapshot.value
        assertNotNull(snapshot.lastRequestAtMillis)
        val result = snapshot.lastResult ?: error("Missing dispatch result")
        assertEquals(outcome, result.outcome)
        assertEquals(sent, result.sent)
        assertEquals(total, result.total)
        assertTrue(result.atMillis >= snapshot.lastRequestAtMillis!!)
    }

    private fun request(path: String, token: String? = null, body: String? = null): Pair<Int, JSONObject> {
        Socket("127.0.0.1", server.localPort).use { socket ->
            socket.soTimeout = 4_000
            val payload = body?.toByteArray(Charsets.UTF_8) ?: byteArrayOf()
            val headers = buildString {
                append(if (body == null) "GET" else "POST")
                append(" $path HTTP/1.1\r\nHost: localhost\r\n")
                if (token != null) append("X-FluxDown-Token: $token\r\n")
                append("Content-Length: ${payload.size}\r\nConnection: close\r\n\r\n")
            }
            socket.getOutputStream().apply { write(headers.toByteArray()); write(payload); flush() }
            val raw = socket.getInputStream().bufferedReader().readText()
            return raw.substringBefore("\r\n").split(" ")[1].toInt() to
                JSONObject(raw.substringAfter("\r\n\r\n"))
        }
    }

    @Test fun tokenReloadKeepsListenerAndRejectsPreviousToken() {
        val port = server.localPort
        assertEquals(200, request("/api/v1/info", "old-token").first)
        server.updateToken("new-token")
        assertEquals(port, server.localPort)
        assertEquals(401, request("/api/v1/info", "old-token").first)
        assertEquals(200, request("/api/v1/info", "new-token").first)
        assertEquals(200, request("/ping").first)
    }

    @Test fun bufferedReaderPreservesLargeUtf8BodyAndHeaderBoundary() {
        val filename = "下载".repeat(5_000) + ".zip"
        val body = JSONObject().put("url", "https://example.test/file.zip")
            .put("filename", filename).toString()
        assertEquals(200, request("/download", "old-token", body).first)
        val parsed = java.net.URLDecoder.decode(launches.single(), "UTF-8")
        assertTrue(parsed.contains("filename=$filename"))
        assertLatestResult(BridgeDispatchOutcome.SENT, 1, 1)
    }

    @Test fun invalidLaterItemDoesNotLaunchEarlierItems() {
        val (status, json) = request("/download/batch", "old-token",
            """{"items":[{"url":"https://example.test/one"},{"url":"file:///invalid"}]}""")
        assertEquals(400, status)
        assertEquals(0, json.getInt("sent"))
        assertEquals(2, json.getInt("failedIndex"))
        assertTrue(launches.isEmpty())
        assertLatestResult(BridgeDispatchOutcome.INVALID_REQUEST, 0, 2)
    }

    @Test fun partialLaunchFailureReportsProgressAndStopsRemainingItems() {
        failLaunch = 2
        val (status, json) = request("/download/batch", "old-token",
            """{"items":[{"url":"https://example.test/one"},{"url":"https://example.test/two"},{"url":"https://example.test/three"}]}""")
        assertEquals(400, status)
        assertFalse(json.getBoolean("success"))
        assertEquals(1, json.getInt("sent"))
        assertEquals(3, json.getInt("total"))
        assertEquals(2, json.getInt("failedIndex"))
        assertEquals(2, launches.size)
        assertLatestResult(BridgeDispatchOutcome.LAUNCH_FAILED, 1, 3)
    }

    @Test fun batchSuccessReportsAllSent() {
        val (status, json) = request("/download/batch", "old-token",
            """{"items":[{"url":"https://example.test/one"},{"url":"https://example.test/two"}]}""")
        assertEquals(200, status)
        assertEquals(2, json.getInt("sent"))
        assertTrue(json.getBoolean("success"))
        assertEquals(2, launches.size)
        assertLatestResult(BridgeDispatchOutcome.SENT, 2, 2)
    }

    @Test fun idlePreconnectionsDoNotBlockPing() {
        val idle = List(8) { Socket("127.0.0.1", server.localPort) }
        try { assertEquals(200, request("/ping").first) }
        finally { idle.forEach { it.close() } }
    }

    @Test fun excessIdleConnectionsAreRejectedAtTheQueueLimit() {
        val idle = List(90) { Socket("127.0.0.1", server.localPort).apply { soTimeout = 1_000 } }
        try {
            val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(2)
            while (server.queuedClientCount < 50 && System.nanoTime() < deadline) Thread.sleep(10)
            assertEquals(50, server.queuedClientCount)

            val rejected = Collections.synchronizedList(mutableListOf<Boolean>())
            val readers = idle.takeLast(20).map { socket ->
                Thread {
                    rejected.add(runCatching { socket.getInputStream().read() == -1 }.getOrDefault(false))
                }.apply { start() }
            }
            readers.forEach { it.join(1_500) }
            assertTrue("overload read checks should finish", readers.none(Thread::isAlive))
            assertEquals("every sampled excess connection should close", readers.size, rejected.size)
            assertTrue("all sampled overload connections should be closed", rejected.all { it })
        } finally {
            idle.forEach { runCatching { it.close() } }
        }
    }

    @Test fun invalidContentLengthReturnsBadRequestJson() {
        Socket("127.0.0.1", server.localPort).use { socket ->
            socket.soTimeout = 4_000
            val request = listOf(
                "POST /download HTTP/1.1",
                "Host: localhost",
                "Content-Length: invalid",
                "",
                "",
            ).joinToString("\r\n")
            socket.getOutputStream().write(request.toByteArray(Charsets.US_ASCII))
            val raw = socket.getInputStream().bufferedReader().readText()
            assertEquals(400, raw.substringBefore("\r\n").split(" ")[1].toInt())
            assertTrue(raw.substringAfter("\r\n\r\n").contains("invalid request"))
        }
    }

    @Test fun unauthenticatedDownloadDoesNotLaunch() {
        assertEquals(401, request("/download", body = """{"url":"https://example.test/one"}""").first)
        assertTrue(launches.isEmpty())
        assertLatestResult(BridgeDispatchOutcome.AUTH_FAILED, 0, 1)
    }

    @Test fun pingRecordsRequestWithoutInventingOrReplacingHandoff() {
        assertEquals(200, request("/ping").first)
        assertNotNull(BridgeActivityState.snapshot.value.lastRequestAtMillis)
        assertNull(BridgeActivityState.snapshot.value.lastResult)
        assertEquals(200, request("/download", "old-token", """{"url":"https://example.test/one"}""").first)
        val handoff = BridgeActivityState.snapshot.value.lastResult
        assertEquals(200, request("/ping").first)
        assertEquals(handoff, BridgeActivityState.snapshot.value.lastResult)
    }

    @Test fun singleRequestDistinguishesInvalidInputFromLaunchFailure() {
        assertEquals(400, request("/download", "old-token", """{"url":"file:///invalid"}""").first)
        assertLatestResult(BridgeDispatchOutcome.INVALID_REQUEST, 0, 1)
        assertTrue(launches.isEmpty())
        failLaunch = 1
        assertEquals(400, request("/download", "old-token", """{"url":"https://example.test/one"}""").first)
        assertLatestResult(BridgeDispatchOutcome.LAUNCH_FAILED, 0, 1)
    }
}
