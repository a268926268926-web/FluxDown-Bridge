package com.galbrena.fluxdownbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Socket
import java.nio.charset.StandardCharsets

class BridgeServerLoggingPropertyTest {
    @Test
    fun requestLogsAreOptInAndKeepTheResponseUnchanged() {
        val disabledLogs = mutableListOf<String>()
        val disabled = BridgeServer.withRequestLogger(
            token = "logging-token",
            requestLoggerEnabled = { false },
            requestLogger = disabledLogs::add,
        )
        try {
            disabled.start(0)
            val reply = ping(disabled.localPort)
            assertEquals(200, reply.status)
            assertTrue(reply.body.contains("\"message\":\"pong\""))
            assertTrue("request log must be opt-in", disabledLogs.isEmpty())
        } finally {
            disabled.stop()
        }

        val enabledLogs = mutableListOf<String>()
        val enabled = BridgeServer.withRequestLogger(
            token = "logging-token",
            requestLoggerEnabled = { true },
            requestLogger = enabledLogs::add,
        )
        try {
            enabled.start(0)
            val reply = ping(enabled.localPort)
            assertEquals(200, reply.status)
            assertEquals(1, enabledLogs.size)
            assertTrue(enabledLogs.single().contains("path=/ping"))
        } finally {
            enabled.stop()
        }
    }

    @Test
    fun defaultAndroidLogFilterStillReturnsTheResponse() {
        val server = BridgeServer("logging-token")
        try {
            server.start(0)
            val reply = ping(server.localPort)
            assertEquals(200, reply.status)
            assertTrue(reply.body.contains("\"message\":\"pong\""))
        } finally {
            server.stop()
        }
    }

    @Test
    fun enabledRequestLoggingDoesNotBlockACompletedDownloadReply() {
        val server = BridgeServer.withRequestLogger(
            token = "logging-token",
            launcher = { RootLauncher.Result(0, "OK") },
            requestLoggerEnabled = { true },
            requestLogger = {},
        )
        try {
            server.start(0)
            val payload = "{\"url\":\"https://example.test/logging.zip\"}"
                .toByteArray(StandardCharsets.UTF_8)
            val request = buildString {
                append("POST /download HTTP/1.1\r\nHost: localhost\r\n")
                append("X-FluxDown-Token: logging-token\r\n")
                append("Content-Length: ").append(payload.size)
                    .append("\r\nConnection: close\r\n\r\n")
            }.toByteArray(StandardCharsets.US_ASCII)
            Socket("127.0.0.1", server.localPort).use { socket ->
                socket.soTimeout = 4_000
                socket.getOutputStream().apply {
                    write(request)
                    write(payload)
                    flush()
                }
                val reply = parseReply(socket.getInputStream().readBytes())
                assertEquals(200, reply.status)
                assertTrue(reply.body.contains("\"message\":\"sent to FluxDown\""))
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun disabledRequestLoggingDoesNotBlockACompletedDownloadReply() {
        val server = BridgeServer.withRequestLogger(
            token = "logging-token",
            launcher = { RootLauncher.Result(0, "OK") },
            requestLoggerEnabled = { false },
            requestLogger = {},
        )
        try {
            server.start(0)
            val payload = "{\"url\":\"https://example.test/logging.zip\"}"
                .toByteArray(StandardCharsets.UTF_8)
            val request = buildString {
                append("POST /download HTTP/1.1\r\nHost: localhost\r\n")
                append("X-FluxDown-Token: logging-token\r\n")
                append("Content-Length: ").append(payload.size)
                    .append("\r\nConnection: close\r\n\r\n")
            }.toByteArray(StandardCharsets.US_ASCII)
            Socket("127.0.0.1", server.localPort).use { socket ->
                socket.soTimeout = 4_000
                socket.getOutputStream().apply {
                    write(request)
                    write(payload)
                    flush()
                }
                val reply = parseReply(socket.getInputStream().readBytes())
                assertEquals(200, reply.status)
                assertTrue(reply.body.contains("\"message\":\"sent to FluxDown\""))
            }
        } finally {
            server.stop()
        }
    }

    private fun ping(port: Int): RawReply {
        val request = "GET /ping HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n"
            .toByteArray(StandardCharsets.US_ASCII)
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 4_000
            socket.getOutputStream().apply {
                write(request)
                flush()
            }
            return parseReply(socket.getInputStream().readBytes())
        }
    }
}
