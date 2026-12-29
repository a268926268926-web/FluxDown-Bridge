package com.galbrena.fluxdownbridge.ui

import android.app.NotificationManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.galbrena.fluxdownbridge.BridgeDispatchOutcome
import com.galbrena.fluxdownbridge.BridgeEvent
import com.galbrena.fluxdownbridge.BuildConfig

internal const val HISTORY_EVENTS_PER_CARD = 8

internal fun historyCardCount(eventCount: Int): Int =
    (eventCount + HISTORY_EVENTS_PER_CARD - 1) / HISTORY_EVENTS_PER_CARD

internal fun historyCardRange(eventCount: Int, cardIndex: Int): IntRange {
    val firstIndex = cardIndex * HISTORY_EVENTS_PER_CARD
    return firstIndex until minOf(firstIndex + HISTORY_EVENTS_PER_CARD, eventCount)
}

internal val RootCheckState.label: String
    get() = when (this) {
        RootCheckState.IDLE -> "尚未检查"
        RootCheckState.CHECKING -> "正在检查"
        RootCheckState.READY -> "已获授权"
        RootCheckState.FAILED -> "授权检查失败"
    }

internal val NotificationUiState.label: String
    get() = when {
        !channelCreated -> "通知渠道尚未创建"
        hidden -> "通知栏已隐藏"
        else -> "通知栏允许显示"
    }

private fun RootCheckState.summary(): String = label + " · " + when (this) {
    RootCheckState.IDLE -> "点击检查授权"
    RootCheckState.CHECKING -> "请在 Root 管理器中允许"
    RootCheckState.READY -> "点击重新检查"
    RootCheckState.FAILED -> "点击重试"
}

private fun LocalSelfCheckState.title(): String = when {
    running -> "本机自检 · 正在检查"
    passed == true -> "本机自检 · 通过"
    passed == false -> "本机自检 · 未通过"
    else -> "本机自检"
}

private fun NotificationUiState.detail(): String {
    if (!channelCreated) {
        return if (appEnabled) "通知渠道尚未创建，首次启动桥接时创建" else "应用通知已关闭，且通知渠道尚未创建"
    }
    val importance = when (channelImportance) {
        NotificationManager.IMPORTANCE_NONE -> "已关闭"
        NotificationManager.IMPORTANCE_MIN -> "最低"
        NotificationManager.IMPORTANCE_LOW -> "低"
        NotificationManager.IMPORTANCE_DEFAULT -> "默认"
        NotificationManager.IMPORTANCE_HIGH -> "高"
        NotificationManager.IMPORTANCE_MAX -> "最高"
        else -> "由系统管理"
    }
    return if (appEnabled) "当前渠道重要性：$importance" else "应用通知已关闭 · 渠道重要性：$importance"
}

