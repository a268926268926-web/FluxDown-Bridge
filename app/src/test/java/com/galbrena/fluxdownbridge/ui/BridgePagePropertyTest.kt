package com.galbrena.fluxdownbridge.ui

import android.app.NotificationManager
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.galbrena.fluxdownbridge.BridgeRuntimeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class BridgePagePropertyTest {
    @Test
    fun everyPageBackTransitionFollowsFixedTree() {
        val expected = mapOf(
            BridgePage.HOME to ("FluxDown Bridge" to null),
            BridgePage.SETTINGS to ("设置" to BridgePage.HOME),
            BridgePage.CHECK to ("连接自检" to BridgePage.HOME),
            BridgePage.HISTORY to ("活动记录" to BridgePage.HOME),
            BridgePage.NOTIFICATIONS to ("服务通知" to BridgePage.SETTINGS),
            BridgePage.HELP to ("使用帮助" to BridgePage.SETTINGS),
        )
        assertEquals("fixed page set", expected.keys, BridgePage.values().toSet())
        for ((page, value) in expected) {
            val (title, parent) = value
            assertEquals("title of $page", title, page.title)
            assertEquals("parent of $page", parent, page.parent)
            assertEquals("back from $page", parent ?: BridgePage.HOME, page.backTarget)
        }
        val chains = listOf(
            listOf(BridgePage.NOTIFICATIONS, BridgePage.SETTINGS, BridgePage.HOME),
            listOf(BridgePage.HELP, BridgePage.SETTINGS, BridgePage.HOME),
            listOf(BridgePage.CHECK, BridgePage.HOME),
            listOf(BridgePage.HISTORY, BridgePage.HOME),
            listOf(BridgePage.SETTINGS, BridgePage.HOME),
        )
        for (chain in chains) {
            var current = chain.first()
            for (expectedStep in chain.drop(1)) {
                current = current.backTarget
                assertEquals("back chain from ${chain.first()}", expectedStep, current)
            }
            assertEquals("back chain from ${chain.first()} stays at HOME", BridgePage.HOME, current.backTarget)
        }
    }

    @Test
    fun navigationRestoresEveryRegisteredRouteAndFallsBackToHome() {
        for (page in BridgePage.values()) {
            assertEquals("saved route ${page.name}", page, bridgePageForRoute(page.name))
        }
        assertEquals(BridgePage.HOME, bridgePageForRoute(null))
        assertEquals(BridgePage.HOME, bridgePageForRoute("missing-destination"))
    }

    @Test
    fun serviceActiveAndSelfCheckGateMatchRuntimeState() {
        val failed = BridgeRuntimeState.Failed("端口已被占用")
        val states = listOf(
            BridgeRuntimeState.Running to true,
            BridgeRuntimeState.Starting to true,
            BridgeRuntimeState.Stopped to false,
            failed to false,
        )
        for ((state, active) in states) {
            assertEquals("active for $state", active, state.active)
            assertEquals("self-check gate for $state", state == BridgeRuntimeState.Running, state.allowsLocalSelfCheck)
        }
    }

    @Test
    fun bridgeContentPaddingKeepsHorizontalInsetsForBothLayoutDirections() {
        val steps = listOf(0, 1, 3, 8, 16, 48)
        for (start in steps) {
            for (top in steps) {
                for (end in steps) {
                    for (bottom in steps) {
                        val insets = PaddingValues(
                            start = start.dp,
                            top = top.dp,
                            end = end.dp,
                            bottom = bottom.dp,
                        )
                        val padded = bridgeContentPadding(insets)
                        val context = "start=$start top=$top end=$end bottom=$bottom"
                        assertEquals("$context top", (top + 12).dp, padded.calculateTopPadding())
                        assertEquals("$context bottom", (bottom + 24).dp, padded.calculateBottomPadding())
                        assertEquals(
                            "$context LTR left",
                            start.dp,
                            padded.calculateLeftPadding(LayoutDirection.Ltr),
                        )
                        assertEquals(
                            "$context LTR right",
                            end.dp,
                            padded.calculateRightPadding(LayoutDirection.Ltr),
                        )
                        assertEquals(
                            "$context RTL left",
                            end.dp,
                            padded.calculateLeftPadding(LayoutDirection.Rtl),
                        )
                        assertEquals(
                            "$context RTL right",
                            start.dp,
                            padded.calculateRightPadding(LayoutDirection.Rtl),
                        )
                    }
                }
            }
        }
    }

    @Test
    fun bridgeContentPaddingDelegatesWithoutSnapshottingInsets() {
        var current = PaddingValues(start = 4.dp, top = 8.dp, end = 12.dp, bottom = 16.dp)
        val liveInsets = object : PaddingValues {
            override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp =
                current.calculateLeftPadding(layoutDirection)

            override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp =
                current.calculateRightPadding(layoutDirection)

            override fun calculateTopPadding(): Dp = current.calculateTopPadding()

            override fun calculateBottomPadding(): Dp = current.calculateBottomPadding()
        }
        val padded = bridgeContentPadding(liveInsets)
        assertHorizontalInsets(padded, start = 4, end = 12)
        assertEquals("initial top", 20.dp, padded.calculateTopPadding())
        assertEquals("initial bottom", 40.dp, padded.calculateBottomPadding())

        current = PaddingValues(start = 20.dp, top = 24.dp, end = 28.dp, bottom = 32.dp)
        assertHorizontalInsets(padded, start = 20, end = 28)
        assertEquals("updated top", 36.dp, padded.calculateTopPadding())
        assertEquals("updated bottom", 56.dp, padded.calculateBottomPadding())
    }

    @Test
    fun activityTimeTracksDefaultTimeZoneAndLocaleChanges() {
        val originalZone = TimeZone.getDefault()
        val originalLocale = Locale.getDefault()
        try {
            val zoneIds = listOf(
                "UTC",
                "Asia/Shanghai",
                "America/New_York",
                "Asia/Kathmandu",
                "Pacific/Chatham",
            )
            val locales = listOf(
                Locale.US,
                Locale.CHINA,
                Locale.forLanguageTag("ar-EG-u-nu-arab"),
                Locale.forLanguageTag("hi-IN-u-nu-deva"),
                Locale.forLanguageTag("th-TH-u-nu-thai"),
            )
            val baseTimes = longArrayOf(
                -2_208_988_800_000L,
                -1L,
                0L,
                1L,
                1_700_000_000_000L,
                1_735_689_599_000L,
            )
            for ((zoneIndex, zoneId) in zoneIds.withIndex()) {
                val zone = TimeZone.getTimeZone(zoneId)
                for ((localeIndex, locale) in locales.withIndex()) {
                    TimeZone.setDefault(zone)
                    Locale.setDefault(locale)
                    for ((timeIndex, base) in baseTimes.withIndex()) {
                        val time = base + (zoneIndex * 31 + localeIndex * 17 + timeIndex * 7) * 60_000L
                        val expected = SimpleDateFormat("HH:mm:ss", locale)
                            .apply { timeZone = zone }
                            .format(Date(time))
                        assertEquals(
                            "activityTime($time) for $zoneId / $locale",
                            expected,
                            activityTime(time),
                        )
                    }
                }
            }
        } finally {
            Locale.setDefault(originalLocale)
            TimeZone.setDefault(originalZone)
        }
    }

    @Test
    fun notificationHiddenCoversDisabledAppAndDisabledChannel() {
        val importances = listOf(
            null,
            NotificationManager.IMPORTANCE_NONE,
            NotificationManager.IMPORTANCE_MIN,
            NotificationManager.IMPORTANCE_LOW,
            NotificationManager.IMPORTANCE_DEFAULT,
            NotificationManager.IMPORTANCE_HIGH,
            NotificationManager.IMPORTANCE_MAX,
        )
        for (appEnabled in listOf(false, true)) {
            for (channelImportance in importances) {
                val state = NotificationUiState(appEnabled, channelImportance)
                assertEquals(
                    "hidden state for $state",
                    !appEnabled || channelImportance == NotificationManager.IMPORTANCE_NONE,
                    state.hidden,
                )
            }
        }
    }

    @Test
    fun historyCardsRetainOrderedEventsForEverySupportedHistorySize() {
        for (eventCount in 0..50) {
            val cardCount = historyCardCount(eventCount)
            val ranges = (0 until cardCount).map { historyCardRange(eventCount, it) }
            val label = "eventCount=$eventCount"

            assertEquals(label, (eventCount + HISTORY_EVENTS_PER_CARD - 1) / HISTORY_EVENTS_PER_CARD, cardCount)
            assertEquals(label, (0 until eventCount).toList(), ranges.flatMap { it.toList() })
            assertTrue(label, ranges.all { it.count() in 1..HISTORY_EVENTS_PER_CARD })
        }
    }

    private fun assertHorizontalInsets(padded: PaddingValues, start: Int, end: Int) {
        assertEquals("LTR left", start.dp, padded.calculateLeftPadding(LayoutDirection.Ltr))
        assertEquals("LTR right", end.dp, padded.calculateRightPadding(LayoutDirection.Ltr))
        assertEquals("RTL left", end.dp, padded.calculateLeftPadding(LayoutDirection.Rtl))
        assertEquals("RTL right", start.dp, padded.calculateRightPadding(LayoutDirection.Rtl))
    }

    @Test
    fun notificationRoutingChoosesChannelOnlyWhenEnabledAndCreated() {
        val importances = listOf(
            null,
            NotificationManager.IMPORTANCE_NONE,
            NotificationManager.IMPORTANCE_MIN,
            NotificationManager.IMPORTANCE_LOW,
            NotificationManager.IMPORTANCE_DEFAULT,
            NotificationManager.IMPORTANCE_HIGH,
        )
        for (appEnabled in listOf(false, true)) {
            for (channelImportance in importances) {
                val state = NotificationUiState(appEnabled, channelImportance)
                assertEquals(
                    "channel routing for $state",
                    appEnabled && channelImportance != null,
                    state.opensChannelSettings,
                )
            }
        }
    }
}
