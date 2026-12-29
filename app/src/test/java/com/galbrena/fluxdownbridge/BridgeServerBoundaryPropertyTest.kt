package com.galbrena.fluxdownbridge

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.Random

class BridgeServerBoundaryPropertyTest {
    private val token = "boundary-token-7c21"
    private val fixture = BridgeServerFixture(token)

    @Before
    fun resetBefore() = fixture.reset()

    @After
    fun stopServer() = fixture.close()

    private fun assertBadRequestWithoutLaunch(reply: RawReply, label: String) {
        assertEquals(label, 400, reply.status)
        val json = reply.json()
        assertFalse(label, json.getBoolean("success"))
        assertTrue(label, json.getString("message").isNotEmpty())
        assertTrue("$label launched a handoff", fixture.launches.isEmpty())
    }

    private fun postHeaders(
        path: String,
        contentLength: String?,
        tokenValue: String? = token,
    ): ByteArray = buildString {
        append("POST $path HTTP/1.1\r\n")
        append("Host: localhost\r\n")
        if (tokenValue != null) append("X-FluxDown-Token: $tokenValue\r\n")
        if (contentLength != null) append("Content-Length: $contentLength\r\n")
        append("Connection: close\r\n\r\n")
    }.toByteArray(StandardCharsets.US_ASCII)

    @Test
    fun malformedNegativeAndOversizedContentLengthsAreRejectedWithoutLaunch() {
        val random = Random(SEED + 1)
        val fixed = listOf(
            "",
            " ",
            "abc",
            "12abc",
            "1.5",
            "1e6",
            "0x10",
            "2,097,153",
            "1_000",
            "-1",
            "-2147483648",
            (MAX_BODY_BYTES + 1).toString(),
            Int.MAX_VALUE.toString(),
            (Int.MAX_VALUE.toLong() + 1L).toString(),
            "999999999999999999999",
        )
        val generated = List(16) { index ->
            when (index % 4) {
                0 -> "-${1 + random.nextInt(100_000)}"
                1 -> (MAX_BODY_BYTES + 1 + random.nextInt(Int.MAX_VALUE - MAX_BODY_BYTES - 2)).toString()
                2 -> "${random.nextInt(10_000)}x"
                else -> "${random.nextInt(10_000)}.${random.nextInt(100)}"
            }
        }
        val variants = fixed + generated
        assertTrue(
            "generated variants must include an oversized content length",
            variants.any { value -> value.toIntOrNull()?.let { it > MAX_BODY_BYTES } == true },
        )

        variants.forEachIndexed { index, value ->
            val reply = fixture.exchange(postHeaders("/download", value))
            assertBadRequestWithoutLaunch(reply, "content-length variant $index")
        }
        assertTrue(fixture.launches.isEmpty())
    }

    @Test
    fun conflictingOrSignedLengthsNeverDispatchEvenWithACompleteValidBody() {
        val payload = """{"url":"https://example.test/length"}""".toByteArray()
        for (length in listOf("+${payload.size}", "0\r\ncontent-length: ${payload.size}", "-1\r\nContent-Length: ${payload.size}")) {
            val reply = fixture.exchange(postHeaders("/download", length) + payload)
            assertBadRequestWithoutLaunch(reply, "length=$length")
        }
    }

    @Test
    fun unsupportedTransferEncodingConflictingHeadersAndMalformedLinesAreRejected() {
        val payload = """{"url":"https://example.test/bad-headers"}""".toByteArray(StandardCharsets.UTF_8)
        val cases = listOf(
            "transfer-encoding chunked" to "POST /download HTTP/1.1\r\nHost: localhost\r\nX-FluxDown-Token: $token\r\nTransfer-Encoding: chunked\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n",
            "conflicting duplicate token" to "POST /download HTTP/1.1\r\nHost: localhost\r\nX-FluxDown-Token: $token\r\nX-FluxDown-Token: other\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n",
            "conflicting duplicate origin" to "POST /download HTTP/1.1\r\nHost: localhost\r\nOrigin: https://a.test\r\nOrigin: https://b.test\r\nX-FluxDown-Token: $token\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n",
            "control char in origin" to "POST /download HTTP/1.1\r\nHost: localhost\r\nOrigin: https://a.test\rX-Evil: 1\r\nX-FluxDown-Token: $token\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n",
            "leading control char in header value" to "POST /download HTTP/1.1\r\nHost: localhost\r\nX-Custom: \u0001ok\r\nX-FluxDown-Token: $token\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n",
            "whitespace before colon" to "POST /download HTTP/1.1\r\nHost: localhost\r\nX-FluxDown-Token : $token\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n",
            "invalid header name char" to "POST /download HTTP/1.1\r\nHost: localhost\r\nBad(Name): value\r\nX-FluxDown-Token: $token\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n",
            "bad http version" to "POST /download HTTP/2.0\r\nHost: localhost\r\nX-FluxDown-Token: $token\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n",
            "malformed header line" to "POST /download HTTP/1.1\r\nHost: localhost\r\nMalformedLine\r\nX-FluxDown-Token: $token\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n",
        )
        for ((label, head) in cases) {
            val reply = fixture.exchange(head.toByteArray(StandardCharsets.ISO_8859_1) + payload)
            assertBadRequestWithoutLaunch(reply, label)
        }

        // Legal interior HTAB in an optional header value must still be accepted.
        val validWithHtab = "POST /download HTTP/1.1\r\nHost: localhost\r\nX-Note: a\tb\r\nX-FluxDown-Token: $token\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
        val accepted = fixture.exchange(validWithHtab.toByteArray(StandardCharsets.ISO_8859_1) + payload)
        assertEquals(200, accepted.status)
        assertEquals(1, fixture.launches.size)
    }

