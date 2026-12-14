package com.callacat.ourplay.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    val palette = AppTheme
    val adb by AdbAccess.state.collectAsState()
    val pairing by AdbPairingService.state.collectAsState()
    val session by SessionService.liveState.collectAsState()
    var code by remember { mutableStateOf("") }

    val shareUp = session.status == UiStatus.CONNECTED
    val shareBusy = session.status == UiStatus.LOADING

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val minH = maxHeight
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = minH)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = D.screenH)
                .padding(bottom = 24.dp),
        ) {
            Spacer(Modifier.height(8.dp))

            SectionCard(title = "ADB 调试通道") {
                StatusRow("状态", adbStatusText(adb.paired, adb.connected, adb.busy, pairing.active))
                if (adb.paired) {
                    StatusRow("设备", "已配对（无线调试）", palette.textTertiary)
                }
                if (adb.error.isNotBlank()) {
                    Text(
                        text = adb.error,
                        color = palette.stateError,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }

                if (portMode) {
                    Text(
                        text = "端口模式下没有 VPN 接口，共享不可用。请先在「设置 → 连接模式」切换为 VPN 模式。",
                        color = palette.stateConnecting,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                } else if (!adb.paired) {
                    Spacer(Modifier.height(8.dp))
                    ActionRow("打开无线调试页") { AdbSettings.open(ctx) }
                    ActionRow("开始配对") { AdbPairingService.start(ctx) }
                    Hint("打开「无线调试 → 使用配对码配对设备」，按提示输入 6 位码")
                } else if (pairing.active) {
                    Text(
                        text = pairing.status,
                        color = palette.textSecondary,
                        fontSize = 11.sp,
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
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    ActionRow("提交配对码", enabled = code.length == 6 && !pairing.busy) {
                        AdbPairingService.submit(ctx, code)
                    }
                    ActionRow("返回无线调试") { AdbSettings.open(ctx) }
                } else if (!adb.connected) {
                    Spacer(Modifier.height(8.dp))
                    ActionRow("连接 ADB 服务") { AdbAccess.reconnect(force = true) }
                    ActionRow("重新配对") { AdbPairingService.start(ctx) }
                } else {
                    Spacer(Modifier.height(8.dp))
                    ActionRow("重新连接") { AdbAccess.reconnect(force = true) }
                }
            }

            Spacer(Modifier.height(D.gap))

            SectionCard(title = "共享会话") {
                StatusRow("状态", sessionStatusText(shareUp, shareBusy, session.clientCount))
                if (shareUp) {
                    StatusRow("接口", session.interfaceName.ifBlank { "—" }, palette.textTertiary)
                    StatusRow(
                        label = "流量",
                        value = "↑ ${Traffic.format(session.traffic.up)}  ↓ ${Traffic.format(session.traffic.down)}",
                    )
                    StatusRow(
                        label = "速率",
                        value = "↑ ${Traffic.formatSpeed(session.speed.up)}  ↓ ${Traffic.formatSpeed(session.speed.down)}",
                        valueColor = palette.textTertiary,
                    )
                }
                if (session.detail.isNotBlank() && !shareUp) {
                    Text(
                        text = session.detail,
                        color = palette.textTertiary,
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (session.lastError.isNotBlank()) {
                    Text(
                        text = session.lastError,
                        color = palette.stateError,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }

                if (!portMode && adb.connected) {
                    Spacer(Modifier.height(8.dp))
                    if (shareUp) {
                        ActionRow("停止共享") { SessionService.stop(ctx) }
                    } else {
                        ActionRow(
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
                    color = palette.textTertiary,
                    fontSize = 11.sp,
                    lineHeight = 17.sp,
                )
            }

            Spacer(Modifier.height(D.gap))
        }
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
private fun StatusRow(label: String, value: String, valueColor: androidx.compose.ui.graphics.Color? = null) {
    val palette = AppTheme
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = palette.textTertiary, fontSize = 12.sp, modifier = Modifier.width(48.dp))
        Text(
            text = value,
            color = valueColor ?: palette.textPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        color = AppTheme.textTertiary,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        modifier = Modifier.padding(top = 4.dp),
    )
}

/** 整行操作项：品牌色淡底 + 粗体文案，禁用时降透明度并取消点击。 */
@Composable
private fun ActionRow(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    val palette = AppTheme
    Text(
        text = text,
        color = if (enabled) palette.brandStart else palette.textTertiary,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(palette.brandStart.copy(alpha = if (enabled) 0.10f else 0.04f))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    )
}
