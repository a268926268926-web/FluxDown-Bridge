package com.galbrena.fluxdownbridge

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import org.json.JSONException
import org.json.JSONObject

/** Verify the public reply before sending the current token to the local listener. */
internal object BridgeConnectivityProbe {
    private const val HOST = "127.0.0.1"
    private const val EXPECTED_APP = "FluxDown Android Bridge"
    private const val MAX_RESPONSE_BODY_BYTES = 64 * 1024
    private const val MAX_RESPONSE_HEADER_BYTES = 32 * 1024
    private const val MAX_RESPONSE_LINE_BYTES = 16 * 1024
    private const val CONNECT_TIMEOUT_MS = 1_000
    private const val READ_TIMEOUT_MS = 1_500
    private val TOTAL_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(4)

    enum class Result { READY, LISTENER_UNAVAILABLE, TOKEN_MISMATCH, INVALID_RESPONSE }

    fun check(
        token: String,
        port: Int = BridgeServer.PORT,
        totalTimeoutNanos: Long = TOTAL_TIMEOUT_NANOS,
    ): Result {
        val deadlineNanos = System.nanoTime() + totalTimeoutNanos
        val ping = request(port, "/ping", "pong", deadlineNanos = deadlineNanos, expectedApp = EXPECTED_APP)
        if (ping != Result.READY) return ping
        if ('\r' in token || '\n' in token) return Result.LISTENER_UNAVAILABLE
        return request(port, "/api/v1/info", "ready", token, deadlineNanos = deadlineNanos)
    }

    private fun remainingMillis(deadlineNanos: Long, capMillis: Int): Int {
        val remainingNanos = deadlineNanos - System.nanoTime()
        if (remainingNanos <= 0L) return 0
        val remainingMs = (remainingNanos + 999_999L) / 1_000_000L
        return remainingMs.coerceAtMost(capMillis.toLong()).toInt()
    }

    private fun updateReadTimeout(socket: Socket, deadlineNanos: Long, currentTimeoutMs: Int): Int {
        val next = remainingMillis(deadlineNanos, READ_TIMEOUT_MS)
        if (next <= 0) return 0
        if (next != currentTimeoutMs) socket.soTimeout = next
        return next
    }

    private fun request(
        port: Int,
        path: String,
        message: String,
        token: String? = null,
        deadlineNanos: Long,
        expectedApp: String? = null,
    ): Result = try {
        Socket().use { socket ->
            val connectTimeout = remainingMillis(deadlineNanos, CONNECT_TIMEOUT_MS)
            if (connectTimeout <= 0) return Result.LISTENER_UNAVAILABLE
            socket.connect(InetSocketAddress(HOST, port), connectTimeout)
            var currentTimeoutMs = updateReadTimeout(socket, deadlineNanos, -1)
            if (currentTimeoutMs <= 0) return Result.LISTENER_UNAVAILABLE
            val request = buildString {
                append("GET $path HTTP/1.1\r\nHost: $HOST\r\nConnection: close\r\n")
                if (token != null) append("X-FluxDown-Token: $token\r\n")
                append("\r\n")
            }
            socket.getOutputStream().write(request.toByteArray(Charsets.US_ASCII))
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            val scratch = ByteArray(MAX_RESPONSE_LINE_BYTES)
            val rawByteCount = IntArray(1)
            val statusLine = readLine(socket, input, scratch, rawByteCount, deadlineNanos, currentTimeoutMs)
                ?: return if (rawByteCount[0] < 0) Result.INVALID_RESPONSE else Result.LISTENER_UNAVAILABLE
            currentTimeoutMs = updateReadTimeout(socket, deadlineNanos, -1)
            if (currentTimeoutMs <= 0) return Result.LISTENER_UNAVAILABLE
            var headerBytes = rawByteCount[0]
            if (headerBytes > MAX_RESPONSE_HEADER_BYTES) return Result.INVALID_RESPONSE
            val status = statusLine.split(' ', limit = 3)
            if (status.size < 2 || status[0] != "HTTP/1.1" && status[0] != "HTTP/1.0") return Result.INVALID_RESPONSE
            var size: Int? = null
            while (true) {
                currentTimeoutMs = updateReadTimeout(socket, deadlineNanos, currentTimeoutMs)
                if (currentTimeoutMs <= 0) return Result.LISTENER_UNAVAILABLE
                val line = readLine(socket, input, scratch, rawByteCount, deadlineNanos, currentTimeoutMs)
                    ?: return if (System.nanoTime() >= deadlineNanos) Result.LISTENER_UNAVAILABLE else Result.INVALID_RESPONSE
                headerBytes += rawByteCount[0]
                if (headerBytes > MAX_RESPONSE_HEADER_BYTES) return Result.INVALID_RESPONSE
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon <= 0) return Result.INVALID_RESPONSE
                if (line.substring(0, colon).trim().equals("Content-Length", ignoreCase = true)) {
                    val length = contentLength(line.substring(colon + 1).trim(), MAX_RESPONSE_BODY_BYTES)
                        ?: return Result.INVALID_RESPONSE
                    if (size != null && length != size) return Result.INVALID_RESPONSE
                    size = length
                }
            }
            val length = size ?: return Result.INVALID_RESPONSE
            val body = if (length <= scratch.size) scratch else ByteArray(length)
            var offset = 0
            while (offset < length) {
                currentTimeoutMs = updateReadTimeout(socket, deadlineNanos, currentTimeoutMs)
                if (currentTimeoutMs <= 0) return Result.LISTENER_UNAVAILABLE
                val read = input.read(body, offset, length - offset)
                if (read < 0) throw EOFException()
                offset += read
            }
            if (System.nanoTime() >= deadlineNanos) return Result.LISTENER_UNAVAILABLE
            if (token != null && status[1] == "401") return Result.TOKEN_MISMATCH
            if (status[1] != "200") return Result.INVALID_RESPONSE
            val json = JSONObject(String(body, 0, length, Charsets.UTF_8))
            val identityOk = expectedApp == null || json.opt("app") == expectedApp
            if (System.nanoTime() >= deadlineNanos) return Result.LISTENER_UNAVAILABLE
            if (json.opt("success") == true && json.opt("message") == message && identityOk) {
                Result.READY
            } else {
                Result.INVALID_RESPONSE
            }
        }
    } catch (_: EOFException) {
        Result.INVALID_RESPONSE
    } catch (_: JSONException) {
        Result.INVALID_RESPONSE
    } catch (_: IOException) {
        Result.LISTENER_UNAVAILABLE
    }

    private fun readLine(
        socket: Socket,
        input: DataInputStream,
        bytes: ByteArray,
        rawByteCount: IntArray,
        deadlineNanos: Long,
        initialTimeoutMs: Int,
    ): String? {
        var currentTimeoutMs = initialTimeoutMs
        rawByteCount[0] = 0
        for (count in bytes.indices) {
            currentTimeoutMs = updateReadTimeout(socket, deadlineNanos, currentTimeoutMs)
            if (currentTimeoutMs <= 0) return null
            val value = input.read()
            if (value < 0) return null
            if (value == '\n'.code) {
                rawByteCount[0] = count + 1
                val end = if (count > 0 && bytes[count - 1] == '\r'.code.toByte()) count - 1 else count
                return String(bytes, 0, end, Charsets.ISO_8859_1)
            }
            bytes[count] = value.toByte()
        }
        rawByteCount[0] = -1
        return null
    }
}
