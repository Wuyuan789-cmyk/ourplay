@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.callacat.ourplay.ui.screens

import android.content.Intent
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.clickable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.window.core.layout.WindowWidthSizeClass
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.callacat.ourplay.R
import com.callacat.ourplay.Haptics
import com.callacat.ourplay.ui.components.AdaptiveTwoPane
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.components.LocalTopBarInset
import com.callacat.ourplay.ui.theme.AnimatedSpeedText
import com.callacat.ourplay.ui.theme.AnimatedValueText
import com.callacat.ourplay.ui.theme.AppReduceMotion
import com.callacat.ourplay.ui.theme.AppTheme
import com.callacat.ourplay.ui.theme.Motion
import com.callacat.ourplay.ui.theme.rememberPressScale
import com.callacat.ourplay.ui.theme.swapTransition
import dev.shizzi.AdbPairingService
import dev.shizzi.AdbSettings
import dev.shizzi.ClientInfo
import dev.shizzi.SessionService
import dev.shizzi.SessionUiState
import dev.shizzi.Traffic
import dev.shizzi.UiStatus
import dev.shizzi.adb.AdbAccess

/**
 * 共享页（FlClash 仪表盘卡版式）。
 *
 * 一张主卡：24dp 状态图标 + 状态标题/说明 → 三步进度 → 当前阶段唯一的主操作；
 * 共享中/暂停时在主卡内嵌双 tile 速率卡（↓/↑ 瞬时 + 累计）；设备列表单独成卡
 * （FlClash 连接列表同款：设备类型井 + 名称/IP + 右侧流量）。次要操作（重新配对）
 * 收进底部一行安静的 TextButton。
 *
 * 配对只走一条路：LAUNCH_ADJACENT + 分区边界把系统无线调试页拉到上半屏，
 * 本应用留在下半屏；「分屏打开无线调试」同样走分屏，开完开关回来自动连。
 * MIUI/HyperOS 需要先允许「后台弹出界面」，否则系统静默忽略分屏请求。
 */
