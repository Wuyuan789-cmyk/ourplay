package com.callacat.ourplay.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.text.style.TextOverflow
import com.callacat.ourplay.MihomoApi
import com.callacat.ourplay.MihomoEngine
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.components.PageHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.util.Locale

/** 实时连接页：经 mihomo REST API 读取当前活动连接（仅自定义节点可用）。 */
@Composable
fun ConnectionsScreen(onBack: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var list by remember { mutableStateOf<List<MihomoApi.ConnectionUi>?>(null) }
    var running by remember { mutableStateOf(MihomoEngine.isRunning) }
    LaunchedEffect(Unit) {
        while (isActive) {
            running = MihomoEngine.isRunning
            list = if (running) withContext(Dispatchers.IO) { MihomoApi.connections() } else null
            delay(1500)
        }
    }
    Scaffold(
        containerColor = scheme.background,
        topBar = {
            PageHeader(
                title = "实时连接",
                subtitle = when {
                    !running -> "仅自定义节点连接时可用"
                    list == null -> "正在读取…"
                    else -> "${list?.size ?: 0} 条活动连接"
                },
                onBack = onBack,
            )
        },
    ) { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            val items = list
            when {
                !running -> ConnectionsHint("未连接自定义节点\n实时连接仅在自定义节点（mihomo）连接时可用")
                items == null -> ConnectionsHint("正在读取…")
                items.isEmpty() -> ConnectionsHint("暂无活动连接")
                else -> LazyColumn(
                    contentPadding = PaddingValues(horizontal = D.screenH, vertical = D.gap),
                    verticalArrangement = Arrangement.spacedBy(D.s8),
                ) {
                    items(items) { c -> ConnectionRow(c) }
                }
            }
        }
    }
}

@Composable
private fun ConnectionsHint(text: String) {
    Box(
        modifier = Modifier.fillMaxSize().padding(D.screenH),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
private fun ConnectionRow(c: MihomoApi.ConnectionUi) {
    val scheme = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(horizontal = D.s12, vertical = D.s8)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = c.host,
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(D.s8))
                Text(
                    text = "↓${formatBytes(c.download)} ↑${formatBytes(c.upload)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            val sub = buildString {
                if (c.network.isNotBlank()) append(c.network)
                if (c.rule.isNotBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append("规则 ${c.rule}")
                }
                if (c.chains.isNotBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append(c.chains)
                }
            }
            if (sub.isNotEmpty()) {
                Text(
                    text = sub,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun formatBytes(v: Long): String = when {
    v >= 1024L * 1024L -> String.format(Locale.US, "%.1fMB", v / 1024.0 / 1024.0)
    v >= 1024L -> String.format(Locale.US, "%.0fKB", v / 1024.0)
    else -> "${v}B"
}
