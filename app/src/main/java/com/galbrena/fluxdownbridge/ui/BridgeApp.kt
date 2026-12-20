package com.galbrena.fluxdownbridge.ui

import android.app.NotificationManager
import androidx.activity.BackEventCompat
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.galbrena.fluxdownbridge.BridgeActivitySnapshot
import com.galbrena.fluxdownbridge.BridgeActivityState
import com.galbrena.fluxdownbridge.BridgeConnectivityProbe
import com.galbrena.fluxdownbridge.BridgePrefs
import com.galbrena.fluxdownbridge.BridgeRuntimeState
import com.galbrena.fluxdownbridge.BridgeService
import com.galbrena.fluxdownbridge.RootLauncher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.TopAppBarDefaults
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

private fun notificationState(context: Context): NotificationUiState {
    val manager = context.getSystemService(NotificationManager::class.java)
    return NotificationUiState(
        appEnabled = manager.areNotificationsEnabled(),
        channelImportance = manager.getNotificationChannel(BridgeService.notificationChannelId(context))?.importance,
    )
}

/** Owns platform actions and navigation for the bridge screens. */
@Composable
internal fun BridgeApp(dynamic: Boolean, setDynamic: (Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val service by BridgeService.runtimeState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val page = bridgePageForRoute(backStackEntry?.destination?.route)
    val currentPage by rememberUpdatedState(page)
    // Home observes the snapshot in the recent-activity row, not in the whole scaffold.
    val activity = if (page == BridgePage.HISTORY) {
        BridgeActivityState.snapshot.collectAsStateWithLifecycle().value
    } else remember { BridgeActivitySnapshot() }
    var token by remember { mutableStateOf(BridgePrefs.token(context)) }
    var resetTokenDialog by rememberSaveable { mutableStateOf(false) }
    var quiet by remember { mutableStateOf(BridgePrefs.quietNotifications(context)) }
    var notification by remember { mutableStateOf(notificationState(context)) }
    var root by remember { mutableStateOf(RootCheckState.IDLE) }
    var localSelfCheck by remember { mutableStateOf(LocalSelfCheckState()) }
    var target by remember { mutableStateOf<String?>(null) }
    var restore by remember { mutableStateOf(BridgePrefs.restoreOnBoot(context)) }
    var clearDialog by rememberSaveable { mutableStateOf(false) }
    var tokenVisible by rememberSaveable { mutableStateOf(false) }
    var checkGeneration by remember { mutableIntStateOf(0) }

    fun inspectTarget() {
        val pm = context.packageManager
        target = runCatching {
            val activityInfo = pm.getActivityInfo(ComponentName(RootLauncher.PACKAGE, RootLauncher.ACTIVITY_CLASS), 0)
            if (!activityInfo.enabled || !activityInfo.applicationInfo.enabled) null
            else pm.getPackageInfo(RootLauncher.PACKAGE, 0).versionName ?: "已安装"
        }.getOrNull()
    }

    fun appInfo(pkg: String) {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
        }.onFailure { scope.launch { snackbar.showSnackbar("无法打开系统应用信息") } }
    }

    fun invalidateChecks() {
        checkGeneration++
        if (root == RootCheckState.CHECKING) root = RootCheckState.IDLE
        localSelfCheck = LocalSelfCheckState()
    }

    fun selfCheckStillCurrent(generation: Int): Boolean {
        if (generation != checkGeneration) return false
        if (BridgeService.runtimeState.value.allowsLocalSelfCheck) return true
        invalidateChecks()
        return false
    }

    LifecycleResumeEffect(service) {
        token = BridgePrefs.token(context)
        quiet = BridgePrefs.quietNotifications(context)
        notification = notificationState(context)
        inspectTarget()
        onPauseOrDispose { tokenVisible = false }
    }
    // Android may raise a foreground channel's importance after posting it.
    LaunchedEffect(quiet, service) {
        if (service == BridgeRuntimeState.Running) {
            delay(500)
            notification = notificationState(context)
        }
    }
    LaunchedEffect(service) {
        if (!service.allowsLocalSelfCheck) invalidateChecks()
    }
    LaunchedEffect(page) {
        tokenVisible = false
        snackbar.newestSnackbarData()?.dismiss()
    }
    val currentState by rememberUpdatedState(BridgeUiState(service, activity, root, target, restore, notification, quiet))
    val currentDynamic by rememberUpdatedState(dynamic)

    fun message(text: String) {
        scope.launch {
            snackbar.newestSnackbarData()?.dismiss()
            snackbar.showSnackbar(text)
        }
    }

    fun copyValue(label: String, value: String, sensitive: Boolean = false) {
        val clip = ClipData.newPlainText(label, value)
        if (sensitive && Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        message(if (sensitive) "令牌已复制" else "地址已复制")
    }

    fun testRoot() {
        if (root == RootCheckState.CHECKING || localSelfCheck.running) return
        val generation = ++checkGeneration
        root = RootCheckState.CHECKING
        scope.launch {
            val result = withContext(Dispatchers.IO) { RootLauncher.testRoot() }
            if (generation != checkGeneration) return@launch
            root = if (result.ok()) RootCheckState.READY else RootCheckState.FAILED
        }
    }

    fun runLocalSelfCheck() {
        if (localSelfCheck.running || root == RootCheckState.CHECKING) return
        if (!BridgeService.runtimeState.value.allowsLocalSelfCheck) {
            localSelfCheck = LocalSelfCheckState(
                message = "本机桥接尚未运行，请先开启本机桥接。",
                passed = false,
            )
            return
        }
        val generation = ++checkGeneration
        localSelfCheck = LocalSelfCheckState(running = true, message = "正在检查本机监听和访问令牌…")
        scope.launch {
            val connectivity = withContext(Dispatchers.IO) {
                BridgeConnectivityProbe.check(BridgePrefs.token(context))
            }
            if (!selfCheckStillCurrent(generation)) return@launch
            val problem = when (connectivity) {
                BridgeConnectivityProbe.Result.LISTENER_UNAVAILABLE -> "本机端口没有响应，请确认本机桥接已开启后重试。"
                BridgeConnectivityProbe.Result.TOKEN_MISMATCH -> "本机监听正常，但令牌校验失败。请重新复制令牌并更新扩展配置。"
                BridgeConnectivityProbe.Result.INVALID_RESPONSE -> "本机端口有响应，但返回内容不符合桥接协议。"
                BridgeConnectivityProbe.Result.READY -> null
            }
            if (problem != null) {
                localSelfCheck = LocalSelfCheckState(message = problem, passed = false)
                return@launch
            }

            localSelfCheck = LocalSelfCheckState(running = true, message = "监听和令牌正常，正在请求 Root 授权…")
            root = RootCheckState.CHECKING
            val rootResult = withContext(Dispatchers.IO) { RootLauncher.testRoot() }
            if (!selfCheckStillCurrent(generation)) return@launch
            if (!rootResult.ok()) {
                root = RootCheckState.FAILED
                localSelfCheck = LocalSelfCheckState(message = "监听和令牌正常，但 Root 授权未通过。", passed = false)
                return@launch
            }
            root = RootCheckState.READY

            inspectTarget()
            if (target == null) {
                localSelfCheck = LocalSelfCheckState(
                    message = "监听、令牌和 Root 均正常，但未找到支持外部下载入口的 FluxDown。",
                    passed = false,
                )
                return@launch
            }

            localSelfCheck = LocalSelfCheckState(running = true, message = "连接检查通过，正在打开 FluxDown 测试入口…")
            val handoff = withContext(Dispatchers.IO) {
                RootLauncher.openFluxDown("https://example.invalid/bridge-self-check")
            }
            if (!selfCheckStillCurrent(generation)) return@launch
            localSelfCheck = if (handoff.ok()) {
                LocalSelfCheckState(message = "自检通过。FluxDown 已打开测试入口，没有创建实际下载。", passed = true)
            } else {
                LocalSelfCheckState(message = "监听、令牌和 Root 正常，但启动 FluxDown 测试入口失败。", passed = false)
            }
        }
    }

    fun navigate(destination: BridgePage) {
        if (destination != currentPage) {
            navController.navigate(destination.name) {
                launchSingleTop = true
            }
        }
        tokenVisible = false
        scope.launch { snackbar.newestSnackbarData()?.dismiss() }
    }

    fun applyQuiet(enabled: Boolean) {
        quiet = enabled
        BridgePrefs.setQuietNotifications(context, enabled)
        BridgeService.refreshNotification(context)
        notification = notificationState(context)
    }

    fun openSettings(channel: Boolean) {
        val intent = if (channel) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_CHANNEL_ID, BridgeService.notificationChannelId(context))
        } else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        try {
            context.startActivity(intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        } catch (_: android.content.ActivityNotFoundException) {
            message("请在系统设置中打开本应用的通知管理")
        }
    }

    fun navigateBack() {
        if (navController.popBackStack()) tokenVisible = false
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val textMeasurer = rememberTextMeasurer()
        val textStyles = MiuixTheme.textStyles
        val largeTitleStyle = remember(textStyles.main, textStyles.title1.fontSize) {
            textStyles.main.copy(fontSize = textStyles.title1.fontSize, fontWeight = FontWeight.Normal)
        }
        val compactHeader = remember(page, maxWidth, density, largeTitleStyle, textMeasurer) {
            val available = with(density) {
                (maxWidth - TopAppBarDefaults.TitlePadding * 2f).roundToPx()
            }
            available <= 0 || textMeasurer.measure(
                text = page.title,
                style = largeTitleStyle,
                softWrap = false,
                maxLines = 1,
            ).size.width > available
        }

        val layoutDirection = LocalLayoutDirection.current
        val forwardDirection by rememberUpdatedState(
            if (layoutDirection == LayoutDirection.Ltr) {
                AnimatedContentTransitionScope.SlideDirection.Left
            } else {
                AnimatedContentTransitionScope.SlideDirection.Right
            },
        )
        val backDirection by rememberUpdatedState(
            if (layoutDirection == LayoutDirection.Ltr) {
                AnimatedContentTransitionScope.SlideDirection.Right
            } else {
                AnimatedContentTransitionScope.SlideDirection.Left
            },
        )
        val scrollBehavior = MiuixScrollBehavior()
        val currentScrollBehavior by rememberUpdatedState(scrollBehavior)
        val motion = tween<IntOffset>(280, easing = FastOutSlowInEasing)

        Scaffold(
                modifier = Modifier.fillMaxSize(),
                topBar = {
                    TopAppBar(
                        title = page.title,
                        expandable = !compactHeader,
                        scrollBehavior = scrollBehavior,
                        navigationIcon = {
                            if (page != BridgePage.HOME) {
                                BridgeIcon(BridgeIcons.Back, "返回", ::navigateBack, mirrorInRtl = true)
                            }
                        },
                        actions = {
                            if (page == BridgePage.HOME) {
                                BridgeIcon(
                                    icon = BridgeIcons.Settings,
                                    description = "设置",
                                    action = { navigate(BridgePage.SETTINGS) },
                                )
                            }
                        },
                        titlePadding = if (compactHeader) 12.dp else TopAppBarDefaults.TitlePadding,
                        navigationIconPadding = if (compactHeader) 6.dp else TopAppBarDefaults.NavigationIconPadding,
                        actionIconPadding = if (compactHeader) 6.dp else TopAppBarDefaults.ActionIconPadding,
                    )
                },
                snackbarHost = { SnackbarHost(snackbar) },
            ) { innerPadding ->
                val contentPadding = bridgeContentPadding(innerPadding)
                NavHost(
                    navController = navController,
                    startDestination = BridgePage.HOME.name,
                    modifier = Modifier.fillMaxSize(),
                    enterTransition = {
                        slideIntoContainer(forwardDirection, motion) + fadeIn(tween(160))
                    },
                    exitTransition = {
                        slideOutOfContainer(forwardDirection, motion) + fadeOut(tween(120))
                    },
                    popEnterTransition = {
                        slideIntoContainer(backDirection, motion) + fadeIn(tween(160))
                    },
                    popExitTransition = {
                        slideOutOfContainer(backDirection, motion) + fadeOut(tween(120))
                    },
                    predictivePopEnterTransition = { swipeEdge ->
                        val direction = when (swipeEdge) {
                            BackEventCompat.EDGE_LEFT -> AnimatedContentTransitionScope.SlideDirection.Right
                            BackEventCompat.EDGE_RIGHT -> AnimatedContentTransitionScope.SlideDirection.Left
                            else -> backDirection
                        }
                        slideIntoContainer(direction, motion) + fadeIn(tween(160))
                    },
                    predictivePopExitTransition = { swipeEdge ->
                        val direction = when (swipeEdge) {
                            BackEventCompat.EDGE_LEFT -> AnimatedContentTransitionScope.SlideDirection.Right
                            BackEventCompat.EDGE_RIGHT -> AnimatedContentTransitionScope.SlideDirection.Left
                            else -> backDirection
                        }
                        slideOutOfContainer(direction, motion) + fadeOut(tween(120))
                    },
                ) {
                    for (destination in BridgePage.values()) {
                        composable(destination.name) {
                            LazyColumn(
                                state = rememberLazyListState(),
                                modifier = Modifier
                                    .widthIn(max = 600.dp)
                                    .fillMaxSize()
                                    .nestedScroll(currentScrollBehavior.nestedScrollConnection),
                                contentPadding = contentPadding,
                            ) {
                                if (destination == BridgePage.HOME) {
                                    bridgeHome(
                                        state = currentState,
                                        token = token,
                                        visible = tokenVisible,
                                        onToggle = { tokenVisible = !tokenVisible },
                                        copyAddress = { copyValue("FluxDown Bridge URL", BRIDGE_ADDRESS) },
                                        copyToken = { copyValue("FluxDown Bridge Token", token, sensitive = true) },
                                        setEnabled = { enabled ->
                                            if (enabled) {
                                                BridgeService.start(context)
                                            } else {
                                                invalidateChecks()
                                                BridgeService.stop(context)
                                            }
                                        },
                                        open = ::navigate,
                                        selfCheck = localSelfCheck,
                                    )
                                } else {
                                    bridgeDetail(
                                        page = destination,
                                        state = currentState,
                                        dynamic = currentDynamic,
                                        setDynamic = setDynamic,
                                        setRestore = {
                                            restore = it
                                            BridgePrefs.setRestoreOnBoot(context, it)
                                        },
                                        setQuiet = ::applyQuiet,
                                        open = ::navigate,
                                        openNotifications = { openSettings(currentState.notification.opensChannelSettings) },
                                        openBattery = { appInfo(context.packageName) },
                                        openTarget = {
                                            inspectTarget()
                                            if (target != null) appInfo(RootLauncher.PACKAGE)
                                            else message("请安装包含外部下载入口的 FluxDown 安卓版")
                                        },
                                        testRoot = ::testRoot,
                                        selfCheck = localSelfCheck,
                                        runSelfCheck = ::runLocalSelfCheck,
                                        reset = {
                                            tokenVisible = false
                                            resetTokenDialog = true
                                        },
                                        clear = {
                                            tokenVisible = false
                                            clearDialog = true
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                BridgeConfirmDialog(
                    show = clearDialog,
                    title = "清空活动记录？",
                    summary = "本次运行统计也会归零，不影响已交给 FluxDown 的任务。",
                    confirmLabel = "清空",
                    onDismiss = { clearDialog = false },
                    onConfirm = {
                        BridgeActivityState.reset()
                        clearDialog = false
                    },
                )
                BridgeConfirmDialog(
                    show = resetTokenDialog,
                    title = "重置访问令牌？",
                    summary = "当前令牌会立即失效，需要把新令牌重新填入浏览器扩展。",
                    confirmLabel = "重置",
                    onDismiss = { resetTokenDialog = false },
                    onConfirm = {
                        resetTokenDialog = false
                        tokenVisible = false
                        token = BridgeService.regenerateToken(context)
                        invalidateChecks()
                        message("令牌已重置，请更新扩展配置")
                    },
                )
            }
        }
}

@Composable
private fun BridgeConfirmDialog(
    show: Boolean,
    title: String,
    summary: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    OverlayDialog(
        show = show,
        title = title,
        summary = summary,
        onDismissRequest = onDismiss,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(
                text = "取消",
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                text = confirmLabel,
                onClick = onConfirm,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }
}
