package com.callacat.ourplay.ui.screens

import com.callacat.ourplay.ui.components.LocalTopBarInset
import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.callacat.ourplay.BuildConfig
import com.callacat.ourplay.ConnectionsActivity
import com.callacat.ourplay.UsageActivity
import com.callacat.ourplay.DiagnosticLogsActivity
import com.callacat.ourplay.OpenSourceActivity
import com.callacat.ourplay.R
import com.callacat.ourplay.ui.AppActions
import com.callacat.ourplay.ui.SettingsUiState
import com.callacat.ourplay.ui.components.AdaptiveTwoPane
import com.callacat.ourplay.Haptics
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.components.GroupLabel
import com.callacat.ourplay.ui.theme.AnimatedValueText
import com.callacat.ourplay.ui.theme.rememberPressEffect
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
    val ctx = LocalContext.current
    var permExpanded by rememberSaveable { mutableStateOf(false) }
    val missing = state.permissions.count { !it.granted && !it.optional }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                start = D.screenH,
                end = D.screenH,
                top = D.gap + LocalTopBarInset.current,
                bottom = D.gap,
            ),
    ) {
        // 横屏两栏：网络 + 权限 → 左栏，外观 + 关于 → 右栏；竖屏按顺序堆叠
        AdaptiveTwoPane(
            left = {
        GroupLabel(stringResource(R.string.group_network))
        SettingsCard {
                SettingRow(
                    iconRes = R.drawable.ic_apps,
                    title = "分应用代理",
                    value = state.perAppText,
                    onClick = actions.onPerAppClick,
                )
                RowDivider()
                SettingRow(
                    iconRes = R.drawable.ic_route,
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
                    iconRes = R.drawable.ic_dns,
                    title = "DNS 泄漏自查",
                    value = state.dnsTestText,
                    onClick = actions.onDnsTest,
                )
                RowDivider()
                SettingRow(
                    iconRes = R.drawable.ic_vpn_key,
                    title = "连接模式",
                    value = state.modeText,
                    onClick = actions.onModeClick,
                )
        }

        GroupLabel("权限")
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
                                valueColor = when {
                                    perm.granted -> AppTheme.stateConnected
                                    perm.optional -> MaterialTheme.colorScheme.onSurfaceVariant
                                    else -> AppTheme.stateConnecting
                                },
                                // 已授予的权限没有任何可操作的东西，点了只会把用户丢到设置页；
                                // 只有未开启的才需要「去开启」
                                onClick = if (perm.granted) null else {
                                    { actions.onPermissionClick(perm.key) }
                                },
                            )
                        }
                    }
                }
        }
            },
            right = {
        GroupLabel(stringResource(R.string.group_appearance))
        SettingsCard {
                SettingRow(
                    iconRes = R.drawable.ic_theme,
                    title = "外观",
                    value = state.appearanceText,
                    onClick = actions.onAppearanceClick,
                )
                RowDivider()
                SettingRow(
                    iconRes = R.drawable.ic_transition,
                    title = "页面切换",
                    value = state.tabAnimText,
                    onClick = actions.onTabAnimToggle,
                )
                RowDivider()
                SettingRow(
                    iconRes = R.drawable.ic_motion,
                    title = "减少动效",
                    value = if (state.reduceMotion) "已开启" else "关闭",
                    onClick = actions.onReduceMotionToggle,
                )
                RowDivider()
                SettingRow(
                    iconRes = R.drawable.ic_festival,
                    title = "节日主题",
                    value = if (state.seasonalTheme) "元旦/春节自动启用新年配色" else "关闭",
                    onClick = actions.onSeasonalThemeToggle,
                )
                RowDivider()
                SettingRow(
                    iconRes = R.drawable.ic_dark_mode,
                    title = "深色纯黑底",
                    value = if (state.pureBlackNight) "AMOLED 纯黑（省电）" else "暖黑（默认）",
                    onClick = actions.onPureBlackNightToggle,
                )
        }

        GroupLabel(stringResource(R.string.group_about))
        SettingsCard {
                SettingRow(
                    iconRes = R.drawable.ic_usage,
                    title = "流量统计",
                    value = "最近 7 天每日用量",
                    onClick = { ctx.startActivity(Intent(ctx, UsageActivity::class.java)) },
                )
                RowDivider()
                SettingRow(
                    iconRes = R.drawable.ic_link,
                    title = "实时连接",
                    value = "当前经代理的连接（自定义节点）",
                    onClick = { ctx.startActivity(Intent(ctx, ConnectionsActivity::class.java)) },
                )
                RowDivider()
                SettingRow(
                    iconRes = R.drawable.ic_log,
                    title = "诊断日志",
                    value = "内核 / VPN 启动日志（排障用）",
                    onClick = { ctx.startActivity(Intent(ctx, DiagnosticLogsActivity::class.java)) },
                )
                RowDivider()
                ListItem(
                    headlineContent = { Text("版本", style = MaterialTheme.typography.titleMedium) },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (BuildConfig.DEBUG_SIGNED) {
                                    "v${BuildConfig.VERSION_NAME}（调试签名）"
                                } else {
                                    "v${BuildConfig.VERSION_NAME}"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "›",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = D.s4),
                            )
                        }
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { ctx.startActivity(Intent(ctx, OpenSourceActivity::class.java)) },
                )
        }
            },
        )
    }

}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = if (AppTheme.isNight) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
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
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val (pressSource, pressModifier) = rememberPressEffect(targetScale = 0.985f, pressedShadow = 1.dp)
    ListItem(
        headlineContent = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = if (value.isBlank()) null else {
            {
                AnimatedValueText(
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
                AnimatedValueText(
                    text = badge,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier
            .fillMaxWidth()
            .then(pressModifier)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = pressSource,
                        indication = androidx.compose.foundation.LocalIndication.current,
                    ) {
                        Haptics.tick(ctx)
                        onClick()
                    }
                } else {
                    Modifier
                },
            ),
    )
}

/** 权限行图标：复用已有单色矢量，按用途挑。 */
private fun permissionIcon(key: String): Int = when (key) {
    "notif" -> R.drawable.ic_perm_notifications
    "battery" -> R.drawable.ic_perm_battery
    "vpn" -> R.drawable.ic_vpn_key
    "alarm" -> R.drawable.ic_perm_alarm
    "popup" -> R.drawable.ic_perm_popup
    else -> R.drawable.ic_perm_admin
}