@Composable
fun HotspotScreen(
    portMode: Boolean,
    vpnConnected: Boolean,
    /** 是否已选中自定义节点或开启自动选优（共享仅支持自定义节点路径）。 */
    customNodeReady: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val adb by AdbAccess.state.collectAsState()
    val pairing by AdbPairingService.state.collectAsState()
    val session by SessionService.liveState.collectAsState()

    val shareUp = session.status == UiStatus.CONNECTED
    val sharePaused = session.status == UiStatus.PAUSED
    val shareBusy = session.status == UiStatus.LOADING
    val pairingStage = !adb.paired || pairing.active
    // 点过「开始共享」后的短窗口内错误才算「这次尝试的失败」；更早的旧错误不再展示
    var lastShareClickAt by remember { mutableLongStateOf(0L) }
    val shareErrorFresh = lastShareClickAt > 0 &&
        SystemClock.elapsedRealtime() - lastShareClickAt < 10_000L
    val showShareError = session.lastError.isNotBlank() &&
        (shareBusy || session.status == UiStatus.ERROR || shareErrorFresh)

    // 已配对未连接时自动重连：进程被杀重开/无线调试刚打开（分屏开完开关回来）免手点。
    // 节流 15s：reconnect 失败→busy 翻转会重触发本 effect，不节流会无限循环。
    LaunchedEffect(adb.paired, adb.connected, adb.busy, adb.wirelessDebuggingEnabled) {
        if (portMode || pairingStage || adb.connected || adb.busy || !adb.wirelessDebuggingEnabled) return@LaunchedEffect
        val now = SystemClock.elapsedRealtime()
        if (now - lastAutoReconnectAt < 15_000L) return@LaunchedEffect
        lastAutoReconnectAt = now
        AdbAccess.reconnect()
    }

    // 配对入口：打开独立的 PairingActivity（独立 taskAffinity）——它负责拉起分屏无线调试页、
    // 输码、成功回主界面、以及清理分屏残留；主界面任务不参与分屏
    val openPairing: () -> Unit = {
        ctx.startActivity(Intent(ctx, com.callacat.ourplay.PairingActivity::class.java))
    }
    val rePair: () -> Unit = {
        AdbAccess.forgetPairing()
        openPairing()
    }

    val wirelessOff = !portMode && !adb.wirelessDebuggingEnabled
    val stage = when {
        portMode -> HotspotStage.Port
        wirelessOff -> HotspotStage.WirelessOff
        pairingStage -> HotspotStage.Pair
        !adb.connected -> HotspotStage.ConnectAdb
        shareUp -> HotspotStage.Sharing
        sharePaused -> HotspotStage.Paused
        else -> HotspotStage.Ready
    }

    val nightStroke = if (AppTheme.isNight) BorderStroke(1.dp, scheme.outlineVariant) else null

    // 设备详情（点「连接的设备」某一行进入）：与列表行之间做共享元素过渡；
    // 平板/横屏（expanded）时详情直接进右栏，不再全屏切换
    val expanded = currentWindowAdaptiveInfo().windowSizeClass.windowWidthSizeClass == WindowWidthSizeClass.EXPANDED
    var detailIp by rememberSaveable { mutableStateOf<String?>(null) }
    val detailClient = detailIp?.let { ip -> session.clients.firstOrNull { it.ip == ip } }
    // 设备掉线/共享停止后详情页没有数据可展示，直接退回列表
    LaunchedEffect(detailClient == null) { if (detailClient == null) detailIp = null }

    SharedTransitionLayout(modifier = modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = if (expanded) null else detailClient,
            label = "device-detail",
            transitionSpec = {
                fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) togetherWith
                    fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT))
            },
        ) { detail ->
            if (detail != null) {
                DeviceDetailScreen(
                    client = detail,
                    onBack = { detailIp = null },
                    modifier = Modifier.sharedElement(
                        sharedContentState = rememberSharedContentState(key = "device-${detail.ip}"),
                        animatedVisibilityScope = this,
                    ),
                )
            } else {
    val listScope: AnimatedVisibilityScope = this
    Column(
        modifier = Modifier
            .fillMaxSize()
            // 分屏 + 键盘时窗口很矮：给输入法留出空间，别让输入框和按钮被压在键盘下
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = D.screenHFor(LocalConfiguration.current.screenWidthDp.dp)),
    ) {
        Spacer(Modifier.height(D.gap + LocalTopBarInset.current))

        // 横屏/平板（expanded）：主卡与设备列表并排；竖屏保持上下堆叠
        AdaptiveTwoPane(
            left = {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerLow),
                border = nightStroke,
            ) {
                Column(Modifier.fillMaxWidth().padding(D.cardPad)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        HotspotBadge(stage, busy = shareBusy || adb.busy)
                        Spacer(Modifier.width(D.s8))
                        Column(Modifier.weight(1f)) {
                            val title = when (stage) {
                                HotspotStage.Port -> "端口模式"
                                HotspotStage.WirelessOff -> "无线调试未开启"
                                HotspotStage.Pair -> "分屏配对"
                                HotspotStage.ConnectAdb -> "连接 ADB 服务"
                                HotspotStage.Sharing -> "共享中"
                                HotspotStage.Paused -> "共享已暂停"
                                HotspotStage.Ready -> "准备共享"
                            }
                            val titleColor by animateColorAsState(
                                targetValue = when (stage) {
                                    HotspotStage.Sharing -> AppTheme.stateConnected
                                    HotspotStage.Paused -> AppTheme.stateConnecting
                                    HotspotStage.WirelessOff -> scheme.error
                                    else -> scheme.onSurface
                                },
                                animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
                                label = "share-headline-color",
                            )
                            val textSwap = swapTransition()
                            AnimatedContent(
                                targetState = title,
                                transitionSpec = { textSwap },
                                label = "share-headline",
                            ) { text ->
                                Text(
                                    text = text,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = titleColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            val subtitle = when (stage) {
                                HotspotStage.Port -> "端口模式没有 VPN 接口，共享不可用"
                                HotspotStage.WirelessOff -> "分屏打开无线调试，开完回来自动连接"
                                HotspotStage.Pair -> "第一步 · 分屏配对无线调试"
                                HotspotStage.ConnectAdb -> "第二步 · 无线调试打开后会自动连接"
                                HotspotStage.Sharing -> {
                                    val count = maxOf(session.clientCount, session.clients.size)
                                    val state = if (count > 0) "$count 台设备已连接" else "等待设备连接"
                                    val iface = session.interfaceName
                                    if (iface.isNotBlank()) "$state · $iface" else state
                                }
                                HotspotStage.Paused -> "VPN 已断开，热点保持；重连后自动继续"
                                HotspotStage.Ready -> "第三步 · 点下方开始共享"
                            }
                            Spacer(Modifier.height(2.dp))
                            AnimatedContent(
                                targetState = subtitle,
                                transitionSpec = { textSwap },
                                label = "share-subtitle",
                            ) { text ->
                                Text(
                                    text = text,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(D.s16))

                    ShareSteps(
                        paired = adb.paired,
                        connected = adb.connected,
                        sharing = shareUp || sharePaused,
                        portMode = portMode,
                    )

                    Spacer(Modifier.height(D.s16))

                    val reduceStage = AppReduceMotion
                    val stageTransition = if (reduceStage) {
                        fadeIn(tween(90)) togetherWith fadeOut(tween(60))
                    } else {
                        (fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) +
                            slideInVertically(tween(Motion.ENTER, easing = Motion.EASE)) { it / 14 }) togetherWith
                            (fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) +
                                slideOutVertically(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) { -it / 14 })
                    }
                    // 配对 → 连接 → 共享：每一步的操作区都做过渡，分屏回来时状态变化不硬切
                    AnimatedContent(
                        targetState = stage,
                        transitionSpec = { stageTransition },
                        label = "share-stage-actions",
                    ) { current ->
                        Column(Modifier.fillMaxWidth()) {
                            when (current) {
                                HotspotStage.Port -> Hint("请先在「设置 → 连接模式」切回 VPN 模式。")
                                HotspotStage.WirelessOff -> ActionButton("分屏打开无线调试") { openPairing() }
                                HotspotStage.Pair -> {
                                    // 每次回到前台重查：用户去权限页授权后返回，提示要立即消失
                                    var blocked by remember { mutableStateOf<Boolean?>(AdbSettings.backgroundPopupBlocked(ctx)) }
                                    val lifecycleOwner = ctx as? androidx.lifecycle.LifecycleOwner
                                    if (lifecycleOwner != null) {
                                        androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
                                            val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
                                                if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                                                    blocked = AdbSettings.backgroundPopupBlocked(ctx)
                                                }
                                            }
                                            lifecycleOwner.lifecycle.addObserver(obs)
                                            onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
                                        }
                                    }
                                    ActionButton("分屏配对") { openPairing() }
                                    if (blocked == true) {
                                        Hint("系统会静默忽略分屏请求：先允许「后台弹出界面」权限")
                                        TextButton(
                                            onClick = { AdbSettings.openPermEditor(ctx) },
                                            modifier = Modifier.fillMaxWidth(),
                                        ) { Text("去开启后台弹出界面") }
                                    }
                                }
                                HotspotStage.ConnectAdb -> {
                                    if (adb.busy) {
                                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = D.s8))
                                    }
                                    ActionButton("连接 ADB 服务", enabled = !adb.busy) {
                                        AdbAccess.reconnect(force = true)
                                    }
                                    if (adb.error.isNotBlank()) {
                                        Text(
                                            text = adb.error,
                                            color = scheme.error,
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.padding(top = D.s4),
                                        )
                                    }
                                    Hint("无线调试打开后回本页会自动连接")
                                }
                                HotspotStage.Sharing, HotspotStage.Paused -> {
                                    ShareStats(session)
                                    if (current == HotspotStage.Paused) {
                                        Hint("重新连接 VPN 后会自动恢复分享；热点保持开启")
                                    }
                                    // 文案如实描述行为：stop() 是 finishSession(closeHotspot = true)，
                                    // 共享停止的同时会把系统热点一起关掉
                                    ActionButton("停止共享并关闭热点") { SessionService.stop(ctx) }
                                }
                                HotspotStage.Ready -> {
                                    if (shareBusy) {
                                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = D.s8))
                                    }
                                    ActionButton(
                                        text = if (shareBusy) "正在开启…" else "开始共享",
                                        enabled = vpnConnected && !shareBusy && customNodeReady,
                                    ) {
                                        lastShareClickAt = SystemClock.elapsedRealtime()
                                        SessionService.start(ctx)
                                    }
                                    if (!vpnConnected) Hint("需要先在连接页连上 VPN")
                                    if (vpnConnected && !customNodeReady) {
                                        Hint("共享仅支持自定义节点：请在节点页选一个自定义节点或开启自动选优")
                                    }
                                }
                            }
                        }
                    }

                    // lastError 是 TetherSession 异常停止后的终态：只在真正尝试共享或刚失败时展示
                    AnimatedVisibility(
                        visible = showShareError,
                        enter = fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) +
                            expandVertically(tween(Motion.ENTER, easing = Motion.EASE)),
                        exit = fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) +
                            shrinkVertically(tween(Motion.EXIT, easing = Motion.EASE_EXIT)),
                    ) {
                        ErrorNote(shareErrorSummary(session.lastError))
                    }

                    // 次要操作收进一行安静的文字按钮（FlClash：主卡只留主操作）
                    Row(horizontalArrangement = Arrangement.spacedBy(D.s8)) {
                        if (!portMode && adb.wirelessDebuggingEnabled && !pairingStage && !shareUp && !sharePaused && !adb.busy) {
                            TextButton(onClick = rePair) { Text("重新配对") }
                        }
                    }
                }
            }
            },
            right = {
                val paneDetail = detailClient
                if (expanded && paneDetail != null) {
                    // 平板：设备详情占据右栏，左侧列表继续可见（点别的设备直接切换）
                    DeviceDetailScreen(
                        client = paneDetail,
                        onBack = { detailIp = null },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    if (!portMode && adb.connected &&
                        (session.clients.isNotEmpty() || shareUp || sharePaused)
                    ) {
                        DevicesCard(
                            session = session,
                            onDeviceClick = { detailIp = it.ip },
                            transitionScope = this@SharedTransitionLayout,
                            visibilityScope = listScope,
                        )
                    } else {
                        Hint("共享开始后，这里会列出已连接的设备")
                    }
                }
            },
        )

        Spacer(Modifier.height(D.gap))
    }
            }
        }
    }
}

