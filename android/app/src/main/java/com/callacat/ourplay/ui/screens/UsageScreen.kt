package com.callacat.ourplay.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.callacat.ourplay.R
import com.callacat.ourplay.UsageStore
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.components.PageHeader
import com.callacat.ourplay.ui.components.SectionCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

/** 流量统计页：最近 7 天每日用量（柱状图 + 明细）。数据由 VPN 服务的采样线程写入。 */
@Composable
fun UsageScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    var days by remember { mutableStateOf(UsageStore.recent(ctx, 7)) }
    LaunchedEffect(Unit) {
        while (isActive) {
            days = UsageStore.recent(ctx, 7)
            delay(2000)
        }
    }
    val today = days.lastOrNull()
    Scaffold(
        containerColor = scheme.background,
        topBar = {
            PageHeader(
                title = "流量统计",
                subtitle = "今日 ${formatBytes(today?.total ?: 0L)}",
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
            SectionCard(title = "最近 7 天", icon = R.drawable.ic_usage) {
                UsageBarChart(days = days, modifier = Modifier.fillMaxWidth())
            }
            SectionCard(title = "每日明细", icon = R.drawable.ic_usage) {
                Column(verticalArrangement = Arrangement.spacedBy(D.s8)) {
                    days.asReversed().forEachIndexed { idx, d ->
                        val isToday = idx == 0
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (isToday) "今天" else d.date.takeLast(5),
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = formatBytes(d.total),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (d.total > 0) scheme.onSurface else scheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.width(D.s8))
                            Text(
                                text = "↑${formatBytes(d.up)} ↓${formatBytes(d.down)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.weight(1.1f),
                                textAlign = TextAlign.End,
                            )
                            Spacer(Modifier.width(D.s8))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UsageBarChart(days: List<UsageStore.UsageDay>, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val maxTotal = days.maxOfOrNull { it.total }?.coerceAtLeast(1L) ?: 1L
    Row(
        modifier = modifier.height(120.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(D.s4),
    ) {
        days.forEachIndexed { idx, d ->
            val isToday = idx == days.lastIndex
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(88.dp),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    val barH = if (d.total <= 0) 2.dp else {
                        (88.dp * (d.total.toFloat() / maxTotal)).coerceAtLeast(4.dp)
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.55f)
                            .height(barH)
                            .background(
                                color = if (isToday) scheme.primary else scheme.primary.copy(alpha = 0.35f),
                                shape = RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp),
                            ),
                    )
                }
                Spacer(Modifier.height(D.s4))
                Text(
                    text = if (isToday) "今天" else d.date.takeLast(2),
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun formatBytes(v: Long): String = when {
    v >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", v / 1024.0 / 1024.0 / 1024.0)
    v >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", v / 1024.0 / 1024.0)
    v >= 1024L -> String.format(Locale.US, "%.0f KB", v / 1024.0)
    else -> "$v B"
}
