package com.galbrena.fluxdownbridge

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.Socket
import java.util.Locale

class BridgeServerPingBenchmarkTest {
    private companion object {
        const val WARMUP_REQUESTS = 100
        const val ROUNDS = 3
        const val REQUESTS_PER_ROUND = 500
        const val SOCKET_TIMEOUT_MS = 10_000
    }

    @Before
    fun resetActivity() {
        BridgeActivityState.reset()
    }

    @After
    fun closeActivity() {
        BridgeActivityState.reset()
    }

    @Test
    fun pingSequentialBenchmark() {
        val server = BridgeServer("bench-token")
        server.start(0)
        try {
            val port = server.localPort
            repeat(WARMUP_REQUESTS) { pingOnce(port) }

            repeat(ROUNDS) { roundIndex ->
                val durationsNanos = LongArray(REQUESTS_PER_ROUND)
                val roundStart = System.nanoTime()
                for (index in 0 until REQUESTS_PER_ROUND) {
                    durationsNanos[index] = pingOnce(port)
                }
                val elapsedNanos = (System.nanoTime() - roundStart).coerceAtLeast(1L)
                durationsNanos.sort()

                val elapsedMillis = elapsedNanos / 1_000_000.0
                val opsPerSecond = REQUESTS_PER_ROUND * 1_000_000_000.0 / elapsedNanos
                val p50Micros = percentile(durationsNanos, 50) / 1_000.0
                val p95Micros = percentile(durationsNanos, 95) / 1_000.0

                println(
                    String.format(
                        Locale.US,
                        "PING_BENCH round=%d ops=%d elapsed_ms=%.3f ops_per_second=%.2f " +
                            "p50_us=%.2f p95_us=%.2f",
                        roundIndex + 1,
                        REQUESTS_PER_ROUND,
                        elapsedMillis,
                        opsPerSecond,
                        p50Micros,
                        p95Micros,
                    ),
                )
            }
        } finally {
            server.stop()
            BridgeActivityState.reset()
        }
    }

    private fun pingOnce(port: Int): Long {
        val started = System.nanoTime()
        val (status, json) = Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = SOCKET_TIMEOUT_MS
            val request = "GET /ping HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n"
            socket.getOutputStream().apply {
                write(request.toByteArray(Charsets.US_ASCII))
                flush()
            }
            val raw = socket.getInputStream().bufferedReader(Charsets.UTF_8).readText()
            val statusCode = raw.substringBefore("\r\n").split(" ")[1].toInt()
            statusCode to JSONObject(raw.substringAfter("\r\n\r\n"))
        }
        val elapsed = System.nanoTime() - started
        assertEquals(200, status)
        assertTrue("ping response success should be true", json.getBoolean("success"))
        return elapsed
    }

    private fun percentile(sortedDurationsNanos: LongArray, percentile: Int): Long {
        val rank = (percentile * sortedDurationsNanos.size + 99) / 100
        return sortedDurationsNanos[(rank - 1).coerceIn(0, sortedDurationsNanos.lastIndex)]
    }
}
