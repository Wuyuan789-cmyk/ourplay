package com.callacat.ourplay.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** 必须原样输入的确认词。 */
const val TERMS_ACCEPT_WORD = "我同意"

/**
 * 首次安装的免责声明：条款可滚动，输入 [TERMS_ACCEPT_WORD] 后「同意并继续」才可用。
 * 不响应返回键与点击外部，只能同意或退出——避免误触把声明关掉。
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
                .padding(horizontal = D.screenH),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerLow),
            border = BorderStroke(1.dp, scheme.outlineVariant),
        ) {
            Column(Modifier.padding(D.cardPad)) {
                Text("免责声明", style = MaterialTheme.typography.titleLarge)
                Text(
                    text = "首次使用前请阅读并同意以下条款",
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
                Spacer(Modifier.height(D.gap))
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    shape = MaterialTheme.shapes.small,
                    colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerHigh),
                    border = BorderStroke(1.dp, scheme.outlineVariant),
                ) {
                    Text(
                        text = TERMS_TEXT,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp),
                    )
                }
                Spacer(Modifier.height(D.gap))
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
                Spacer(Modifier.height(D.gap))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onExit) { Text("退出") }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = onAccept, enabled = agreed) { Text("同意并继续") }
                }
            }
        }
    }
}

private val TERMS_TEXT = """
    一、本应用是一款网络隧道与分流客户端，用于改善网络连接的可用性。内置线路由服务方维护；你也可以自行添加自定义节点或导入订阅，该等节点、订阅以及你本地的配置由你自行负责。

    二、请仅在遵守你所在国家或地区法律法规、以及你所使用的网络服务条款的前提下使用本应用。不得将本应用用于任何违法、侵权或危害他人权益的用途。

    三、连接建立后，你的网络流量会经由你选择的线路转发。线路运营方可能位于其他司法辖区，请自行确认其可信度；本应用不对任何第三方线路的可用性、速度或隐私策略作出担保。

    四、本应用按「现状」提供，不对适销性、特定用途适用性或不侵权作任何明示或暗示的担保。因使用或无法使用本应用而产生的任何直接或间接损失，由使用者自行承担。

    五、为便于排障，本应用会在设备本地的应用私有目录保存运行日志（VPN / 内核 / 会话）。这些日志不会自动上传，你可在「设置 → 诊断日志」中查看、复制或清除；卸载应用即随之删除。

    六、你需自行确认已具备使用本应用所需的全部条件与授权（包括但不限于设备、网络与订阅）。未满法定年龄者应在监护人指导下使用。

    七、继续使用即表示你已阅读、理解并同意上述全部内容。若你不同意，请点击「退出」并停止使用本应用。
""".trimIndent()