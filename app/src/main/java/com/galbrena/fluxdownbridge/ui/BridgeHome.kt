package com.galbrena.fluxdownbridge.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.galbrena.fluxdownbridge.BridgeActivityState
import com.galbrena.fluxdownbridge.BridgeDispatchOutcome
import com.galbrena.fluxdownbridge.BridgeRuntimeState

private val BridgeRuntimeState.statusLabel: String
    get() = when (this) {
        BridgeRuntimeState.Running -> "正在监听"
        BridgeRuntimeState.Starting -> "正在启动"
        BridgeRuntimeState.Stopped -> "已暂停"
        is BridgeRuntimeState.Failed -> "启动失败"
    }

private val BridgeRuntimeState.statusCaption: String
    get() = when (this) {
        BridgeRuntimeState.Running -> "127.0.0.1:17800"
        BridgeRuntimeState.Starting -> "正在绑定本机端口…"
        BridgeRuntimeState.Stopped -> "开启后接收浏览器扩展请求"
        is BridgeRuntimeState.Failed -> message
    }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal fun LazyListScope.bridgeHome(
    state: BridgeUiState,
    token: String,
    visible: Boolean,
    onToggle: () -> Unit,
    copyAddress: () -> Unit,
    copyToken: () -> Unit,
    setEnabled: (Boolean) -> Unit,
    open: (BridgePage) -> Unit,
    selfCheck: LocalSelfCheckState,
) {
    item(key = "service_hero") {
        ServiceHeroCard(
            service = state.service,
            setEnabled = setEnabled,
        )
    }

    item(key = "connect_title") { BridgeSectionHeader(text = "浏览器连接") }
    item(key = "connect") {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val stacked = maxWidth < 360.dp && LocalDensity.current.fontScale >= 1.3f
            BridgeSegmentedGroup {
                if (stacked) {
                    BridgeListRow(
                        index = 0,
                        count = 3,
                        title = "服务器地址",
                        supportingContent = {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                SelectionContainer { MonospaceText(BRIDGE_ADDRESS) }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    BridgeIcon(BridgeIcons.Copy, "复制地址", copyAddress)
                                }
                            }
                        },
                    )
                    BridgeListRow(
                        index = 1,
                        count = 3,
                        title = "访问令牌",
                        supportingContent = {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (visible) {
                                    MonospaceText(token)
                                } else {
                                    MonospaceText(
                                        "••••••••••••",
                                        Modifier.clearAndSetSemantics { contentDescription = "访问令牌，内容已遮挡" },
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    BridgeIcon(
                                        icon = if (visible) BridgeIcons.Hide else BridgeIcons.Show,
                                        description = if (visible) "隐藏令牌" else "显示令牌",
                                        action = onToggle,
                                    )
                                    BridgeIcon(BridgeIcons.Copy, "复制令牌", copyToken)
                                }
                            }
                        },
                    )
                } else {
                    BridgeListRow(
                        index = 0,
                        count = 3,
                        title = "服务器地址",
                        leadingIcon = BridgeIcons.Link,
                        supportingContent = {
                            SelectionContainer { MonospaceText(BRIDGE_ADDRESS) }
                        },
                        trailingContent = {
                            BridgeIcon(BridgeIcons.Copy, "复制地址", copyAddress)
                        },
                    )
                    BridgeListRow(
                        index = 1,
                        count = 3,
                        title = "访问令牌",
                        leadingIcon = BridgeIcons.Key,
                        supportingContent = {
                            if (visible) {
                                MonospaceText(token)
                            } else {
                                MonospaceText(
                                    "••••••••••••",
                                    Modifier.clearAndSetSemantics { contentDescription = "访问令牌，内容已遮挡" },
                                )
                            }
                        },
                        trailingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                BridgeIcon(
                                    icon = if (visible) BridgeIcons.Hide else BridgeIcons.Show,
                                    description = if (visible) "隐藏令牌" else "显示令牌",
                                    action = onToggle,
                                )
                                BridgeIcon(BridgeIcons.Copy, "复制令牌", copyToken)
                            }
                        },
                    )
                }
                val hasCurrentFault = state.root == RootCheckState.FAILED || state.target == null
                val checkIconTint = when {
                    selfCheck.passed == false || hasCurrentFault ->
                        MaterialTheme.colorScheme.onErrorContainer
                    selfCheck.passed == true -> MaterialTheme.colorScheme.onPrimaryContainer
                    else -> MaterialTheme.colorScheme.onSecondaryContainer
                }
                val checkIconBg = when {
                    selfCheck.passed == false || hasCurrentFault ->
                        MaterialTheme.colorScheme.errorContainer
                    selfCheck.passed == true -> MaterialTheme.colorScheme.primaryContainer
                    else -> MaterialTheme.colorScheme.secondaryContainer
                }
                BridgeListRow(
                    index = 2,
                    count = 3,
                    title = "连接自检",
                    summary = selfCheckSummary(state, selfCheck),
                    leadingIcon = if (stacked || selfCheck.running) null else BridgeIcons.SelfCheck,
                    iconTint = checkIconTint,
                    iconContainer = checkIconBg,
                    trailingContent = {
                        if (selfCheck.running) {
                            LoadingIndicator(modifier = Modifier.size(28.dp))
                        } else {
                            Icon(
                                imageVector = BridgeIcons.Chevron,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    onClick = { open(BridgePage.CHECK) },
                )
            }
        }
    }

    item(key = "activity_title") { BridgeSectionHeader(text = "最近活动") }
    item(key = "activity") {
        // Observe activity snapshot narrowly so incoming pings never recompose the scaffold.
        val activity = BridgeActivityState.snapshot.collectAsStateWithLifecycle().value
        val latestOutcome = activity.lastResult?.outcome
        val handoffTint = when (latestOutcome) {
            BridgeDispatchOutcome.SENT -> MaterialTheme.colorScheme.onPrimaryContainer
            BridgeDispatchOutcome.LAUNCH_UNCERTAIN -> MaterialTheme.colorScheme.onTertiaryContainer
            BridgeDispatchOutcome.AUTH_FAILED,
            BridgeDispatchOutcome.INVALID_REQUEST,
            BridgeDispatchOutcome.LAUNCH_FAILED -> MaterialTheme.colorScheme.onErrorContainer
            null -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        val handoffContainer = when (latestOutcome) {
            BridgeDispatchOutcome.SENT -> MaterialTheme.colorScheme.primaryContainer
            BridgeDispatchOutcome.LAUNCH_UNCERTAIN -> MaterialTheme.colorScheme.tertiaryContainer
            BridgeDispatchOutcome.AUTH_FAILED,
            BridgeDispatchOutcome.INVALID_REQUEST,
            BridgeDispatchOutcome.LAUNCH_FAILED -> MaterialTheme.colorScheme.errorContainer
            null -> MaterialTheme.colorScheme.surfaceContainerHigh
        }
        val handoffIcon = when (latestOutcome) {
            BridgeDispatchOutcome.SENT -> BridgeIcons.CheckCircle
            BridgeDispatchOutcome.LAUNCH_UNCERTAIN -> BridgeIcons.Warning
            BridgeDispatchOutcome.AUTH_FAILED,
            BridgeDispatchOutcome.INVALID_REQUEST,
            BridgeDispatchOutcome.LAUNCH_FAILED -> BridgeIcons.Error
            null -> BridgeIcons.Download
        }

        BridgeSegmentedGroup {
            BridgeListRow(
                index = 0,
                count = 3,
                title = "最近请求",
                summary = activity.lastRequestAtMillis?.let {
                    "${activity.request?.label ?: "最近接口请求"} · ${activityTime(it)}"
                } ?: "暂无浏览器请求",
                leadingIcon = BridgeIcons.Lan,
                iconTint = if (activity.lastRequestAtMillis != null) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                iconContainer = if (activity.lastRequestAtMillis != null) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
            )
            BridgeListRow(
                index = 1,
                count = 3,
                title = "最近交接",
                summary = activity.lastResult?.let {
                    "${dispatchLabel(it)} · ${activityTime(it.atMillis)}"
                } ?: "暂无交接结果",
                leadingIcon = handoffIcon,
                iconTint = handoffTint,
                iconContainer = handoffContainer,
            )
            BridgeListRow(
                index = 2,
                count = 3,
                title = "活动记录",
                summary = "${activity.requestCount} 次请求 · ${activity.sentCount} 项已发送",
                leadingIcon = BridgeIcons.History,
                iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                iconContainer = MaterialTheme.colorScheme.secondaryContainer,
                trailingContent = {
                    Icon(
                        imageVector = BridgeIcons.Chevron,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                onClick = { open(BridgePage.HISTORY) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ServiceHeroCard(
    service: BridgeRuntimeState,
    setEnabled: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val effectsSpec = MaterialTheme.motionScheme.defaultEffectsSpec<androidx.compose.ui.graphics.Color>()
    val failed = service as? BridgeRuntimeState.Failed
    val isRunning = service == BridgeRuntimeState.Running
    val isStarting = service == BridgeRuntimeState.Starting

    val containerTarget = when (service) {
        BridgeRuntimeState.Running -> colors.primaryContainer
        BridgeRuntimeState.Starting -> colors.secondaryContainer
        is BridgeRuntimeState.Failed -> colors.errorContainer
        BridgeRuntimeState.Stopped -> bridgeCardContainer()
    }
    val contentTarget = when (service) {
        BridgeRuntimeState.Running -> colors.onPrimaryContainer
        BridgeRuntimeState.Starting -> colors.onSecondaryContainer
        is BridgeRuntimeState.Failed -> colors.onErrorContainer
        BridgeRuntimeState.Stopped -> colors.onSurface
    }
    val badgeTarget = when (service) {
        BridgeRuntimeState.Running -> colors.primary
        BridgeRuntimeState.Starting -> colors.secondary
        is BridgeRuntimeState.Failed -> colors.error
        BridgeRuntimeState.Stopped -> colors.surfaceContainerHighest
    }
    val badgeContentTarget = when (service) {
        BridgeRuntimeState.Running -> colors.onPrimary
        BridgeRuntimeState.Starting -> colors.onSecondary
        is BridgeRuntimeState.Failed -> colors.onError
        BridgeRuntimeState.Stopped -> colors.onSurfaceVariant
    }

    val containerColor by animateColorAsState(containerTarget, effectsSpec, label = "heroContainer")
    val contentColor by animateColorAsState(contentTarget, effectsSpec, label = "heroContent")
    val badgeColor by animateColorAsState(badgeTarget, effectsSpec, label = "heroBadge")
    val badgeContent by animateColorAsState(badgeContentTarget, effectsSpec, label = "heroBadgeContent")

    val rowModifier = if (failed == null && !isStarting) {
        Modifier.toggleable(
            value = service.active,
            role = Role.Switch,
            onValueChange = setEnabled,
        )
    } else {
        Modifier
    }

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = containerColor,
        contentColor = contentColor,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Column(
            modifier = rowModifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 20.dp),
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val stacked = maxWidth < 340.dp && LocalDensity.current.fontScale >= 1.3f
                val badge: @Composable () -> Unit = {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(
                                if (isRunning) MaterialShapes.Cookie9Sided.toShape()
                                else RoundedCornerShape(16.dp),
                            )
                            .background(badgeColor),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isStarting) {
                            LoadingIndicator(
                                color = badgeContent,
                                modifier = Modifier.size(30.dp),
                            )
                        } else {
                            Icon(
                                imageVector = if (failed != null) BridgeIcons.Error else BridgeIcons.Power,
                                contentDescription = null,
                                tint = badgeContent,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                }
                val toggle: @Composable () -> Unit = {
                    if (failed == null) {
                        BridgeExpressiveSwitch(
                            checked = service.active,
                            onCheckedChange = null,
                            enabled = !isStarting,
                            colors = if (isRunning) {
                                SwitchDefaults.colors(
                                    checkedThumbColor = colors.onPrimary,
                                    checkedTrackColor = colors.primary,
                                    checkedIconColor = colors.primary,
                                )
                            } else {
                                SwitchDefaults.colors()
                            },
                        )
                    }
                }
                val statusText: @Composable (Modifier) -> Unit = { textModifier ->
                    Column(modifier = textModifier) {
                        Text(
                            text = service.statusLabel,
                            style = MaterialTheme.typography.headlineSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = service.statusCaption,
                            style = if (isRunning) {
                                MaterialTheme.typography.bodyMedium.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontFeatureSettings = "tnum",
                                )
                            } else {
                                MaterialTheme.typography.bodyMedium
                            },
                            color = if (isRunning) contentColor else contentColor.copy(alpha = 0.84f),
                        )
                    }
                }
                if (stacked) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            badge()
                            toggle()
                        }
                        statusText(Modifier.fillMaxWidth())
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        badge()
                        statusText(Modifier.weight(1f))
                        toggle()
                    }
                }
            }
            if (failed != null) {
                Spacer(Modifier.height(16.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = { setEnabled(true) },
                        shapes = ButtonDefaults.shapes(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.error,
                            contentColor = colors.onError,
                        ),
                    ) {
                        Text("重试")
                    }
                    TextButton(
                        onClick = { setEnabled(false) },
                        shapes = ButtonDefaults.shapes(),
                        colors = ButtonDefaults.textButtonColors(contentColor = colors.onErrorContainer),
                    ) {
                        Text("保持关闭")
                    }
                }
            }
        }
    }
}

@Composable
private fun MonospaceText(value: String, modifier: Modifier = Modifier) {
    Text(
        text = value,
        modifier = modifier,
        style = MaterialTheme.typography.bodyMedium.copy(
            fontFamily = FontFamily.Monospace,
            fontFeatureSettings = "tnum",
        ),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun selfCheckSummary(state: BridgeUiState, selfCheck: LocalSelfCheckState): String = when {
    selfCheck.running -> "正在检查…"
    state.target == null -> "未找到 FluxDown 下载入口，点此检查"
    state.root == RootCheckState.FAILED -> "Root 授权未通过，点此检查"
    selfCheck.passed == false -> "上次自检未通过，点此查看"
    selfCheck.passed == true -> "上次自检通过"
    else -> "检查监听、令牌、Root 和 FluxDown"
}
