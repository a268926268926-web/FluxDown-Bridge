package com.galbrena.fluxdownbridge

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class BridgeBatchAdmissionTest {
    private val fixture = BridgeServerFixture("batch-admission-token")

    @Before
    fun reset() = fixture.reset()

    @After
    fun close() = fixture.close()

    @Test
    fun largeBatchReturnsAnAdmissionReceiptBeforeLaunchSpacingFinishes() {
        val items = JSONArray()
        repeat(100) { index ->
            items.put(JSONObject().put("url", "https://example.test/large-$index.zip"))
        }
        val startedAt = System.nanoTime()
        val reply = fixture.request(
            "/download/batch",
            "batch-admission-token",
            JSONObject().put("items", items).toString(),
        )
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
        assertTrue("admission took ${elapsedMs}ms", elapsedMs < 2_000)
        assertEquals(202, reply.status)
        val json = reply.json()
        assertTrue(json.getBoolean("success"))
        assertEquals("accepted for handoff", json.getString("message"))
        val data = json.getJSONObject("data")
        assertEquals(100, data.getJSONArray("transactionIds").length())
        assertEquals(100, data.getInt("pendingCount"))
        assertTrue("response waited for the whole batch", fixture.launches.size < 100)
    }

    @Test
    fun admissionReceiptStatusCanBeQueriedWithoutSendingCredentialsInTheBody() {
        val items = JSONArray()
        repeat(100) { index ->
            items.put(JSONObject().put("url", "https://example.test/status-$index.zip"))
        }
        val accepted = fixture.request(
            "/download/batch",
            "batch-admission-token",
            JSONObject().put("items", items).toString(),
        )
        val ids = accepted.json().getJSONObject("data").getJSONArray("transactionIds")
        val id = ids.getString(ids.length() - 1)
        val reply = fixture.request(
            "/download/status",
            "batch-admission-token",
            JSONObject().put("transactionIds", JSONArray().put(id).put("unknown-id")).toString(),
        )
        assertEquals(200, reply.status)
        val statuses = reply.json().getJSONObject("data").getJSONObject("statuses")
        assertEquals("pending", statuses.getString(id))
        assertEquals("unknown", statuses.getString("unknown-id"))
    }

    @Test
    fun retryingTheSameBatchDuringTheReceiptWindowDoesNotLaunchItTwice() {
        val items = JSONArray()
        repeat(100) { index ->
            items.put(JSONObject().put("url", "https://example.test/retry-$index.zip"))
        }
        val body = JSONObject().put("items", items).toString()
        val first = fixture.request("/download/batch", "batch-admission-token", body)
        val second = fixture.request("/download/batch", "batch-admission-token", body)
        val firstIds = first.json().getJSONObject("data").getJSONArray("transactionIds")
        val secondIds = second.json().getJSONObject("data").getJSONArray("transactionIds")
        assertEquals(202, first.status)
        assertEquals(202, second.status)
        assertEquals(firstIds.toString(), secondIds.toString())
        assertEquals("accepted for handoff", second.json().getString("message"))
    }
}
