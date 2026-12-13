package com.callacat.ourplay.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.callacat.ourplay.PerAppConfig
import com.callacat.ourplay.ui.AppItemUi
import com.callacat.ourplay.ui.theme.AppTheme
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import com.callacat.ourplay.ui.components.AppBackground
import com.callacat.ourplay.ui.components.AppCard
import com.callacat.ourplay.ui.components.D

/**
 * 分应用代理页（Compose 版）：层级按模式区分——全量只保留模式卡与一句说明（全量 = 无需配置），
 * 仅选中才显示完整配置区（搜索 + 分组 + 清单），此时勾选才有意义。
 * 原实现是 ListView + 系统 CheckBox，跟其余页面的穆夏风格不搭，这里整体重做；
 * 选择/模式的持久化与「改选后重启 VPN」仍由 PerAppProxyActivity 负责。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PerAppScreen(
    apps: List<AppItemUi>,
    mode: String,
    loading: Boolean,
    summary: String,
    onBack: () -> Unit,
    onModeChange: (String) -> Unit,
    onToggle: (pkg: String, checked: Boolean) -> Unit,
    onSetAll: (List<String>, Boolean) -> Unit,
) {
    val palette = AppTheme
    var query by remember { mutableStateOf("") }
    /** 0=全部 1=第三方 2=系统。 */
    var group by remember { mutableStateOf(0) }

    AppBackground(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                // 顶栏：返回 + 标题
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = D.screenH, end = D.screenH, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .clickable { onBack() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("‹", color = palette.textPrimary, fontSize = 30.sp)
                    }
                    Text(
                        text = "分应用代理",
                        color = palette.textPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }

                // 模式：两张可点卡片（全量 / 仅选中）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = D.screenH, end = D.screenH, top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ModeCard(
                        title = "全量模式",
                        desc = "所有应用走 VPN",
                        selected = mode != PerAppConfig.MODE_WHITELIST,
                        modifier = Modifier.weight(1f),
                        onClick = { onModeChange(PerAppConfig.MODE_FULL) },
                    )
                    ModeCard(
                        title = "仅选中",
                        desc = "只有选中的应用走",
                        selected = mode == PerAppConfig.MODE_WHITELIST,
                        modifier = Modifier.weight(1f),
                        onClick = { onModeChange(PerAppConfig.MODE_WHITELIST) },
                    )
                }

                if (mode == PerAppConfig.MODE_FULL) {
                    // 全量 = 无需配置：只保留模式卡与一句说明，不显示下方配置区
                    Text(
                        text = "所有应用都会走 VPN，无需配置应用清单。",
                        color = palette.textTertiary,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(start = D.screenH, end = D.screenH, top = 8.dp),
                    )
                } else {
                    // 应用清单
                    val filtered = remember(apps, query, group) {
                        val q = query.trim().lowercase()
                        apps.filter { app ->
                            val hitQuery = q.isEmpty() ||
                                app.label.lowercase().contains(q) || app.pkg.lowercase().contains(q)
                            val hitGroup = when (group) {
                                1 -> !app.system
                                2 -> app.system
                                else -> true
                            }
                            hitQuery && hitGroup
                        }
                    }

                    // 选择状态 + 批量操作：已选多少是本模式的核心信息，与「全选/清空」同行成簇
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = D.screenH, end = D.screenH, top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (loading) "正在加载应用列表…" else summary,
                            color = palette.textSecondary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        BulkAction("全选") { onSetAll(filtered.map { it.pkg }, true) }
                        BulkAction("清空") { onSetAll(filtered.map { it.pkg }, false) }
                    }

                    // 搜索框
                    SearchField(
                        query = query,
                        onQueryChange = { query = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = D.screenH, end = D.screenH, top = 8.dp),
                    )

                    // 分组切换：全宽三段（同设置页「分流模式」），不再被挤压裁字
                    SingleChoiceSegmentedButtonRow(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = D.screenH, vertical = 6.dp),
                    ) {
                        listOf("全部", "第三方", "系统").forEachIndexed { idx, label ->
                            SegmentedButton(
                                selected = group == idx,
                                onClick = { group = idx },
                                shape = SegmentedButtonDefaults.itemShape(index = idx, count = 3),
                            ) {
                                Text(label, fontSize = 12.sp, maxLines = 1)
                            }
                        }
                    }

                    if (filtered.isEmpty() && !loading) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "没有匹配的应用",
                                color = palette.textTertiary,
                                fontSize = 13.sp,
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = D.screenH, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            // 分组层级：「全部」按来源拆两段（第三方在前，用户更常操作；系统在后），
                            // 各带分组标题；「第三方/系统」页签已由页签表达过滤，不再加标题
                            val sections: List<Pair<String?, List<AppItemUi>>> = if (group == 0) {
                                listOf(
                                    "第三方应用" to filtered.filterNot { it.system },
                                    "系统应用" to filtered.filter { it.system },
                                ).filter { (_, list) -> list.isNotEmpty() }
                            } else {
                                listOf(null to filtered)
                            }
                            sections.forEachIndexed { idx, (title, list) ->
                                if (title != null) {
                                    item(key = "hdr-$idx") {
                                        Text(
                                            text = "$title (${list.size})",
                                            color = palette.textTertiary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(
                                                top = if (idx == 0) 4.dp else D.gap,
                                                bottom = 2.dp,
                                            ),
                                        )
                                    }
                                }
                                items(list, key = { it.pkg }) { app ->
                                    AppRow(
                                        app = app,
                                        onToggle = { onToggle(app.pkg, it) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 模式卡：选中即金线加粗 + 暖底（沿用 MuchaCard 的 selected 态）。 */
@Composable
private fun ModeCard(
    title: String,
    desc: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val palette = AppTheme
    AppCard(
        modifier = modifier
            .height(D.rowH)
            .clickable { onClick() },
        selected = selected,
        chip = true,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = D.cardPad),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = title,
                color = if (selected) palette.textPrimary else palette.textSecondary,
                fontSize = 15.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            )
            Text(
                text = desc,
                color = palette.textTertiary,
                fontSize = 11.sp,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
    }
}

/** 搜索框：羊皮纸药丸 + 1dp 金线，BasicTextField 保证与主题一致的外观。 */
@Composable
private fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = AppTheme
    Column(modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(palette.bgCard)
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                cursorBrush = SolidColor(palette.brandStart),
                textStyle = TextStyle(color = palette.textPrimary, fontSize = 14.sp),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    if (query.isEmpty()) {
                        Text(
                            text = "搜索应用（名称或包名）",
                            color = palette.textTertiary,
                            fontSize = 14.sp,
                        )
                    }
                    inner()
                },
            )
        }
        Spacer(Modifier.height(1.dp))
    }
}

