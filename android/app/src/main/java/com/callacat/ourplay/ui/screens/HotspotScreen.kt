package com.callacat.ourplay.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.components.SectionCard
import com.callacat.ourplay.ui.theme.AnimatedValueText
import com.callacat.ourplay.ui.theme.AppTheme
import com.callacat.ourplay.ui.theme.Motion
import com.callacat.ourplay.ui.theme.rememberPressScale
import com.callacat.ourplay.ui.theme.swapTransition
import dev.shizzi.AdbPairingService
import dev.shizzi.AdbSettings
import dev.shizzi.ClientInfo
import dev.shizzi.SessionService
import dev.shizzi.Traffic
import dev.shizzi.UiStatus
import dev.shizzi.adb.AdbAccess

/**
 * 共享页：分屏配对 → 连接 ADB → 开始共享。
 *
 * 配对只走一条路：点「分屏配对」后用 LAUNCH_ADJACENT + 分区边界把系统无线调试页拉到上半屏，
 * 本应用留在下半屏；在系统页点「使用配对码配对设备」，配对码弹窗留在上边，本页输入 6 位码，
 * 满 6 位自动提交。MIUI/HyperOS 需要先允许「后台弹出界面」，否则系统静默忽略分屏请求。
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
    val adb by AdbAccess.state.collectAsState()
    val pairing by AdbPairingService.state.collectAsState()
    val session by SessionService.liveState.collectAsState()
    var code by remember { mutableStateOf("") }
    var submittedCode by remember { mutableStateOf<String?>(null) }
    var submittedRevision by remember { mutableStateOf(-1L) }

    // 共享期间手机被放到一边，是系统省电杀进程的高发场景：给电池优化白名单引导。
    var batteryOk by remember { mutableStateOf(isIgnoringBatteryOptimizations(ctx)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) batteryOk = isIgnoringBatteryOptimizations(ctx)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val shareUp = session.status == UiStatus.CONNECTED
    val shareBusy = session.status == UiStatus.LOADING
    val pairingStage = !adb.paired || pairing.active
    // 点过「开始共享」后的短窗口内错误才算「这次尝试的失败」；更早的旧错误不再展示
    var lastShareClickAt by remember { mutableStateOf(0L) }
    val shareAttemptFresh = remember(session.lastError) {
        lastShareClickAt > 0 && android.os.SystemClock.elapsedRealtime() - lastShareClickAt < 10_000L
    }

    // 配对码满 6 位自动提交一次：失败后 busy 翻回 false 不能再自动重提（否则 30ms 一次连打），
    // 只有改码或端口变了（revision 递增，说明重新发现了当前配对端口）才允许再次自动提交
    LaunchedEffect(code, pairing.active, pairing.busy, pairing.revision) {
        if (code.length < 6) { submittedCode = null; return@LaunchedEffect }
        if (!pairing.active || pairing.busy) return@LaunchedEffect
        if (submittedCode == code && submittedRevision == pairing.revision) return@LaunchedEffect
        submittedCode = code
        submittedRevision = pairing.revision
        AdbPairingService.submit(ctx, code)
    }

    // 已配对未连接时自动重连：进程被杀重开/无线调试刚就绪免手点。
    // 节流 15s：reconnect 失败→busy 翻转会重触发本 effect，不节流会无限循环。
    // 无线调试刚被用户打开时也会在这里自动连上，不用再手点「连接 ADB 服务」。
    LaunchedEffect(adb.paired, adb.connected, adb.busy, adb.wirelessDebuggingEnabled) {
        if (portMode || pairingStage || adb.connected || adb.busy || !adb.wirelessDebuggingEnabled) return@LaunchedEffect
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastAutoReconnectAt < 15_000L) return@LaunchedEffect
        lastAutoReconnectAt = now
        AdbAccess.reconnect()
    }

    // 分屏配对：清掉上次的码与通知，把无线调试页拉到上半屏并开始监听配对窗口
    val startSplitPair: () -> Unit = {
        code = ""
        submittedCode = null
        submittedRevision = -1L
        AdbPairingService.cancel(ctx)
        AdbSettings.open(ctx, adjacent = true)
        AdbPairingService.start(ctx)
    }
    val rePair: () -> Unit = {
        AdbAccess.forgetPairing()
        startSplitPair()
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

        SectionCard(title = "ADB 调试通道") {
            StatusRow(
                label = "状态",
                value = adbStatusText(
                    portMode = portMode,
                    paired = adb.paired,
                    connected = adb.connected,
                    busy = adb.busy,
                    pairing = pairing.active,
                ),
                valueColor = when {
                    adb.connected -> AppTheme.stateConnected
                    pairing.active || adb.busy -> AppTheme.stateConnecting
                    else -> scheme.onSurface
                },
            )

            // 无线调试关闭 = 后面每一步都做不了：状态下面先提示 + 给入口，别等点了才发现
            if (!portMode && !adb.wirelessDebuggingEnabled) {
                Text(
                    text = "系统「无线调试」已关闭，请在开发者选项里打开无线调试",
                    color = scheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = D.s4),
                )
                TextButton(
                    onClick = { AdbSettings.open(ctx) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("去开启无线调试") }
            }

            if (portMode) {
                Hint("端口模式下没有 VPN 接口，共享不可用。请先在「设置 → 连接模式」切回 VPN 模式。")
            } else if (pairingStage) {
                val blocked = remember { AdbSettings.backgroundPopupBlocked(ctx) }
                if (!adb.wirelessDebuggingEnabled) {
                    ActionButton("分屏配对", enabled = false) { startSplitPair() }
                    Hint("打开「无线调试」后才能配对")
                } else if (pairing.active) {
                    // 分屏后本页只剩半屏高：输入框和确认按钮放最上面，别的都往后排
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = it.filter(Char::isDigit).take(6) },
                        label = { Text("6 位配对码") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = D.s4),
                    )
                    ActionButton("确认配对", enabled = code.length == 6 && !pairing.busy) {
                        AdbPairingService.submit(ctx, code)
                    }
                    if (pairing.busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = D.s4))
                    Hint(pairing.status)
                    if (blocked == true) {
                        Hint("系统会静默忽略分屏请求：先允许「后台弹出界面」权限")
                        TextButton(
                            onClick = { AdbSettings.openPermEditor(ctx) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("去开启后台弹出界面") }
                    }
                    TextButton(
                        onClick = startSplitPair,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("重新分屏") }
                } else {
                    ActionButton("分屏配对") { startSplitPair() }
                    when (blocked) {
                        true -> {
                            Hint("系统会静默忽略分屏请求：先允许「后台弹出界面」权限")
                            TextButton(
                                onClick = { AdbSettings.openPermEditor(ctx) },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("去开启后台弹出界面") }
                        }
                        null -> Hint("分屏需允许「后台弹出界面」，否则会全屏打开设置页")
                        false -> Unit
                    }
                    Hint("点开后上边是无线调试页：点「使用配对码配对设备」，配对码弹窗留在上边，下边在这里输码。")
                }
            } else if (!adb.connected) {
                if (adb.busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = D.s4))
                ActionButton("连接 ADB 服务", enabled = !adb.busy && adb.wirelessDebuggingEnabled) {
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
                TextButton(
                    onClick = rePair,
                    enabled = !adb.busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("重新配对") }
            } else {
                TextButton(
                    onClick = rePair,
                    enabled = !shareUp && !adb.busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("重新配对") }
            }
        }

        Spacer(Modifier.height(D.gap))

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
            if (shareBusy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = D.s4))
            if (shareUp) {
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
            if (session.detail.isNotBlank() && !shareUp && session.lastError.isBlank()) {
                Hint(session.detail)
            }
            // lastError 是 TetherSession 异常停止后留下的终态：一直挂着会变成「ADB 已连接
            // 却报无线调试不可用」的错觉，只在真正尝试共享（LOADING）或刚失败时展示
            val showError = session.lastError.isNotBlank() &&
                (shareBusy || session.status == UiStatus.ERROR || shareAttemptFresh)
            if (showError) {
                Text(
                    text = shareErrorSummary(session.lastError),
                    color = scheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = D.s4),
                )
                var showRawError by rememberSaveable { mutableStateOf(false) }
                TextButton(onClick = { showRawError = !showRawError }) {
                    Text(if (showRawError && session.lastError.isNotBlank()) "收起错误详情" else "错误详情")
                }
                if (showRawError) {
                    SelectionContainer {
                        Text(
                            text = session.lastError,
                            color = scheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = D.s4),
                        )
                    }
                }
            }

            // 按钮常驻：没满足条件就禁用并说明差什么，别把「开始共享」藏起来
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
                            enabled = !portMode && adb.connected && vpnConnected && !shareBusy && customNodeReady,
                        ) {
                            lastShareClickAt = android.os.SystemClock.elapsedRealtime()
                            SessionService.start(ctx)
                        }
                        if (portMode) {
                            Hint("端口模式下没有 VPN 接口，共享不可用")
                        } else {
                            if (!adb.connected) {
                                Hint(
                                    if (!adb.paired) "先在上面「ADB 调试通道」完成分屏配对"
                                    else "先在上面「ADB 调试通道」连接 ADB 服务",
                                )
                            }
                            if (!vpnConnected) Hint("需要先在连接页连上 VPN")
                            if (vpnConnected && !customNodeReady) {
                                Hint("共享仅支持自定义节点：请在节点页选一个自定义节点")
                            }
                            if (adb.connected && vpnConnected && customNodeReady && !batteryOk) {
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

        if (!portMode && adb.connected && session.clients.isNotEmpty()) {
            Spacer(Modifier.height(D.gap))
            SectionCard(title = "连接的设备") {
                Text(
                    text = "流量为本次共享累计；速率每秒刷新",
                    color = scheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                session.clients.forEach { client -> ClientRow(client) }
            }
        }
        Spacer(Modifier.height(D.gap))
    }
}

/** 错误原文里的异常名对用户没意义，映射成一句能行动的话；原文收在「错误详情」里。 */
private fun shareErrorSummary(raw: String): String = when {
    raw.contains("无线调试", ignoreCase = false) -> "无线调试不可用：在开发者选项里打开无线调试后，回到上面点「连接 ADB 服务」"
    raw.contains("VPN", ignoreCase = true) -> "VPN 通道异常：请先在连接页连上 VPN 再开始共享"
    raw.contains("Permission", ignoreCase = true) || raw.contains("ADB", ignoreCase = true) -> "ADB 连接不可用：确认无线调试已打开，必要时在上面重新配对"
    raw.contains("hotspot", ignoreCase = true) || raw.contains("Downstream", ignoreCase = true) || raw.contains("热点", ignoreCase = false) -> "热点操作失败：系统拒绝开启或保持热点，可重试或在系统设置里手动开热点"
    raw.contains("verifyUpstream", ignoreCase = true) -> "热点出口切换失败：系统没有把上游切到 VPN，重试一次"
    else -> "共享失败"
}