private enum class HotspotStage { Port, WirelessOff, Pair, ConnectAdb, Ready, Sharing, Paused }

/** 状态图标：与其它页面同款 24dp 图标（状态色）；忙碌时换成 20dp 转圈。 */
@Composable
private fun HotspotBadge(stage: HotspotStage, busy: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val tint = when (stage) {
        HotspotStage.Sharing -> AppTheme.stateConnected
        HotspotStage.Paused -> AppTheme.stateConnecting
        HotspotStage.WirelessOff -> scheme.error
        else -> scheme.primary
    }
    if (busy) {
        CircularProgressIndicator(
            modifier = Modifier.size(20.dp),
            strokeWidth = 2.dp,
            color = tint,
        )
    } else {
        Icon(
            painter = painterResource(
                if (stage == HotspotStage.Pair) R.drawable.ic_vpn_key else R.drawable.ic_tab_tethering,
            ),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(D.icon),
        )
    }
}

/** FlClash 双 tile 速率卡：↓ / ↑ 各一块（瞬时速率 + 会话累计）。 */
@Composable
private fun ShareStats(session: SessionUiState) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = D.s4),
        horizontalArrangement = Arrangement.spacedBy(D.s8),
    ) {
        StatTile(
            label = "下载",
            bytesPerSec = session.speed.down,
            sub = "累计 ${Traffic.format(session.traffic.down)}",
            modifier = Modifier.weight(1f),
        )
        StatTile(
            label = "上传",
            bytesPerSec = session.speed.up,
            sub = "累计 ${Traffic.format(session.traffic.up)}",
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun StatTile(
    label: String,
    bytesPerSec: Long,
    sub: String,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.small)
            .background(scheme.surfaceContainerHigh)
            .padding(horizontal = D.s12, vertical = D.s12),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = scheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(D.s4))
        // 速率读数是「滚上去」的（spring 补间 + 每帧格式化），不是整数跳变
        AnimatedSpeedText(
            bytesPerSec = bytesPerSec,
            format = Traffic::formatSpeed,
            style = MaterialTheme.typography.titleMedium,
            color = scheme.onSurface,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(2.dp))
        AnimatedValueText(
            text = sub,
            style = MaterialTheme.typography.labelMedium,
            color = scheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ErrorNote(text: String) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = D.s12),
        shape = MaterialTheme.shapes.small,
        color = scheme.errorContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = D.s12, vertical = D.s8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_info),
                contentDescription = null,
                tint = scheme.onErrorContainer,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(D.s8))
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onErrorContainer,
            )
        }
    }
}

