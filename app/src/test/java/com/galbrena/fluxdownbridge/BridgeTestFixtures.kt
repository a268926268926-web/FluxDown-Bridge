package com.galbrena.fluxdownbridge

import org.json.JSONObject
import java.io.Closeable
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

internal const val PROTOCOL_PREFIX = "fluxdown://download?"

internal fun encodeParam(value: String): String =
    URLEncoder.encode(value, StandardCharsets.UTF_8.name())

internal fun decodeParam(value: String): String =
    URLDecoder.decode(value, StandardCharsets.UTF_8.name())

internal class RawReply(
    val status: Int,
    val headers: Map<String, String>,
    val bodyBytes: ByteArray,
) {
    val body: String get() = String(bodyBytes, StandardCharsets.UTF_8)
    fun json(): JSONObject = JSONObject(body)
}

internal class BridgeServerFixture(val token: String) : Closeable {
    val launches = CopyOnWriteArrayList<String>()
    val launchTimesNanos = CopyOnWriteArrayList<Long>()

    @Volatile
    var failAt: Int = 0

    @Volatile
    var failureCode: Int = 1

    private val server = BridgeServer(token) { uri ->
        launches.add(uri)
        launchTimesNanos.add(System.nanoTime())
        if (failAt > 0 && launches.size == failAt) {
            RootLauncher.Result(failureCode, "fixture failure")
        } else {
            RootLauncher.Result(0, "OK")
        }
    }.also { it.start(0) }

    val port: Int get() = server.localPort

    fun reset() {
        launches.clear()
        launchTimesNanos.clear()
        failAt = 0
        failureCode = 1
        BridgeActivityState.reset()
    }

    fun request(
        path: String,
        tokenValue: String? = token,
        body: String? = null,
        method: String? = null,
        origin: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): RawReply {
        val payload = body?.toByteArray(StandardCharsets.UTF_8) ?: ByteArray(0)
        val verb = method ?: if (body == null) "GET" else "POST"
        val head = buildString {
            append(verb).append(' ').append(path).append(" HTTP/1.1\r\n")
            append("Host: localhost\r\n")
            if (tokenValue != null) append("X-FluxDown-Token: ").append(tokenValue).append("\r\n")
            if (origin != null) append("Origin: ").append(origin).append("\r\n")
            headers.forEach { (name, value) -> append(name).append(": ").append(value).append("\r\n") }
            if (payload.isNotEmpty()) append("Content-Length: ").append(payload.size).append("\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(StandardCharsets.UTF_8)
        return exchange(head + payload)
    }

    fun exchange(raw: ByteArray, writeCount: Int = raw.size): RawReply {
        require(writeCount in 0..raw.size) { "writeCount outside request" }
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 4_000
            socket.getOutputStream().apply {
                if (writeCount > 0) write(raw, 0, writeCount)
                flush()
            }
            return parseReply(socket.getInputStream().readBytes())
        }
    }

    override fun close() {
        server.stop()
        BridgeActivityState.reset()
    }
}

internal fun protocolParams(handoff: String): List<Pair<String, String>> {
    require(handoff.startsWith(PROTOCOL_PREFIX)) { "unexpected handoff URI" }
    val query = handoff.substring(PROTOCOL_PREFIX.length)
    require('?' !in query) { "unencoded query delimiter" }
    return query.split('&').map { part ->
        val separator = part.indexOf('=')
        require(separator > 0) { "malformed protocol parameter" }
        part.substring(0, separator) to part.substring(separator + 1)
    }
}

internal fun parseReply(raw: ByteArray): RawReply {
    val separator = "\r\n\r\n".toByteArray(StandardCharsets.US_ASCII)
    val headerEnd = byteIndexOf(raw, separator)
    require(headerEnd >= 0) { "incomplete HTTP response" }
    val head = String(raw, 0, headerEnd, StandardCharsets.ISO_8859_1).split("\r\n")
    val status = head.first().split(' ').getOrNull(1)?.toIntOrNull() ?: error("bad status line")
    val headers = head.drop(1).associate { line ->
        val colon = line.indexOf(':')
        require(colon > 0) { "bad header line" }
        line.substring(0, colon).trim().lowercase(Locale.ROOT) to line.substring(colon + 1).trim()
    }
    return RawReply(status, headers, raw.copyOfRange(headerEnd + separator.size, raw.size))
}

private fun byteIndexOf(haystack: ByteArray, needle: ByteArray): Int {
    outer@ for (start in 0..haystack.size - needle.size) {
        for (index in needle.indices) {
            if (haystack[start + index] != needle[index]) continue@outer
        }
        return start
    }
    return -1
}
