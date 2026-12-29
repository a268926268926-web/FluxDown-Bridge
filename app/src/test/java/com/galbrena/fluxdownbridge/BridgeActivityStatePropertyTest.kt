package com.galbrena.fluxdownbridge

import android.app.NotificationManager
import com.galbrena.fluxdownbridge.ui.NotificationUiState
import com.galbrena.fluxdownbridge.ui.dispatchLabel
import com.galbrena.fluxdownbridge.ui.label
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Random
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

class BridgeActivityStatePropertyTest {
    @Before fun resetBeforeTest() = BridgeActivityState.reset()

    @After fun resetAfterTest() = BridgeActivityState.reset()

    @Test
    fun generatedActivitySequencesPreserveCapOrderingCountersAndLatestPointers() {
        val random = Random(RANDOM_SEED)
        val kinds = RequestKind.values()
        val outcomes = BridgeDispatchOutcome.values()
        val seenKinds = mutableSetOf<RequestKind>()
        val seenOutcomes = mutableSetOf<BridgeDispatchOutcome>()
        var capMaintainedOps = 0L
        var scenariosReachingCap = 0
        val scenarios = 8

        repeat(scenarios) { scenario ->
            BridgeActivityState.reset()
            var expectedRequests = 0L
            var expectedSent = 0L
            var expectedKind: RequestKind? = null
            var expectedLastRequestAt: Long? = null
            var expectedLastResult: BridgeDispatchResult? = null
            var reachedCap = false
            val length = 260 + random.nextInt(180)
            val expectedEvents = ArrayList<BridgeEvent>()

            repeat(length) { step ->
                val context = "scenario $scenario step $step"
                val requestOp = random.nextInt(100) < 45
                if (requestOp) {
                    val kind = kinds[random.nextInt(kinds.size)]
                    seenKinds += kind
                    BridgeActivityState.requestReceived(kind)
                    expectedRequests++
                    expectedKind = kind
                    expectedEvents.add(0, BridgeEvent(0L, request = kind))
                } else {
                    val outcome = outcomes[random.nextInt(outcomes.size)]
                    val total = random.nextInt(9)
                    val sent = when (outcome) {
                        BridgeDispatchOutcome.SENT -> total
                        BridgeDispatchOutcome.LAUNCH_FAILED -> random.nextInt(total + 1)
                        else -> 0
                    }
                    seenOutcomes += outcome
                    BridgeActivityState.dispatchFinished(outcome, sent, total)
                    expectedSent += sent
                    expectedEvents.add(
                        0,
                        BridgeEvent(
                            atMillis = 0L,
                            result = BridgeDispatchResult(0L, outcome, sent, total),
                        ),
                    )
                }
                if (expectedEvents.size > EVENT_CAP) expectedEvents.removeAt(expectedEvents.lastIndex)

                val snapshot = BridgeActivityState.snapshot.value
                val events = snapshot.events
                if (events.size == EVENT_CAP) {
                    reachedCap = true
                    capMaintainedOps++
                }
                assertEquals("$context: events must follow logical operation order", expectedEvents.size, events.size)
                expectedEvents.forEachIndexed { index, expected ->
                    assertEventMatches(context, index, events[index], expected)
                }

                if (requestOp) {
                    expectedLastRequestAt = events.first().atMillis
                } else {
                    expectedLastResult = events.first().result
                }
                assertEquals("$context: requestCount", expectedRequests, snapshot.requestCount)
                assertEquals("$context: sentCount", expectedSent, snapshot.sentCount)
                assertEquals("$context: last request kind", expectedKind, snapshot.request)
                assertEquals("$context: lastRequestAtMillis", expectedLastRequestAt, snapshot.lastRequestAtMillis)
                assertEquals("$context: lastResult", expectedLastResult, snapshot.lastResult)

                val newestRequestEvent = events.firstOrNull { it.request != null }
                if (newestRequestEvent != null) {
                    assertEquals(
                        "$context: snapshot.request must match newest request event",
                        newestRequestEvent.request,
                        snapshot.request,
                    )
                    assertEquals(
                        "$context: lastRequestAtMillis must match newest request event",
                        newestRequestEvent.atMillis,
                        snapshot.lastRequestAtMillis,
                    )
                }
                val newestResultEvent = events.firstOrNull { it.result != null }
                if (newestResultEvent != null) {
                    assertEquals(
                        "$context: lastResult must match newest result event",
                        newestResultEvent.result,
                        snapshot.lastResult,
                    )
                }
            }
            if (reachedCap) scenariosReachingCap++
        }

        assertEquals("all RequestKind values must be generated", kinds.toSet(), seenKinds)
        assertEquals("all dispatch outcomes must be generated", outcomes.toSet(), seenOutcomes)
        assertEquals("every generated scenario must reach the $EVENT_CAP-event cap", scenarios, scenariosReachingCap)
        assertTrue(
            "the $EVENT_CAP-event cap must be enforced across many operations, got $capMaintainedOps",
            capMaintainedOps >= 1_000,
        )
    }

