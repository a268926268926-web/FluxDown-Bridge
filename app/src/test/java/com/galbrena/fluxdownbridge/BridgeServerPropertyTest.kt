package com.galbrena.fluxdownbridge

import org.json.JSONArray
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

class BridgeServerPropertyTest {
    private val token = "property-token-9f3a"
    private val fixture = BridgeServerFixture(token)

    @Before
    fun resetBefore() = fixture.reset()

    @After
    fun stopServer() = fixture.close()

    private fun resetActivity() = fixture.reset()

    private fun assertUnauthorized(reply: RawReply, label: String) {
        assertEquals(label, 401, reply.status)
        val json = reply.json()
        assertFalse(label, json.getBoolean("success"))
        assertEquals(label, "remote_auth_failed", json.getString("message"))
        assertTrue("$label must not invoke launcher", fixture.launches.isEmpty())
    }

    private fun assertExactContentLength(label: String, reply: RawReply) {
        assertEquals(label, "application/json; charset=utf-8", reply.headers["content-type"])
        assertEquals(label, reply.bodyBytes.size.toString(), reply.headers["content-length"])
        assertEquals(label, "no-store", reply.headers["cache-control"])
        assertEquals(label, "close", reply.headers["connection"])
    }

    private fun invalidBatchItem(size: Int, invalidIndex: Int, index: Int): Any =
        if ((size + invalidIndex) % 2 == 0) {
            val url = if ((size + invalidIndex) % 4 == 2) {
                "file:///tmp/batch-invalid-$size-$index"
            } else {
                "javascript:alert($index)"
            }
            JSONObject().put("url", url)
        } else {
            when ((size + invalidIndex) % 3) {
                0 -> "not-an-object-$size-$index"
                1 -> JSONObject.NULL
                else -> size * 10 + invalidIndex
            }
        }

    @Test
    fun wholeBatchValidationErrorsDoNotInventFailedItemZero() {
        val bodies = listOf(
            "empty body" to "",
            "malformed JSON" to "{",
            "JSON null" to "null",
            "JSON array" to "[]",
            "missing items" to "{}",
            "null items" to "{\"items\":null}",
            "object items" to "{\"items\":{}}",
            "empty items" to "{\"items\":[]}",
        )
        for ((label, body) in bodies) {
            resetActivity()
            val reply = fixture.request(
                path = "/download/batch",
                body = body,
                method = "POST",
            )
            assertEquals(label, 400, reply.status)
            val json = reply.json()
            assertFalse(label, json.getBoolean("success"))
            assertFalse("$label must not name a nonexistent item", json.has("failedIndex"))
            assertFalse("$label must not report item 0", json.getString("message").contains("item 0"))
            assertEquals(label, 0, json.getInt("sent"))
            assertEquals(label, 0, json.getInt("total"))
            assertTrue("$label launched work", fixture.launches.isEmpty())
            val dispatch = BridgeActivityState.snapshot.value.lastResult
                ?: throw AssertionError("$label: missing dispatch result")
            assertEquals(label, BridgeDispatchOutcome.INVALID_REQUEST, dispatch.outcome)
            assertEquals(label, 0, dispatch.sent)
            assertEquals(label, 0, dispatch.total)
        }
    }

    @Test
    fun everyInvalidBatchIndexIsRejectedBeforeAnyLaunch() {
        val random = Random(SEED + 1)
        for (size in intArrayOf(1, 2, 3, 5)) {
            for (invalidIndex in 0 until size) {
                resetActivity()
                val items = JSONArray()
                val nonce = random.nextInt(100_000)
                for (index in 0 until size) {
                    if (index == invalidIndex) {
                        items.put(invalidBatchItem(size, invalidIndex, index))
                    } else {
                        val scheme = if ((size + index) % 2 == 1) "https" else "http"
                        items.put(
                            JSONObject().put(
                                "url",
                                "$scheme://example.test/generated-$nonce-$index.zip",
                            ),
                        )
                    }
                }

                val reply = fixture.request(
                    "/download/batch",
                    token,
                    JSONObject().put("items", items).toString(),
                )
                val label = "size=$size invalidIndex=$invalidIndex"
                assertEquals(label, 400, reply.status)
                val json = reply.json()
                assertFalse(label, json.getBoolean("success"))
                assertEquals(label, 0, json.getInt("sent"))
                assertEquals(label, size, json.getInt("total"))
                assertEquals(label, invalidIndex + 1, json.getInt("failedIndex"))
                assertTrue("$label must not invoke launcher", fixture.launches.isEmpty())

                val result = BridgeActivityState.snapshot.value.lastResult
                    ?: throw AssertionError("$label: missing invalid batch result")
                assertEquals(label, BridgeDispatchOutcome.INVALID_REQUEST, result.outcome)
                assertEquals(label, 0, result.sent)
                assertEquals(label, size, result.total)
            }
        }
    }

