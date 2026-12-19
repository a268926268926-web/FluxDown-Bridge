package com.galbrena.fluxdownbridge

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import org.json.JSONException
import org.json.JSONObject

/** Verify the public reply before sending the current token to the local listener. */
internal object BridgeConnectivityProbe {
    private const val HOST = "127.0.0.1"
    private const val MAX_RESPONSE_BODY_BYTES = 64 * 1024
    private const val MAX_RESPONSE_LINE_BYTES = 16 * 1024

    enum class Result { READY, LISTENER_UNAVAILABLE, TOKEN_MISMATCH, INVALID_RESPONSE }

    fun check(token: String, port: Int = BridgeServer.PORT): Result {
        val ping = request(port, "/ping", "pong")
        if (ping != Result.READY) return ping
        if ('\r' in token || '\n' in token) return Result.LISTENER_UNAVAILABLE
        return request(port, "/api/v1/info", "ready", token)
    }

    private fun request(port: Int, path: String, message: String, token: String? = null): Result = try {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(HOST, port), 1_000)
            socket.soTimeout = 1_500
            val request = buildString {
                append("GET $path HTTP/1.1\r\nHost: $HOST\r\nConnection: close\r\n")
                if (token != null) append("X-FluxDown-Token: $token\r\n")
                append("\r\n")
            }
            socket.getOutputStream().write(request.toByteArray(Charsets.US_ASCII))
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            val scratch = ByteArray(MAX_RESPONSE_LINE_BYTES)
            val statusLine = readLine(input, scratch) ?: return Result.LISTENER_UNAVAILABLE
            val status = statusLine.split(' ', limit = 3)
            if (status.size < 2 || status[0] != "HTTP/1.1" && status[0] != "HTTP/1.0") return Result.INVALID_RESPONSE
            var size: Int? = null
            while (true) {
                val line = readLine(input, scratch) ?: return Result.INVALID_RESPONSE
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
            input.readFully(body, 0, length)
            if (token != null && status[1] == "401") return Result.TOKEN_MISMATCH
            if (status[1] != "200") return Result.INVALID_RESPONSE
            val json = JSONObject(String(body, 0, length, Charsets.UTF_8))
            if (json.opt("success") == true && json.opt("message") == message) Result.READY else Result.INVALID_RESPONSE
        }
    } catch (_: EOFException) {
        Result.INVALID_RESPONSE
    } catch (_: JSONException) {
        Result.INVALID_RESPONSE
    } catch (_: IOException) {
        Result.LISTENER_UNAVAILABLE
    }

    private fun readLine(input: DataInputStream, bytes: ByteArray): String? {
        for (count in bytes.indices) {
            val value = input.read()
            if (value < 0) return null
            if (value == '\n'.code) {
                val end = if (count > 0 && bytes[count - 1] == '\r'.code.toByte()) count - 1 else count
                return String(bytes, 0, end, Charsets.ISO_8859_1)
            }
            bytes[count] = value.toByte()
        }
        return null
    }
}
