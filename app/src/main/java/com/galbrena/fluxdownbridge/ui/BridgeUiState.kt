package com.galbrena.fluxdownbridge.ui

import android.app.NotificationManager
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.galbrena.fluxdownbridge.BridgeActivitySnapshot
import com.galbrena.fluxdownbridge.BridgeDispatchOutcome
import com.galbrena.fluxdownbridge.BridgeDispatchResult
import com.galbrena.fluxdownbridge.BridgeRuntimeState
import com.galbrena.fluxdownbridge.BridgeServer
import com.galbrena.fluxdownbridge.RequestKind
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal const val BRIDGE_ADDRESS = "http://127.0.0.1:${BridgeServer.PORT}"

internal enum class BridgePage(val title: String) {
    HOME("FluxDown Bridge"),
    SETTINGS("设置"),
    CHECK("连接自检"),
    NOTIFICATIONS("服务通知"),
    HELP("使用帮助"),
    HISTORY("活动记录");

    val parent: BridgePage?
        get() = when (this) {
            HOME -> null
            SETTINGS, CHECK, HISTORY -> HOME
            NOTIFICATIONS, HELP -> SETTINGS
        }
}

internal val BridgePage.backTarget: BridgePage
    get() = parent ?: BridgePage.HOME

internal val BridgeRuntimeState.allowsLocalSelfCheck: Boolean
    get() = this == BridgeRuntimeState.Running

internal fun bridgeContentPadding(insets: PaddingValues): PaddingValues =
    object : PaddingValues {
        override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp =
            insets.calculateLeftPadding(layoutDirection)

        override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp =
            insets.calculateRightPadding(layoutDirection)

        override fun calculateTopPadding(): Dp = insets.calculateTopPadding() + 12.dp

        override fun calculateBottomPadding(): Dp = insets.calculateBottomPadding() + 24.dp
    }

internal val NotificationUiState.opensChannelSettings: Boolean
    get() = appEnabled && channelCreated

internal fun bridgePageForRoute(route: String?): BridgePage =
    BridgePage.values().firstOrNull { it.name == route } ?: BridgePage.HOME

internal enum class RootCheckState { IDLE, CHECKING, READY, FAILED }

internal data class LocalSelfCheckState(
    val running: Boolean = false,
    val message: String = "尚未检查",
    val passed: Boolean? = null,
)

internal data class NotificationUiState(
    val appEnabled: Boolean,
    val channelImportance: Int?,
) {
    val channelCreated: Boolean get() = channelImportance != null
    val hidden: Boolean
        get() = !appEnabled || channelImportance == NotificationManager.IMPORTANCE_NONE
}

internal data class BridgeUiState(
    val service: BridgeRuntimeState,
    val activity: BridgeActivitySnapshot,
    val root: RootCheckState,
    val target: String?,
    val restore: Boolean,
    val notification: NotificationUiState,
    val quietNotifications: Boolean,
)

private object ActivityTimeFormat {
    private var formatter: SimpleDateFormat? = null
    private var locale: Locale? = null
    private var zone: TimeZone? = null

    @Synchronized
    fun format(time: Long): String {
        val currentLocale = Locale.getDefault()
        val currentZone = TimeZone.getDefault()
        val current = formatter?.takeIf { locale == currentLocale && zone == currentZone }
            ?: SimpleDateFormat("HH:mm:ss", currentLocale).apply { timeZone = currentZone }
                .also {
                    formatter = it
                    locale = currentLocale
                    zone = currentZone
                }
        return current.format(Date(time))
    }
}

internal fun activityTime(time: Long): String = ActivityTimeFormat.format(time)

internal fun dispatchLabel(result: BridgeDispatchResult): String = when (result.outcome) {
    BridgeDispatchOutcome.SENT -> "已发送 ${result.sent} 项"
    BridgeDispatchOutcome.AUTH_FAILED -> "令牌不匹配"
    BridgeDispatchOutcome.INVALID_REQUEST -> "请求无效，未完成交接"
    BridgeDispatchOutcome.LAUNCH_FAILED -> if (result.sent > 0) {
        "已交接 ${result.sent}/${result.total} 项，交接中断"
    } else {
        "交接失败，请检查 Root 和 FluxDown"
    }
}

internal val RequestKind?.label: String
    get() = when (this) {
        null -> "暂无浏览器请求"
        RequestKind.PING -> "收到连通性检查"
        RequestKind.READY -> "连接验证通过"
        RequestKind.AUTH_FAILED -> "访问令牌不匹配"
        RequestKind.DOWNLOAD -> "收到下载请求"
        RequestKind.UNKNOWN -> "未识别的请求"
    }