private fun eventTitle(event: BridgeEvent): String =
    event.result?.let(::dispatchLabel) ?: event.request?.label ?: "未知事件"

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal fun LazyListScope.bridgeDetail(
    page: BridgePage,
    state: BridgeUiState,
    dynamic: Boolean,
    setDynamic: (Boolean) -> Unit,
    setRestore: (Boolean) -> Unit,
    setQuiet: (Boolean) -> Unit,
    open: (BridgePage) -> Unit,
    openNotifications: () -> Unit,
    openBattery: () -> Unit,
    openTarget: () -> Unit,
    testRoot: () -> Unit,
    selfCheck: LocalSelfCheckState,
    runSelfCheck: () -> Unit,
    reset: () -> Unit,
    clear: () -> Unit,
) {
    when (page) {
        BridgePage.SETTINGS -> {
            item(key = "s_title") { BridgeSectionHeader("服务") }
            item(key = "s_service") {
                BridgeSegmentedGroup {
                    BridgeSwitchRow(
                        index = 0,
                        count = 3,
                        title = "开机恢复",
                        summary = "仅恢复关机前已开启的桥接",
                        checked = state.restore,
                        onCheckedChange = setRestore,
                        leadingIcon = BridgeIcons.Boot,
                    )
                    BridgeListRow(
                        index = 1,
                        count = 3,
                        title = "服务通知",
                        summary = state.notification.label,
                        leadingIcon = if (state.notification.hidden) BridgeIcons.NotificationsOff else BridgeIcons.Notifications,
                        iconTint = if (state.notification.hidden) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                        iconContainer = if (state.notification.hidden) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer,
                        trailingContent = { ChevronIcon() },
                        onClick = { open(BridgePage.NOTIFICATIONS) },
                    )
                    BridgeListRow(
                        index = 2,
                        count = 3,
                        title = "电池与后台限制",
                        summary = "在系统应用信息中查看省电与后台限制",
                        leadingIcon = BridgeIcons.Battery,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                        trailingContent = { ChevronIcon() },
                        onClick = openBattery,
                    )
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                item(key = "s_appearance_title") { BridgeSectionHeader("外观") }
                item(key = "s_appearance") {
                    BridgeSegmentedGroup {
                        BridgeSwitchRow(
                            index = 0,
                            count = 1,
                            title = "动态取色",
                            summary = "使用系统壁纸配色",
                            checked = dynamic,
                            onCheckedChange = setDynamic,
                            leadingIcon = BridgeIcons.Palette,
                        )
                    }
                }
            }
            item(key = "s_other_title") { BridgeSectionHeader("其他") }
            item(key = "s_other") {
                BridgeSegmentedGroup {
                    BridgeListRow(
                        index = 0,
                        count = 1,
                        title = "使用帮助",
                        summary = "首次连接与常见问题 · v${BuildConfig.VERSION_NAME}",
                        leadingIcon = BridgeIcons.Help,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                        trailingContent = { ChevronIcon() },
                        onClick = { open(BridgePage.HELP) },
                    )
                }
            }
            item(key = "s_security_title") { BridgeSectionHeader("安全") }
            item(key = "s_reset") {
                BridgeSegmentedGroup {
                    BridgeListRow(
                        index = 0,
                        count = 1,
                        title = "重置令牌",
                        summary = "立即使旧令牌失效，需重新填入浏览器扩展",
                        leadingIcon = BridgeIcons.ResetToken,
                        iconTint = MaterialTheme.colorScheme.onErrorContainer,
                        iconContainer = MaterialTheme.colorScheme.errorContainer,
                        titleColor = MaterialTheme.colorScheme.error,
                        onClick = reset,
                    )
                }
            }
        }

        BridgePage.NOTIFICATIONS -> {
            item(key = "n_status_title") { BridgeSectionHeader("当前状态") }
            item(key = "n_status") {
                val count = if (state.notification.hidden) 2 else 1
                BridgeSegmentedGroup {
                    BridgeListRow(
                        index = 0,
                        count = count,
                        title = state.notification.label,
                        summary = state.notification.detail(),
                        leadingIcon = if (state.notification.hidden) BridgeIcons.NotificationsOff else BridgeIcons.Notifications,
                        iconTint = if (state.notification.hidden) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                        iconContainer = if (state.notification.hidden) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.primaryContainer,
                    )
                    if (state.notification.hidden) {
                        BridgeListRow(
                            index = 1,
                            count = count,
                            title = "隐藏通知后，Bridge 不会主动停止",
                            summary = "若使用 Freezer 或系统省电限制，请将其加入白名单并设为无限制，避免后台被冻结",
                            leadingIcon = BridgeIcons.Info,
                            iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                            iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                        )
                    }
                }
            }
            item(key = "n_style_title") { BridgeSectionHeader("通知样式") }
            item(key = "n_style") {
                BridgeSegmentedGroup {
                    BridgeSwitchRow(
                        index = 0,
                        count = 1,
                        title = "静默通知",
                        summary = "开启后使用最低重要性，关闭时使用标准通知；通知隐藏时仍会保存此选择",
                        checked = state.quietNotifications,
                        onCheckedChange = setQuiet,
                        leadingIcon = BridgeIcons.NotificationsQuiet,
                    )
                }
            }
            item(key = "n_settings_title") { BridgeSectionHeader("系统") }
            item(key = "n_settings") {
                BridgeSegmentedGroup {
                    BridgeListRow(
                        index = 0,
                        count = 1,
                        title = "打开系统通知设置",
                        summary = "管理应用通知权限和通知渠道",
                        leadingIcon = BridgeIcons.Tune,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                        trailingContent = { ChevronIcon() },
                        onClick = openNotifications,
                    )
                }
            }
        }

        BridgePage.CHECK -> {
            item(key = "c_fluxdown_title") { BridgeSectionHeader("FluxDown") }
            item(key = "c_fluxdown") {
                val installed = state.target != null
                BridgeSegmentedGroup {
                    BridgeListRow(
                        index = 0,
                        count = 2,
                        title = "FluxDown",
                        summary = state.target?.let { "检测到外部下载入口 · $it" } ?: "未检测到支持外部下载入口的应用",
                        leadingIcon = if (installed) BridgeIcons.CheckCircle else BridgeIcons.Error,
                        iconTint = if (installed) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                        iconContainer = if (installed) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
                    )
                    BridgeListRow(
                        index = 1,
                        count = 2,
                        title = "应用信息",
                        summary = "在系统设置中查看 FluxDown",
                        leadingIcon = BridgeIcons.Info,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                        trailingContent = { ChevronIcon() },
                        onClick = openTarget,
                    )
                }
            }
            item(key = "c_root_title") { BridgeSectionHeader("Root 授权") }
            item(key = "c_root") {
                val rootReady = state.root == RootCheckState.READY
                val rootFailed = state.root == RootCheckState.FAILED
                val rootChecking = state.root == RootCheckState.CHECKING
                BridgeSegmentedGroup {
                    BridgeListRow(
                        index = 0,
                        count = 1,
                        title = "Root 授权",
                        summary = state.root.summary(),
                        leadingIcon = if (rootChecking) null else BridgeIcons.Root,
                        iconTint = when {
                            rootReady -> MaterialTheme.colorScheme.onPrimaryContainer
                            rootFailed -> MaterialTheme.colorScheme.onErrorContainer
                            else -> MaterialTheme.colorScheme.onSecondaryContainer
                        },
                        iconContainer = when {
                            rootReady -> MaterialTheme.colorScheme.primaryContainer
                            rootFailed -> MaterialTheme.colorScheme.errorContainer
                            else -> MaterialTheme.colorScheme.secondaryContainer
                        },
                        trailingContent = {
                            if (rootChecking) LoadingIndicator(modifier = Modifier.size(28.dp))
                            else ChevronIcon()
                        },
                        enabled = !rootChecking && !selfCheck.running,
                        onClick = testRoot,
                    )
                }
            }
            item(key = "c_self_title") { BridgeSectionHeader("本机自检") }
            item(key = "c_self") {
                val hasCurrentFault = state.target == null || state.root == RootCheckState.FAILED
                val effectivePassed = when {
                    selfCheck.running -> null
                    hasCurrentFault -> false
                    else -> selfCheck.passed
                }
                val effectiveTitle = when {
                    selfCheck.running -> "本机自检 · 正在检查"
                    effectivePassed == false && selfCheck.passed == true -> "本机自检 · 需复查"
                    else -> selfCheck.title()
                }
                val effectiveMessage = when {
                    !selfCheck.running && selfCheck.passed == true && state.target == null ->
                        "当前未检测到 FluxDown 外部下载入口，请重新检查。"
                    !selfCheck.running && selfCheck.passed == true && state.root == RootCheckState.FAILED ->
                        "当前 Root 授权检查未通过，请重新检查。"
                    else -> selfCheck.message
                }
                val selfTone = when {
                    effectivePassed == true -> MaterialTheme.colorScheme.primaryContainer
                    effectivePassed == false -> MaterialTheme.colorScheme.errorContainer
                    else -> bridgeCardContainer()
                }
                val selfContent = when {
                    effectivePassed == true -> MaterialTheme.colorScheme.onPrimaryContainer
                    effectivePassed == false -> MaterialTheme.colorScheme.onErrorContainer
                    else -> MaterialTheme.colorScheme.onSurface
                }
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = selfTone,
                    contentColor = selfContent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (selfCheck.running) {
                                LoadingIndicator(color = selfContent, modifier = Modifier.size(28.dp))
                            } else {
                                Icon(
                                    imageVector = when (effectivePassed) {
                                        true -> BridgeIcons.CheckCircle
                                        false -> BridgeIcons.Error
                                        null -> BridgeIcons.SelfCheck
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                            Column {
                                Text(text = effectiveTitle, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = effectiveMessage,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = selfContent.copy(alpha = 0.84f),
                                )
                            }
                        }
                        Text(
                            text = "会请求 Root 并向保留测试入口 example.invalid 发起启动命令，不会创建实际下载。",
                            style = MaterialTheme.typography.bodySmall,
                            color = selfContent.copy(alpha = 0.72f),
                        )
                        Button(
                            onClick = runSelfCheck,
                            enabled = !selfCheck.running && state.root != RootCheckState.CHECKING,
                            shapes = ButtonDefaults.shapes(),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (selfCheck.running) "正在检查…" else "运行自检")
                        }
                    }
                }
            }
        }

        BridgePage.HELP -> {
            item(key = "h_connect_title") { BridgeSectionHeader("连接浏览器扩展") }
            item(key = "h_connect") {
                BridgeSegmentedGroup {
                    BridgeListRow(
                        index = 0,
                        count = 3,
                        title = "1. 配置远程服务器",
                        summary = "在 FluxDown 扩展中打开“远程服务器”，填入 Bridge 显示的地址和访问令牌。",
                        leadingIcon = BridgeIcons.Link,
                    )
                    BridgeListRow(
                        index = 1,
                        count = 3,
                        title = "2. 选择仅远程 / Always",
                        summary = "连接模式选择“仅远程 / Always”，并关闭“FluxDown 自定义协议”。",
                        leadingIcon = BridgeIcons.Tune,
                    )
                    BridgeListRow(
                        index = 2,
                        count = 3,
                        title = "3. 允许 Root 授权",
                        summary = "首次通过 Bridge 发起下载时，需要允许 Root 授权。",
                        leadingIcon = BridgeIcons.Root,
                    )
                }
            }
            item(key = "h_faq_title") { BridgeSectionHeader("常见问题") }
            item(key = "h_faq") {
                BridgeSegmentedGroup {
                    BridgeListRow(
                        index = 0,
                        count = 3,
                        title = "扩展显示未连接",
                        summary = "确认首页显示“正在监听”，核对地址和令牌；仍无响应时关闭再启用扩展。",
                        leadingIcon = BridgeIcons.Lan,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                    )
                    BridgeListRow(
                        index = 1,
                        count = 3,
                        title = "收到请求却没有下载",
                        summary = "在“连接自检”中检查 Root 授权和 FluxDown 入口。“已发送 X 项”仅表示启动命令成功，不等于已开始下载，进度请在 FluxDown 中查看。",
                        leadingIcon = BridgeIcons.Download,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                    )
                    BridgeListRow(
                        index = 2,
                        count = 3,
                        title = "后台被冻结或停止",
                        summary = "若使用 Freezer 等冻结工具，请把 FluxDown Bridge 加入不冻结名单；在系统“活动应用”里点停止也会结束桥接。",
                        leadingIcon = BridgeIcons.Battery,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                    )
                }
            }
            item(key = "h_about_title") { BridgeSectionHeader("关于") }
            item(key = "h_about") {
                BridgeSegmentedGroup {
                    BridgeListRow(
                        index = 0,
                        count = 1,
                        title = "FluxDown Bridge",
                        summary = "版本 v${BuildConfig.VERSION_NAME}",
                        leadingIcon = BridgeIcons.Info,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                    )
                }
            }
        }

        BridgePage.HISTORY -> {
            val events = state.activity.events
            item(key = "y_stats") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        HistoryStatCard(
                            label = "累计请求",
                            value = state.activity.requestCount.toString(),
                            modifier = Modifier.weight(1f),
                        )
                        HistoryStatCard(
                            label = "已发送项",
                            value = state.activity.sentCount.toString(),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "从本次启动或清空后统计，最多保留 50 条。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 8.dp, end = 12.dp),
                        )
                        FilledTonalButton(
                            onClick = clear,
                            enabled = events.isNotEmpty(),
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Icon(
                                imageVector = BridgeIcons.Clear,
                                contentDescription = null,
                                modifier = Modifier.size(ButtonDefaults.IconSize),
                            )
                            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                            Text("清空")
                        }
                    }
                }
            }
            if (events.isEmpty()) {
                item(key = "y_empty_gap") { Spacer(Modifier.height(12.dp)) }
                item(key = "y_empty") {
                    BridgeSegmentedGroup {
                        BridgeListRow(
                            index = 0,
                            count = 1,
                            title = "尚无浏览器请求",
                            summary = "请求与交接结果会显示在这里",
                            leadingIcon = BridgeIcons.History,
                            iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
                            iconContainer = MaterialTheme.colorScheme.surfaceContainerHigh,
                        )
                    }
                }
            } else {
                item(key = "y_events_title") { BridgeSectionHeader("最近事件") }
                val cardCount = historyCardCount(events.size)
                items(
                    count = cardCount,
                    key = { cardIndex -> "y_events_$cardIndex" },
                ) { cardIndex ->
                    val indices = historyCardRange(events.size, cardIndex)
                    val groupSize = indices.count()
                    BridgeSegmentedGroup(modifier = Modifier.padding(bottom = 12.dp)) {
                        indices.forEachIndexed { offset, index ->
                            val event = events[index]
                            val outcome = event.result?.outcome
                            val icon = when (outcome) {
                                BridgeDispatchOutcome.SENT -> BridgeIcons.CheckCircle
                                BridgeDispatchOutcome.LAUNCH_UNCERTAIN -> BridgeIcons.Warning
                                BridgeDispatchOutcome.AUTH_FAILED,
                                BridgeDispatchOutcome.INVALID_REQUEST,
                                BridgeDispatchOutcome.LAUNCH_FAILED -> BridgeIcons.Error
                                null -> BridgeIcons.Lan
                            }
                            val tint = when (outcome) {
                                BridgeDispatchOutcome.SENT -> MaterialTheme.colorScheme.onPrimaryContainer
                                BridgeDispatchOutcome.LAUNCH_UNCERTAIN -> MaterialTheme.colorScheme.onTertiaryContainer
                                BridgeDispatchOutcome.AUTH_FAILED,
                                BridgeDispatchOutcome.INVALID_REQUEST,
                                BridgeDispatchOutcome.LAUNCH_FAILED -> MaterialTheme.colorScheme.onErrorContainer
                                null -> MaterialTheme.colorScheme.onSecondaryContainer
                            }
                            val bg = when (outcome) {
                                BridgeDispatchOutcome.SENT -> MaterialTheme.colorScheme.primaryContainer
                                BridgeDispatchOutcome.LAUNCH_UNCERTAIN -> MaterialTheme.colorScheme.tertiaryContainer
                                BridgeDispatchOutcome.AUTH_FAILED,
                                BridgeDispatchOutcome.INVALID_REQUEST,
                                BridgeDispatchOutcome.LAUNCH_FAILED -> MaterialTheme.colorScheme.errorContainer
                                null -> MaterialTheme.colorScheme.secondaryContainer
                            }
                            BridgeListRow(
                                index = offset,
                                count = groupSize,
                                title = eventTitle(event),
                                leadingIcon = icon,
                                iconTint = tint,
                                iconContainer = bg,
                                supportingContent = {
                                    Text(
                                        text = activityTime(event.atMillis),
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = FontFamily.Monospace,
                                            fontFeatureSettings = "tnum",
                                        ),
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }

        BridgePage.HOME -> error("Unexpected detail page: $page")
    }
}

@Composable
private fun HistoryStatCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = bridgeCardContainer(),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ChevronIcon() {
    Icon(
        imageVector = BridgeIcons.Chevron,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
