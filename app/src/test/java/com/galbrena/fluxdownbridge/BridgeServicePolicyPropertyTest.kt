package com.galbrena.fluxdownbridge

import android.app.Service
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeServicePolicyPropertyTest {
    private val failures = listOf(
        BridgeRuntimeState.Failed("端口已被占用"),
        BridgeServicePolicy.startFailureState(),
        BridgeServicePolicy.foregroundFailureState(),
    )

    @Test
    fun startRequestPreservesOnlyRunningAndIsIdempotent() {
        val initialStates = listOf(
            BridgeRuntimeState.Stopped,
            BridgeRuntimeState.Starting,
            BridgeRuntimeState.Running,
            BridgeRuntimeState.Failed("无法启动前台服务"),
        )
        val expected = mapOf(
            BridgeRuntimeState.Stopped to BridgeRuntimeState.Starting,
            BridgeRuntimeState.Starting to BridgeRuntimeState.Starting,
            BridgeRuntimeState.Running to BridgeRuntimeState.Running,
            BridgeRuntimeState.Failed("无法启动前台服务") to BridgeRuntimeState.Starting,
        )
        for (initial in initialStates) {
            val once = BridgeServicePolicy.stateAfterStartRequest(initial)
            assertEquals("state after start requested from $initial", expected[initial], once)
            assertEquals(
                "repeated start request from $initial",
                once,
                BridgeServicePolicy.stateAfterStartRequest(once),
            )
        }
    }

    @Test
    fun startAndForegroundFailuresStayFailedUntilServiceIsDisabled() {
        for (failure in failures) {
            assertTrue("failure state must be Failed: $failure", failure is BridgeRuntimeState.Failed)
            assertFalse("failure state must not be active: $failure", failure.active)
            assertEquals(
                "start request after failure must show Starting: $failure",
                BridgeRuntimeState.Starting,
                BridgeServicePolicy.stateAfterStartRequest(failure),
            )
            for (enabled in listOf(false, true)) {
                var enabledReads = 0
                val destroyed = BridgeServicePolicy.stateAfterDestroy(failure) {
                    enabledReads++
                    enabled
                }
                assertEquals("enabled reads while destroying $failure", 1, enabledReads)
                assertEquals(
                    "destroyed state for $failure enabled=$enabled",
                    if (enabled) failure else BridgeRuntimeState.Stopped,
                    destroyed,
                )
            }
        }
    }

    @Test
    fun destroyOnlyReadsEnabledPreferenceForFailedState() {
        val nonFailed = listOf(
            BridgeRuntimeState.Stopped,
            BridgeRuntimeState.Starting,
            BridgeRuntimeState.Running,
        )
        for (state in nonFailed) {
            var enabledReads = 0
            val destroyed = BridgeServicePolicy.stateAfterDestroy(state) {
                enabledReads++
                true
            }
            assertEquals("destroyed state for $state", BridgeRuntimeState.Stopped, destroyed)
            assertEquals("enabled preference reads for $state", 0, enabledReads)
        }
    }

    @Test
    fun refreshNotificationRunsOnlyWhileStateIsRunning() {
        val states = listOf(
            BridgeRuntimeState.Stopped,
            BridgeRuntimeState.Starting,
            BridgeRuntimeState.Running,
            BridgeRuntimeState.Failed("端口已被占用"),
        )
        for (state in states) {
            assertEquals(
                "refresh notification allowed for $state",
                state == BridgeRuntimeState.Running,
                BridgeServicePolicy.canRefreshNotification(state),
            )
        }
    }

    @Test
    fun refreshServerReadsEnabledOnlyWhenServerExists() {
        var enabledReads = 0
        val missingServer = BridgeServicePolicy.shouldRefreshServer(false) {
            enabledReads++
            true
        }
        assertFalse("refresh without a server must be rejected", missingServer)
        assertEquals("enabled preference must not be read without a server", 0, enabledReads)

        for (enabled in listOf(false, true)) {
            enabledReads = 0
            val allowed = BridgeServicePolicy.shouldRefreshServer(true) {
                enabledReads++
                enabled
            }
            assertEquals("refresh with server enabled=$enabled", enabled, allowed)
            assertEquals("enabled preference read once when server exists", 1, enabledReads)
        }
    }

    @Test
    fun startCommandStopsWhenDisabledOrForegroundFailedWithoutStickyRestart() {
        data class Case(
            val label: String,
            val enabled: Boolean,
            val foregroundFailed: Boolean,
            val expectedStop: Boolean,
        )
        val cases = listOf(
            Case("enabled healthy", true, false, false),
            Case("disabled healthy", false, false, true),
            Case("enabled foreground failed", true, true, true),
            Case("disabled foreground failed", false, true, true),
        )
        for ((label, enabled, foregroundFailed, expectedStop) in cases) {
            assertEquals(
                label,
                expectedStop,
                BridgeServicePolicy.shouldStopStartCommand(enabled, foregroundFailed),
            )
        }
    }

    @Test
    fun stickyRestartOnlyAfterForegroundSuccessAndNullIntentStartsService() {
        val actions = listOf(null, BridgeService.ACTION_START, BridgeService.ACTION_STOP, BridgeService.ACTION_REFRESH)
        val expectedActions = listOf(
            BridgeService.ACTION_START,
            BridgeService.ACTION_START,
            BridgeService.ACTION_STOP,
            BridgeService.ACTION_REFRESH,
        )
        actions.zip(expectedActions).forEach { (raw, expected) ->
            assertEquals("command action for $raw", expected, BridgeServicePolicy.commandAction(raw))
        }
        assertEquals(
            "successful foreground refresh keeps service sticky",
            Service.START_STICKY,
            BridgeServicePolicy.startCommandResult(true),
        )
        assertEquals(
            "failed foreground refresh must not request sticky restart",
            Service.START_NOT_STICKY,
            BridgeServicePolicy.startCommandResult(false),
        )
    }

    @Test
    fun bootRestoreRequiresBootActionEnabledAndOptInWithShortCircuitReads() {
        val actions = listOf(
            null,
            Intent.ACTION_BOOT_COMPLETED,
            "android.intent.action.MY_PACKAGE_REPLACED",
            BridgeService.ACTION_START,
        )
        for (action in actions) {
            val bootAction = action == Intent.ACTION_BOOT_COMPLETED
            for (enabled in listOf(false, true)) {
                for (restoreOnBoot in listOf(false, true)) {
                    var enabledReads = 0
                    var restoreReads = 0
                    val restored = shouldRestoreOnBoot(
                        action,
                        {
                            enabledReads++
                            enabled
                        },
                        {
                            restoreReads++
                            restoreOnBoot
                        },
                    )
                    val label = "action=$action enabled=$enabled restoreOnBoot=$restoreOnBoot"
                    assertEquals(label, bootAction && enabled && restoreOnBoot, restored)
                    assertEquals("enabled reads for $label", if (bootAction) 1 else 0, enabledReads)
                    assertEquals(
                        "restore-on-boot reads for $label",
                        if (bootAction && enabled) 1 else 0,
                        restoreReads,
                    )
                }
            }
        }
    }
}