    @Test
    fun resetRestoresExactEmptySnapshotAndCountersStartFromZero() {
        val random = Random(RANDOM_SEED)
        val kinds = RequestKind.values()
        repeat(73) { index ->
            BridgeActivityState.requestReceived(kinds[random.nextInt(kinds.size)])
            if (index % 3 == 0) BridgeActivityState.dispatchFinished(BridgeDispatchOutcome.SENT, 2, 2)
        }
        val populated = BridgeActivityState.snapshot.value
        assertEquals("fixture must exercise the event cap", EVENT_CAP, populated.events.size)
        assertEquals("fixture request count", 73L, populated.requestCount)
        assertEquals("fixture sent count", 25L * 2L, populated.sentCount)
        assertNotNull(populated.lastRequestAtMillis)
        assertNotNull(populated.request)
        assertNotNull(populated.lastResult)

        BridgeActivityState.reset()
        val reset = BridgeActivityState.snapshot.value
        assertEquals("reset must return the exact empty snapshot", BridgeActivitySnapshot(), reset)
        assertNull(reset.lastRequestAtMillis)
        assertNull(reset.request)
        assertNull(reset.lastResult)
        assertEquals(0L, reset.requestCount)
        assertEquals(0L, reset.sentCount)
        assertTrue("reset must clear events", reset.events.isEmpty())

        BridgeActivityState.requestReceived(RequestKind.DOWNLOAD)
        val afterRequest = BridgeActivityState.snapshot.value
        assertEquals("requests must count from zero after reset", 1L, afterRequest.requestCount)
        assertEquals("sent count must remain zero after only a request", 0L, afterRequest.sentCount)
        assertEquals(RequestKind.DOWNLOAD, afterRequest.request)
        assertNotNull(afterRequest.lastRequestAtMillis)
        assertNull("a request alone must not invent a dispatch result", afterRequest.lastResult)
        assertEquals(
            "first event after reset must describe the new request",
            BridgeEvent(afterRequest.lastRequestAtMillis!!, request = RequestKind.DOWNLOAD),
            afterRequest.events.single(),
        )

        BridgeActivityState.dispatchFinished(BridgeDispatchOutcome.LAUNCH_FAILED, 1, 3)
        val afterDispatch = BridgeActivityState.snapshot.value
        assertEquals("request count must not change on dispatch", 1L, afterDispatch.requestCount)
        assertEquals("sent count must sum reported sent items from zero after reset", 1L, afterDispatch.sentCount)
        val lastResult = afterDispatch.lastResult ?: throw AssertionError("dispatch must record a result")
        assertEquals(BridgeDispatchOutcome.LAUNCH_FAILED, lastResult.outcome)
        assertEquals(1, lastResult.sent)
        assertEquals(3, lastResult.total)
        assertEquals("events must accumulate from zero after reset", 2, afterDispatch.events.size)
        assertEquals(afterDispatch.lastResult, afterDispatch.events.first().result)
        assertNull(afterDispatch.events.first().request)
        assertEquals(RequestKind.DOWNLOAD, afterDispatch.events.last().request)

        BridgeActivityState.reset()
        assertEquals("repeated reset must stay empty", BridgeActivitySnapshot(), BridgeActivityState.snapshot.value)
    }

