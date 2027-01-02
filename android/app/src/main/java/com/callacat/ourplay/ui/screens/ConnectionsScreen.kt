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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.callacat.ourplay.MihomoApi
import com.callacat.ourplay.MihomoEngine
import com.callacat.ourplay.R
import com.callacat.ourplay.ui.components.newYearCardBorder
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.components.EmptyState
import com.callacat.ourplay.ui.components.PageHeader
import com.callacat.ourplay.ui.theme.MonoDigits
import com.callacat.ourplay.ui.theme.digits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * 实时连接页：经 mihomo REST API 读取当前活动连接（仅自定义节点可用）。
 *
 * /connections 只返回「此刻还开着」的连接，请求一结束条目就消失，1.5s 一轮经常看不见东西。
 * 所以这里按连接 id 跨轮次合并：消失的连接保留 [CLOSED_LINGER_MS] 并标灰「已结束」，
 * 让短连接（DNS/TLS 握手、单次 HTTPS）也有时间被看见。
 * 版式照 FlClash 连接列表：分组卡片 + 48dp 行（40dp 协议井 / 目标名 / 规则·节点 / 右对齐流量）。
 */
@Composable
fun ConnectionsScreen(onBack: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var rows by remember { mutableStateOf<List<LiveRow>?>(null) }
    var running by remember { mutableStateOf(MihomoEngine.isRunning) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        // 退到后台就停：这条循环每 1.5s 打一次 mihomo REST，后台空转纯浪费电
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                running = MihomoEngine.isRunning
                val fresh = if (running) withContext(Dispatchers.IO) { MihomoApi.connections() } else null
                rows = if (fresh == null) null else mergeRows(rows.orEmpty(), fresh, System.currentTimeMillis())
                delay(1500)
            }
        }
    }
    Scaffold(
        containerColor = scheme.background,
        topBar = {
            PageHeader(
                title = "实时连接",
                subtitle = when {
                    !running -> "仅自定义节点连接时可用"
                    rows == null -> "正在读取…"
                    else -> {
                        val live = rows.orEmpty().count { it.closedAt == null }
                        val closed = rows.orEmpty().size - live
                        if (closed > 0) "$live 条活动连接 · $closed 条刚结束" else "$live 条活动连接"
                    }
                },
                onBack = onBack,
            )
        },
    ) { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            val items = rows
            when {
                !running -> EmptyState(
                    iconRes = R.drawable.ic_link,
                    title = "未连接自定义节点",
                    subtitle = "实时连接仅在自定义节点（mihomo）连接时可用",
                )
                items == null -> EmptyState(
                    iconRes = R.drawable.ic_link,
                    title = "正在读取…",
                )
                items.isEmpty() -> EmptyState(
                    iconRes = R.drawable.ic_link,
                    title = "暂无活动连接",
                    subtitle = "有应用经代理上网时会出现在这里",
                )
                else -> Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = D.screenH, vertical = D.gap),
                ) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerLow),
                        border = newYearCardBorder(),
                    ) {
                        Column {
                            items.forEachIndexed { idx, row ->
                                ConnectionRow(row.ui, closed = row.closedAt != null)
                                if (idx != items.lastIndex) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(start = 68.dp),
                                        color = scheme.outlineVariant,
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

/** 一条连接行：协议井 + 目标 host + 规则/节点 + 右侧 ↓↑ 流量。 */
@Composable
private fun ConnectionRow(c: MihomoApi.ConnectionUi, closed: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (closed) 0.45f else 1f)
            .padding(horizontal = D.s16, vertical = D.s12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(MaterialTheme.shapes.small)
                .background(scheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = c.network.ifBlank { "?" },
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = scheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(D.s12))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = c.host,
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = buildList {
                if (c.rule.isNotBlank()) add(c.rule)
                if (c.chains.isNotBlank()) add(c.chains.substringBefore(" → "))
                if (closed) add("已结束")
            }.joinToString(" · ")
            if (sub.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = sub,
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(D.s8))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = "↓ ${formatBytes(c.download)}",
                style = MaterialTheme.typography.bodySmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = MonoDigits,
                                fontFeatureSettings = "tnum",
                ),
                color = scheme.onSurface,
                maxLines = 1,
            )
            Text(
                text = "↑ ${formatBytes(c.upload)}",
                style = MaterialTheme.typography.labelMedium.digits(),
                color = scheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

private fun formatBytes(v: Long): String = when {
    v >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", v / 1048576.0)
    v >= 1024L -> String.format(Locale.US, "%.0f KB", v / 1024.0)
    else -> "${v} B"
}

/** 已结束的连接在列表里保留多久：短连接（DNS/TLS 握手、单次 HTTPS）也能被看见。 */
private const val CLOSED_LINGER_MS = 6000L

/** 列表行：closedAt 为 null 表示还在进行中，否则是「上一轮还在、这一轮消失」的时间。 */
private data class LiveRow(val ui: MihomoApi.ConnectionUi, val closedAt: Long?)

private val MihomoApi.ConnectionUi.key: String
    get() = id.ifBlank { "$host|$network|$chains" }

/**
 * 按连接 key 跨轮次合并出「活动 + 刚结束」的行列表。
 *
 * /connections 只给当前活着的条目，短连接在两次轮询之间就结束了；这里把它们保留
 * [CLOSED_LINGER_MS]，停在消失前最后一次快照（流量不再变），并排到列表末尾。
 */
private fun mergeRows(old: List<LiveRow>, fresh: List<MihomoApi.ConnectionUi>, now: Long): List<LiveRow> {
    val freshByKey = fresh.associateBy { it.key }
    val oldKeys = old.mapTo(HashSet()) { it.ui.key }
    val out = ArrayList<LiveRow>(fresh.size + old.size)
    old.forEach { row ->
        if (row.closedAt == null) freshByKey[row.ui.key]?.let { out.add(LiveRow(it, null)) }
    }
    fresh.forEach { if (it.key !in oldKeys) out.add(LiveRow(it, null)) }
    old.forEach { row ->
        if (row.closedAt == null && freshByKey[row.ui.key] == null) out.add(LiveRow(row.ui, now))
    }
    old.forEach { row ->
        val closedAt = row.closedAt ?: return@forEach
        if (now - closedAt <= CLOSED_LINGER_MS) out.add(row)
    }
    return out
}