/** 连接的设备卡：FlClash 连接列表（头部 + 48dp 行 + 68dp 缩进分隔线）。 */
@Composable
private fun DevicesCard(
    session: SessionUiState,
    onDeviceClick: (ClientInfo) -> Unit = {},
    transitionScope: SharedTransitionScope? = null,
    visibilityScope: AnimatedVisibilityScope? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val nightStroke = if (AppTheme.isNight) BorderStroke(1.dp, scheme.outlineVariant) else null
    val count = maxOf(session.clientCount, session.clients.size)
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerLow),
        border = nightStroke,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = D.s16, end = D.s16, top = D.s16, bottom = D.s12),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_devices),
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(D.icon),
                )
                Spacer(Modifier.width(D.s8))
                Text(
                    text = "连接的设备",
                    style = MaterialTheme.typography.titleMedium,
                    color = scheme.onSurface,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = "$count 台",
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                )
            }
            HorizontalDivider(color = scheme.outlineVariant)
            if (session.clients.isEmpty()) {
                WaitingDevices()
            } else {
                session.clients.forEachIndexed { idx, client ->
                    ClientRow(
                        client = client,
                        modifier = if (transitionScope != null && visibilityScope != null) {
                            with(transitionScope) {
                                Modifier.sharedElement(
                                    sharedContentState = rememberSharedContentState(key = "device-${client.ip}"),
                                    animatedVisibilityScope = visibilityScope,
                                )
                            }
                        } else {
                            Modifier
                        },
                        onClick = { onDeviceClick(client) },
                    )
                    if (idx != session.clients.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 68.dp),
                            color = scheme.outlineVariant,
                        )
                    }
                }
            }
            if (session.clients.size < session.clientCount) {
                Text(
                    text = "仅显示已产生流量的设备（共 ${session.clientCount} 台已连接）",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = D.s16, end = D.s16, top = D.s8, bottom = D.s12),
                )
            }
        }
    }
}

