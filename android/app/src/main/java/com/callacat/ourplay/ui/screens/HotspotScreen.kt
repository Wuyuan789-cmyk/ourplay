package com.callacat.ourplay.ui.screens

import android.app.NotificationManager
import android.os.Build
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.callacat.ourplay.ui.components.AdaptiveTwoPane
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.components.SectionCard
import com.callacat.ourplay.ui.theme.AnimatedValueText
import com.callacat.ourplay.ui.theme.AppReduceMotion
import com.callacat.ourplay.ui.theme.AppTheme
import com.callacat.ourplay.ui.theme.Motion
import com.callacat.ourplay.ui.theme.rememberPressScale
import com.callacat.ourplay.ui.theme.swapTransition
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.shizzi.AdbPairingService
import dev.shizzi.AdbSettings
import dev.shizzi.SessionService
import dev.shizzi.Traffic
import dev.shizzi.UiStatus
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import dev.shizzi.adb.PairingDiagnostics
import dev.shizzi.adb.ShellProtocol
import dev.shizzi.adb.AdbAccess

/**
 * 共享页：把本机 VPN 共享给热点设备。
 *
 * 链路：热点设备 → 测试网络 TUN → gops 数据面（datapath）→ 宿主 VPN 网络句柄
 * → OurPlay 的 hev + 内核 → 节点。因此必须先在连接页连上 VPN（VpnMode.ALWAYS）。
 *
 * 前置条件是无线 ADB 自连接：Android 9+ 起 shell 才能创建测试网络（MANAGE_TEST_NETWORKS）。
 * 页面按「配对 → 连接 → 共享」三步组织：步骤条给出当前进度，ADB 卡按阶段只暴露该做的操作，
 * 配对码输入满 6 位自动提交，出错时给重试/重新配对入口。
 */