    @Test
    fun everyGeneratedLaunchFailurePositionStopsDispatchAtThatItem() {
        val random = Random(SEED + 2)
        val size = 4
        val urls = List(size) { index ->
            val scheme = if (random.nextBoolean()) "https" else "http"
            "$scheme://example.test/failure-${random.nextInt(1_000_000)}-$index.zip"
        }
        for (failIndex in 1..size) {
            resetActivity()
            fixture.failAt = failIndex
            val items = JSONArray()
            urls.forEach { url -> items.put(JSONObject().put("url", url)) }

            val reply = fixture.request(
                "/download/batch",
                token,
                JSONObject().put("items", items).toString(),
            )
            val label = "failIndex=$failIndex"
            assertEquals(label, 400, reply.status)
            val json = reply.json()
            assertFalse(label, json.getBoolean("success"))
            assertEquals(label, failIndex - 1, json.getInt("sent"))
            assertEquals(label, failIndex, json.getInt("failedIndex"))
            assertEquals(label, size, json.getInt("total"))
            assertEquals(label, failIndex, fixture.launches.size)

            val launchedUrls = fixture.launches.mapIndexed { index, handoff ->
                val urlParam = protocolParams(handoff).toMap()["url"]
                assertNotNull("$label launch $index missing url parameter", urlParam)
                assertTrue("$label launch $index URL", decodeParam(urlParam!!) == urls[index])
                urls[index]
            }
            assertEquals(label, urls.take(failIndex), launchedUrls)

            val result = BridgeActivityState.snapshot.value.lastResult
                ?: throw AssertionError("$label: missing launch failure result")
            assertEquals(label, BridgeDispatchOutcome.LAUNCH_FAILED, result.outcome)
            assertEquals(label, failIndex - 1, result.sent)
            assertEquals(label, size, result.total)
        }
    }

