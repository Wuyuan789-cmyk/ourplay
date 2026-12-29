package com.callacat.ourplay.ui.screens

import com.callacat.ourplay.ui.components.LocalTopBarInset
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.callacat.ourplay.CustomNode
import com.callacat.ourplay.R
import com.callacat.ourplay.SubscriptionProfile
import dev.shizzi.Traffic
import com.callacat.ourplay.ui.components.AdaptiveTwoPane
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.components.SectionCard
import com.callacat.ourplay.ui.theme.AppReduceMotion
import com.callacat.ourplay.ui.theme.AppTheme
import com.callacat.ourplay.ui.theme.Motion
import kotlinx.coroutines.delay

/**
 * 「节点」页（Material 3）：自定义节点管理与测速。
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
    onSelect: (CustomNode?) -> Unit,
    /** 自动选优（url-test 组）是否开启。 */
    autoSelect: Boolean = false,
    onSelectAuto: () -> Unit = {},
    onDelete: (CustomNode) -> Unit,
    onTestAll: () -> Unit,
    /** 一键测速进行中：节点头部的测速控件显示转圈并禁用。 */
    customTestingAll: Boolean = false,
    /** 一键测速失败的节点地址：延迟位显示红色「失败」，与「未测速」区分。 */
    failedAddrs: Set<String> = emptySet(),
) {
    val scheme = MaterialTheme.colorScheme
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
            text = { Text("确定删除订阅「${profile.name}」？该订阅导入的节点会一并删除。") },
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
                .padding(
                    start = D.screenH,
                    end = D.screenH,
                    top = D.gap + LocalTopBarInset.current,
                    bottom = D.gap,
                ),
        ) {
            // 横屏两栏：订阅 → 左栏，节点 → 右栏；竖屏按顺序堆叠
            AdaptiveTwoPane(
                left = {
            // ---- 订阅（配置档）：FlClash 式的订阅列表，可手动/自动更新 ----
            SectionCard(
                title = if (subscriptions.isEmpty()) "订阅" else "订阅 · ${subscriptions.size}",
                icon = com.callacat.ourplay.R.drawable.ic_rss,
                actions = {
                    AssistChip(
                        onClick = { showProfile = true },
                        label = { Text("＋订阅") },
                    )
                    AssistChip(
                        onClick = onSubscriptionUpdateAll,
                        enabled = subscriptions.any { it.due() },
                        label = { Text("更新到期订阅") },
                    )
                },
            ) {
                if (subscriptions.isEmpty()) {
                    // 空态不加说明：标题「订阅」+「＋订阅」chip 已经说明一切
                } else {
                    subscriptions.forEachIndexed { index, profile ->
                        if (index > 0) Spacer(Modifier.height(D.gap))
                        SubscriptionCard(
                            profile = profile,
                            updating = profile.id in updatingSubscriptions,
                            onUpdate = { onSubscriptionUpdate(profile.id) },
                            onDelete = { pendingProfileDelete = profile },
                            onToggleAuto = { enabled -> onSubscriptionToggleAuto(profile.id, enabled) },
                        )
                    }
                }
            }
                },
                right = {
            SectionCard(
                title = if (nodes.isEmpty()) "已保存的自定义节点" else "已保存的自定义节点 · ${nodes.size}",
                icon = com.callacat.ourplay.R.drawable.ic_nodes,
                actions = {
                    // 一键测速：FlClash 式全局测速入口，取代每张卡上的单点测速按钮
                    if (customTestingAll) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = scheme.primary,
                            )
                            Text(
                                text = "测速中",
                                style = MaterialTheme.typography.labelMedium,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = D.s4),
                            )
                        }
                    } else {
                        TextButton(
                            onClick = onTestAll,
                            enabled = nodes.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = D.s8, vertical = D.s4),
                        ) {
                            Text("测速", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                },
            ) {
                // 官方节点：撤销自定义选择、切回内置地区线路
                OfficialNodeCard(
                    selected = selectedAddr == null && !autoSelect,
                    onSelect = { onSelect(null) },
                )

                if (nodes.isEmpty()) {
                    // 空态不加说明：官方节点卡常驻，添加入口在订阅卡
                } else {
                    Spacer(Modifier.height(D.gap))
                    AutoNodeCard(
                        selected = autoSelect,
                        nodeCount = nodes.size,
                        onSelect = onSelectAuto,
                    )
                    Spacer(Modifier.height(D.gap))
                    nodes.chunked(2).forEach { rowNodes ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = D.gap),
                            horizontalArrangement = Arrangement.spacedBy(D.gap),
                        ) {
                            rowNodes.forEach { node ->
                                val addr = node.addr
                                key(addr) {
                                    Box(Modifier.weight(1f)) {
                                        NodeCell(
                                            node = node,
                                            selected = node.addr == selectedAddr,
                                            latencyMs = latencyOf(node.addr),
                                            failed = addr in failedAddrs,
                                            measuring = customTestingAll,
                                            leaving = addr in leaving,
                                            onSelect = { onSelect(node) },
                                            onDelete = { pendingDelete = node },
                                        )
                                    }
                                }
                            }
                            repeat(2 - rowNodes.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
                },
            )
        }
    }
}