@Composable
fun HotspotScreen(
    portMode: Boolean,
    vpnConnected: Boolean,
    /** 是否已选中自定义节点（共享仅支持自定义节点）。 */
    customNodeReady: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val reduce = AppReduceMotion
    // 分屏/小窗：系统配对弹窗留在另一侧，直接在本页输码（通知栏输码的兜底路径）
    val multiWindow = (ctx as? android.app.Activity)?.isInMultiWindowMode() == true
    // 通知栏「在应用内输入」深链进来时自动聚焦输入框
    val pairDeepLink = (ctx as? android.app.Activity)?.intent
        ?.getBooleanExtra(com.callacat.ourplay.MainActivity.EXTRA_TAB_PAIR, false) == true
    val codeFocus = remember { FocusRequester() }
    var pendingCodeFocus by remember { mutableStateOf(false) }
    LaunchedEffect(pairDeepLink) {
        if (pairDeepLink) pendingCodeFocus = true
    }
    val scope = rememberCoroutineScope()
    val diag by PairingDiagnostics.report.collectAsState()
    var manual by remember { mutableStateOf(false) }
    var pairPort by rememberSaveable { mutableStateOf("") }
    var connectPort by rememberSaveable { mutableStateOf("") }
    val adb by AdbAccess.state.collectAsState()
    val pairing by AdbPairingService.state.collectAsState()
    val session by SessionService.liveState.collectAsState()
    var code by remember { mutableStateOf("") }

    // 共享期间手机会被放到一边，是系统省电杀进程的高发场景（真机实测 MIUI 约 4 分钟）：
    // 开始共享前未进白名单就给出可点击的引导。
    var batteryOk by remember { mutableStateOf(isIgnoringBatteryOptimizations(ctx)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                batteryOk = isIgnoringBatteryOptimizations(ctx)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val shareUp = session.status == UiStatus.CONNECTED
    val shareBusy = session.status == UiStatus.LOADING

    // 配对码满 6 位自动提交：少一次点击，改一位会自动再试
    LaunchedEffect(code, pairing.active, pairing.busy) {
        if (code.length == 6 && pairing.active && !pairing.busy) {
            AdbPairingService.submit(ctx, code)
        }
    }

    // 进共享页自动重连：进程被杀重开/无线调试刚就绪时，免手动点「连接 ADB 服务」。
    // 启动时 initialize() 只重连 3 次，赶不上 mDNS/端口恢复就会停在「已配对，未连接」。
    // 节流 15s：reconnect 失败→busy 翻转会重触发本 effect，不节流会无限循环。
    LaunchedEffect(adb.paired, adb.connected, adb.busy, adb.wirelessDebuggingEnabled) {
        if (portMode || !adb.paired || adb.connected || adb.busy || !adb.wirelessDebuggingEnabled) return@LaunchedEffect
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastAutoReconnectAt < 15_000L) return@LaunchedEffect
        lastAutoReconnectAt = now
        AdbAccess.reconnect()
    }

    val adbStage = when {
        portMode -> "port"
        !adb.paired -> "unpaired"
        pairing.active -> "pairing"
        !adb.connected -> "offline"
        else -> "ready"
    }
    val stageTransition = if (reduce) {
        fadeIn(tween(90)) togetherWith fadeOut(tween(60))
    } else {
        (fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) +
            slideInVertically(tween(Motion.ENTER, easing = Motion.EASE)) { it / 8 }) togetherWith
            (fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) +
                slideOutVertically(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) { -it / 8 })
    }
    val rowEnter = fadeIn(tween(Motion.MICRO, easing = Motion.EASE))
    val rowExit = fadeOut(tween(90, easing = Motion.EASE_EXIT))

    // 重新配对：清掉配对标记 → 打开系统无线调试页 → 重新监听配对窗口
    val rePair: () -> Unit = {
        AdbAccess.forgetPairing()
        // 先撤掉上一次配对留下的通知，再重新开始，避免通知栏里挂着旧的「已配对」
        AdbPairingService.cancel(ctx)
        code = ""
        AdbSettings.open(ctx)
        AdbPairingService.start(ctx)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            // 分屏 + 键盘时窗口很矮：给输入法留出空间，别让输入框和按钮被压在键盘下
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = D.screenH),
    ) {
        Spacer(Modifier.height(D.gap))

        // 横屏两栏：步骤 + ADB 通道 → 左栏，会话 + 说明 → 右栏；竖屏按顺序堆叠
        AdaptiveTwoPane(
            left = {
        SectionCard(title = "连接步骤") {
            ShareSteps(
                paired = adb.paired,
                connected = adb.connected,
                sharing = shareUp,
                portMode = portMode,
            )
        }

        Spacer(Modifier.height(D.gap))

        SectionCard(title = "ADB 调试通道") {
            StatusRow(
                label = "状态",
                value = adbStatusText(adb.paired, adb.connected, adb.busy, pairing.active, !adb.wirelessDebuggingEnabled),
                valueColor = when {
                    adbStage == "ready" -> AppTheme.stateConnected
                    !adb.wirelessDebuggingEnabled -> scheme.error
                    adbStage == "pairing" || adbStage == "offline" -> AppTheme.stateConnecting
                    else -> scheme.onSurface
                },
            )
            AnimatedVisibility(
                visible = !adb.wirelessDebuggingEnabled,
                enter = rowEnter + expandVertically(tween(Motion.MICRO)),
                exit = rowExit + shrinkVertically(tween(90)),
            ) {
                WirelessOffNotice { AdbSettings.open(ctx) }
            }
            AnimatedVisibility(
                visible = adb.error.isNotBlank() && adb.wirelessDebuggingEnabled,
                enter = rowEnter + expandVertically(tween(Motion.MICRO)),
                exit = rowExit + shrinkVertically(tween(90)),
            ) {
                Text(
                    text = adb.error,
                    color = scheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = D.s4),
                )
            }

            AnimatedContent(
                targetState = adbStage,
                transitionSpec = { stageTransition },
                label = "adb-stage",
            ) { stage ->
                Column {
                    when (stage) {
                        "port" -> Text(
                            text = "端口模式下没有 VPN 接口，共享不可用。请先在「设置 → 连接模式」切换为 VPN 模式。",
                            color = AppTheme.stateConnecting,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = D.s8),
                        )
                        "unpaired" -> {
                            ActionButton("开始配对") {
                                AdbSettings.open(ctx)
                                AdbPairingService.start(ctx)
                            }
                            // 12L+ 可以直接把无线调试页拉到另一半窗口（系统自动分屏），
                            // 配对码弹窗留在设置侧，本页输码不用手点最近任务
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2) {
                                ActionButton("分屏配对（自动分屏）") {
                                    AdbSettings.open(ctx, adjacent = true)
                                    AdbPairingService.start(ctx)
                                }
                                val popupBlocked = remember { AdbSettings.backgroundPopupBlocked(ctx) }
                                when (popupBlocked) {
                                    true -> {
                                        Hint("系统会静默忽略分屏请求：先允许「后台弹出界面」权限")
                                        TextButton(onClick = { AdbSettings.openPermEditor(ctx) }) {
                                            Text("去开启后台弹出界面")
                                        }
                                    }
                                    null -> Hint("分屏需系统允许「后台弹出界面」；未允许时会全屏打开设置页")
                                    false -> Unit
                                }
                            }
                            Hint("点开后：无线调试 →「使用配对码配对设备」，下拉通知栏输码；别切回本应用，配对弹窗会被关掉")
                            if (!notificationsEnabled(ctx)) {
                                Text(
                                    text = "通知未开启：无法用通知栏输码，允许通知后重试，或直接在本页输入配对码",
                                    color = scheme.error,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(top = D.s4),
                                )
                            }
                        }
                        "pairing" -> {
                            Text(
                                text = pairing.status,
                                color = scheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(top = D.s4),
                            )
                            if (pairing.port > 0) {
                                Hint("配对端口 ${pairing.port} · 输入系统弹窗里的 6 位码，满 6 位自动提交")
                            }
                            if (multiWindow) {
                                Hint("分屏/小窗模式：把系统配对弹窗留在另一侧，直接在本页输码")
                            }
                            OutlinedTextField(
                                value = code,
                                onValueChange = { code = it.filter(Char::isDigit).take(6) },
                                label = { Text("6 位配对码") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = D.s8)
                                    .focusRequester(codeFocus),
                            )
                            // 深链进来时输入框可能还没组合出来，等它就位再要焦点
                            LaunchedEffect(pendingCodeFocus) {
                                if (pendingCodeFocus) {
                                    runCatching { codeFocus.requestFocus() }
                                    pendingCodeFocus = false
                                }
                            }
                            ActionButton(
                                "确认配对",
                                enabled = code.length == 6 && !pairing.busy,
                                onClick = { AdbPairingService.submit(ctx, code) },
                            )
                            if (!multiWindow) {
                                // 回到本页常会把系统配对弹窗关掉，码随之作废：想在本页输码就得先分屏
                                Hint("想在本页输码先分屏：最近任务 → 长按本应用图标 → 分屏，把设置页留在另一侧")
                            }
                            TextButton(onClick = { manual = !manual }) {
                                Text(if (manual) "收起手动配对" else "手动配对（分屏用）")
                            }
                            AnimatedVisibility(
                                visible = manual,
                                enter = rowEnter + expandVertically(tween(Motion.MICRO)),
                                exit = rowExit + shrinkVertically(tween(90)),
                            ) {
                                Column(Modifier.fillMaxWidth()) {
                                    OutlinedTextField(
                                        value = pairPort,
                                        onValueChange = { pairPort = it.filter(Char::isDigit).take(5) },
                                        label = { Text("配对端口（留空自动发现）") },
                                        singleLine = true,
                                        enabled = !pairing.busy,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        modifier = Modifier.fillMaxWidth().padding(top = D.s8),
                                    )
                                    ActionButton(
                                        "手动配对",
                                        enabled = code.length == 6 && !pairing.busy,
                                        onClick = {
                                            val port = ShellProtocol.port(pairPort) ?: pairing.port
                                            if (port > 0) {
                                                scope.launch {
                                                    runCatching { AdbAccess.pair(port, code, pairing.port.takeIf { it > 0 }) }
                                                }
                                            } else {
                                                android.widget.Toast.makeText(
                                                    ctx, "未发现配对端口；请先打开系统配对码窗口", android.widget.Toast.LENGTH_SHORT,
                                                ).show()
                                            }
                                        },
                                    )
                                    OutlinedTextField(
                                        value = connectPort,
                                        onValueChange = { connectPort = it.filter(Char::isDigit).take(5) },
                                        label = { Text("连接端口（留空自动发现）") },
                                        singleLine = true,
                                        enabled = adb.paired && !adb.busy,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        modifier = Modifier.fillMaxWidth().padding(top = D.s8),
                                    )
                                    ActionButton(
                                        "手动连接",
                                        enabled = adb.paired && !adb.busy,
                                        onClick = {
                                            val p = ShellProtocol.port(connectPort)
                                            AdbAccess.reconnect(p, force = p != null)
                                        },
                                    )
                                    TextButton(onClick = {
                                        val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                                        cm?.setPrimaryClip(android.content.ClipData.newPlainText("配对诊断", diag))
                                        android.widget.Toast.makeText(ctx, "已复制配对诊断", android.widget.Toast.LENGTH_SHORT).show()
                                    }) { Text("复制配对诊断") }
                                    TextButton(onClick = {
                                        runCatching { ctx.startActivity(AdbPairingService.notificationSettings(ctx)) }
                                    }) { Text("配对通知设置") }
                                    Hint("手动配对时，分屏保留系统配对码窗口")
                                }
                            }
                            if (pairing.busy) {
                                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = D.s8))
                            }
                            ActionButton("重新打开配对窗口") {
                                code = ""
                                AdbSettings.open(ctx)
                                AdbPairingService.start(ctx)
                            }
                        }
                        "offline" -> {
                            if (adb.busy) {
                                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = D.s8))
                            }
                            ActionButton("连接 ADB 服务", enabled = !adb.busy && adb.wirelessDebuggingEnabled) {
                                AdbAccess.reconnect(force = true)
                            }
                            Hint("若一直失败：确认系统「无线调试」开关已打开，或点下面的「重新配对」")
                            TextButton(
                                onClick = rePair,
                                enabled = !shareUp && !adb.busy,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("重新配对") }
                        }
                        else -> {
                            ActionButton("重新连接", enabled = !adb.busy) {
                                AdbAccess.reconnect(force = true)
                            }
                            TextButton(
                                onClick = rePair,
                                enabled = !shareUp && !adb.busy,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("重新配对") }
                        }
                    }
                }
            }
        }
            },
            right = {
        SectionCard(title = "共享会话") {
            StatusRow(
                label = "状态",
                value = sessionStatusText(shareUp, shareBusy, session.clientCount),
                valueColor = when {
                    shareUp -> AppTheme.stateConnected
                    shareBusy -> AppTheme.stateConnecting
                    else -> scheme.onSurface
                },
            )
            if (shareBusy) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = D.s8))
            }
            AnimatedVisibility(
                visible = shareUp,
                enter = rowEnter + expandVertically(tween(Motion.ENTER, easing = Motion.EASE)),
                exit = rowExit + shrinkVertically(tween(Motion.EXIT, easing = Motion.EASE_EXIT)),
            ) {
                Column {
                    StatusRow("接口", session.interfaceName.ifBlank { "—" })
                    StatusRow(
                        label = "流量",
                        value = "↑ ${Traffic.format(session.traffic.up)}  ↓ ${Traffic.format(session.traffic.down)}",
                    )
                    StatusRow(
                        label = "速率",
                        value = "↑ ${Traffic.formatSpeed(session.speed.up)}  ↓ ${Traffic.formatSpeed(session.speed.down)}",
                    )
                }
            }
            AnimatedVisibility(
                visible = session.detail.isNotBlank() && !shareUp && session.lastError.isBlank(),
                enter = rowEnter,
                exit = rowExit,
            ) {
                Text(
                    text = session.detail,
                    color = scheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = D.s4),
                )
            }
            AnimatedVisibility(
                visible = session.lastError.isNotBlank(),
                enter = rowEnter + expandVertically(tween(Motion.MICRO)),
                exit = rowExit + shrinkVertically(tween(90)),
            ) {
                Text(
                    text = session.lastError,
                    color = scheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = D.s4),
                )
            }

            if (!portMode && adb.connected) {
                val shareTransition = swapTransition()
                AnimatedContent(
                    targetState = shareUp,
                    transitionSpec = { shareTransition },
                    label = "share-action",
                ) { up ->
                    Column {
                        if (up) {
                            ActionButton("停止共享") { SessionService.stop(ctx) }
                        } else {
                            ActionButton(
                                text = if (shareBusy) "正在开启…" else "开始共享",
                                enabled = vpnConnected && !shareBusy && customNodeReady,
                            ) { SessionService.start(ctx) }
                            AnimatedVisibility(
                                visible = !vpnConnected,
                                enter = rowEnter + expandVertically(tween(Motion.MICRO)),
                                exit = rowExit + shrinkVertically(tween(90)),
                            ) {
                                Hint("需要先在连接页连上 VPN")
                            }
                            AnimatedVisibility(
                                visible = vpnConnected && !customNodeReady,
                                enter = rowEnter + expandVertically(tween(Motion.MICRO)),
                                exit = rowExit + shrinkVertically(tween(90)),
                            ) {
                                Hint("共享仅支持自定义节点：请在节点页选一个自定义节点")
                            }
                            AnimatedVisibility(
                                visible = vpnConnected && customNodeReady && !batteryOk,
                                enter = rowEnter + expandVertically(tween(Motion.MICRO)),
                                exit = rowExit + shrinkVertically(tween(90)),
                            ) {
                                Column {
                                    Hint("建议允许后台运行：手机放一边几分钟后系统会杀掉 App，共享随之中断")
                                    TextButton(
                                        onClick = {
                                            runCatching {
                                                ctx.startActivity(
                                                    Intent(
                                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                        Uri.parse("package:" + ctx.packageName),
                                                    ),
                                                )
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) { Text("去设置省电策略") }
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(D.gap))

        SectionCard(title = "说明") {
            Text(
                text = "• 共享期间系统热点会保持开启，停止共享时自动关闭。\n" +
                    "• 共享依赖无线 ADB：USB 调试关闭不影响，但无线调试关闭后会断开。\n" +
                    "• 设备连接热点后无需任何配置，走本机 VPN 出网（分应用代理不生效）。",
                color = scheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
            },
        )
        Spacer(Modifier.height(D.gap))
    }
}

/** 三步进度：配对无线调试 → 连接 ADB → 开始共享。完成的步骤打勾，当前步骤高亮。 */
@Composable
private fun ShareSteps(paired: Boolean, connected: Boolean, sharing: Boolean, portMode: Boolean) {
    val done = listOf(paired, connected, sharing)
    val labels = listOf("配对", "连接", "共享")
    val current = done.indexOfFirst { !it }.let { if (it < 0) labels.lastIndex else it }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        labels.forEachIndexed { i, label ->
            StepChip(
                index = i,
                label = label,
                done = done[i],
                current = !portMode && i == current,
            )
            if (i < labels.lastIndex) {
                Box(
                    Modifier
                        .padding(horizontal = D.s4)
                        .height(2.dp)
                        .weight(1f)
                        .background(
                            if (done[i]) AppTheme.stateConnected else MaterialTheme.colorScheme.outlineVariant,
                        ),
                )
            }
        }
    }
    if (portMode) {
        Text(
            text = "端口模式下无法共享（没有 VPN 接口）",
            color = AppTheme.stateConnecting,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(top = D.s8),
        )
    }
}

@Composable
private fun StepChip(index: Int, label: String, done: Boolean, current: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val circleColor by animateColorAsState(
        targetValue = when {
            done -> AppTheme.stateConnected
            current -> scheme.primary
            else -> scheme.surfaceContainerHigh
        },
        animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
        label = "step-color-$index",
    )
    val textColor = when {
        done -> AppTheme.stateConnected
        current -> scheme.primary
        else -> scheme.onSurfaceVariant
    }
    // 圆点里的序号会随系统字号变大，直径也跟着放大，否则数字被圆裁掉
    val dot = 24.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(dot)
                .background(circleColor, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (done) "✓" else "${index + 1}",
                style = MaterialTheme.typography.labelMedium,
                color = if (done || current) Color.White else scheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = textColor,
            maxLines = 1,
            modifier = Modifier.padding(top = D.s4),
        )
    }
}

private fun adbStatusText(
    paired: Boolean,
    connected: Boolean,
    busy: Boolean,
    pairing: Boolean,
    wirelessOff: Boolean,
): String = when {
    connected -> "已连接"
    wirelessOff -> "无线调试已关闭"
    pairing -> "配对中"
    busy -> "连接中…"
    paired -> "已配对，未连接"
    else -> "未配对"
}

/**
 * 无线调试关闭时的醒目提示：共享完全依赖这条 ADB 通道，不能只给一行小字。
 */
@Composable
private fun WirelessOffNotice(onOpenSettings: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = D.s8)
            .background(scheme.errorContainer, MaterialTheme.shapes.small)
            .padding(D.cardPad),
    ) {
        Text(
            text = "无线调试已关闭",
            color = scheme.onErrorContainer,
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            text = "重启手机后系统会关掉无线调试，共享靠它建 ADB 通道。打开后回到这里点「连接 ADB 服务」。",
            color = scheme.onErrorContainer,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = D.s4),
        )
        TextButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
            Text("打开无线调试设置")
        }
    }
}