    @Test
    fun eventStateExposesOnlyStructuredActivityFieldsAndNeverRetainsSensitiveInputs() {
        val random = Random(RANDOM_SEED)
        val nonce = randomHex(random, 12)
        val url = "https://downloads.example.test/item/${randomHex(random, 8)}?nonce=$nonce"
        val filename = "敏感-报告-${randomHex(random, 8)}.zip"
        val cookies = "session=$nonce; csrf=${randomHex(random, 10)}"
        val referrer = "https://ref.example.test/page?secret=$nonce"
        val userAgent = "BridgeFixture/$nonce (下载; 中文)"
        val headerValue = "sentinel-$nonce-${randomHex(random, 6)}"
        val headers = JSONObject()
            .put("User-Agent", userAgent)
            .put("X-Sentinel", headerValue)
        val token = "fixture-token-$nonce"
        val body = JSONObject()
            .put("url", url)
            .put("filename", filename)
            .put("cookies", cookies)
            .put("referrer", referrer)
            .put("headers", headers)
            .toString()

        BridgeServerFixture(token).use { fixture ->
            val reply = fixture.request("/download", token, body)
            assertEquals("dispatch status", 200, reply.status)
            val json = reply.json()
            assertTrue("dispatch must succeed", json.getBoolean("success"))
            assertEquals("fixture must hand off once", 1, fixture.launches.size)

            val handoff = fixture.launches.single()
            val params = protocolParams(handoff).toMap()
            assertTrue("url must round-trip through protocol handoff", decodeParam(params.getValue("url")) == url)
            assertTrue("filename must round-trip through protocol handoff", decodeParam(params.getValue("filename")) == filename)
            assertTrue("cookies must round-trip through protocol handoff", decodeParam(params.getValue("cookies")) == cookies)
            assertTrue("referrer must round-trip through protocol handoff", decodeParam(params.getValue("referrer")) == referrer)
            val decodedHeaders = JSONObject(decodeParam(params.getValue("headers")))
            assertTrue(
                "headers must round-trip through protocol handoff",
                decodedHeaders.getString("User-Agent") == userAgent &&
                    decodedHeaders.getString("X-Sentinel") == headerValue,
            )

            val snapshot = BridgeActivityState.snapshot.value
            assertEquals("one request must be counted", 1L, snapshot.requestCount)
            assertEquals("one sent item must be counted", 1L, snapshot.sentCount)
            assertEquals("last request kind", RequestKind.DOWNLOAD, snapshot.request)
            val result = snapshot.lastResult ?: throw AssertionError("dispatch must record a result")
            assertEquals(BridgeDispatchOutcome.SENT, result.outcome)
            assertEquals(1, result.sent)
            assertEquals(1, result.total)
            assertEquals("one request and one result form the history", 2, snapshot.events.size)

            val resultEvent = snapshot.events[0]
            val eventResult = resultEvent.result ?: throw AssertionError("newest event must carry the result")
            assertNull("newest event must carry only the result", resultEvent.request)
            assertEquals(result, eventResult)
            assertEquals("result timestamp must match its event", resultEvent.atMillis, eventResult.atMillis)
            val requestEvent = snapshot.events[1]
            assertEquals("older event must carry the request", RequestKind.DOWNLOAD, requestEvent.request)
            assertNull("request event must not carry a result", requestEvent.result)
            assertEquals("lastRequestAtMillis must match the request event", snapshot.lastRequestAtMillis, requestEvent.atMillis)

            val secrets = listOf(
                token,
                nonce,
                url,
                filename,
                cookies,
                referrer,
                userAgent,
                headerValue,
                headers.toString(),
                handoff,
            )
            val snapshotText = snapshot.toString()
            secrets.forEachIndexed { index, secret ->
                assertFalse("activity state must not leak request input #$index", snapshotText.contains(secret))
                assertFalse("response must not leak request input #$index", reply.body.contains(secret))
            }
        }
    }