/** 共享中但还没有设备产生流量：卡内空态（FlClash NullStatus 紧凑版）。 */
@Composable
private fun WaitingDevices() {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = D.s16, vertical = D.s24),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(scheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_devices),
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.height(D.s8))
        Text(
            text = "等待设备连接",
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurface,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = "把设备连到本机热点，流量会自动经 VPN 转发",
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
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
                done = done[i] && !portMode,
                current = !portMode && i == current,
            )
            if (i < labels.lastIndex) {
                val lineColor by animateColorAsState(
                    targetValue = if (done[i] && !portMode) AppTheme.stateConnected
                    else MaterialTheme.colorScheme.outlineVariant,
                    animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
                    label = "step-line-$i",
                )
                Box(
                    Modifier
                        .padding(horizontal = D.s4)
                        .height(2.dp)
                        .weight(1f)
                        .background(lineColor),
                )
            }
        }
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
            val stepTextTransition = if (AppReduceMotion) {
                fadeIn(tween(Motion.MICRO)) togetherWith fadeOut(tween(Motion.MICRO))
            } else {
                (fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) +
                    scaleIn(initialScale = 0.4f, animationSpec = tween(Motion.ENTER, easing = Motion.EASE))) togetherWith
                    (fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) +
                        scaleOut(targetScale = 0.4f, animationSpec = tween(Motion.EXIT, easing = Motion.EASE_EXIT)))
            }
            AnimatedContent(
                targetState = done,
                transitionSpec = { stepTextTransition },
                label = "step-chip-$index",
            ) { isDone ->
                Text(
                    text = if (isDone) "✓" else "${index + 1}",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (done || current) Color.White else scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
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

/** 错误原文里的异常名对用户没意义，映射成一句能行动的话；原文只进 vpn.log（诊断日志可导出）。 */
private fun shareErrorSummary(raw: String): String = when {
    raw.contains("无线调试", ignoreCase = false) -> "无线调试不可用：用上面的「分屏打开无线调试」把开关打开"
    raw.contains("VPN", ignoreCase = true) -> "VPN 通道异常：请先在连接页连上 VPN 再开始共享"
    raw.contains("Permission", ignoreCase = true) || raw.contains("ADB", ignoreCase = true) -> "ADB 连接不可用：确认无线调试已打开，必要时重新配对"
    raw.contains("hotspot", ignoreCase = true) || raw.contains("Downstream", ignoreCase = true) || raw.contains("热点", ignoreCase = false) -> "热点操作失败：系统拒绝开启或保持热点，可重试或在系统设置里手动开热点"
    raw.contains("verifyUpstream", ignoreCase = true) -> "热点出口切换失败：系统没有把上游切到 VPN，重试一次"
    else -> "共享失败"
}

private val OUI_KINDS = mapOf(
        "F01898" to "手机", // Xiaomi/Redmi
        "640980" to "手机",
        "002564" to "手机", // Samsung
        "AC3743" to "手机", // Huawei/Honor
        "A42BB0" to "手机",
        "24E9B3" to "手机", // OPPO
        "681D7B" to "手机", // vivo
        "B0C5CA" to "手机", // OnePlus
        "F4C248" to "手机", // Realme
        "AC84C6" to "电脑", // Apple Mac
        "000C29" to "电脑", // VMware
        "000569" to "电脑", // Intel
        "00266C" to "电脑", // Dell
        "005056" to "电脑", // VMware
        "080027" to "电脑", // VirtualBox
        "0003FF" to "电脑", // Microsoft
        "002590" to "电脑", // Lenovo
        "001B24" to "电脑", // ASUS
        "001372" to "电脑", // Gigabyte
        "0013CE" to "电脑", // ASRock
)

private fun deviceKind(mac: String): String {
    val normalized = mac.uppercase().replace(":", "")
    return OUI_KINDS[normalized.take(6)] ?: "设备"
}

@Composable
private fun ClientRow(
    client: ClientInfo,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    // 新设备入列：淡入 + 轻微上移（reduce-motion 只保留快速淡入）
    var appeared by remember(client.ip) { mutableStateOf(false) }
    LaunchedEffect(client.ip) { appeared = true }
    val enterSpec = tween<Float>(
        if (AppReduceMotion) Motion.MICRO else Motion.ENTER,
        easing = Motion.EASE,
    )
    val alpha by animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = enterSpec,
        label = "client-enter-alpha",
    )
    val rise by animateFloatAsState(
        targetValue = if (appeared || AppReduceMotion) 0f else 24f,
        animationSpec = enterSpec,
        label = "client-enter-rise",
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                this.alpha = alpha
                translationY = rise
            }
            .then(
                if (onClick != null) Modifier.clickable { onClick() } else Modifier,
            )
            .padding(horizontal = D.s16, vertical = D.s12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 设备类型井（FlClash 连接行协议井同款：40dp 圆角方块）
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(MaterialTheme.shapes.small)
                .background(scheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = deviceKind(client.mac),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = scheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(D.s12))
        Column(Modifier.weight(1f)) {
            Text(
                text = client.hostname.ifBlank { client.ip.ifBlank { "未知设备" } },
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (client.hostname.isNotBlank() && client.ip.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = client.ip,
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(D.s8))
        Column(horizontalAlignment = Alignment.End) {
            // 每台设备每 1s 更新一次流量：这里刻意不用 AnimatedValueText ——
            // N 台设备就是每秒 N 次 AnimatedContent 过渡，是共享页最没必要的开销
            Text(
                text = "↓ ${Traffic.format(client.down)}  ↑ ${Traffic.format(client.up)}",
                color = scheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
            )
            if (client.speedDown > 0 || client.speedUp > 0) {
                Text(
                    text = "↓ ${Traffic.formatSpeed(client.speedDown)}  ↑ ${Traffic.formatSpeed(client.speedUp)}",
                    color = scheme.onSurface,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                )
            } else if (client.idleMs > 0) {
                Text(
                    text = "空闲 ${client.idleMs / 1000}s",
                    color = scheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 共享页自动重连的节流锚点（文件级：切页重建 remember 不至于丢）。 */
private var lastAutoReconnectAt = 0L

@Composable
internal fun Hint(text: String) {
    Text(
        text = text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = D.s4),
    )
}

/** 整行主操作按钮：M3 FilledTonalButton，禁用时自动降透明度并取消点击；按压缩放反馈。 */
@Composable
internal fun ActionButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val (source, press) = rememberPressScale()
    FilledTonalButton(
        onClick = {
            Haptics.tick(ctx)
            onClick()
        },
        enabled = enabled,
        interactionSource = source,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = D.s8)
            .heightIn(min = 48.dp)
            .then(press),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}