private fun sessionStatusText(up: Boolean, busy: Boolean, clients: Int): String = when {
    up -> if (clients > 0) "共享中 · $clients 台设备" else "共享中 · 等待设备"
    busy -> "正在开启…"
    else -> "未开启"
}

/** 状态行：值随数据变化淡入淡出，颜色也做渐变（连接/告警/常态）。 */
@Composable
private fun StatusRow(label: String, value: String, valueColor: Color = Color.Unspecified) {
    val scheme = MaterialTheme.colorScheme
    val target = if (valueColor == Color.Unspecified) scheme.onSurface else valueColor
    val color by animateColorAsState(
        targetValue = target,
        animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
        label = "status-row-color",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = D.s4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = scheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.widthIn(min = 56.dp),
        )
        AnimatedValueText(
            text = value,
            color = color,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(start = D.s8)
                .weight(1f),
        )
    }
}

/** 共享页自动重连的节流锚点（文件级：切页重建 remember 不至于丢）。 */
private var lastAutoReconnectAt = 0L

/** 后台杀进程是共享中断的头号原因：检查 App 是否在系统电池优化白名单里。 */
/** 通知未开启时，带输入框的配对通知发不出来（国内 ROM 可能默认拒绝通知权限）。 */
private fun notificationsEnabled(ctx: Context): Boolean =
    ctx.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true

private fun isIgnoringBatteryOptimizations(ctx: Context): Boolean =
    ctx.getSystemService(PowerManager::class.java)
        ?.isIgnoringBatteryOptimizations(ctx.packageName) == true

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = D.s4),
    )
}

/** 整行操作按钮：M3 FilledTonalButton，禁用时自动降透明度并取消点击；按压缩放反馈。 */
@Composable
private fun ActionButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    val (source, press) = rememberPressScale()
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        interactionSource = source,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = D.s8)
            .then(press),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}