    @Test
    fun notificationHiddenMatchesAppEnabledAndImportanceNoneForGeneratedCombinations() {
        val fixed = listOf<Int?>(
            null,
            NotificationManager.IMPORTANCE_UNSPECIFIED,
            NotificationManager.IMPORTANCE_NONE,
            NotificationManager.IMPORTANCE_MIN,
            NotificationManager.IMPORTANCE_LOW,
            NotificationManager.IMPORTANCE_DEFAULT,
            NotificationManager.IMPORTANCE_HIGH,
            NotificationManager.IMPORTANCE_MAX,
        )
        val random = Random(RANDOM_SEED)
        val importances = fixed +
            listOf(-1, 6, Int.MIN_VALUE, Int.MAX_VALUE) +
            List(64) { if (random.nextInt(4) == 0) null else random.nextInt(40) - 20 }
        val observedHidden = mutableSetOf<Boolean>()
        val observedCreated = mutableSetOf<Boolean>()

        for (appEnabled in listOf(false, true)) {
            for (importance in importances) {
                val state = NotificationUiState(appEnabled = appEnabled, channelImportance = importance)
                val label = "appEnabled=$appEnabled importance=$importance"
                val expectedHidden = !appEnabled || importance == NotificationManager.IMPORTANCE_NONE
                assertEquals("hidden for $label", expectedHidden, state.hidden)
                assertEquals("channelCreated for $label", importance != null, state.channelCreated)
                observedHidden += state.hidden
                observedCreated += state.channelCreated
            }
        }

        assertEquals("generated combinations must cover both hidden states", setOf(false, true), observedHidden)
        assertEquals("generated combinations must cover absent and created channels", setOf(false, true), observedCreated)
    }

    @Test
    fun requestKindLabelsMatchFixedTableAndAreStable() {
        val expected: Map<RequestKind?, String> = mapOf(
            null to "暂无浏览器请求",
            RequestKind.PING to "收到连通性检查",
            RequestKind.READY to "连接验证通过",
            RequestKind.AUTH_FAILED to "访问令牌不匹配",
            RequestKind.DOWNLOAD to "收到下载请求",
            RequestKind.UNKNOWN to "未识别的请求",
        )
        assertEquals(
            "fixed table must cover every RequestKind plus null",
            RequestKind.values().size + 1,
            expected.size,
        )
        val kinds: List<RequestKind?> = listOf(null) + RequestKind.values().toList()
        assertEquals("fixed table keys", kinds.toSet(), expected.keys)
        expected.forEach { (kind, expectedLabel) ->
            val label = kind.label
            assertTrue("RequestKind label for $kind must not be blank", label.isNotBlank())
            assertEquals("RequestKind label table for $kind", expectedLabel, label)
            assertEquals("RequestKind label for $kind must be stable", label, kind.label)
        }

        val random = Random(RANDOM_SEED)
        repeat(100) {
            val kind = kinds[random.nextInt(kinds.size)]
            val label = kind.label
            assertTrue("generated RequestKind label for $kind must not be blank", label.isNotBlank())
            assertEquals("generated RequestKind label for $kind", expected.getValue(kind), label)
            assertEquals("generated RequestKind label for $kind must be stable", label, kind.label)
        }
    }

