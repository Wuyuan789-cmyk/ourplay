package com.callacat.ourplay.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.components.SectionCard
import com.callacat.ourplay.ui.theme.AppTheme
import dev.shizzi.AdbPairingService
import dev.shizzi.AdbSettings
import dev.shizzi.SessionService
import dev.shizzi.Traffic
import dev.shizzi.UiStatus
import dev.shizzi.adb.AdbAccess

/**
 * 共享页：把本机 VPN 共享给热点设备。
 *
 * 链路：热点设备 → 测试网络 TUN → gops 数据面（datapath）→ 宿主 VPN 网络句柄
 * → OurPlay 的 hev + 内核 → 节点。因此必须先在连接页连上 VPN（VpnMode.ALWAYS）。
 *
 * 前置条件是无线 ADB 自连接：Android 9+ 起 shell 才能创建测试网络（MANAGE_TEST_NETWORKS），
 * 所以这里先配对、再拉起 uid 2000 的 shell 服务，最后才谈共享。
 */
@Composable
fun HotspotScreen(
    portMode: Boolean,
    vpnConnected: Boolean,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val adb by AdbAccess.state.collectAsState()
    val pairing by AdbPairingService.state.collectAsState()
    val session by SessionService.liveState.collectAsState()
    var code by remember { mutableStateOf("") }

    val shareUp = session.status == UiStatus.CONNECTED
    val shareBusy = session.status == UiStatus.LOADING

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = D.screenH),
    ) {
        Spacer(Modifier.height(D.gap))

        SectionCard(title = "ADB 调试通道") {
            StatusRow("状态", adbStatusText(adb.paired, adb.connected, adb.busy, pairing.active))
            if (adb.paired) {
                StatusRow("设备", "已配对（无线调试）")
            }
            if (adb.error.isNotBlank()) {
                Text(
                    text = adb.error,
                    color = scheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            when {
                portMode -> {
                    Text(
                        text = "端口模式下没有 VPN 接口，共享不可用。请先在「设置 → 连接模式」切换为 VPN 模式。",
                        color = AppTheme.stateConnecting,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                !adb.paired -> {
                    ActionButton("打开无线调试页") { AdbSettings.open(ctx) }
                    ActionButton("开始配对") { AdbPairingService.start(ctx) }
                    Hint("打开「无线调试 → 使用配对码配对设备」，按提示输入 6 位码")
                }
                pairing.active -> {
                    Text(
                        text = pairing.status,
                        color = scheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    if (pairing.port > 0) {
                        Hint("配对端口 ${pairing.port}")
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
                            .padding(top = 8.dp),
                    )
                    ActionButton("提交配对码", enabled = code.length == 6 && !pairing.busy) {
                        AdbPairingService.submit(ctx, code)
                    }
                    ActionButton("返回无线调试") { AdbSettings.open(ctx) }
                }
                !adb.connected -> {
                    ActionButton("连接 ADB 服务") { AdbAccess.reconnect(force = true) }
                    ActionButton("重新配对") { AdbPairingService.start(ctx) }
                }
                else -> {
                    ActionButton("重新连接") { AdbAccess.reconnect(force = true) }
                }
            }
        }

        Spacer(Modifier.height(D.gap))

        SectionCard(title = "共享会话") {
            StatusRow("状态", sessionStatusText(shareUp, shareBusy, session.clientCount))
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
            if (session.detail.isNotBlank() && !shareUp) {
                Text(
                    text = session.detail,
                    color = scheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (session.lastError.isNotBlank()) {
                Text(
                    text = session.lastError,
                    color = scheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            if (!portMode && adb.connected) {
                if (shareUp) {
                    ActionButton("停止共享") { SessionService.stop(ctx) }
                } else {
                    ActionButton(
                        text = if (shareBusy) "正在开启…" else "开始共享",
                        enabled = vpnConnected && !shareBusy,
                    ) { SessionService.start(ctx) }
                    if (!vpnConnected) {
                        Hint("需要先在连接页连上 VPN")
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

        Spacer(Modifier.height(D.gap))
    }
}

private fun adbStatusText(paired: Boolean, connected: Boolean, busy: Boolean, pairing: Boolean): String = when {
    pairing -> "配对中"
    connected -> "已连接"
    busy -> "连接中…"
    paired -> "已配对，未连接"
    else -> "未配对"
}

private fun sessionStatusText(up: Boolean, busy: Boolean, clients: Int): String = when {
    up -> if (clients > 0) "共享中 · $clients 台设备" else "共享中 · 等待设备"
    busy -> "正在开启…"
    else -> "未开启"
}

@Composable
private fun StatusRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.width(56.dp),
        )
        Text(
            text = value,
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = 4.dp),
    )
}

/** 整行操作按钮：M3 FilledTonalButton，禁用时自动降透明度并取消点击。 */
@Composable
private fun ActionButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}
