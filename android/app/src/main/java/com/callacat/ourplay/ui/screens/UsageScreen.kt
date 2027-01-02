package com.callacat.ourplay.ui.screens

import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.callacat.ourplay.UsageStore
import com.callacat.ourplay.ui.components.newYearCardBorder
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.components.AdaptiveTwoPane
import com.callacat.ourplay.ui.components.PageHeader
import com.callacat.ourplay.ui.theme.MonoDigits
import com.callacat.ourplay.ui.theme.digits
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

/**
 * 流量统计页（FlClash usage 页版式）：
 * 汇总卡（大数字 + 上/下行分解）+ 7 天堆叠柱状图（下行 primary、上行同色系淡一档，
 * 点击柱子可切换成当日数据）+ 每日明细分组列表（选中行高亮）。
 */
@Composable
fun UsageScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    var days by remember { mutableStateOf(UsageStore.recent(ctx, 7)) }
    var selected by remember { mutableStateOf<Int?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        // 退到后台就停：每 2s 读一次用量库，页面不可见时没有意义
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                days = UsageStore.recent(ctx, 7)
                delay(2000)
            }
        }
    }
    val sel = selected?.takeIf { it in days.indices }
    val sumUp = if (sel != null) days[sel].up else days.sumOf { it.up }
    val sumDown = if (sel != null) days[sel].down else days.sumOf { it.down }
    val total = sumUp + sumDown
    Scaffold(
        containerColor = scheme.background,
        topBar = {
            PageHeader(
                title = "流量统计",
                subtitle = "今日 ${formatBytes(days.lastOrNull()?.total ?: 0L)}",
                onBack = onBack,
            )
        },
    ) { inner ->
        Column(
            modifier = Modifier
                .padding(inner)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = D.screenH, vertical = D.gap),
            verticalArrangement = Arrangement.spacedBy(D.gap),
        ) {
            // 横屏/平板（expanded）左右两栏；竖屏按原顺序堆叠
            AdaptiveTwoPane(
                left = {
                // ---- 汇总 + 柱状图（FlClash UsageSummary 卡） ----
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerLow),
                    border = newYearCardBorder(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(D.cardPad),
                    ) {
                        Text(
                            text = when {
                                sel != null -> dayTitle(days[sel].date)
                                days.isEmpty() -> "暂无记录"
                                days.size == 1 -> "今天"
                                else -> "最近 ${days.size} 天"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = scheme.onSurface,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = when {
                                sel != null -> "当日用量（点柱子可切换）"
                                days.isEmpty() -> "连上 VPN 或共享后开始累计"
                                days.size == 1 -> days.last().date
                                else -> "${days.first().date.takeLast(5)} – ${days.last().date.takeLast(5)}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(D.s16))
                        val (value, unit) = bytesParts(total)
                        Row {
                            Text(
                                text = value,
                                style = MaterialTheme.typography.headlineLarge.copy(
                                    fontFamily = MonoDigits,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = scheme.onSurface,
                                modifier = Modifier.alignByBaseline(),
                            )
                            Spacer(Modifier.width(D.s4))
                            Text(
                                text = unit,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.alignByBaseline(),
                            )
                        }
                        Spacer(Modifier.height(D.s4))
                        Row(horizontalArrangement = Arrangement.spacedBy(D.s12)) {
                            val secondary = MaterialTheme.typography.bodySmall.digits()
                            Text(
                                text = "↓ ${formatBytes(sumDown)}",
                                style = secondary,
                                color = scheme.onSurfaceVariant,
                            )
                            Text(
                                text = "↑ ${formatBytes(sumUp)}",
                                style = secondary,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                        if (days.isNotEmpty()) {
                            Spacer(Modifier.height(D.s16))
                            UsageBars(
                                days = days.toImmutableList(),
                                selected = sel,
                                onSelect = { idx -> selected = if (sel == idx) null else idx },
                            )
                        }
                    }
                }
                },
                right = {
                // ---- 每日明细（FlClash 分组列表） ----
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerLow),
                    border = newYearCardBorder(),
                ) {
                    Column {
                        if (days.isEmpty()) {
                            Text(
                                text = "还没有用量记录：连上 VPN 或开始共享后按天累计",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = D.s16, vertical = D.s16),
                            )
                        }
                        days.asReversed().forEachIndexed { i, d ->
                            val idx = days.lastIndex - i
                            val chosen = sel == idx
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(if (chosen) scheme.secondaryContainer else Color.Transparent)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                    ) { selected = if (chosen) null else idx }
                                    .padding(horizontal = D.s16, vertical = D.s12),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (idx == days.lastIndex) "今天" else d.date.takeLast(5),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (chosen) scheme.onSecondaryContainer else scheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = formatBytes(d.total),
                                        style = MaterialTheme.typography.bodyMedium.digits(),
                                        color = if (chosen) scheme.onSecondaryContainer else scheme.onSurface,
                                    )
                                    Text(
                                        text = "↑${formatBytes(d.up)} ↓${formatBytes(d.down)}",
                                        style = MaterialTheme.typography.labelMedium.digits(),
                                        color = scheme.onSurfaceVariant,
                                    )
                                }
                            }
                            if (i != days.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = D.s16),
                                    color = scheme.outlineVariant,
                                )
                            }
                        }
                    }
                }
                },
            )
        }
    }
}

