package com.galbrena.fluxdownbridge.ui

import android.app.NotificationManager
import android.os.Build
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.galbrena.fluxdownbridge.BridgeEvent
import com.galbrena.fluxdownbridge.BuildConfig
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

internal const val HISTORY_EVENTS_PER_CARD = 8

internal fun historyCardCount(eventCount: Int): Int =
    (eventCount + HISTORY_EVENTS_PER_CARD - 1) / HISTORY_EVENTS_PER_CARD

internal fun historyCardRange(eventCount: Int, cardIndex: Int): IntRange {
    val firstIndex = cardIndex * HISTORY_EVENTS_PER_CARD
    return firstIndex until minOf(firstIndex + HISTORY_EVENTS_PER_CARD, eventCount)
}

internal val RootCheckState.label: String get() = when (this) {
    RootCheckState.IDLE -> "尚未检查"
    RootCheckState.CHECKING -> "正在检查"
    RootCheckState.READY -> "已获授权"
    RootCheckState.FAILED -> "授权检查失败"
}

internal val NotificationUiState.label: String get() = when {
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

internal fun LazyListScope.bridgeDetail(
    page: BridgePage, state: BridgeUiState, dynamic: Boolean,
    setDynamic: (Boolean) -> Unit, setRestore: (Boolean) -> Unit, setQuiet: (Boolean) -> Unit,
    open: (BridgePage) -> Unit, openNotifications: () -> Unit, openBattery: () -> Unit,
    openTarget: () -> Unit, testRoot: () -> Unit, selfCheck: LocalSelfCheckState,
    runSelfCheck: () -> Unit, reset: () -> Unit, clear: () -> Unit,
) {
    when (page) {
        BridgePage.SETTINGS -> {
            item(key = "s_title") { SmallTitle(text = "服务") }
            item(key = "s_service") {
                BridgeGroup {
                    SwitchPreference(title = "开机恢复", summary = "仅恢复关机前已开启的桥接", checked = state.restore, onCheckedChange = setRestore)
                    ArrowPreference(title = "服务通知", summary = state.notification.label, onClick = { open(BridgePage.NOTIFICATIONS) })
                    ArrowPreference(title = "电池与后台限制", summary = "在系统应用信息中查看省电与后台限制", onClick = openBattery)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                item(key = "s_appearance_title") { SmallTitle(text = "外观") }
                item(key = "s_appearance") {
                    BridgeGroup {
                        SwitchPreference(title = "动态取色", summary = "使用系统壁纸配色", checked = dynamic, onCheckedChange = setDynamic)
                    }
                }
            }
            item(key = "s_help_title") { SmallTitle(text = "其他") }
            item(key = "s_help") {
                BridgeGroup {
                    ArrowPreference(title = "使用帮助", summary = "首次连接与常见问题 · v${BuildConfig.VERSION_NAME}", onClick = { open(BridgePage.HELP) })
                }
            }
            item(key = "s_reset") {
                BridgeGroup {
                    BasicComponent(title = "重置令牌", summary = "当前令牌会立即失效，需要把新令牌重新填入浏览器扩展", onClick = reset, role = Role.Button)
                }
            }
        }
        BridgePage.NOTIFICATIONS -> {
            item(key = "n_status_title") { SmallTitle(text = "当前状态") }
            item(key = "n_status") {
                BridgeGroup {
                    BasicComponent(title = state.notification.label, summary = state.notification.detail())
                    if (state.notification.hidden) {
                        BasicComponent(title = "隐藏通知后，桥接仍可运行", summary = "状态栏不显示通知不影响本机监听与下载交接")
                    }
                }
            }
            item(key = "n_style_title") { SmallTitle(text = "通知样式") }
            item(key = "n_style") {
                BridgeGroup {
                    SwitchPreference(
                        title = "静默通知",
                        summary = "开启后使用最低重要性，关闭时使用标准通知；通知隐藏时仍会保存此选择",
                        checked = state.quietNotifications, onCheckedChange = setQuiet,
                    )
                }
            }
            item(key = "n_settings") {
                BridgeGroup {
                    ArrowPreference(title = "打开系统通知设置", summary = "管理应用通知权限和通知渠道", onClick = openNotifications)
                }
            }
        }
        BridgePage.CHECK -> {
            item(key = "c_fluxdown_title") { SmallTitle(text = "FluxDown") }
            item(key = "c_fluxdown") {
                BridgeGroup {
                    BasicComponent(
                        title = "FluxDown",
                        summary = state.target?.let { "检测到外部下载入口 · $it" } ?: "未检测到支持外部下载入口的应用",
                    )
                    ArrowPreference(title = "应用信息", summary = "在系统设置中查看 FluxDown", onClick = openTarget)
                }
            }
            item(key = "c_root_title") { SmallTitle(text = "Root 授权") }
            item(key = "c_root") {
                BridgeGroup {
                    ArrowPreference(
                        title = "Root 授权", summary = state.root.summary(), onClick = testRoot,
                        enabled = state.root != RootCheckState.CHECKING && !selfCheck.running,
                    )
                }
            }
            item(key = "c_self_title") { SmallTitle(text = "本机自检") }
            item(key = "c_self") {
                BridgeGroup {
                    BasicComponent(title = selfCheck.title(), summary = selfCheck.message)
                    ArrowPreference(
                        title = "运行自检",
                        summary = "会请求 Root 并打开保留测试入口 example.invalid，不会创建实际下载",
                        onClick = runSelfCheck,
                        enabled = !selfCheck.running && state.root != RootCheckState.CHECKING,
                    )
                }
            }
        }
        BridgePage.HELP -> {
            item(key = "h_connect_title") { SmallTitle(text = "连接浏览器扩展") }
            item(key = "h_connect") {
                BridgeGroup {
                    BasicComponent(title = "远程服务器", summary = "在 FluxDown 扩展中打开“远程服务器”，填入 Bridge 显示的地址和访问令牌。")
                    BasicComponent(title = "仅远程 / Always", summary = "连接模式选择“仅远程 / Always”，并关闭“FluxDown 自定义协议”。")
                    BasicComponent(title = "首次交接", summary = "首次通过 Bridge 发起下载时，需要允许 Root 授权。")
                }
            }
            item(key = "h_faq_title") { SmallTitle(text = "常见问题") }
            item(key = "h_faq") {
                BridgeGroup {
                    BasicComponent(title = "扩展显示未连接", summary = "确认首页显示“正在监听”，核对地址和令牌；仍无响应时关闭再启用扩展。")
                    BasicComponent(title = "收到请求却没有下载", summary = "在“连接自检”中检查 Root 授权和 FluxDown 入口。“已交给 FluxDown”仅表示交接成功，不等于已开始下载，进度请在 FluxDown 中查看。")
                    BasicComponent(title = "后台被冻结或停止", summary = "若使用 Freezer 等冻结工具，请把 FluxDown Bridge 加入不冻结名单；在系统“活动应用”里点停止也会结束桥接。")
                }
            }
            item(key = "h_about") {
                BridgeGroup {
                    BasicComponent(title = "FluxDown Bridge", summary = "版本 v${BuildConfig.VERSION_NAME}")
                }
            }
        }
        BridgePage.HISTORY -> {
            val events = state.activity.events
            item(key = "y_controls") {
                BridgeGroup {
                    BasicComponent(
                        title = "${state.activity.requestCount} 次请求 · ${state.activity.sentCount} 项已发送",
                        summary = "从本次启动或清空后开始统计，最多保留 50 条记录。",
                    )
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    BasicComponent(
                        title = "清空记录",
                        summary = if (events.isEmpty()) "暂无可清空的记录" else "清空后重新开始统计",
                        onClick = clear, enabled = events.isNotEmpty(), role = Role.Button,
                    )
                }
            }
            if (events.isEmpty()) {
                item(key = "y_empty") {
                    BridgeGroup {
                        BasicComponent(title = "尚无浏览器请求", summary = "请求与交接结果会显示在这里")
                    }
                }
            } else {
                val cardCount = historyCardCount(events.size)
                items(
                    count = cardCount,
                    key = { cardIndex -> "y_events_$cardIndex" },
                ) { cardIndex ->
                    val indices = historyCardRange(events.size, cardIndex)
                    BridgeGroup {
                        for (index in indices) {
                            if (index > indices.first) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                            val event = events[index]
                            BasicComponent(title = eventTitle(event), summary = activityTime(event.atMillis))
                        }
                    }
                }
            }
        }
        BridgePage.HOME -> error("Unexpected detail page: $page")
    }
}