/** 空状态占位：卡内的浅色提示块，避免裸文字直接浮在卡片里。 */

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
    val reduce = AppReduceMotion
    val spinTransition = rememberInfiniteTransition(label = "sub-refresh-spin")
    val spinAngle by spinTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
        label = "sub-refresh-angle",
    )
    val updatedText = if (profile.lastUpdatedAt <= 0L) {
        "尚未更新"
    } else {
        "上次更新 ${relativeTime(profile.lastUpdatedAt)}"
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = scheme.surfaceContainerLow,
            contentColor = scheme.onSurface,
        ),
        border = BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Column(Modifier.padding(horizontal = D.s16, vertical = D.s12)) {
            // 第一行：身份信息（头像 + 名称 + 更新时间）
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 订阅名首字头像：比纯色块更快建立识别
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = scheme.primaryContainer,
                    contentColor = scheme.onPrimaryContainer,
                    modifier = Modifier.size(38.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = profile.name.trim().take(1).ifBlank { "订" },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                Column(
                    Modifier
                        .weight(1f)
                        .padding(start = D.s12),
                ) {
                    Text(
                        text = profile.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = updatedText,
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // 流量用量：来自订阅响应头 subscription-userinfo（机场没给就不显示这一段）
            if (profile.hasUsage) {
                Spacer(Modifier.height(D.s12))
                val ratio = if (profile.total > 0) (profile.used.toFloat() / profile.total) else 0f
                val nearFull = ratio >= 0.9f
                if (profile.total > 0) {
                    LinearProgressIndicator(
                        progress = { ratio.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = if (nearFull) scheme.error else scheme.primary,
                    )
                    Spacer(Modifier.height(D.s4))
                }
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = if (profile.total > 0) {
                            "已用 ${Traffic.format(profile.used)} / ${Traffic.format(profile.total)}"
                        } else {
                            "已用 ${Traffic.format(profile.used)}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (nearFull) scheme.error else scheme.onSurfaceVariant,
                    )
                    profile.expireText()?.let { expire ->
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = expire,
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Spacer(Modifier.height(D.s12))

            // 第二行：控制区（自动更新 + 说明 在左，刷新 + 删除 在右）
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(D.s8),
            ) {
                Box(
                    modifier = Modifier.height(40.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Switch(
                        checked = profile.autoUpdate,
                        onCheckedChange = onToggleAuto,
                    )
                }
                Text(
                    text = "自动更新 · 每 ${profile.updateIntervalHours}h",
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(
                    onClick = onUpdate,
                    enabled = !updating,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = "更新订阅",
                        tint = scheme.primary,
                        modifier = Modifier
                            .size(20.dp)
                            .graphicsLayer { rotationZ = if (updating && !reduce) spinAngle else 0f },
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = "删除订阅",
                        tint = scheme.error,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            val used = profile.used
            if (profile.total > 0L) {
                val ratio = (used.toDouble() / profile.total).coerceIn(0.0, 1.0)
                Spacer(Modifier.height(D.s8))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .background(scheme.surfaceContainerHighest, CircleShape),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(ratio.toFloat())
                            .height(6.dp)
                            .background(scheme.primary, CircleShape),
                    )
                }
                Spacer(Modifier.height(D.s4))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "已用 ${formatBytes(used)} / ${formatBytes(profile.total)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${(ratio * 100).toInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            if (profile.expireAt > 0L) {
                Spacer(Modifier.height(D.s4))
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
            if (profile.lastError.isNotBlank()) {
                Text(
                    text = profile.lastError,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.error,
                )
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
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(D.s8))
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("订阅链接") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(D.s8))
                OutlinedTextField(
                    value = hours,
                    onValueChange = { hours = it.filter(Char::isDigit).take(3) },
                    label = { Text("自动更新间隔（小时）") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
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

/**
 * 双列网格中的一个单元：占半行宽，带淡入淡出。
 *
 * 抽成独立函数是为了让 [AnimatedVisibility] 脱离 RowScope 接收者——
 * 否则在 Row 内容里会被解析成 RowScope 扩展重载而无法隐式调用。
 */
@Composable
private fun NodeCell(
    node: CustomNode,
    selected: Boolean,
    latencyMs: Long?,
    failed: Boolean,
    measuring: Boolean,
    leaving: Boolean,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
) {
    val reduce = AppReduceMotion
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    AnimatedVisibility(
        visible = shown && !leaving,
        enter = if (reduce) {
            fadeIn(tween(Motion.MICRO))
        } else {
            fadeIn(tween(Motion.ENTER, easing = Motion.EASE))
        },
        exit = if (reduce) {
            fadeOut(tween(Motion.MICRO))
        } else {
            fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT))
        },
    ) {
        NodeCard(
            node = node,
            selected = selected,
            latencyMs = latencyMs,
            failed = failed,
            measuring = measuring,
            onSelect = onSelect,
            onDelete = onDelete,
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun NodeCard(
    node: CustomNode,
    selected: Boolean,
    latencyMs: Long?,
    failed: Boolean,
    measuring: Boolean,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
) {
    val reduce = AppReduceMotion
    val scheme = MaterialTheme.colorScheme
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
    val measuringPending = measuring && latencyMs == null && !failed
    val latencyText = when {
        failed -> "失败"
        latencyMs != null -> "${latencyMs}ms"
        measuring -> "…"
        else -> "未测速"
    }
    // 延迟颜色由文本反解，保证 AnimatedContent 过渡中新旧值各自着色正确；
    // 主题色在组合期先取出，供非组合函数 colorFor 使用
    val errColor = scheme.error
    val mutedColor = scheme.onSurfaceVariant
    val okColor = AppTheme.stateConnected
    val warnColor = AppTheme.stateConnecting
    // 延迟出现/变化：滑动+淡入，比纯交叉淡化更易感知
    val latencyTransition = if (reduce) {
        fadeIn(tween(Motion.MICRO)) togetherWith fadeOut(tween(Motion.MICRO))
    } else {
        (fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) +
            slideInVertically(tween(Motion.ENTER, easing = Motion.EASE)) { it / 2 }) togetherWith
            (fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) +
                slideOutVertically(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) { -it / 2 })
    }
    // 新延迟到达时轻微弹跳，让「结果出来了」有明确反馈
    val pop = remember { Animatable(1f) }
    LaunchedEffect(latencyText) {
        if (latencyMs != null && !reduce) {
            pop.snapTo(1.14f)
            pop.animateTo(1f, tween(220, easing = Motion.EASE))
        }
    }
    fun colorFor(text: String): Color = when {
        text == "失败" -> errColor
        text == "未测速" || text == "…" -> mutedColor
        else -> {
            val ms = text.removeSuffix("ms").toLongOrNull()
            com.callacat.ourplay.ui.theme.latencyColor(
                ms,
                idle = mutedColor,
                ok = okColor,
                slow = warnColor,
                fail = errColor,
            )
        }
    }
    val pulseTransition = rememberInfiniteTransition(label = "latency-pulse")
    val pulse by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(tween(500), RepeatMode.Reverse),
        label = "latency-pulse-alpha",
    )
    val latencyAlpha = if (measuringPending && !reduce) pulse else 1f
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onSelect,
                onLongClick = onDelete,
            ),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) scheme.primary else scheme.outlineVariant),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = D.s12, vertical = D.s8),
        ) {
            Text(
                text = node.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(D.s4))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = MaterialTheme.shapes.extraSmall,
                    color = if (selected) scheme.onSecondaryContainer.copy(alpha = 0.10f)
                    else scheme.surfaceContainerHighest,
                    contentColor = scheme.onSurface,
                ) {
                    Text(
                        text = node.protoLabel,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = D.s4, vertical = D.s4),
                    )
                }
                Spacer(Modifier.width(D.s4))
                AnimatedContent(
                    targetState = latencyText,
                    transitionSpec = { latencyTransition },
                    label = "node-latency",
                ) { t ->
                    Text(
                        text = t,
                        style = MaterialTheme.typography.labelSmall,
                        color = colorFor(t),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier
                            .alpha(latencyAlpha)
                            .graphicsLayer {
                                scaleX = pop.value
                                scaleY = pop.value
                            },
                    )
                }
                if (node.insecure) {
                    Spacer(Modifier.width(D.s4))
                    Text(
                        text = "跳过证书校验",
                        style = MaterialTheme.typography.labelSmall,
                        color = errColor,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.weight(1f))
                // 颜色之外的选中线索：色弱用户靠它判断当前节点
                if (selected) {
                    Icon(
                        painter = painterResource(R.drawable.ic_check),
                        contentDescription = "当前节点",
                        tint = scheme.primary,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

/**
 * 「官方节点」选项：撤销自定义节点选择、切回内置地区线路。
 * 选中态与 NodeCard 一致（secondaryContainer + 对勾），让「官方/自定义」的切换一目了然。
 */
@Composable
private fun OfficialNodeCard(
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val container by animateColorAsState(
        targetValue = if (selected) scheme.secondaryContainer else scheme.surfaceContainerLow,
        animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
        label = "official-node-container",
    )
    val content by animateColorAsState(
        targetValue = if (selected) scheme.onSecondaryContainer else scheme.onSurface,
        animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
        label = "official-node-content",
    )
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) scheme.primary else scheme.outlineVariant),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = D.s12, vertical = D.s8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "官方节点",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                )
                Spacer(Modifier.height(D.s4))
                Text(
                    text = "内置地区线路 · 无需订阅",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
                )
            }
            if (selected) {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = "当前使用官方节点",
                    tint = scheme.primary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/** 自动选优卡：全部自定义节点进 url-test 组，mihomo 测速选最快。 */
@Composable
private fun AutoNodeCard(
    selected: Boolean,
    nodeCount: Int,
    onSelect: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val container by animateColorAsState(
        targetValue = if (selected) scheme.secondaryContainer else scheme.surfaceContainerLow,
        animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
        label = "auto-node-container",
    )
    val content by animateColorAsState(
        targetValue = if (selected) scheme.onSecondaryContainer else scheme.onSurface,
        animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
        label = "auto-node-content",
    )
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) scheme.primary else scheme.outlineVariant),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = D.s12, vertical = D.s8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "自动选优",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                )
                Spacer(Modifier.height(D.s4))
                Text(
                    text = "$nodeCount 个节点 · 自动选延迟最低的（url-test）",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
                )
            }
            if (selected) {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = "当前使用自动选优",
                    tint = scheme.primary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}


