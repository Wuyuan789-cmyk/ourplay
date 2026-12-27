package com.callacat.ourplay.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import com.callacat.ourplay.R
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.components.SectionCard
import com.callacat.ourplay.ui.theme.AppTheme
import dev.shizzi.AdbPairingService
import dev.shizzi.AdbSettings

/**
 * 分屏配对页（独立 PairingActivity）：上半屏是系统无线调试页，
 * 本页在下半屏输 6 位配对码。输入框和确认按钮放最上面——分屏时本页只剩半屏高。
 */
@Composable
fun PairingScreen(onOpenSettings: () -> Unit) {
    val ctx = LocalContext.current
    val pairing by AdbPairingService.state.collectAsState()
    var code by remember { mutableStateOf("") }
    var submittedCode by remember { mutableStateOf<String?>(null) }
    var submittedRevision by remember { mutableStateOf(-1L) }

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

    Column(
        modifier = Modifier
            .fillMaxSize()
            // 分屏下半屏贴屏幕底：不给 systemBars 留白会把「打开无线调试设置」压进手势条里
            .systemBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = D.screenH),
    ) {
        Spacer(Modifier.height(D.gap))
        SectionCard(title = "无线调试配对", icon = R.drawable.ic_vpn_key) {
            if (pairing.finished) {
                // 不在成功后自动关配对页/拉主界面：那样系统会把开发者选项任务停在屏顶一小条
                // （残留在主界面标题栏上）。让用户按返回退出设置页，onPause 清理会移除本任务、
                // 解散分屏并把主界面全屏带回前台。
                Text(
                    text = "配对成功",
                    style = MaterialTheme.typography.titleMedium,
                    color = AppTheme.stateConnected,
                )
                if (pairing.status.isNotBlank()) Hint(pairing.status)
                Hint("在上半屏的设置页按返回退出，应用自动回到全屏")
            } else {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.filter(Char::isDigit).take(6) },
                    label = { Text("6 位配对码") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                )
                ActionButton("确认配对", enabled = code.length == 6 && !pairing.busy) {
                    AdbPairingService.submit(ctx, code)
                }
                if (pairing.busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = D.s4))
                Hint(pairing.status)
                val blocked = remember { AdbSettings.backgroundPopupBlocked(ctx) }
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
                Hint("上半屏点「使用配对码配对设备」，配对码弹窗留在上边，下边在这里输码。")
            Hint("分屏不可用时，下拉通知栏在「配对状态」里直接回复配对码")
                TextButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                    Text("打开无线调试设置")
                }
            }
        }
        Spacer(Modifier.height(D.gap))
    }
}
