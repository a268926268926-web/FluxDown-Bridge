package com.galbrena.fluxdownbridge.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.galbrena.fluxdownbridge.BridgeActivityState
import com.galbrena.fluxdownbridge.BridgeRuntimeState
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val BridgeRuntimeState.statusLabel: String
    get() = when (this) {
        BridgeRuntimeState.Running -> "正在监听"
        BridgeRuntimeState.Starting -> "启动中"
        BridgeRuntimeState.Stopped -> "已暂停"
        is BridgeRuntimeState.Failed -> "启动失败"
    }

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
    item(key = "service") {
        val service = state.service
        val failed = service as? BridgeRuntimeState.Failed
        BridgeGroup {
            SwitchPreference(
                checked = service.active,
                onCheckedChange = setEnabled,
                title = "本机桥接",
                summary = service.statusLabel,
                enabled = service != BridgeRuntimeState.Starting,
                bottomAction = if (failed != null) {
                    {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                failed.message,
                                color = MiuixTheme.colorScheme.error,
                                style = MiuixTheme.textStyles.body2,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton("重试", onClick = { setEnabled(true) }, minHeight = 48.dp)
                                TextButton("保持关闭", onClick = { setEnabled(false) }, minHeight = 48.dp)
                            }
                        }
                    }
                } else {
                    null
                },
            )
        }
    }
    item(key = "connect_title") { SmallTitle(text = "浏览器连接") }
    item(key = "connect") {
        BridgeGroup {
            BasicComponent(
                title = "服务器地址",
                endActions = { BridgeIcon(BridgeIcons.Copy, "复制地址", copyAddress) },
                bottomAction = { SelectionContainer { ValueText(BRIDGE_ADDRESS) } },
            )
            BasicComponent(
                title = "访问令牌",
                endActions = {
                    BridgeIcon(
                        if (visible) BridgeIcons.Hide else BridgeIcons.Show,
                        if (visible) "隐藏令牌" else "显示令牌",
                        onToggle,
                    )
                    BridgeIcon(BridgeIcons.Copy, "复制令牌", copyToken)
                },
                bottomAction = {
                    if (visible) {
                        SelectionContainer { ValueText(token) }
                    } else {
                        ValueText(
                            "••••••••",
                            Modifier.clearAndSetSemantics { contentDescription = "访问令牌，内容已遮挡" },
                        )
                    }
                },
            )
            ArrowPreference(
                title = "连接自检",
                summary = selfCheckSummary(state, selfCheck),
                onClick = { open(BridgePage.CHECK) },
            )
        }
    }
    item(key = "activity_title") { SmallTitle(text = "最近活动") }
    item(key = "activity") {
        val activity = BridgeActivityState.snapshot.collectAsStateWithLifecycle().value
        BridgeGroup {
            BasicComponent(
                title = "最近请求",
                summary = activity.lastRequestAtMillis?.let {
                    "${activity.request?.label ?: "最近接口请求"} · ${activityTime(it)}"
                } ?: "暂无浏览器请求",
            )
            BasicComponent(
                title = "最近交接",
                summary = activity.lastResult?.let {
                    "${dispatchLabel(it)} · ${activityTime(it.atMillis)}"
                } ?: "暂无交接结果",
            )
            ArrowPreference(
                title = "活动记录",
                onClick = { open(BridgePage.HISTORY) },
            )
        }
    }
}

@Composable
private fun ValueText(value: String, modifier: Modifier = Modifier) {
    Text(
        text = value,
        modifier = modifier,
        style = MiuixTheme.textStyles.body2,
        fontFamily = FontFamily.Monospace,
    )
}

private fun selfCheckSummary(state: BridgeUiState, selfCheck: LocalSelfCheckState): String = when {
    selfCheck.running -> "正在检查…"
    selfCheck.passed == true -> "上次自检通过"
    selfCheck.passed == false -> "上次自检未通过，点此查看"
    state.target == null -> "未找到 FluxDown 下载入口，点此检查"
    state.root == RootCheckState.FAILED -> "Root 授权未通过，点此检查"
    else -> "检查监听、令牌、Root 和 FluxDown"
}