private fun deviceKind(mac: String): String {
    val normalized = mac.uppercase().replace(":", "")
    val oui = normalized.take(6)
    val vendors = mapOf(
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
    return vendors[oui] ?: when {
        // 本地管理 MAC（第 2 字节第 2 位为 1）：随机 MAC，厂商不可知
        normalized.length >= 2 && normalized.substring(1, 2).toInt(16) and 0x02 != 0 -> "设备"
        else -> "设备"
    }
}

@Composable
private fun ClientRow(client: ClientInfo) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = D.s4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = deviceKind(client.mac),
            color = scheme.primary,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.widthIn(min = 40.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = client.ip.ifBlank { "未知 IP" },
                color = scheme.onSurface,
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = client.mac.takeIf { it.isNotBlank() } ?: "MAC 不可见",
                color = scheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = "↓ ${Traffic.format(client.down)}  ↑ ${Traffic.format(client.up)}",
                color = scheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            if (client.speedDown > 0 || client.speedUp > 0) {
                Text(
                    text = "↓ ${Traffic.formatSpeed(client.speedDown)}  ↑ ${Traffic.formatSpeed(client.speedUp)}",
                    color = scheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (client.idleMs > 0) {
                Text(
                    text = "空闲 ${client.idleMs / 1000}s",
                    color = scheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
    HorizontalDivider(
        modifier = Modifier.fillMaxWidth(),
        color = scheme.outlineVariant,
        thickness = 0.5.dp,
    )
}

private fun adbStatusText(
    portMode: Boolean,
    paired: Boolean,
    connected: Boolean,
    busy: Boolean,
    pairing: Boolean,
): String = when {
    portMode -> "端口模式"
    !paired -> if (pairing) "配对中" else "未配对"
    !connected -> if (busy) "连接中…" else "已配对，未连接"
    else -> "已连接"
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

private fun isIgnoringBatteryOptimizations(ctx: android.content.Context): Boolean =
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