    @Test
    fun wrongAndMissingTokensNeverLaunchAndPingRemainsPublic() {
        val random = Random(SEED + 3)
        val singleBody = JSONObject()
            .put("url", "https://example.test/auth-single.zip")
            .toString()
        val batchBody = JSONObject()
            .put(
                "items",
                JSONArray().put(JSONObject().put("url", "https://example.test/auth-batch.zip")),
            )
            .toString()

        val wrongTokens = LinkedHashSet<String>()
        repeat(8) {
            val length = 1 + random.nextInt(32)
            val pool = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_"
            val candidate = String(CharArray(length) { pool[random.nextInt(pool.length)] })
            if (candidate != token) wrongTokens.add(candidate)
        }
        wrongTokens.add(token + "-extra")
        wrongTokens.add(token.dropLast(1))
        wrongTokens.add(token.uppercase())
        wrongTokens.add(token.reversed())
        wrongTokens.remove(token)
        assertTrue("expected generated wrong tokens", wrongTokens.size >= 8)

        val initialPing = fixture.request("/ping", tokenValue = null)
        assertEquals(200, initialPing.status)
        val initialJson = initialPing.json()
        assertTrue(initialJson.getBoolean("success"))
        assertEquals("pong", initialJson.getString("message"))
        assertTrue(fixture.launches.isEmpty())

        wrongTokens.forEachIndexed { index, wrong ->
            resetActivity()
            val label = "wrong token #$index"

            val singleReply = fixture.request("/download", wrong, singleBody)
            assertUnauthorized(singleReply, "$label on /download")
            val singleResult = BridgeActivityState.snapshot.value.lastResult
                ?: throw AssertionError("$label: missing single auth result")
            assertEquals(BridgeDispatchOutcome.AUTH_FAILED, singleResult.outcome)
            assertEquals(0, singleResult.sent)

            val batchReply = fixture.request("/download/batch", wrong, batchBody)
            assertUnauthorized(batchReply, "$label on /download/batch")
            val batchResult = BridgeActivityState.snapshot.value.lastResult
                ?: throw AssertionError("$label: missing batch auth result")
            assertEquals(BridgeDispatchOutcome.AUTH_FAILED, batchResult.outcome)
            assertEquals(0, batchResult.sent)

            val infoReply = fixture.request("/api/v1/info", wrong)
            assertUnauthorized(infoReply, "$label on /api/v1/info")
        }

        resetActivity()
        val missingSingle = fixture.request("/download", tokenValue = null, body = singleBody)
        assertUnauthorized(missingSingle, "missing token on /download")
        val missingBatch = fixture.request("/download/batch", tokenValue = null, body = batchBody)
        assertUnauthorized(missingBatch, "missing token on /download/batch")
        val missingResult = BridgeActivityState.snapshot.value.lastResult
            ?: throw AssertionError("missing token on /download/batch: missing result")
        assertEquals(BridgeDispatchOutcome.AUTH_FAILED, missingResult.outcome)
        assertEquals(0, missingResult.sent)
        val missingInfo = fixture.request("/api/v1/info", tokenValue = null)
        assertUnauthorized(missingInfo, "missing token on /api/v1/info")

        val publicPing = fixture.request("/ping", wrongTokens.first())
        assertEquals(200, publicPing.status)
        val publicJson = publicPing.json()
        assertTrue(publicJson.getBoolean("success"))
        assertEquals("pong", publicJson.getString("message"))
        assertTrue(fixture.launches.isEmpty())
    }

    @Test
    fun generatedUrlComponentsStayOneEncodedProtocolParameter() {
        val random = Random(SEED + 4)
        val features = listOf(
            "下载/文件.zip?name=测试&x=1",
            "a%20b/c%20d.zip?q=a+b&expr=x=y",
            "path+plus/file+name.zip?q=a%2Bb&p=100%25",
            "search?q=1+2&filter=a%26b%3Dc&percent=%25",
            "目录%20空间/文件+名.zip?q=a+b&k=v%26x%3Dy&p=50%25&name=下载",
            "mixed/café+%E4%B8%8B%E8%BD%BD?x=a=b&y=1+2&z=%25%26%3D",
        )
        repeat(12) { caseIndex ->
            resetActivity()
            val nonce = random.nextInt(100_000)
            val scheme = if (random.nextBoolean()) "https" else "http"
            val feature = features[caseIndex % features.size]
            val url = "$scheme://example.test/v$nonce/$feature"
            val filename = "报告 $nonce+&=% 下载.zip"
            val cookies = "session=a+b&theme=dark%20$nonce"
            val referrer = "https://ref.example.test/$nonce/路径?q=a+b&x=1=2%25"
            val headers = JSONObject()
                .put("User-Agent", "BridgeProperty/$nonce (下载; + & = %)")
                .put("X-Sample", "a b&c=d+e%25")
            val item = JSONObject()
                .put("url", url)
                .put("filename", filename)
                .put("cookies", cookies)
                .put("referrer", referrer)
                .put("headers", headers)

            val reply = fixture.request("/download", token, item.toString())
            val label = "case=$caseIndex url=$url"
            assertEquals(label, 200, reply.status)
            val json = reply.json()
            assertTrue(label, json.getBoolean("success"))
            assertEquals(label, 1, fixture.launches.size)

            val params = protocolParams(fixture.launches.single())
            assertEquals(
                label,
                listOf("url", "filename", "cookies", "referrer", "headers"),
                params.map { it.first },
            )
            val values = params.toMap()

            val encodedUrl = values.getValue("url")
            assertTrue("$label encoded url", encodedUrl == encodeParam(url))
            assertTrue("$label url round-trip", decodeParam(encodedUrl) == url)
            assertFalse("$label encoded url leaked '?'", '?' in encodedUrl)
            assertFalse("$label encoded url leaked '&'", '&' in encodedUrl)
            assertFalse("$label encoded url leaked '='", '=' in encodedUrl)

            assertTrue("$label filename encoding", values.getValue("filename") == encodeParam(filename))
            assertTrue("$label filename round-trip", decodeParam(values.getValue("filename")) == filename)
            assertTrue("$label cookies encoding", values.getValue("cookies") == encodeParam(cookies))
            assertTrue("$label cookies round-trip", decodeParam(values.getValue("cookies")) == cookies)
            assertTrue("$label referrer encoding", values.getValue("referrer") == encodeParam(referrer))
            assertTrue("$label referrer round-trip", decodeParam(values.getValue("referrer")) == referrer)

            val decodedHeaders = JSONObject(decodeParam(values.getValue("headers")))
            assertEquals("$label header count", headers.length(), decodedHeaders.length())
            assertTrue(
                "$label header round-trip",
                decodedHeaders.getString("User-Agent") == headers.getString("User-Agent") &&
                    decodedHeaders.getString("X-Sample") == headers.getString("X-Sample"),
            )

            val result = BridgeActivityState.snapshot.value.lastResult
                ?: throw AssertionError("$label: missing dispatch result")
            assertEquals(label, BridgeDispatchOutcome.SENT, result.outcome)
            assertEquals(label, 1, result.sent)
            assertEquals(label, 1, result.total)
        }
    }

