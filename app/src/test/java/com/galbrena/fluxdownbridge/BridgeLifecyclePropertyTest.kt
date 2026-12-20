package com.galbrena.fluxdownbridge

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.BindException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class BridgeLifecyclePropertyTest {
    private val token = "lifecycle-token-4c9e"
    private val loopback: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    @Before
    fun resetBefore() = BridgeActivityState.reset()

    private fun requestJson(
        port: Int,
        method: String,
        path: String,
        tokenValue: String? = null,
        body: String? = null,
    ): Pair<Int, JSONObject> {
        Socket(loopback, port).use { socket ->
            socket.soTimeout = 4_000
            val payload = body?.toByteArray(StandardCharsets.UTF_8) ?: ByteArray(0)
            val head = buildString {
                append(method).append(' ').append(path).append(" HTTP/1.1\r\n")
                append("Host: localhost\r\n")
                if (tokenValue != null) append("X-FluxDown-Token: ").append(tokenValue).append("\r\n")
                append("Content-Length: ").append(payload.size).append("\r\n")
                append("Connection: close\r\n\r\n")
            }.toByteArray(StandardCharsets.US_ASCII)
            socket.getOutputStream().apply {
                write(head)
                if (payload.isNotEmpty()) write(payload)
                flush()
            }
            val raw = socket.getInputStream()
                .bufferedReader(StandardCharsets.UTF_8)
                .readText()
            val status = raw.substringBefore("\r\n").split(" ")[1].toInt()
            return status to JSONObject(raw.substringAfter("\r\n\r\n"))
        }
    }

    private fun writeDownload(socket: Socket, tokenValue: String, url: String) {
        val payload = JSONObject().put("url", url).toString().toByteArray(StandardCharsets.UTF_8)
        val head = buildString {
            append("POST /download HTTP/1.1\r\n")
            append("Host: localhost\r\n")
            append("X-FluxDown-Token: ").append(tokenValue).append("\r\n")
            append("Content-Length: ").append(payload.size).append("\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(StandardCharsets.US_ASCII)
        socket.getOutputStream().apply {
            write(head)
            write(payload)
            flush()
        }
    }

    private fun awaitUntil(label: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (!condition()) {
            if (System.nanoTime() >= deadline) fail(label)
            Thread.sleep(5)
        }
    }

    private fun isClosedPromptly(socket: Socket): Boolean = try {
        socket.soTimeout = 1_000
        socket.getInputStream().read() == -1
    } catch (_: SocketTimeoutException) {
        false
    } catch (_: IOException) {
        true
    }

    private fun assertPortClosed(port: Int) {
        try {
            Socket(loopback, port).use { fail("port $port still accepts connections") }
        } catch (_: IOException) {
            // Expected after stop closes the listening socket.
        }
    }

    @Test
    fun failedBindCanBeRetriedAcrossStopRestartAndTokenReload() {
        val launches = AtomicInteger()
        val server = BridgeServer("initial-token") { _ ->
            launches.incrementAndGet()
            RootLauncher.Result(0, "OK")
        }
        try {
            repeat(4) { cycle ->
                val blocker = ServerSocket(0, 1, loopback)
                val requestedPort = blocker.localPort
                try {
                    assertThrows(BindException::class.java) { server.start(requestedPort) }
                    assertEquals(-1, server.localPort)
                    assertEquals(0, server.queuedClientCount)
                    // Mirror the service error path: stop after a failed bind must be harmless.
                    server.stop()
                    assertEquals(-1, server.localPort)
                } finally {
                    blocker.close()
                }

                val oldToken = "old-token-$cycle"
                val newToken = "new-token-$cycle"
                server.updateToken(oldToken)
                // Failed bind must not poison the same instance or requested port.
                server.start(requestedPort)
                assertEquals(requestedPort, server.localPort)

                val (oldStatus, oldJson) = requestJson(
                    requestedPort,
                    "GET",
                    "/api/v1/info",
                    oldToken,
                )
                assertEquals(200, oldStatus)
                assertTrue(oldJson.getBoolean("success"))

                server.updateToken(newToken)
                assertEquals(requestedPort, server.localPort)
                assertEquals(
                    401,
                    requestJson(requestedPort, "GET", "/api/v1/info", oldToken).first,
                )
                assertEquals(
                    200,
                    requestJson(requestedPort, "GET", "/api/v1/info", newToken).first,
                )

                // Starting an already-running instance is a no-op.
                server.start(0)
                assertEquals(requestedPort, server.localPort)

                val body = """{"url":"https://example.test/cycle-$cycle"}"""
                val (downloadStatus, downloadJson) = requestJson(
                    requestedPort,
                    "POST",
                    "/download",
                    newToken,
                    body,
                )
                assertEquals(200, downloadStatus)
                assertTrue(downloadJson.getBoolean("success"))
                assertEquals(cycle + 1, launches.get())

                server.stop()
                assertEquals(-1, server.localPort)
                assertEquals(0, server.queuedClientCount)
                assertPortClosed(requestedPort)
                assertEquals(cycle + 1, launches.get())
            }
        } finally {
            server.stop()
            BridgeActivityState.reset()
        }
    }

    @Test
    fun oneByteDripsCannotHoldAllRequestWorkersBeyondTheTotalDeadline() {
        val server = BridgeServer(token).also { it.start(0) }
        val slowClients = ArrayList<Socket>(12)
        try {
            repeat(12) {
                val socket = Socket(loopback, server.localPort).apply { soTimeout = 6_000 }
                slowClients.add(socket)
                socket.getOutputStream().apply {
                    write('G'.code)
                    flush()
                }
            }
            awaitUntil("all partial requests should occupy workers") {
                server.activeClientCount == 12
            }

            repeat(4) { index ->
                Thread.sleep(500)
                val byte = 'A'.code + index
                slowClients.forEach { socket ->
                    runCatching {
                        socket.getOutputStream().apply {
                            write(byte)
                            flush()
                        }
                    }
                }
            }
            Thread.sleep(1_100)

            val statusLine = Socket(loopback, server.localPort).use { socket ->
                socket.soTimeout = 1_500
                socket.getOutputStream().apply {
                    write("GET /ping HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                    flush()
                }
                socket.getInputStream().bufferedReader(StandardCharsets.US_ASCII).readLine()
            }
            assertEquals("HTTP/1.1 200 OK", statusLine)
            awaitUntil("slow-drip requests should release their workers") {
                server.activeClientCount == 0
            }
        } finally {
            slowClients.forEach { runCatching { it.close() } }
            server.stop()
            BridgeActivityState.reset()
        }
    }
    @Test
    fun oneByteDripsInBodiesCannotHoldAllRequestWorkersBeyondTheTotalDeadline() {
        val server = BridgeServer(token).also { it.start(0) }
        val slowClients = ArrayList<Socket>(12)
        val headers = (
            "POST /download HTTP/1.1\r\n" +
                "Host: localhost\r\n" +
                "X-FluxDown-Token: $token\r\n" +
                "Content-Length: 4096\r\n" +
                "Connection: close\r\n\r\n"
            ).toByteArray(StandardCharsets.US_ASCII)
        try {
            repeat(12) {
                val socket = Socket(loopback, server.localPort).apply { soTimeout = 6_000 }
                slowClients.add(socket)
                socket.getOutputStream().apply {
                    write(headers)
                    write('{'.code)
                    flush()
                }
            }
            awaitUntil("all incomplete request bodies should occupy workers") {
                server.activeClientCount == 12
            }

            repeat(4) { index ->
                Thread.sleep(500)
                val byte = '0'.code + index
                slowClients.forEach { socket ->
                    runCatching {
                        socket.getOutputStream().apply {
                            write(byte)
                            flush()
                        }
                    }
                }
            }
            Thread.sleep(1_100)

            val statusLine = Socket(loopback, server.localPort).use { socket ->
                socket.soTimeout = 1_500
                socket.getOutputStream().apply {
                    write("GET /ping HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                    flush()
                }
                socket.getInputStream().bufferedReader(StandardCharsets.US_ASCII).readLine()
            }
            assertEquals("HTTP/1.1 200 OK", statusLine)
            awaitUntil("slow-drip bodies should release their workers") {
                server.activeClientCount == 0
            }
        } finally {
            slowClients.forEach { runCatching { it.close() } }
            server.stop()
            BridgeActivityState.reset()
        }
    }

    @Test
    fun stopAfterFirstBatchLaunchRecordsPartialHandoff() {
        val firstLaunch = CountDownLatch(1)
        val releaseLaunch = CountDownLatch(1)
        val launchCount = AtomicInteger()
        val server = BridgeServer(token) { _ ->
            if (launchCount.incrementAndGet() == 1) {
                firstLaunch.countDown()
                try {
                    releaseLaunch.await(4, TimeUnit.SECONDS)
                } catch (_: InterruptedException) {
                    // Model a launcher that returns success after its caller is stopped.
                }
            }
            RootLauncher.Result(0, "OK")
        }
        server.start(0)
        val items = JSONArray()
            .put(JSONObject().put("url", "https://example.test/partial-first"))
            .put(JSONObject().put("url", "https://example.test/partial-second"))
        val body = JSONObject().put("items", items).toString()
        val client = Thread {
            runCatching {
                requestJson(server.localPort, "POST", "/download/batch", token, body)
            }
        }.apply { start() }
        try {
            assertTrue("first launch did not start", firstLaunch.await(3, TimeUnit.SECONDS))
            server.stop()
            awaitUntil("partial dispatch result was not recorded") {
                BridgeActivityState.snapshot.value.lastResult?.total == 2
            }
            val result = BridgeActivityState.snapshot.value.lastResult
                ?: throw AssertionError("partial result disappeared")
            assertEquals(BridgeDispatchOutcome.LAUNCH_FAILED, result.outcome)
            assertEquals(1, result.sent)
            assertEquals(2, result.total)
            assertEquals(1L, BridgeActivityState.snapshot.value.sentCount)
            assertEquals(1, launchCount.get())
        } finally {
            releaseLaunch.countDown()
            server.stop()
            client.join(2_000)
            BridgeActivityState.reset()
        }
    }

    @Test
    fun queuedRequestsKeepTheirOwnResponsesAfterAllSlotsWereBusy() {
        val entered = CountDownLatch(12)
        val release = CountDownLatch(1)
        val launches = AtomicInteger()
        val server = BridgeServer(token) {
            launches.incrementAndGet()
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
            RootLauncher.Result(0, "OK")
        }
        val sockets = mutableListOf<Socket>()
        try {
            server.start(0)
            fun connect() = Socket(loopback, server.localPort).apply { soTimeout = 3_000; sockets.add(this) }
            repeat(12) { writeDownload(connect(), token, "https://example.test/busy-$it") }
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            val waiting = List(6) { index ->
                connect().apply {
                    val body = """{"url":"https://example.test/queued-$index"}"""
                    val head = "POST /download HTTP/1.1\r\nOrigin: https://test-$index\r\n" +
                        "X-FluxDown-Token: $token\r\nContent-Length: ${body.length}\r\n\r\n"
                    getOutputStream().write((head + body).toByteArray())
                }
            }
            awaitUntil("requests did not queue") { server.queuedClientCount == waiting.size }
            assertEquals(12, server.activeClientCount)
            assertEquals(12L, BridgeActivityState.snapshot.value.requestCount)
            release.countDown()
            waiting.forEachIndexed { index, socket ->
                val reply = parseReply(socket.getInputStream().readBytes())
                assertEquals(200, reply.status)
                assertEquals("https://test-$index", reply.headers["access-control-allow-origin"])
            }
            awaitUntil("slots not returned") { server.activeClientCount == 0 && server.queuedClientCount == 0 }
            assertEquals(18L, BridgeActivityState.snapshot.value.requestCount)
            assertEquals(18, launches.get())
            assertEquals(18L, BridgeActivityState.snapshot.value.sentCount)
        } finally {
            release.countDown()
            server.stop()
            sockets.forEach { it.close() }
            BridgeActivityState.reset()
        }
    }

    @Test
    fun pingRemainsPromptWhileTwelveDownloadLaunchesAreActive() {
        val entered = CountDownLatch(12)
        val release = CountDownLatch(1)
        val server = BridgeServer(token) {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
            RootLauncher.Result(0, "OK")
        }
        val sockets = mutableListOf<Socket>()
        try {
            server.start(0)
            repeat(12) {
                val socket = Socket(loopback, server.localPort).apply { soTimeout = 3_000 }
                sockets.add(socket)
                writeDownload(socket, token, "https://example.test/active-$it")
            }
            assertTrue("all download slots did not enter the launcher", entered.await(3, TimeUnit.SECONDS))
            val startedAt = System.nanoTime()
            val (status, json) = requestJson(server.localPort, "GET", "/ping")
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
            assertEquals(200, status)
            assertTrue(json.getBoolean("success"))
            assertTrue("ping took ${elapsedMs}ms with active launches", elapsedMs < 1_000)
            assertEquals(BridgeConnectivityProbe.Result.READY, BridgeConnectivityProbe.check(token, server.localPort))
            assertEquals(401, requestJson(server.localPort, "GET", "/api/v1/info", "wrong").first)
            assertEquals(12, server.activeClientCount)
            val lookup = requestJson(server.localPort, "POST", "/download/status", token, """{"transactionIds":["missing"]}""")
            assertEquals("unknown", lookup.second.getJSONObject("data").getJSONObject("statuses").getString("missing"))
        } finally {
            release.countDown()
            server.stop()
            sockets.forEach { it.close() }
            BridgeActivityState.reset()
        }
    }

    @Test
    fun stoppingDuringDwellRecordsOnlyTheSuccessfulPrefix() {
        for (prefix in 1..3) {
            BridgeActivityState.reset()
            val launches = AtomicInteger()
            val worker = java.util.concurrent.atomic.AtomicReference<Thread>()
            val server = BridgeServer(token) {
                worker.set(Thread.currentThread())
                launches.incrementAndGet()
                RootLauncher.Result(0, "OK")
            }
            server.start(0)
            val items = JSONArray()
            repeat(4) { items.put(JSONObject().put("url", "https://example.test/dwell-$it")) }
            val port = server.localPort
            val client = Thread {
                runCatching { requestJson(port, "POST", "/download/batch", token, JSONObject().put("items", items).toString()) }
            }.apply { start() }
            try {
                awaitUntil("no dwell after item $prefix") {
                    launches.get() == prefix && worker.get()?.state == Thread.State.TIMED_WAITING
                }
                server.stop()
                awaitUntil("missing stopped result") { BridgeActivityState.snapshot.value.lastResult != null }
                val snapshot = BridgeActivityState.snapshot.value
                assertEquals(BridgeDispatchOutcome.LAUNCH_FAILED, snapshot.lastResult?.outcome)
                assertEquals(prefix, snapshot.lastResult?.sent)
                assertEquals(4, snapshot.lastResult?.total)
                assertEquals(prefix.toLong(), snapshot.sentCount)
                assertEquals(prefix, launches.get())
            } finally {
                server.stop()
                client.join(2_000)
                BridgeActivityState.reset()
            }
        }
    }

    @Test
    fun readyRequestsStayPromptWithTwelveIdlePreconnections() {
        val server = BridgeServer(token) { _ -> RootLauncher.Result(0, "OK") }
        try {
            repeat(3) { cycle ->
                val idle = ArrayList<Socket>()
                try {
                    server.start(0)
                    val port = server.localPort
                    assertTrue("cycle $cycle did not bind an ephemeral port", port > 0)

                    repeat(12) {
                        idle.add(Socket(loopback, port).apply { soTimeout = 4_000 })
                    }
                    awaitUntil("cycle $cycle idle preconnections were not admitted") {
                        server.queuedClientCount == 12
                    }

                    val startedAt = System.nanoTime()
                    val (status, json) = requestJson(port, "GET", "/ping")
                    val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
                    assertEquals("cycle $cycle", 200, status)
                    assertTrue(json.getBoolean("success"))
                    assertEquals("pong", json.getString("message"))
                    assertTrue(
                        "cycle $cycle ping took ${elapsedMs}ms with 12 idle preconnections",
                        elapsedMs < 2_000,
                    )

                    server.stop()
                    assertEquals(-1, server.localPort)
                    idle.forEachIndexed { index, socket ->
                        assertTrue(
                            "cycle $cycle idle socket $index was not closed promptly",
                            isClosedPromptly(socket),
                        )
                    }
                } finally {
                    idle.forEach { runCatching { it.close() } }
                    server.stop()
                }
            }
        } finally {
            server.stop()
            BridgeActivityState.reset()
        }
    }

    @Test
    fun idleSlotsExpireAndCanAllBeReusedWithoutRecordingTraffic() {
        val server = BridgeServer(token).also { it.start(0) }
        val sockets = mutableListOf<Socket>()
        try {
            val first = System.nanoTime()
            for (size in listOf(1, 4, 12, 49, 50)) {
                repeat(size - sockets.size) { sockets.add(Socket(loopback, server.localPort)) }
                awaitUntil("missing idle slots for size=$size") { server.queuedClientCount == size }
                assertEquals(0, server.activeClientCount)
            }
            sockets.forEach { socket ->
                socket.soTimeout = 4_500
                assertEquals(-1, socket.getInputStream().read())
            }
            assertTrue(System.nanoTime() - first >= TimeUnit.SECONDS.toNanos(3))
            assertEquals(0L, BridgeActivityState.snapshot.value.requestCount)
            assertEquals(0, server.queuedClientCount)
            repeat(50) { sockets.add(Socket(loopback, server.localPort)) }
            awaitUntil("expired slots were not reusable") { server.queuedClientCount == 50 }
        } finally {
            server.stop()
            sockets.forEach { it.close() }
            BridgeActivityState.reset()
        }
    }

    @Test
    fun stopClosesIdleAndQueuedSocketsWithoutDispatchAfterStop() {
        val entered = CountDownLatch(12)
        val release = CountDownLatch(1)
        val launches = AtomicInteger()
        val server = BridgeServer(token) { _ ->
            launches.incrementAndGet()
            entered.countDown()
            try {
                release.await(4, TimeUnit.SECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            RootLauncher.Result(0, "OK")
        }
        val busy = ArrayList<Socket>()
        var idleSocket: Socket? = null
        var queuedSocket: Socket? = null
        try {
            server.start(0)
            val port = server.localPort
            assertTrue(port > 0)

            repeat(12) { index ->
                val socket = Socket(loopback, port).apply { soTimeout = 4_000 }
                busy.add(socket)
                writeDownload(socket, token, "https://example.test/busy-$index")
            }
            assertTrue("all 12 workers did not enter the launcher", entered.await(5, TimeUnit.SECONDS))

            val idle = Socket(loopback, port).apply { soTimeout = 4_000 }
            idleSocket = idle
            val queued = Socket(loopback, port).apply { soTimeout = 4_000 }
            queuedSocket = queued
            writeDownload(queued, token, "https://example.test/queued")
            awaitUntil("idle and queued sockets were not admitted") {
                server.queuedClientCount >= 2
            }
            Thread.sleep(50)

            server.stop()
            assertEquals(-1, server.localPort)
            assertTrue("idle socket was not closed promptly", isClosedPromptly(idle))
            assertTrue("queued socket was not closed promptly", isClosedPromptly(queued))
            assertEquals(12, launches.get())
        } finally {
            release.countDown()
            busy.forEach { runCatching { it.close() } }
            runCatching { idleSocket?.close() }
            runCatching { queuedSocket?.close() }
            server.stop()
            BridgeActivityState.reset()
        }
    }
}