/** 7 天堆叠柱状图：下段下行（primary）、上段上行（同色系淡一档）；点柱子选中。 */
@Composable
private fun UsageBars(
    days: ImmutableList<UsageStore.UsageDay>,
    selected: Int?,
    onSelect: (Int) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val maxTotal = days.maxOfOrNull { it.total }?.coerceAtLeast(1L) ?: 1L
    val downColor = scheme.primary
    val upColor = lerp(scheme.surface, scheme.primary, 0.45f)
    val track = scheme.surfaceContainerHighest
    val chartHeight = 110.dp
    val maxBarHeight = 100.dp
    val gap = D.s8
    val maxSlot = 40.dp
    // 按天数据量自适应列宽：天数少时列不会摊到两端（两根柱子贴在最左最右很难看），
    // 天数多时自动收窄以放下整行。整行居中。
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val slot = minOf(maxSlot, (maxWidth - gap * (days.size - 1).coerceAtLeast(0)) / days.size)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.Bottom,
        ) {
            days.forEachIndexed { idx, d ->
                val isToday = idx == days.lastIndex
                val chosen = selected == idx
                val dim = selected != null && !chosen
                Column(
                    modifier = Modifier
                        .width(slot)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onSelect(idx) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .height(chartHeight)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        val barHeight = if (d.total == 0L) 3.dp else {
                            (maxBarHeight * (d.total.toFloat() / maxTotal)).coerceAtLeast(4.dp)
                        }
                        Column(
                            modifier = Modifier
                                .width(slot * 0.62f)
                                .height(barHeight)
                                .clip(RoundedCornerShape(8.dp))
                                .alpha(if (dim) 0.35f else 1f),
                        ) {
                            if (d.total == 0L) {
                                Box(Modifier.fillMaxSize().background(track))
                            } else {
                                if (d.up > 0) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .weight(d.up.toFloat())
                                            .background(upColor),
                                    )
                                }
                                if (d.down > 0) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .weight(d.down.toFloat())
                                            .background(downColor),
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(D.s4))
                    Text(
                        text = if (isToday) "今天" else d.date.takeLast(2),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = if (chosen) scheme.primary else scheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun dayTitle(date: String): String = date.takeLast(5)

private fun bytesParts(v: Long): Pair<String, String> = when {
    v >= 1024L * 1024L * 1024L ->
        String.format(Locale.US, "%.2f", v / 1073741824.0) to "GB"
    v >= 1024L * 1024L ->
        String.format(Locale.US, "%.1f", v / 1048576.0) to "MB"
    v >= 1024L ->
        String.format(Locale.US, "%.0f", v / 1024.0) to "KB"
    else -> "$v" to "B"
}

private fun formatBytes(v: Long): String = bytesParts(v).let { (a, b) -> "$a $b" }
