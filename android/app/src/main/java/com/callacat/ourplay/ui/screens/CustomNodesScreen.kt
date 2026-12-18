package com.callacat.ourplay.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.callacat.ourplay.CustomNode
import com.callacat.ourplay.R
import com.callacat.ourplay.SubscriptionProfile
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.theme.AppReduceMotion
import com.callacat.ourplay.ui.theme.AnimatedValueText
import com.callacat.ourplay.ui.theme.AppTheme
import com.callacat.ourplay.ui.theme.Motion
import com.callacat.ourplay.ui.theme.swapTransition
import com.callacat.ourplay.ui.theme.rememberPressScale
import kotlinx.coroutines.delay

/**
 * 「节点」页（Material 3）：自定义节点管理 + 推荐节点面板。
 *
 * - 卡片显示：名称 / host:port · 加密 / 实时测速结果 / 当前选中标记
 * - 点卡片 = 设为当前节点；右侧按钮 = 测速 / 收藏 / 删除（二次确认）
 * - 支持 ss:// 链接导入或手填 host:port + 密码
 */
@Composable
fun CustomNodesScreen(
    nodes: List<CustomNode>,
    selectedAddr: String?,
    latencyOf: (String) -> Long?,
    subscriptions: List<SubscriptionProfile> = emptyList(),
    updatingSubscriptions: Set<String> = emptySet(),
    onSubscriptionAdd: (name: String, url: String, intervalHours: Int) -> Unit = { _, _, _ -> },
    onSubscriptionUpdate: (id: String) -> Unit = {},
    onSubscriptionUpdateAll: () -> Unit = {},
    onSubscriptionDelete: (id: String) -> Unit = {},
    onSubscriptionToggleAuto: (id: String, enabled: Boolean) -> Unit = { _, _ -> },
    onAdd: (CustomNode) -> Unit,
    onSelect: (CustomNode?) -> Unit,
    onDelete: (CustomNode) -> Unit,
    onToggleFav: (CustomNode) -> Unit,
    onTest: (CustomNode) -> Unit,
    onTestAll: () -> Unit,
    onImportSubscription: (url: String, tag: String) -> Unit,
    recommend: List<com.callacat.ourplay.RecommendedNode>,
    recommendLoading: Boolean,
    recommendOpen: Boolean,
    onToggleRecommend: () -> Unit,
    recommendSources: List<com.callacat.ourplay.RecommendFetcher.SourceStat>,
    recommendPoolInfo: String = "",
    onAddRecommendSource: (url: String) -> Unit,
    onRefreshRecommend: () -> Unit,
    onUseRecommend: (com.callacat.ourplay.RecommendedNode, Boolean) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    var showAdd by remember { mutableStateOf(false) }
    var showSub by remember { mutableStateOf(false) }
    var showProfile by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<CustomNode?>(null) }
    var pendingProfileDelete by remember { mutableStateOf<SubscriptionProfile?>(null) }
    val reduce = AppReduceMotion
    // 删除节点：先标记「离开中」播完消失动画，再真正从列表移除
    val leaving = remember { mutableStateListOf<String>() }
    LaunchedEffect(leaving.toList()) {
        val addr = leaving.firstOrNull() ?: return@LaunchedEffect
        if (!reduce) delay(Motion.EXIT.toLong())
        nodes.firstOrNull { it.addr == addr }?.let(onDelete)
        leaving.remove(addr)
    }

    if (showSub) {
        SubscriptionDialog(
            onDismiss = { showSub = false },
            onConfirm = { url, tag -> showSub = false; onImportSubscription(url, tag) },
        )
    }
    if (showAdd) {
        AddNodeDialog(
            onDismiss = { showAdd = false },
            onSave = { showAdd = false; onAdd(it) },
        )
    }
    if (showProfile) {
        AddSubscriptionDialog(
            onDismiss = { showProfile = false },
            onSave = { name, url, hours ->
                showProfile = false
                onSubscriptionAdd(name, url, hours)
            },
        )
    }
    pendingProfileDelete?.let { profile ->
        AlertDialog(
            onDismissRequest = { pendingProfileDelete = null },
            title = { Text("删除订阅") },
            text = { Text("确定删除订阅「${profile.name}」？已导入的节点会保留。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingProfileDelete = null
                    onSubscriptionDelete(profile.id)
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { pendingProfileDelete = null }) { Text("取消") }
            },
        )
    }
    pendingDelete?.let { node ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除节点") },
            text = { Text("确定删除「${node.name}」？") },
            confirmButton = {
                TextButton(onClick = { pendingDelete = null; leaving += node.addr }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            },
        )
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val minH = maxHeight
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = minH)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = D.screenH),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = D.gap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "节点",
                    style = MaterialTheme.typography.titleLarge,
                    color = scheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { showAdd = true }) {
                    Text("＋", style = MaterialTheme.typography.titleLarge, color = scheme.primary)
                }
            }

            // ---- 订阅（配置档）：FlClash 式的订阅列表，可手动/自动更新 ----
            SectionLabel("订阅")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(D.gap),
            ) {
                FilledTonalButton(onClick = { showProfile = true }) {
                    Text("＋订阅")
                }
                OutlinedButton(
                    onClick = onSubscriptionUpdateAll,
                    enabled = subscriptions.any { it.due() },
                ) {
                    Text("更新到期订阅")
                }
            }
            if (subscriptions.isEmpty()) {
                Text(
                    text = "还没有订阅 · 添加机场订阅链接后可一键更新节点",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, bottom = D.gap),
                )
            } else {
                subscriptions.forEach { profile ->
                    SubscriptionCard(
                        profile = profile,
                        updating = profile.id in updatingSubscriptions,
                        onUpdate = { onSubscriptionUpdate(profile.id) },
                        onDelete = { pendingProfileDelete = profile },
                        onToggleAuto = { enabled -> onSubscriptionToggleAuto(profile.id, enabled) },
                    )
                }
                Spacer(Modifier.height(D.gap))
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = D.gap),
                horizontalArrangement = Arrangement.spacedBy(D.gap),
            ) {
                FilledTonalButton(onClick = onToggleRecommend) {
                    Text(if (recommendOpen) "收起推荐" else "推荐")
                }
                OutlinedButton(onClick = { showSub = true }) {
                    Text("链接导入")
                }
            }

            SectionLabel("已保存的自定义节点")

            if (nodes.isEmpty()) {
                Text(
                    text = "暂无自定义节点 · 可用「推荐」或「订阅导入」快速添加",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, bottom = D.gap),
                )
            }

            nodes.forEach { node ->
                val addr = node.addr
                key(addr) {
                    var shown by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) { shown = true }
                    AnimatedVisibility(
                        visible = shown && addr !in leaving,
                        enter = if (reduce) {
                            fadeIn(tween(Motion.MICRO))
                        } else {
                            fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) +
                                expandVertically(animationSpec = tween(Motion.ENTER, easing = Motion.EASE))
                        },
                        exit = if (reduce) {
                            fadeOut(tween(Motion.MICRO))
                        } else {
                            fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) +
                                shrinkVertically(animationSpec = tween(Motion.EXIT, easing = Motion.EASE_EXIT))
                        },
                    ) {
                        val selected = node.addr == selectedAddr
                        val ms = latencyOf(node.addr)
                        NodeCard(
                            node = node,
                            selected = selected,
                            latencyMs = ms,
                            onSelect = { onSelect(node) },
                            onTest = { onTest(node) },
                            onToggleFav = { onToggleFav(node) },
                            onDelete = { pendingDelete = node },
                        )
                    }
                }
            }

            // ---- 推荐节点面板（公开源，仅手动试用）----
            AnimatedVisibility(
                visible = recommendOpen,
                enter = fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) +
                    expandVertically(animationSpec = tween(Motion.ENTER, easing = Motion.EASE)),
                exit = fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) +
                    shrinkVertically(animationSpec = tween(Motion.EXIT, easing = Motion.EASE_EXIT)),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    SectionLabel("推荐 · 公开免费源")
                    RecommendPanel(
                        nodes = recommend,
                        loading = recommendLoading,
                        sources = recommendSources,
                        poolInfo = recommendPoolInfo,
                        onRefresh = onRefreshRecommend,
                        onUse = onUseRecommend,
                        onAddSource = onAddRecommendSource,
                    )
                }
            }

            Spacer(Modifier.height(D.gap))
        }
    }
}

