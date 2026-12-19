package com.galbrena.fluxdownbridge

import android.app.Service

internal sealed interface BridgeRuntimeState {
    data object Stopped : BridgeRuntimeState
    data object Starting : BridgeRuntimeState
    data object Running : BridgeRuntimeState
    data class Failed(val message: String) : BridgeRuntimeState

    val active: Boolean
        get() = this == Starting || this == Running
}

internal object BridgeServicePolicy {
    private const val START_FAILURE_MESSAGE = "无法启动服务，请重新打开应用后重试。"
    private const val FOREGROUND_FAILURE_MESSAGE = "无法启动前台服务，请检查系统设置后重试。"

    fun stateAfterStartRequest(current: BridgeRuntimeState): BridgeRuntimeState =
        if (current == BridgeRuntimeState.Running) current else BridgeRuntimeState.Starting

    fun startFailureState(): BridgeRuntimeState =
        BridgeRuntimeState.Failed(START_FAILURE_MESSAGE)

    fun foregroundFailureState(): BridgeRuntimeState =
        BridgeRuntimeState.Failed(FOREGROUND_FAILURE_MESSAGE)

    fun canRefreshNotification(current: BridgeRuntimeState): Boolean =
        current == BridgeRuntimeState.Running

    fun shouldStopStartCommand(enabled: Boolean, foregroundFailed: Boolean): Boolean =
        !enabled || foregroundFailed

    fun shouldRefreshServer(serverPresent: Boolean, readEnabled: () -> Boolean): Boolean =
        serverPresent && readEnabled()

    fun commandAction(action: String?): String =
        action ?: BridgeService.ACTION_START

    fun startCommandResult(keepSticky: Boolean): Int =
        if (keepSticky) Service.START_STICKY else Service.START_NOT_STICKY

    fun stateAfterDestroy(
        current: BridgeRuntimeState,
        readEnabled: () -> Boolean,
    ): BridgeRuntimeState =
        if (current is BridgeRuntimeState.Failed && readEnabled()) current else BridgeRuntimeState.Stopped
}