    @Test
    fun headerAndBodyBoundariesPreserveCoalescedBytesAndUtf8() {
        val name = "测试é+%&.zip"
        val payload = JSONObject().put("url", "ftp://example.test/file").put("filename", name).toString().toByteArray()
        val head = String(postHeaders("/download?source=extension", payload.size.toString()), Charsets.US_ASCII)
            .replace("Connection: close", "oRiGin: chrome-extension://example\r\nX-Pad: ")
        for (size in listOf(4096, 8192, 16384, MAX_HEADER_BYTES)) {
            for (offset in -3..3) {
                if (size + offset > MAX_HEADER_BYTES) continue
                fixture.reset()
                val padded = head.dropLast(4) + "x".repeat(size + offset - head.length) + "\r\n\r\n"
                val reply = fixture.exchange(padded.toByteArray() + payload)
                assertEquals("header length=${padded.length}", 200, reply.status)
                assertEquals("chrome-extension://example", reply.headers["access-control-allow-origin"])
                assertEquals(name, decodeParam(protocolParams(fixture.launches.single()).toMap().getValue("filename")))
            }
        }
    }

    @Test
    fun earlyEofInHeaderOrBodyRejectsWithoutRecordingASuccess() {
        val payload = """{"url":"https://example.test/eof"}""".toByteArray()
        val head = postHeaders("/download", payload.size.toString())
        for (end in listOf(1, head.size - 1, head.size, head.size + 1, head.size + payload.size - 1)) {
            Socket("127.0.0.1", fixture.port).use { socket ->
                socket.soTimeout = 2_000
                socket.getOutputStream().write(head + payload, 0, end)
                socket.shutdownOutput()
                assertBadRequestWithoutLaunch(parseReply(socket.getInputStream().readBytes()), "end=$end")
            }
        }
        assertEquals(0L, BridgeActivityState.snapshot.value.requestCount)
    }

    @Test
    fun missingOrZeroContentLengthPostBodiesAreRejectedWithoutLaunch() {
        val lengths = listOf<String?>(null, "0", "00", " 0 ")
        for (path in listOf("/download", "/download/batch")) {
            for (length in lengths) {
                val label = "path=$path content-length=${length ?: "<missing>"}"
                val reply = fixture.exchange(postHeaders(path, length))
                assertBadRequestWithoutLaunch(reply, label)
            }
        }
        assertTrue(fixture.launches.isEmpty())
    }

    @Test
    fun exactTwoMiBBodyIsAcceptedAndHandedOff() {
        val prefix = "{\"url\":\"https://example.test/exact-limit\",\"filename\":\""
        val suffix = "\"}"
        val filenameLength = MAX_BODY_BYTES - prefix.length - suffix.length
        val body = prefix + "a".repeat(filenameLength) + suffix
        assertEquals(MAX_BODY_BYTES, body.toByteArray(StandardCharsets.UTF_8).size)

        val reply = fixture.request("/download", token, body)
        assertEquals(200, reply.status)
        assertTrue(reply.json().getBoolean("success"))
        assertEquals(1, fixture.launches.size)
        val params = protocolParams(fixture.launches.single()).toMap()
        assertEquals(filenameLength, decodeParam(params.getValue("filename")).length)
    }

