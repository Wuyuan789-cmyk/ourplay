package com.callacat.ourplay.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.callacat.ourplay.R
import com.callacat.ourplay.ui.AppActions
import com.callacat.ourplay.ui.SettingsUiState
import com.callacat.ourplay.ui.theme.AppTheme
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.text.selection.SelectionContainer
import android.widget.Toast
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Spacer
import com.callacat.ourplay.ui.theme.AppStyle
import com.callacat.ourplay.ui.theme.UiStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import com.callacat.ourplay.ui.components.AppCard
import com.callacat.ourplay.ui.components.GroupLabel
import com.callacat.ourplay.ui.components.RowDivider
import com.callacat.ourplay.ui.components.D

/**
 * 设置页（Compose 版）：对应 res/layout/page_settings.xml。
 *
 * 只做展示与「喊动作」：三行的点击原样转给 [AppActions]，弹窗仍由 MainActivity 的
 * 既有 AlertDialog 逻辑处理，本文件不实现任何对话框、不改任何业务状态。
 * 所有动态文案（当前值、高亮/可点标志）都来自 [SettingsUiState]。
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    actions: AppActions,
    modifier: Modifier = Modifier,
) {
    val palette = AppTheme
    var showLogs by rememberSaveable { mutableStateOf(false) }
    androidx.compose.foundation.layout.BoxWithConstraints(modifier = modifier.fillMaxSize()) {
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
        // 纹章 + 两侧枝叶（页标题「设置」已按需求删除）
        // ============================ 网络 ============================
        SectionHeader(text = stringResource(R.string.group_network), topPadding = D.gap)
        AppCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
        ) {
            Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                SettingRow(
                    iconRes = R.drawable.ic_shield,
                    title = "分应用代理",
                    value = state.perAppText,
                    onClick = actions.onPerAppClick,
                )
                RowDivider()
                // 分流模式：用 M3 SegmentedButton 内联呈现，取代原来的单选框弹窗
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text(
                        text = "分流模式",
                        color = palette.textPrimary,
                        fontSize = 14.sp,
                    )
                    Text(
                        text = com.callacat.ourplay.RouteMode.of(state.routeKey).desc,
                        color = palette.textTertiary,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
                    )
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        com.callacat.ourplay.RouteMode.entries.forEachIndexed { idx, m ->
                            SegmentedButton(
                                selected = state.routeKey == m.key,
                                onClick = { actions.onRouteSet(m.key) },
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = idx,
                                    count = com.callacat.ourplay.RouteMode.entries.size,
                                ),
                            ) {
                                Text(m.label, fontSize = 11.sp, maxLines = 1)
                            }
                        }
                    }
                }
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

        // ============================ 权限（默认收起） ============================
        SectionHeader(text = "权限", topPadding = 14.dp)
        var permExpanded by rememberSaveable { mutableStateOf(false) }
        val missing = state.permissions.count { !it.granted }
        AppCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
        ) {
            Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                SettingRow(
                    iconRes = R.drawable.ic_perm_admin,
                    title = "权限检测",
                    value = if (missing == 0) {
                        "全部已开启 · 点击查看"
                    } else {
                        "$missing 项未开启 · 点击展开"
                    },
                    valueColor = AppTheme.textSecondary,
                    onClick = { permExpanded = !permExpanded },
                    badge = if (permExpanded) "▴" else "▾",
                )
                androidx.compose.animation.AnimatedVisibility(
                    visible = permExpanded,
                    enter = androidx.compose.animation.expandVertically(
                        animationSpec = androidx.compose.animation.core.spring(
                            dampingRatio = 0.82f,
                            stiffness = 640f,
                        ),
                    ),
                    exit = androidx.compose.animation.shrinkVertically(
                        animationSpec = androidx.compose.animation.core.spring(
                            dampingRatio = 1.0f,
                            stiffness = 900f,
                        ),
                    ),
                ) {
                    // 子项层级：左侧 2dp 竖向导引线 + 缩进，明确它们是「权限检测」的下级
                    Row(Modifier.fillMaxWidth()) {
                        Box(
                            Modifier
                                .padding(start = 18.dp, top = 6.dp, bottom = 6.dp)
                                .fillMaxHeight()
                                .width(2.dp)
                                .background(AppTheme.brandStart.copy(alpha = 0.30f)),
                        )
                        Column(Modifier.weight(1f)) {
                            state.permissions.forEach { perm ->
                                RowDivider()
                                SettingRow(
                                    iconRes = permissionIcon(perm.key),
                                    title = perm.title,
                                    value = (if (perm.granted) "已开启" else "未开启") +
                                        " · " + perm.detail,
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
        }

        // ============================ 外观 ============================
        SectionHeader(text = stringResource(R.string.group_appearance), topPadding = 14.dp)
        AppCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
        ) {
            Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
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

        // ============================ 关于 ============================
        SectionHeader(text = stringResource(R.string.group_about), topPadding = 14.dp)
        AppCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
        ) {
            Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                SettingRow(
                    iconRes = R.drawable.ic_log,
                    title = "诊断日志",
                    value = "内核 / VPN 启动日志（排障用）",
                    onClick = { showLogs = true },
                )
                RowDivider()
                // 版本号：卡内信息项（弱色小字），不再漂浮在页面底部
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(D.rowH)
                        .padding(start = D.cardPad, end = D.cardPad),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "版本",
                        color = palette.textSecondary,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "v${com.callacat.ourplay.BuildConfig.VERSION_NAME}",
                        color = palette.textTertiary,
                        fontSize = 12.sp,
                    )
                }
            }
        }

        if (showLogs) LogDialog { showLogs = false }

        Spacer(Modifier.height(D.gap))
        }
    }
}

/** 分组标题（装饰线 + 组名），组与组之间靠 [topPadding] 留白。 */
@Composable
private fun SectionHeader(text: String, topPadding: androidx.compose.ui.unit.Dp) {
    GroupLabel(
        text = text,
        modifier = Modifier.padding(top = topPadding),
    )
}



