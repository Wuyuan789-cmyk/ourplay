package com.callacat.ourplay.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.callacat.ourplay.R

/** 必须原样输入的确认词。 */
const val TERMS_ACCEPT_WORD = "我同意"

/**
 * 首次安装的免责声明：整屏条款页（头部图标 + 编号分节滚动），输入 [TERMS_ACCEPT_WORD]
 * 后「同意并继续」才可用。不响应返回键与点击外部，只能同意或退出——避免误触把声明关掉。
 */
@Composable
fun FirstRunTermsDialog(onAccept: () -> Unit, onExit: () -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    val agreed = input.trim() == TERMS_ACCEPT_WORD
    val scheme = MaterialTheme.colorScheme

    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .padding(horizontal = D.s24)
                .widthIn(max = 640.dp),
            shape = MaterialTheme.shapes.extraLarge,
            colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerLow),
            border = BorderStroke(1.dp, scheme.outlineVariant),
        ) {
            Column(Modifier.fillMaxSize()) {
                // ── 头部：图标 + 标题（居中，留足呼吸感）
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = D.s32, bottom = D.s24),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(scheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_shield),
                            contentDescription = null,
                            tint = scheme.primary,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                    Text(
                        text = "免责声明",
                        style = MaterialTheme.typography.titleLarge,
                        color = scheme.onSurface,
                        modifier = Modifier.padding(top = D.s16),
                    )
                    Text(
                        text = "使用 OurPlay 前，请完整阅读以下条款",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = D.s4),
                    )
                }
                HorizontalDivider(color = scheme.outlineVariant)

                // ── 条款正文：占满剩余高度、可滚动
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = D.s24),
                ) {
                    TERMS.forEachIndexed { i, section ->
                        TermsSection(index = i + 1, title = section.first, body = section.second)
                    }
                }

                // ── 底部：确认输入 + 操作
                HorizontalDivider(color = scheme.outlineVariant)
                Column(Modifier.padding(D.s24)) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("输入「$TERMS_ACCEPT_WORD」") },
                        placeholder = { Text(TERMS_ACCEPT_WORD) },
                        isError = input.isNotBlank() && !agreed,
                        supportingText = if (input.isNotBlank() && !agreed) {
                            { Text("请完整输入「$TERMS_ACCEPT_WORD」") }
                        } else {
                            null
                        },
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = D.s8),
                    ) {
                        TextButton(onClick = onExit) { Text("不同意，退出") }
                        Spacer(Modifier.weight(1f))
                        Button(onClick = onAccept, enabled = agreed) { Text("同意并继续") }
                    }
                }
            }
        }
    }
}

/** 一条条款：编号 + 标题 + 正文。 */
@Composable
private fun TermsSection(index: Int, title: String, body: String) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = D.s12),
    ) {
        Text(
            text = "%02d".format(index),
            style = MaterialTheme.typography.labelMedium,
            color = scheme.primary,
            modifier = Modifier
                .padding(top = D.s4)
                .width(D.s24),
        )
        Spacer(Modifier.width(D.s12))
        Column {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = scheme.onSurface,
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(top = D.s4),
            )
        }
    }
}

private val TERMS = listOf(
    "应用性质" to "本应用是一款网络隧道与分流客户端，本身不售卖、不运营任何线路：内置线路由第三方服务方维护，自定义节点与订阅由你自行添加、自行负责。你是自己网络行为的唯一责任人。",
    "线路与数据传输" to "连接建立后，你的网络流量会经由你所选择的线路运营方转发。这些运营方可能位于其他司法辖区，并可能记录连接元数据（时间、流量、目的地址等）；「加密」不等于「匿名」。请自行评估每条线路的可信度，本应用不对任何第三方线路的可用性、速度、稳定性或隐私实践作出担保。",
    "合法使用" to "你承诺仅在遵守你所在国家或地区法律法规、以及你所使用的网络服务条款的前提下使用本应用；不得将本应用用于任何违法、侵权或危害他人权益的用途，包括但不限于入侵或扫描他人系统、发送垃圾信息、传播恶意软件、侵犯知识产权。",
    "未经授权的网络" to "不得将本应用用于接入未获授权的网络、账号或服务。「热点共享」功能仅可用于你拥有或已获得授权的设备。",
    "本地数据" to "为便于排障，本应用在设备本地保存运行日志（VPN / 内核 / 会话），节点与订阅凭据经 Android Keystore 加密存储；本应用不自动上传任何数据。你可在「设置 → 诊断日志」查看、复制或清除，卸载应用即随之删除。",
    "无担保" to "本应用按「现状」与「现有」基础提供，不对适销性、特定用途适用性或不侵权作任何明示或暗示的担保，亦不保证服务连续、无中断或无错误。",
    "责任限制" to "在适用法律允许的最大范围内，因使用或无法使用本应用而产生的任何直接、间接、附带、特殊或后果性损失（包括数据丢失、业务中断），均由使用者自行承担。",
    "未成年人" to "未满法定年龄者应在监护人指导下使用本应用。",
    "条款变更与终止" to "本条款可能不时更新，更新后将在应用内提示；继续使用即视为接受新版条款。你与我们都可随时停止使用或提供服务，终止后上述限制性条款继续有效。",
    "接受" to "输入「$TERMS_ACCEPT_WORD」即表示你已完整阅读、理解并自愿接受上述全部条款；若不同意，请点击「不同意，退出」。",
)