    @Test
    fun nullableOptionalFieldsBehaveLikeOmittedFields() {
        val fields = listOf("filename", "cookies", "referrer", "audioUrl", "headers")
        for (mask in 0 until (1 shl fields.size)) {
            fixture.reset()
            val item = JSONObject().put("url", "https://example.test/null-optionals")
            fields.forEachIndexed { index, field ->
                if (mask and (1 shl index) != 0) item.put(field, JSONObject.NULL)
            }
            for (path in listOf("/download", "/download/batch")) {
                val body = if (path == "/download") item else JSONObject().put("items", JSONArray().put(item))
                assertEquals("$path mask=$mask", 200, fixture.request(path, token, body.toString()).status)
                assertEquals(listOf("url"), protocolParams(fixture.launches.last()).map { it.first })
            }
            assertEquals(2, fixture.launches.size)
        }
    }

    @Test
    fun supportedSchemesRoundTripButSeparateAudioNeverLaunches() {
        val urls = listOf("http://a.test", "HtTpS://b.test", "ftp://c.test/a", "magnet:?xt=urn:btih:ABC", "ed2k://example.test/file")
        for (url in urls) {
            fixture.reset()
            val item = JSONObject().put("url", "  $url ").put("audioUrl", "")
            assertEquals(url, 200, fixture.request("/download", token, item.toString()).status)
            assertEquals(url, decodeParam(protocolParams(fixture.launches.single()).single().second))
            for (field in listOf("audioUrl", "url")) {
                val invalid = JSONObject(item.toString()).put(field, if (field == "url") JSONObject.NULL else "https://a.test/audio")
                val response = fixture.request("/download", token, invalid.toString())
                assertEquals(400, response.status)
                assertEquals(BridgeDispatchOutcome.INVALID_REQUEST, BridgeActivityState.snapshot.value.lastResult?.outcome)
                assertEquals(1, fixture.launches.size)
            }
        }
    }

    @Test
    fun generatedBatchesKeepTheDocumentedLaunchSpacing() {
        for (size in 2..4) {
            fixture.reset()
            val items = JSONArray()
            repeat(size) { index ->
                items.put(JSONObject().put("url", "https://example.test/spacing-$size-$index"))
            }
            val reply = fixture.request(
                "/download/batch",
                token,
                JSONObject().put("items", items).toString(),
            )
            val label = "batch size=$size"
            assertEquals(label, 200, reply.status)
            assertEquals(label, size, fixture.launchTimesNanos.size)
            fixture.launchTimesNanos.zipWithNext().forEachIndexed { index, (previous, current) ->
                val elapsedMs = (current - previous) / 1_000_000
                assertTrue(
                    "$label launch gap $index was ${elapsedMs}ms",
                    elapsedMs >= 250,
                )
            }
        }
    }