/**
 * 订阅卡片：名称 / 节点数 / 上次更新 / 流量配额 / 到期时间 / 自动更新开关。
 *
 * 布局参照 FlClash 的配置档卡片，但只展示我们真正拿得到的数据（流量来自
 * subscription-userinfo 响应头，没有就干脆不显示）。
 */
@Composable
private fun SubscriptionCard(
    profile: SubscriptionProfile,
    updating: Boolean,
    onUpdate: () -> Unit,
    onDelete: () -> Unit,
    onToggleAuto: (Boolean) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = D.gap),
        shape = MaterialTheme.shapes.small,
        colors = CardDefaults.cardColors(
            containerColor = scheme.surfaceContainerLow,
            contentColor = scheme.onSurface,
        ),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = profile.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (updating) "更新中…" else "${profile.nodeCount} 个节点",
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                )
                IconButton(onClick = onUpdate, enabled = !updating) {
                    if (updating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = scheme.primary,
                        )
                    } else {
                        Text("⟳", style = MaterialTheme.typography.titleMedium, color = scheme.primary)
                    }
                }
            }

            val used = profile.used
            if (profile.total > 0L) {
                val ratio = (used.toDouble() / profile.total).coerceIn(0.0, 1.0)
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .background(scheme.surfaceContainerHighest, RoundedCornerShape(2.dp)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(ratio.toFloat())
                            .height(4.dp)
                            .background(scheme.primary, RoundedCornerShape(2.dp)),
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "已用 ${formatBytes(used)} / ${formatBytes(profile.total)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                )
            }
            if (profile.expireAt > 0L) {
                Text(
                    text = "到期 ${java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(profile.expireAt * 1000))}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (profile.expireAt * 1000L < System.currentTimeMillis()) {
                        scheme.error
                    } else {
                        scheme.onSurfaceVariant
                    },
                )
            }
            val updatedText = if (profile.lastUpdatedAt <= 0L) {
                "尚未更新"
            } else {
                "上次更新 ${relativeTime(profile.lastUpdatedAt)}"
            }
            Text(
                text = updatedText,
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
            )
            if (profile.lastError.isNotBlank()) {
                Text(
                    text = profile.lastError,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.error,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Switch(
                    checked = profile.autoUpdate,
                    onCheckedChange = onToggleAuto,
                )
                Text(
                    text = "自动更新（每 ${profile.updateIntervalHours} 小时）",
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDelete) { Text("删除") }
            }
        }
    }
}

