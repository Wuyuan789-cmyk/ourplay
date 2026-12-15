package com.callacat.ourplay.ui.screens

import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.callacat.ourplay.BuildConfig
import com.callacat.ourplay.R
import com.callacat.ourplay.ui.AppActions
import com.callacat.ourplay.ui.SettingsUiState
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.components.GroupLabel
import com.callacat.ourplay.ui.theme.AppTheme

/**
 * 设置页（Material 3）：分组标题 + Card 内的 ListItem 行。
 * 只做展示与「喊动作」：弹窗仍由 MainActivity 的既有 AlertDialog 逻辑处理。
 * 所有动态文案都来自 [SettingsUiState]。
 */
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    actions: AppActions,
    modifier: Modifier = Modifier,
) {
    var showLogs by rememberSaveable { mutableStateOf(false) }
    var permExpanded by rememberSaveable { mutableStateOf(false) }
    val missing = state.permissions.count { !it.granted }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = D.screenH, vertical = D.gap),
        verticalArrangement = Arrangement.spacedBy(D.gap),
    ) {
        item(key = "network-label") {
            GroupLabel(stringResource(R.string.group_network))
        }
        item(key = "network-card") {
            SettingsCard {
                SettingRow(
                    iconRes = R.drawable.ic_shield,
                    title = "分应用代理",
                    value = state.perAppText,
                    onClick = actions.onPerAppClick,
                )
                RowDivider()
                SettingRow(
                    iconRes = R.drawable.ic_nodes,
                    title = "分流模式",
                    value = if (state.portMode) "端口模式不生效" else state.routeText,
                    onClick = actions.onRouteClick,
                )
                RowDivider()
                SettingRow(
                    iconRes = R.drawable.ic_refresh,
                    title = "UDP 自检",
                    value = state.udpTestText,
                    onClick = actions.onUdpTest,
                )
                RowDivider()
                SettingRow(
                    iconRes = R.drawable.ic_vpn_key,
                    title = "连接模式",
                    value = state.modeText,
                    onClick = actions.onModeClick,
                )
            }
        }

        item(key = "perm-label") {
            GroupLabel("权限")
        }
        item(key = "perm-card") {
            SettingsCard {
                SettingRow(
                    iconRes = R.drawable.ic_perm_admin,
                    title = "权限检测",
                    value = if (missing == 0) "全部已开启 · 点击查看" else "$missing 项未开启 · 点击展开",
                    onClick = { permExpanded = !permExpanded },
                    badge = if (permExpanded) "▴" else "▾",
                )
                AnimatedVisibility(
                    visible = permExpanded,
                    enter = expandVertically(
                        animationSpec = spring(dampingRatio = 0.82f, stiffness = 640f),
                    ),
                    exit = shrinkVertically(
                        animationSpec = spring(dampingRatio = 1.0f, stiffness = 900f),
                    ),
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        state.permissions.forEach { perm ->
                            HorizontalDivider(
                                modifier = Modifier.padding(start = D.cardPad),
                                color = MaterialTheme.colorScheme.outlineVariant,
                            )
                            SettingRow(
                                iconRes = permissionIcon(perm.key),
                                title = perm.title,
                                value = (if (perm.granted) "已开启" else "未开启") + " · " + perm.detail,
                                valueColor = if (perm.granted) {
                                    AppTheme.stateConnected
                                } else {
                                    AppTheme.stateConnecting
                                },
                                onClick = { actions.onPermissionClick(perm.key) },
                            )
                        }
                    }
                }
            }
        }

        item(key = "appearance-label") {
            GroupLabel(stringResource(R.string.group_appearance))
        }
        item(key = "appearance-card") {
            SettingsCard {
                SettingRow(
                    iconRes = R.drawable.ic_theme,
                    title = "外观",
                    value = state.appearanceText,
                    onClick = actions.onAppearanceClick,
                )
                RowDivider()
                SettingRow(
                    iconRes = R.drawable.ic_style,
                    title = "减少动效",
                    value = if (state.reduceMotion) "已开启" else "关闭",
                    onClick = actions.onReduceMotionToggle,
                )
                RowDivider()
                SettingRow(
                    iconRes = R.drawable.ic_style,
                    title = "界面风格",
                    value = state.styleText,
                    onClick = actions.onStyleClick,
                )
            }
        }

        item(key = "about-label") {
            GroupLabel(stringResource(R.string.group_about))
        }
        item(key = "about-card") {
            SettingsCard {
                SettingRow(
                    iconRes = R.drawable.ic_log,
                    title = "诊断日志",
                    value = "内核 / VPN 启动日志（排障用）",
                    onClick = { showLogs = true },
                )
                RowDivider()
                ListItem(
                    headlineContent = { Text("版本", style = MaterialTheme.typography.bodyLarge) },
                    trailingContent = {
                        Text(
                            text = "v${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
        }
    }

    if (showLogs) LogDialog { showLogs = false }
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
private fun RowDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = D.cardPad),
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

/**
 * 设置行：M3 ListItem（48dp+ 触控目标，clickable 自带 Material indication）。
 * [onClick] 为 null 表示该行不可点。
 */
@Composable
private fun SettingRow(
    @DrawableRes iconRes: Int,
    title: String,
    value: String = "",
    onClick: (() -> Unit)? = null,
    valueColor: Color? = null,
    badge: String = "›",
) {
    ListItem(
        headlineContent = {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = if (value.isBlank()) null else {
            {
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodySmall,
                    color = valueColor ?: MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        leadingContent = {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        trailingContent = if (onClick == null) null else {
            {
                Text(
                    text = badge,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    )
}

/** 诊断日志弹窗：直接读应用私有目录里的 core.log / vpn.log 尾部（排障时截图给开发用）。 */
@Composable
private fun LogDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val text = remember { readLogTail(ctx) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("诊断日志 · ${BuildConfig.VERSION_NAME}") },
        text = {
            Column(Modifier.heightIn(max = 420.dp)) {
                Text(
                    text = "长按可复制；截图给开发即可定位",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                SelectionContainer {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                copyToClipboard(ctx, text)
                Toast.makeText(ctx, "日志已复制", Toast.LENGTH_SHORT).show()
            }) { Text("复制") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    runCatching {
                        java.io.File(ctx.filesDir, "vpn.log").writeText("")
                        java.io.File(ctx.filesDir, "core.log").writeText("")
                        java.io.File(ctx.filesDir, "crash.log").writeText("")
                    }
                    Toast.makeText(ctx, "日志已清除，请重新连接复现", Toast.LENGTH_SHORT).show()
                    onDismiss()
                }) { Text("清除日志") }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        },
    )
}

private fun copyToClipboard(ctx: android.content.Context, text: String) {
    runCatching {
        val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
        cm.setPrimaryClip(android.content.ClipData.newPlainText("ourplay-log", text))
    }
}

private fun readLogTail(ctx: android.content.Context): String {
    fun tail(name: String, n: Int): String = runCatching {
        val f = java.io.File(ctx.filesDir, name)
        if (!f.exists()) "（无 $name）"
        else f.readLines().filter { it.isNotBlank() }.takeLast(n).joinToString("\n")
    }.getOrDefault("（读取失败）")
    return "== vpn.log ==\n" + tail("vpn.log", 20) +
        "\n\n== core.log ==\n" + tail("core.log", 20) +
        "\n\n== crash.log ==\n" + tail("crash.log", 12)
}

/** 权限行图标：复用已有单色矢量，按用途挑。 */
private fun permissionIcon(key: String): Int = when (key) {
    "notif" -> R.drawable.ic_perm_notifications
    "battery" -> R.drawable.ic_perm_battery
    "vpn" -> R.drawable.ic_vpn_key
    "alarm" -> R.drawable.ic_perm_alarm
    else -> R.drawable.ic_perm_admin
}