/** 一条应用：图标 + 名称/包名 + 金色勾选框。 */
@Composable
private fun AppRow(
    app: AppItemUi,
    onToggle: (Boolean) -> Unit,
) {
    val palette = AppTheme
    val rowSource = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(D.rowH)
            .clip(RoundedCornerShape(D.chipRadius))
            .clickable(
                interactionSource = rowSource,
                indication = LocalIndication.current,
            ) { onToggle(!app.selected) }
            
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (app.icon != null) {
            Image(
                bitmap = app.icon,
                contentDescription = null,
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp)),
            )
        } else {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.bgCard),
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp),
        ) {
            Text(
                text = app.label,
                color = palette.textPrimary,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Text(
                text = app.pkg,
                color = palette.textTertiary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        RoundCheck(
            checked = app.selected,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

/** 圆角勾选框：未选=金线空心，选中=赭金实心 + 白色对勾。 */
@Composable
private fun RoundCheck(checked: Boolean, modifier: Modifier = Modifier) {
    val palette = AppTheme
    val borderColor = palette.gold.copy(alpha = 0.9f)
    val checkScale = if (checked) 1f else 0.82f
    Canvas(modifier.size(22.dp).graphicsLayer { scaleX = checkScale; scaleY = checkScale }) {
        val radius = 5.dp.toPx()
        val stroke = 1.5.dp.toPx()
        val inset = stroke / 2f
        if (checked) {
            drawRoundRect(
                color = palette.brandStart,
                topLeft = Offset(inset, inset),
                size = Size(size.width - stroke, size.height - stroke),
                cornerRadius = CornerRadius(radius, radius),
            )
            val path = Path().apply {
                moveTo(size.width * 0.26f, size.height * 0.52f)
                lineTo(size.width * 0.44f, size.height * 0.70f)
                lineTo(size.width * 0.76f, size.height * 0.32f)
            }
            drawPath(
                path = path,
                color = Color.White,
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
            )
        } else {
            drawRoundRect(
                color = borderColor,
                topLeft = Offset(inset, inset),
                size = Size(size.width - stroke, size.height - stroke),
                cornerRadius = CornerRadius(radius, radius),
                style = Stroke(width = stroke),
            )
        }
    }
}

/** 状态行右侧的批量操作：紧凑文字按钮（M3 TextButton 自带最小高度，这里用更矮的自定义样式收缩布局）。 */
@Composable
private fun BulkAction(text: String, onClick: () -> Unit) {
    val palette = AppTheme
    Text(
        text = text,
        color = palette.brandStart,
        fontSize = 12.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    )
}