    @Test
    fun chunkedCompleteUnicodeBodiesHandOffExactUrlAndFilename() {
        val random = Random(SEED + 2)
        repeat(2) { caseIndex ->
            fixture.reset()
            val nonce = 100_000 + random.nextInt(900_000)
            val filename = generateLargeUnicodeFilename(random).also {
                assertTrue(
                    "generated filename must exceed the 8KiB stream buffer",
                    it.toByteArray(StandardCharsets.UTF_8).size > 8 * 1024,
                )
            }
            val url =
                "https://example.test/下载$nonce/文件-${random.nextInt(1_000)}" +
                    "?q=值$nonce&name=测试"

            val payload = JSONObject()
                .put("url", url)
                .put("filename", filename)
                .toString()
                .toByteArray(StandardCharsets.UTF_8)
            assertTrue(payload.size > 8 * 1024)

            val headers = buildString {
                append("POST /download HTTP/1.1\r\n")
                append("Host: localhost\r\n")
                append("X-FluxDown-Token: $token\r\n")
                append("Content-Length: ${payload.size}\r\n")
                append("Connection: close\r\n\r\n")
            }.toByteArray(StandardCharsets.US_ASCII)

            val reply = Socket("127.0.0.1", fixture.port).use { socket ->
                socket.soTimeout = 4_000
                val output = socket.getOutputStream()
                output.write(headers)
                output.flush()
                var offset = 0
                var chunkIndex = 0
                while (offset < payload.size) {
                    val chunkSize = minOf(1 + random.nextInt(29), payload.size - offset)
                    output.write(payload, offset, chunkSize)
                    output.flush()
                    offset += chunkSize
                    chunkIndex++
                    if (chunkIndex % 53 == 0) Thread.sleep(1)
                }
                parseReply(socket.getInputStream().readBytes())
            }

            val label = "chunked case $caseIndex"
            assertEquals(label, 200, reply.status)
            val json = reply.json()
            assertTrue(label, json.getBoolean("success"))
            assertEquals(label, 1, fixture.launches.size)

            val params = protocolParams(fixture.launches.single()).toMap()
            assertTrue("$label URL", decodeParam(params.getValue("url")) == url)
            assertTrue("$label filename", decodeParam(params.getValue("filename")) == filename)
            val result = BridgeActivityState.snapshot.value.lastResult
                ?: throw AssertionError("$label: missing dispatch result")
            assertEquals(label, BridgeDispatchOutcome.SENT, result.outcome)
            assertEquals(label, 1, result.sent)
            assertEquals(label, 1, result.total)
        }
    }

    @Test
    fun headerTerminatorAtMaxHeaderIsAcceptedAndOneByteBeyondIsRejected() {
        val acceptedBytes = pingHeaderOfSize(MAX_HEADER_BYTES)
        assertEquals(MAX_HEADER_BYTES, acceptedBytes.size)
        val accepted = fixture.exchange(acceptedBytes)
        assertEquals(200, accepted.status)
        val acceptedJson = accepted.json()
        assertTrue(acceptedJson.getBoolean("success"))
        assertEquals("pong", acceptedJson.getString("message"))
        assertTrue(fixture.launches.isEmpty())

        // The complete header would need 32KiB + 1 bytes. The server reads at
        // most MAX_HEADER bytes, so only that prefix is written; a bounded
        // reader must reject it without waiting for the final byte.
        val beyond = pingHeaderOfSize(MAX_HEADER_BYTES + 1)
        assertEquals(MAX_HEADER_BYTES + 1, beyond.size)
        val rejected = fixture.exchange(beyond, MAX_HEADER_BYTES)
        assertEquals(400, rejected.status)
        val rejectedJson = rejected.json()
        assertFalse(rejectedJson.getBoolean("success"))
        assertTrue(rejectedJson.getString("message").isNotEmpty())
        assertTrue(fixture.launches.isEmpty())
    }

    @Test
    fun pingStaysPromptWithZeroToFourIdlePreconnections() {
        val pingRequest =
            "GET /ping HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n"
                .toByteArray(StandardCharsets.US_ASCII)
        for (idleCount in 0..4) {
            fixture.launches.clear()
            val idleSockets = ArrayList<Socket>(idleCount)
            try {
                repeat(idleCount) {
                    idleSockets.add(Socket("127.0.0.1", fixture.port))
                }
                if (idleSockets.isNotEmpty()) Thread.sleep(120)

                val startedAt = System.nanoTime()
                val reply = fixture.exchange(pingRequest)
                val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000
                val label = "idle sockets=$idleCount"
                assertEquals(label, 200, reply.status)
                val json = reply.json()
                assertTrue(label, json.getBoolean("success"))
                assertEquals(label, "pong", json.getString("message"))
                assertTrue("ping took ${elapsedMs}ms with $idleCount idle sockets", elapsedMs < 2_500)
                assertTrue(fixture.launches.isEmpty())
            } finally {
                idleSockets.forEach { runCatching { it.close() } }
            }
            if (idleCount > 0) Thread.sleep(40)
        }
    }

    private fun pingHeaderOfSize(size: Int): ByteArray {
        val prefix = "GET /ping HTTP/1.1\r\nHost: localhost\r\nX-Pad: "
        val suffix = "\r\n\r\n"
        val padding = size - prefix.length - suffix.length
        require(padding >= 0) { "header size too small" }
        return (prefix + "a".repeat(padding) + suffix)
            .toByteArray(StandardCharsets.US_ASCII)
    }

    private fun generateLargeUnicodeFilename(random: Random): String {
        val pieces = listOf(
            "下载", "文件", "😀", "é", "漢字", "ü",
            "a", "Z", "_", "-", " ", "%", "&", "=", "+", "?", "报告",
        )
        val builder = StringBuilder()
        var byteCount = 0
        while (byteCount <= 9_000) {
            val piece = pieces[random.nextInt(pieces.size)]
            builder.append(piece)
            byteCount += piece.toByteArray(StandardCharsets.UTF_8).size
        }
        builder.append(".zip")
        return builder.toString()
    }

    private companion object {
        private const val SEED = 0x5EEDB0A1L

        // Historical ingress bounds from BridgeServer.readRequest.
        private const val MAX_HEADER_BYTES = 32 * 1024
        private const val MAX_BODY_BYTES = 2 * 1024 * 1024
    }
}