    @Test
    fun dispatchLabelsMatchFixedTableForEveryOutcomeAndAreStable() {
        val table = listOf(
            dispatchResult(BridgeDispatchOutcome.SENT, 0, 0) to "已发送 0 项",
            dispatchResult(BridgeDispatchOutcome.SENT, 2, 2) to "已发送 2 项",
            dispatchResult(BridgeDispatchOutcome.SENT, 1, 3) to "已发送 1 项",
            dispatchResult(BridgeDispatchOutcome.AUTH_FAILED, 0, 1) to "令牌不匹配",
            dispatchResult(BridgeDispatchOutcome.AUTH_FAILED, 2, 2) to "令牌不匹配",
            dispatchResult(BridgeDispatchOutcome.INVALID_REQUEST, 0, 2) to "请求无效，未完成交接",
            dispatchResult(BridgeDispatchOutcome.INVALID_REQUEST, 3, 3) to "请求无效，未完成交接",
            dispatchResult(BridgeDispatchOutcome.LAUNCH_FAILED, 0, 0) to "交接失败，请检查 Root 和 FluxDown",
            dispatchResult(BridgeDispatchOutcome.LAUNCH_FAILED, 0, 3) to "交接失败，请检查 Root 和 FluxDown",
            dispatchResult(BridgeDispatchOutcome.LAUNCH_FAILED, 1, 3) to "已交接 1/3 项，交接中断",
            dispatchResult(BridgeDispatchOutcome.LAUNCH_FAILED, 2, 5) to "已交接 2/5 项，交接中断",
            dispatchResult(BridgeDispatchOutcome.LAUNCH_UNCERTAIN, 0, 0) to "交接结果不确定，请先检查 FluxDown，勿盲目重试",
            dispatchResult(BridgeDispatchOutcome.LAUNCH_UNCERTAIN, 0, 3) to "交接结果不确定，请先检查 FluxDown，勿盲目重试",
            dispatchResult(BridgeDispatchOutcome.LAUNCH_UNCERTAIN, 1, 3) to "已交接 1/3 项，后续结果不确定，请先检查 FluxDown",
            dispatchResult(BridgeDispatchOutcome.LAUNCH_UNCERTAIN, 2, 5) to "已交接 2/5 项，后续结果不确定，请先检查 FluxDown",
        )
        assertEquals(
            "fixed dispatch label table must cover every outcome",
            BridgeDispatchOutcome.values().toSet(),
            table.map { it.first.outcome }.toSet(),
        )
        for ((sample, expected) in table) {
            val actual = dispatchLabel(sample)
            assertTrue("dispatch label for $sample must not be blank", actual.isNotBlank())
            assertEquals("dispatch label table for $sample", expected, actual)
            assertEquals(
                "dispatch label for $sample must be stable across timestamps",
                actual,
                dispatchLabel(sample.copy(atMillis = sample.atMillis + 1)),
            )
        }

        val random = Random(RANDOM_SEED)
        val outcomes = BridgeDispatchOutcome.values()
        repeat(200) {
            val outcome = outcomes[random.nextInt(outcomes.size)]
            val total = random.nextInt(12)
            val sent = when (outcome) {
                BridgeDispatchOutcome.SENT -> random.nextInt(12)
                BridgeDispatchOutcome.LAUNCH_FAILED, BridgeDispatchOutcome.LAUNCH_UNCERTAIN -> random.nextInt(total + 1)
                else -> random.nextInt(4)
            }
            val sample = BridgeDispatchResult(
                atMillis = random.nextInt(1_000_000).toLong(),
                outcome = outcome,
                sent = sent,
                total = total,
            )
            val expected = when (outcome) {
                BridgeDispatchOutcome.SENT -> "已发送 $sent 项"
                BridgeDispatchOutcome.AUTH_FAILED -> "令牌不匹配"
                BridgeDispatchOutcome.INVALID_REQUEST -> "请求无效，未完成交接"
                BridgeDispatchOutcome.LAUNCH_FAILED ->
                    if (sent > 0) "已交接 $sent/$total 项，交接中断"
                    else "交接失败，请检查 Root 和 FluxDown"
                BridgeDispatchOutcome.LAUNCH_UNCERTAIN ->
                    if (sent > 0) "已交接 $sent/$total 项，后续结果不确定，请先检查 FluxDown"
                    else "交接结果不确定，请先检查 FluxDown，勿盲目重试"
            }
            val actual = dispatchLabel(sample)
            assertTrue("generated dispatch label for $sample must not be blank", actual.isNotBlank())
            assertEquals("generated dispatch label for $sample", expected, actual)
            assertEquals("generated dispatch label for $sample must be stable", actual, dispatchLabel(sample))
        }
    }