/** 字节数 → 人类可读。 */
private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var idx = 0
    while (value >= 1024 && idx < units.lastIndex) {
        value /= 1024
        idx++
    }
    return if (idx == 0) "${bytes.toInt()} ${units[idx]}" else String.format(java.util.Locale.US, "%.1f %s", value, units[idx])
}

/** 相对时间（多久之前）。 */
private fun relativeTime(ts: Long): String {
    val diff = System.currentTimeMillis() - ts
    return when {
        diff < 60_000L -> "刚刚"
        diff < 3_600_000L -> "${diff / 60_000L} 分钟前"
        diff < 86_400_000L -> "${diff / 3_600_000L} 小时前"
        else -> "${diff / 86_400_000L} 天前"
    }
}

/** 添加订阅对话框：名称 / 链接 / 自动更新间隔。 */
@Composable
private fun AddSubscriptionDialog(
    onDismiss: () -> Unit,
    onSave: (name: String, url: String, intervalHours: Int) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var hours by remember { mutableStateOf("12") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加订阅") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("名称（可空）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("订阅链接") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = hours,
                    onValueChange = { hours = it.filter(Char::isDigit).take(3) },
                    label = { Text("自动更新间隔（小时）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(name.trim(), url.trim(), hours.toIntOrNull() ?: 12)
            }) { Text("添加") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun NodeCard(
    node: CustomNode,
    selected: Boolean,
    latencyMs: Long?,
    onSelect: () -> Unit,
    onTest: () -> Unit,
    onToggleFav: () -> Unit,
    onDelete: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val latencyTarget = when {
        latencyMs == null -> scheme.onSurfaceVariant
        latencyMs < 120 -> AppTheme.stateConnected
        latencyMs < 300 -> AppTheme.stateConnecting
        else -> scheme.error
    }
    val latencyColor by animateColorAsState(
        targetValue = latencyTarget,
        animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
        label = "latency-color",
    )
    val container by animateColorAsState(
        targetValue = if (selected) scheme.secondaryContainer else scheme.surfaceContainerLow,
        animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
        label = "node-container",
    )
    val content by animateColorAsState(
        targetValue = if (selected) scheme.onSecondaryContainer else scheme.onSurface,
        animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
        label = "node-content",
    )
    Card(
        onClick = onSelect,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = D.gap),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
        border = BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = D.cardPad, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = node.name,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    AnimatedVisibility(
                        visible = selected,
                        enter = fadeIn(tween(Motion.MICRO, easing = Motion.EASE)),
                        exit = fadeOut(tween(90, easing = Motion.EASE_EXIT)),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_check),
                            contentDescription = "当前节点",
                            tint = scheme.primary,
                            modifier = Modifier
                                .padding(start = 6.dp)
                                .size(16.dp),
                        )
                    }
                }
                Text(
                    text = "${node.protoLabel}  ·  ${node.addr}",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            TextButton(onClick = onTest) {
                AnimatedValueText(
                    text = if (latencyMs == null) "测速" else "${latencyMs}ms",
                    style = MaterialTheme.typography.labelMedium,
                    color = latencyColor,
                    fontWeight = FontWeight.Bold,
                )
            }
            val (favSource, favPress) = rememberPressScale(0.88f)
            IconButton(onClick = onToggleFav, interactionSource = favSource, modifier = favPress) {
                AnimatedValueText(
                    text = if (node.favorite) "★" else "☆",
                    style = MaterialTheme.typography.titleMedium,
                    color = scheme.primary,
                )
            }
            val (delSource, delPress) = rememberPressScale(0.88f)
            IconButton(onClick = onDelete, interactionSource = delSource, modifier = delPress) {
                Text(
                    text = "✕",
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 添加节点：支持 ss:// 链接或手填。 */
@Composable
private fun AddNodeDialog(onDismiss: () -> Unit, onSave: (CustomNode) -> Unit) {
    var name by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var method by remember { mutableStateOf("aes-256-gcm") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加自定义节点") },
        text = {
            Column {
                Field("名称（可空）", name) { name = it }
                Field("ss:// 或 trojan:// 链接", address) { address = it }
                Field("密码", password) { password = it }
                Field("加密方式", method) { method = it }
                error?.let {
                    Text(
                        text = it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val raw = address.trim()
                val parsed = when {
                    raw.startsWith("trojan://") -> com.callacat.ourplay.SubscriptionParser.parseTrojanUri(raw)
                    raw.startsWith("vless://") -> com.callacat.ourplay.SubscriptionParser.parseVlessUri(raw)
                    raw.startsWith("vmess://") -> com.callacat.ourplay.SubscriptionParser.parseVmessUri(raw)
                    raw.startsWith("ss://") -> com.callacat.ourplay.CustomNodeStore.parseSsUri(raw)
                    else -> {
                        val host = raw.substringBeforeLast(':', "")
                        val port = raw.substringAfterLast(':', "").toIntOrNull() ?: 0
                        if (host.isBlank() || port <= 0 || password.isBlank()) null
                        else CustomNode(name.ifBlank { host }, host, port, password, method.ifBlank { "aes-256-gcm" })
                    }
                }
                if (parsed == null) error = "地址或密码不完整" else onSave(parsed)
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp),
    )
}

/** 订阅导入：机场链接（base64 列表或 Clash YAML），仅导入 Shadowsocks 节点。 */
@Composable
private fun SubscriptionDialog(
    onDismiss: () -> Unit,
    onConfirm: (url: String, tag: String) -> Unit,
) {
    var url by remember { mutableStateOf("") }
    var tag by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("从订阅导入") },
        text = {
            Column {
                Text(
                    text = "支持机场订阅链接（base64 列表或 Clash YAML）。本内核只支持 Shadowsocks，" +
                        "vmess/vless/trojan 会被跳过。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                Field("订阅链接", url) { url = it }
                Field("备注名（可空，会加到节点名前）", tag) { tag = it }
                error?.let {
                    Text(
                        text = it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (!url.trim().startsWith("http")) error = "请输入 http(s) 开头的订阅链接"
                else onConfirm(url.trim(), tag.trim())
            }) { Text("导入") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/**
 * 推荐节点面板：来自公开免费订阅源，实测延迟后按快慢排序。
 * 顶部固定安全警示 —— 这些节点由陌生人运营，可能记录流量，只建议试用。
 */
@Composable
private fun RecommendPanel(
    nodes: List<com.callacat.ourplay.RecommendedNode>,
    loading: Boolean,
    sources: List<com.callacat.ourplay.RecommendFetcher.SourceStat>,
    poolInfo: String,
    onRefresh: () -> Unit,
    onUse: (com.callacat.ourplay.RecommendedNode, Boolean) -> Unit,
    onAddSource: (String) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    var showSources by remember { mutableStateOf(false) }
    var showAddSource by remember { mutableStateOf(false) }
    if (showAddSource) {
        var url by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddSource = false },
            title = { Text("添加推荐源") },
            text = {
                Column {
                    Text(
                        text = "填一个能返回节点列表的 URL（base64 列表或 Clash YAML）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text("https://…") },
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (url.trim().startsWith("http")) {
                        onAddSource(url.trim())
                        showAddSource = false
                    }
                }) { Text("添加并刷新") }
            },
            dismissButton = { TextButton(onClick = { showAddSource = false }) { Text("取消") } },
        )
    }

    Column(Modifier.fillMaxWidth()) {
        // 警示条
        Surface(
            shape = MaterialTheme.shapes.small,
            color = AppTheme.stateConnecting.copy(alpha = 0.12f),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "公开免费节点由陌生人运营，可能记录或篡改流量；仅建议临时试用，不要登录重要账号。",
                color = AppTheme.stateConnecting,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                val headTransition = swapTransition()
                AnimatedContent(
                    targetState = loading,
                    transitionSpec = { headTransition },
                    label = "recommend-head",
                ) { busy ->
                if (busy) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(
                            text = "正在抓取并测速…",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                } else {
                    val ok = sources.count { it.ok }
                    Text(
                        text = buildString {
                            append("可用 ${nodes.size} 个")
                            if (sources.isNotEmpty()) append(" · 源 $ok/${sources.size}")
                            if (poolInfo.isNotBlank()) append(" · $poolInfo")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showSources = !showSources }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                    )
                }
                }
            }
            TextButton(onClick = { showAddSource = true }) { Text("＋源") }
            TextButton(onClick = onRefresh, enabled = !loading) { Text("刷新") }
        }
        AnimatedVisibility(
            visible = showSources && sources.isNotEmpty(),
            enter = fadeIn(tween(Motion.MICRO, easing = Motion.EASE)) +
                expandVertically(animationSpec = tween(Motion.ENTER, easing = Motion.EASE)),
            exit = fadeOut(tween(90, easing = Motion.EASE_EXIT)) +
                shrinkVertically(animationSpec = tween(Motion.EXIT, easing = Motion.EASE_EXIT)),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
            ) {
                sources.forEach { st ->
                    Text(
                        text = (if (st.ok) "✓ " else "✗ ") +
                            st.url.substringAfter("://").take(38) +
                            if (st.ok) "  ${st.ssCount} SS" else "  ${st.error ?: "失败"}",
                        color = if (st.ok && st.ssCount > 0) AppTheme.stateConnected else scheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        // 2 列网格卡片：结果集变化（刷新/轮转）时整块淡入淡出，空态给一句说明
        val gridTransition = swapTransition()
        AnimatedContent(
            targetState = nodes,
            transitionSpec = { gridTransition },
            label = "recommend-grid",
        ) { list ->
        if (list.isEmpty()) {
            Text(
                text = if (loading) "正在探测节点可用性…" else "本轮没有可用节点，点「刷新」再试",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = D.gap),
            )
        }
        list.take(20).chunked(2).forEach { rowNodes ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = D.gap),
                horizontalArrangement = Arrangement.spacedBy(D.gap),
            ) {
                rowNodes.forEach { rec ->
                    Card(
                        modifier = Modifier.weight(1f),
                        shape = MaterialTheme.shapes.medium,
                        colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerLow),
                        border = BorderStroke(1.dp, scheme.outlineVariant),
                    ) {
                        Column(Modifier.padding(D.cardPad)) {
                            Text(
                                text = rec.node.name,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${rec.node.protoLabel}  ·  ${rec.node.addr}",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${rec.latencyMs ?: "-"}ms",
                                style = MaterialTheme.typography.labelMedium,
                                color = when {
                                    (rec.latencyMs ?: 9999) < 600 -> AppTheme.stateConnected
                                    else -> AppTheme.stateConnecting
                                },
                                fontWeight = FontWeight.Bold,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TextButton(onClick = { onUse(rec, true) }) { Text("试用") }
                                TextButton(onClick = { onUse(rec, false) }) { Text("保存") }
                            }
                        }
                    }
                }
                repeat(2 - rowNodes.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        }
    }
}

/** 分组标题：labelLarge + primary。 */
@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = D.groupTop, bottom = 6.dp),
    )
}
