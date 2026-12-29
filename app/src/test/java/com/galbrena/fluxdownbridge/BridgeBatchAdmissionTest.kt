package com.galbrena.fluxdownbridge

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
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
    fun admissionReceiptStatusRequiresTheTokenAndDoesNotRecordLookupAsDownload() {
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
        val body = JSONObject().put("transactionIds", JSONArray().put(id).put("unknown-id")).toString()
        assertEquals(401, fixture.request("/download/status", "wrong-token", body).status)
        val reply = fixture.request("/download/status", "batch-admission-token", body)
        assertEquals(200, reply.status)
        val statuses = reply.json().getJSONObject("data").getJSONObject("statuses")
        assertEquals("pending", statuses.getString(id))
        assertEquals("unknown", statuses.getString("unknown-id"))
        assertEquals(1L, BridgeActivityState.snapshot.value.requestCount)
    }

    @Test
    fun retryingTheSameBatchDuringTheReceiptWindowDoesNotLaunchItTwice() {
        val items = JSONArray()
        repeat(40) { index ->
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
        awaitLastStatus(firstIds, "accepted")
        assertEquals("a retry must reuse the batch receipt and launches", 40, fixture.launches.size)
    }

    @Test
    fun receiptDistinguishesTheFailedLaunchFromTheUntouchedBatchSuffix() {
        fixture.failAt = 3
        val items = JSONArray()
        repeat(40) { index ->
            items.put(JSONObject().put("url", "https://example.test/failure-$index.zip"))
        }
        val admitted = fixture.request(
            "/download/batch",
            "batch-admission-token",
            JSONObject().put("items", items).toString(),
        )
        assertEquals(202, admitted.status)
        val ids = admitted.json().getJSONObject("data").getJSONArray("transactionIds")
        assertEquals(40, ids.length())
        awaitLastStatus(ids, "failed")
        val receipts = status(ids).getJSONObject("data").getJSONObject("statuses")
        assertEquals("accepted", receipts.getString(ids.getString(0)))
        assertEquals("accepted", receipts.getString(ids.getString(1)))
        assertEquals("failed", receipts.getString(ids.getString(2)))
        assertEquals("failed", receipts.getString(ids.getString(3)))
        assertEquals(3, fixture.launches.size)
        assertEquals(2, BridgeActivityState.snapshot.value.sentCount)
    }

    @Test
    fun timedOutLaunchHasAnUncertainReceiptInsteadOfAReplayedHandoff() {
        fixture.failAt = 1
        fixture.failureCode = 124
        val items = JSONArray()
        repeat(40) { index ->
            items.put(JSONObject().put("url", "https://example.test/timeout-$index.zip"))
        }
        val body = JSONObject().put("items", items).toString()
        val admitted = fixture.request("/download/batch", "batch-admission-token", body)
        assertEquals(202, admitted.status)
        val ids = admitted.json().getJSONObject("data").getJSONArray("transactionIds")
        awaitLastStatus(ids, "failed")
        val receipts = status(ids).getJSONObject("data").getJSONObject("statuses")
        assertEquals("uncertain", receipts.getString(ids.getString(0)))
        assertEquals("failed", receipts.getString(ids.getString(1)))
        val retried = fixture.request("/download/batch", "batch-admission-token", body)
        assertEquals(
            ids.toString(),
            retried.json().getJSONObject("data").getJSONArray("transactionIds").toString(),
        )
        assertEquals(1, fixture.launches.size)
    }

    @Test
    fun replayWindowStartsAtCompletionAndDoesNotExtendOnLookupAtCapacity() {
        var now = 0L
        val receipts = BridgeDeliveryReceipts { now }
        val original = checkNotNull(receipts.admit("body", 2)).batch
        receipts.sent(original)
        now += TimeUnit.MINUTES.toNanos(31)
        assertEquals(original.ids, receipts.admit("body", 2)?.batch?.ids)
        receipts.finish(original, "uncertain")

        val live = List(BridgeDeliveryReceipts.MAX_LIVE_BATCHES) { i ->
            checkNotNull(receipts.admit("other-$i", 1)).batch
        }
        now += TimeUnit.SECONDS.toNanos(60) - 1
        val replay = checkNotNull(receipts.admit("body", 2))
        assertFalse(replay.fresh)
        assertEquals(original.ids, replay.batch.ids)
        assertEquals(listOf("accepted", "uncertain"), replay.batch.ids.map(receipts::status))

        now++
        assertNull(receipts.admit("body", 2)) // A new delivery now requires a free slot.
        receipts.sent(live.first())
        receipts.finish(live.first(), null)
        val next = checkNotNull(receipts.admit("body", 2))
        assertTrue(next.fresh)
        assertNotEquals(original.ids, next.batch.ids)
        assertEquals(listOf("pending", "pending"), next.batch.ids.map(receipts::status))
        assertEquals(listOf("accepted", "uncertain"), original.ids.map(receipts::status))
    }

    @Test
    fun evictingAnOldReceiptCannotBreakAnActiveReplayOfTheSameBody() {
        var now = 0L
        val receipts = BridgeDeliveryReceipts { now }
        val old = checkNotNull(receipts.admit("body", 1024)).batch
        receipts.finish(old, "failed")
        now += TimeUnit.MINUTES.toNanos(1)
        val active = checkNotNull(receipts.admit("body", 1024)).batch
        repeat(3) { checkNotNull(receipts.admit("other-$it", 1024)) }
        assertEquals("unknown", receipts.status(old.ids.first()))
        val retry = checkNotNull(receipts.admit("body", 1024))
        assertFalse(retry.fresh)
        assertEquals(active.ids, retry.batch.ids)
        assertEquals("pending", receipts.status(active.ids.last()))
    }

    @Test
    fun completedReceiptsExpireAndTheBoundedCacheEvictsOnlySettledBatches() {
        var nowNanos = 0L
        val receipts = BridgeDeliveryReceipts { nowNanos }
        val first = receipts.admit("first", 1024) ?: throw AssertionError("first admission failed")
        assertTrue(first.fresh)
        assertEquals("pending", receipts.status(first.batch.ids[0]))
        receipts.sent(first.batch)
        receipts.finish(first.batch, "failed")
        assertEquals("accepted", receipts.status(first.batch.ids[0]))
        assertEquals("failed", receipts.status(first.batch.ids[1]))

        val active = ArrayList<BridgeDeliveryReceipts.Batch>()
        repeat(3) { group ->
            active += receipts.admit("active-$group", 1024)?.batch
                ?: throw AssertionError("active batch $group was not admitted")
        }
        assertNull(receipts.admit("no-capacity", 1))
        nowNanos += TimeUnit.SECONDS.toNanos(61)
        val last = receipts.admit("last", 1024)?.batch ?: throw AssertionError("settled receipt not evicted")
        assertEquals("unknown", receipts.status(first.batch.ids[0]))
        assertEquals("pending", receipts.status(active[0].ids[0]))
        assertEquals("pending", receipts.status(last.ids[0]))
        receipts.sent(active[0])
        receipts.finish(active[0], null)
        nowNanos += TimeUnit.MINUTES.toNanos(30)
        assertEquals("unknown", receipts.status(active[0].ids[0]))
    }

    @Test
    fun rejectedAdmissionDoesNotEvictExistingCompletedReceipts() {
        var now = 0L
        val receipts = BridgeDeliveryReceipts { now }
        val old = checkNotNull(receipts.admit("old", 1024)).batch
        receipts.sent(old)
        receipts.finish(old, "failed")
        now += TimeUnit.SECONDS.toNanos(61)
        repeat(3) { index -> checkNotNull(receipts.admit("active-$index", 1024)) }

        assertNull(receipts.admit("too-large", 1025))
        assertEquals("accepted", receipts.status(old.ids[0]))
        assertEquals("failed", receipts.status(old.ids[1]))
    }

    @Test
    fun finishingABatchTwiceOnlyReleasesCapacityOnce() {
        val receipts = BridgeDeliveryReceipts { 0L }
        val batches = List(BridgeDeliveryReceipts.MAX_LIVE_BATCHES) { index ->
            checkNotNull(receipts.admit("b-$index", 1)).batch
        }
        assertNull(receipts.admit("overflow", 1))
        assertTrue(receipts.finish(batches.first(), "failed"))
        assertFalse(receipts.finish(batches.first(), "uncertain"))
        assertEquals("failed", receipts.status(batches.first().ids.single()))
        assertTrue(checkNotNull(receipts.admit("replacement", 1)).fresh)
        assertNull(receipts.admit("still-full", 1))
    }

    @Test
    fun finishingFinalItemAtomicallyMarksSentAndReleasesCapacity() {
        val receipts = BridgeDeliveryReceipts { 0L }
        val batches = List(BridgeDeliveryReceipts.MAX_LIVE_BATCHES) { index ->
            checkNotNull(receipts.admit("batch-$index", 1)).batch
        }
        assertNull(receipts.admit("overflow", 1))
        val target = batches.first()
        assertEquals("pending", receipts.status(target.ids.single()))
        assertTrue(receipts.finish(target, null, markSent = true))
        assertFalse(receipts.finish(target, "failed", markSent = true))
        assertEquals("accepted", receipts.status(target.ids.single()))
        assertEquals(1, target.sent)
        assertTrue(checkNotNull(receipts.admit("after-finish", 1)).fresh)
        assertNull(receipts.admit("full-again", 1))
    }

    @Test
    fun synchronousTimeoutReportsUncertainOutcomeAndCode() {
        fixture.failAt = 1
        fixture.failureCode = 124
        val single = fixture.request(
            "/download",
            "batch-admission-token",
            """{"url":"https://example.test/sync-timeout.zip"}""",
        )
        assertEquals(400, single.status)
        assertEquals("launch_uncertain", single.json().getString("code"))
        assertEquals(BridgeDispatchOutcome.LAUNCH_UNCERTAIN, BridgeActivityState.snapshot.value.lastResult?.outcome)

        fixture.reset()
        fixture.failAt = 2
        fixture.failureCode = 124
        val batch = fixture.request(
            "/download/batch",
            "batch-admission-token",
            """{"items":[{"url":"https://example.test/s1.zip"},{"url":"https://example.test/s2.zip"}]}""",
        )
        assertEquals(400, batch.status)
        assertEquals(1, batch.json().getInt("sent"))
        assertEquals(2, batch.json().getInt("failedIndex"))
        assertEquals("launch_uncertain", batch.json().getString("code"))
        assertEquals(BridgeDispatchOutcome.LAUNCH_UNCERTAIN, BridgeActivityState.snapshot.value.lastResult?.outcome)
    }

    private fun awaitLastStatus(ids: JSONArray, expected: String) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(16)
        var last = "pending"
        while (System.nanoTime() < deadline) {
            last = status(ids).getJSONObject("data").getJSONObject("statuses").getString(ids.getString(ids.length() - 1))
            if (last == expected) return
            Thread.sleep(50)
        }
        assertEquals("receipt did not reach $expected", expected, last)
    }

    private fun status(ids: JSONArray) = fixture.request(
        "/download/status",
        "batch-admission-token",
        JSONObject().put("transactionIds", ids).toString(),
    ).json()
}