    @Test
    fun pingReportsConfiguredAppAndVersionAndResponsesCarryExactContentLength() {
        val ping = fixture.request("/ping", tokenValue = null)
        assertEquals(200, ping.status)
        assertExactContentLength("/ping", ping)
        val pingJson = ping.json()
        assertTrue(pingJson.getBoolean("success"))
        assertEquals("pong", pingJson.getString("message"))
        assertEquals("FluxDown Android Bridge", pingJson.getString("app"))
        assertEquals(BuildConfig.VERSION_NAME, pingJson.getString("version"))
        assertTrue("configured version must be exposed", BuildConfig.VERSION_NAME.isNotBlank())

        val ready = fixture.request("/api/v1/info", token)
        assertEquals(200, ready.status)
        assertExactContentLength("/api/v1/info ready", ready)
        assertTrue(ready.json().getBoolean("success"))
        assertEquals("ready", ready.json().getString("message"))

        val unauthorized = fixture.request("/api/v1/info", "wrong-$token")
        assertEquals(401, unauthorized.status)
        assertExactContentLength("/api/v1/info unauthorized", unauthorized)
        val unauthorizedJson = unauthorized.json()
        assertFalse(unauthorizedJson.getBoolean("success"))
        assertEquals("remote_auth_failed", unauthorizedJson.getString("message"))

        val invalid = fixture.request("/download", token, body = "{")
        assertEquals(400, invalid.status)
        assertExactContentLength("/download invalid body", invalid)
        assertFalse(invalid.json().getBoolean("success"))
    }

    @Test
    fun preflightAndExtensionCorsStayOutOfActivityHistory() {
        val extensionOrigin = "chrome-extension://abcdefghijklmnop"
        val seededPing = fixture.request("/ping", tokenValue = null)
        assertEquals(200, seededPing.status)
        val historyBefore = BridgeActivityState.snapshot.value
        assertEquals(1L, historyBefore.requestCount)
        for (path in listOf("/download", "/download/batch", "/api/v1/info", "/ping", "/unknown")) {
            val reply = fixture.request(
                path,
                tokenValue = null,
                method = "OPTIONS",
                origin = extensionOrigin,
                headers = mapOf(
                    "Access-Control-Request-Method" to "POST",
                    "Access-Control-Request-Headers" to "content-type,x-fluxdown-token,x-fluxdown-client",
                ),
            )
            assertEquals("OPTIONS $path status", 204, reply.status)
            assertTrue("OPTIONS $path body", reply.bodyBytes.isEmpty())
            assertNull("OPTIONS $path must not send Content-Length", reply.headers["content-length"])
            assertEquals("OPTIONS $path origin", extensionOrigin, reply.headers["access-control-allow-origin"])
            assertEquals("OPTIONS $path methods", "GET, POST, OPTIONS", reply.headers["access-control-allow-methods"])
            assertEquals(
                "OPTIONS $path headers",
                "Content-Type, X-FluxDown-Token, X-FluxDown-Client",
                reply.headers["access-control-allow-headers"],
            )
            assertEquals("OPTIONS $path vary", "Origin", reply.headers["vary"])
            assertEquals("OPTIONS $path cache", "no-store", reply.headers["cache-control"])
            assertTrue("OPTIONS $path must not launch", fixture.launches.isEmpty())
            assertEquals(
                "OPTIONS $path must leave activity history unchanged",
                historyBefore,
                BridgeActivityState.snapshot.value,
            )
        }

        val ping = fixture.request("/ping", tokenValue = null, origin = extensionOrigin)
        assertEquals(200, ping.status)
        assertEquals(extensionOrigin, ping.headers["access-control-allow-origin"])
        val wildcard = fixture.request("/ping", tokenValue = null)
        assertEquals("*", wildcard.headers["access-control-allow-origin"])
        val download = fixture.request(
            "/download",
            token,
            """{"url":"https://example.test/extension-cors.zip"}""",
            origin = extensionOrigin,
        )
        assertEquals(200, download.status)
        assertEquals(extensionOrigin, download.headers["access-control-allow-origin"])
        assertEquals("extension download must launch once", 1, fixture.launches.size)
        assertEquals(4L, BridgeActivityState.snapshot.value.requestCount)
    }

    private companion object {
        private const val SEED = 0x5EED1234L
    }
}