    @Test
    fun concurrentActivityUpdatesPreserveCountersAndBoundedWindow() {
        val threads = 4
        val iterations = 100
        val start = CountDownLatch(1)
        val errors = CopyOnWriteArrayList<Throwable>()
        val workers = List(threads) { worker ->
            thread(isDaemon = true) {
                try {
                    start.await()
                    repeat(iterations) {
                        if (worker % 2 == 0) {
                            BridgeActivityState.requestReceived(RequestKind.DOWNLOAD)
                        } else {
                            BridgeActivityState.dispatchFinished(BridgeDispatchOutcome.SENT, 2, 2)
                        }
                    }
                } catch (error: Throwable) {
                    errors.add(error)
                }
            }
        }
        start.countDown()
        workers.forEach { it.join(5_000) }

        assertTrue("all workers must finish", workers.none { it.isAlive })
        assertTrue("workers must complete without errors", errors.isEmpty())
        val snapshot = BridgeActivityState.snapshot.value
        assertEquals((threads / 2) * iterations.toLong(), snapshot.requestCount)
        assertEquals((threads / 2) * iterations * 2L, snapshot.sentCount)
        assertEquals(EVENT_CAP, snapshot.events.size)
        assertEquals(RequestKind.DOWNLOAD, snapshot.request)
        val lastResult = snapshot.lastResult ?: throw AssertionError("concurrent dispatch must record a result")
        assertEquals(BridgeDispatchOutcome.SENT, lastResult.outcome)
        assertEquals(2, lastResult.sent)
        assertEquals(2, lastResult.total)
        snapshot.events.forEachIndexed { index, event ->
            val label = "concurrent event $index"
            assertTrue(label, (event.request != null) != (event.result != null))
            event.result?.let { result ->
                assertEquals("$label timestamp", event.atMillis, result.atMillis)
                assertEquals("$label outcome", BridgeDispatchOutcome.SENT, result.outcome)
                assertEquals("$label sent", 2, result.sent)
                assertEquals("$label total", 2, result.total)
            }
            event.request?.let { request -> assertEquals(label, RequestKind.DOWNLOAD, request) }
        }
        snapshot.events.firstOrNull { it.request != null }?.let { newestRequest ->
            assertEquals("snapshot.request must match newest request event", newestRequest.request, snapshot.request)
            assertEquals("lastRequestAtMillis must match newest request event", newestRequest.atMillis, snapshot.lastRequestAtMillis)
        }
        snapshot.events.firstOrNull { it.result != null }?.let { newestResult ->
            assertEquals("lastResult must match newest result event", newestResult.result, snapshot.lastResult)
        }
    }

    private fun assertEventMatches(context: String, index: Int, actual: BridgeEvent, expected: BridgeEvent) {
        val label = "$context event $index"
        assertEquals("$label: request", expected.request, actual.request)
        val expectedResult = expected.result
        val actualResult = actual.result
        if (expectedResult == null) {
            assertNull("$label: unexpected result", actualResult)
        } else {
            val result = actualResult ?: throw AssertionError("$label: missing result")
            assertEquals("$label: outcome", expectedResult.outcome, result.outcome)
            assertEquals("$label: sent", expectedResult.sent, result.sent)
            assertEquals("$label: total", expectedResult.total, result.total)
            assertEquals("$label: result timestamp must match its event", actual.atMillis, result.atMillis)
        }
    }

    private fun dispatchResult(
        outcome: BridgeDispatchOutcome,
        sent: Int,
        total: Int,
    ): BridgeDispatchResult = BridgeDispatchResult(1_700_000_000_000L, outcome, sent, total)

    private fun randomHex(random: Random, length: Int): String {
        val digits = "0123456789abcdef"
        return buildString(length) {
            repeat(length) { append(digits[random.nextInt(digits.length)]) }
        }
    }

    private companion object {
        const val RANDOM_SEED = 20261218L
        const val EVENT_CAP = 50
    }
}