/**
 * 设置行：24dp 图标（brandStart）+ 标题/当前值（竖排）+ 右侧箭头，整行可点。
 * [onClick] 为 null 表示该行不可点（例如更新源关闭时的版本行）。
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun SettingRow(
    @androidx.annotation.DrawableRes iconRes: Int,
    title: String,
    value: String = "",
    onClick: (() -> Unit)? = null,
    valueColor: Color? = null,
    badge: String = "›",
) {
    val palette = AppTheme
    // 默认（Material）主题：M3 ListItem，语义与触感更原生
    if (AppStyle == UiStyle.Material) {
        androidx.compose.material3.ListItem(
            headlineContent = { Text(title, fontSize = 14.sp) },
            supportingContent = if (value.isBlank()) null else {
                { Text(value, fontSize = 11.sp, color = valueColor ?: palette.textTertiary) }
            },
            leadingContent = {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = palette.brandStart,
                    modifier = Modifier.size(20.dp),
                )
            },
            trailingContent = if (onClick == null) null else {
                { Text(badge, color = palette.textTertiary, fontSize = 16.sp) }
            },
            modifier = Modifier
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier),
        )
        return
    }

    // 穆夏主题：保留图标底片 + 主副文案 + 弹簧按压
    val rowSource = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(D.rowH)
            .let { base ->
                if (onClick != null) {
                    base.clickable(
                        interactionSource = rowSource,
                        indication = LocalIndication.current,
                        onClick = onClick,
                    )
                } else {
                    base
                }
            }
            .padding(start = D.cardPad, end = D.cardPad),
        verticalAlignment = Alignment.CenterVertically,
    ) {
                Box(
                    modifier = Modifier
                        .size(D.iconBox)
                        .background(
                            palette.brandStart.copy(alpha = 0.10f),
                            RoundedCornerShape(7.dp),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        tint = palette.brandStart,
                        modifier = Modifier.size(D.icon),
                    )
                }
        Column(
            modifier = Modifier
                .padding(start = 10.dp)
                .weight(1f),
        ) {
            Text(
                text = title,
                color = palette.textPrimary,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (value.isNotEmpty()) {
                Text(
                    text = value,
                    color = valueColor ?: palette.textTertiary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
        if (onClick != null) {
            Text(
                text = badge,
                color = palette.textTertiary.copy(alpha = 0.7f),
                fontSize = 14.sp,
            )
        }
    }
}

/** 诊断日志弹窗：直接读应用私有目录里的 core.log / vpn.log 尾部（排障时截图给开发用）。 */
@Composable
private fun LogDialog(onDismiss: () -> Unit) {
    val palette = AppTheme
    val ctx = LocalContext.current
    val text = remember { readLogTail(ctx) }
    Dialog(onDismissRequest = onDismiss) {
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(palette.bgCard)
                .padding(16.dp),
        ) {
            Column {
                Text(
                    text = "诊断日志 · ${com.callacat.ourplay.BuildConfig.VERSION_NAME}",
                    color = palette.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "长按可复制；截图给开发即可定位",
                    color = palette.textTertiary,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                )
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                ) {
                    SelectionContainer {
                        Text(
                            text = text,
                            color = palette.textSecondary,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 13.sp,
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .align(Alignment.End)
                        .padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "复制",
                        color = palette.brandStart,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                copyToClipboard(ctx, text)
                                Toast.makeText(ctx, "日志已复制", Toast.LENGTH_SHORT).show()
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                    Text(
                        text = "清除日志",
                        color = palette.textSecondary,
                        fontSize = 14.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                runCatching {
                                    java.io.File(ctx.filesDir, "vpn.log").writeText("")
                                    java.io.File(ctx.filesDir, "core.log").writeText("")
                                    java.io.File(ctx.filesDir, "crash.log").writeText("")
                                }
                                Toast.makeText(ctx, "日志已清除，请重新连接复现", Toast.LENGTH_SHORT).show()
                                onDismiss()
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                    Text(
                        text = "关闭",
                        color = palette.textSecondary,
                        fontSize = 14.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onDismiss() }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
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
