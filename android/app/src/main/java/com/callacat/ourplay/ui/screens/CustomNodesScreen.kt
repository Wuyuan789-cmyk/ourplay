package com.callacat.ourplay.ui.screens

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.LocalIndication
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.callacat.ourplay.CustomNode
import com.callacat.ourplay.R
import com.callacat.ourplay.ui.theme.AppReduceMotion
import com.callacat.ourplay.ui.theme.AppTheme
import com.callacat.ourplay.ui.theme.Motion
import com.callacat.ourplay.ui.theme.rememberPressScale
import androidx.compose.foundation.layout.width
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import kotlinx.coroutines.delay
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import com.callacat.ourplay.ui.components.AppBackground
import com.callacat.ourplay.ui.components.AppCard
import com.callacat.ourplay.ui.components.D

/**
 * 「节点」页：自定义节点管理（参考 FlClash 的配置页：卡片列表 + 右上角添加）。
 *
 * - 卡片显示：名称 / host:port · 加密 / 实时测速结果徽章 / 当前选中标记
 * - 点卡片 = 设为当前节点；右侧☆ = 收藏置顶；长按 = 删除（二次确认）
 * - 支持 ss:// 链接导入或手填 host:port + 密码
 */
@Composable
fun CustomNodesScreen(
    nodes: List<CustomNode>,
    selectedAddr: String?,
    latencyOf: (String) -> Long?,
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
    val palette = AppTheme
    var showAdd by remember { mutableStateOf(false) }
    var showSub by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<CustomNode?>(null) }
    val reduce = AppReduceMotion
    // 删除节点：先标记「离开中」播完消失动画，再真正从列表移除——
    // 节点从 nodes 里瞬间消失的话组合会跟着被移除，看不到 exit 动画。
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
    pendingDelete?.let { node ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除节点") },
            text = { Text("确定删除「${node.name}」？") },
            confirmButton = {
                TextButton(onClick = { pendingDelete = null; leaving += node.addr }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("取消") } },
        )
    }

    AppBackground(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
                val minH = maxHeight
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = minH)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = D.screenH),
                ) {
                    // 页头：第一行只有「标题 + ＋」，操作单独一行，避免四个元素挤在一起
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "自定义节点",
                            color = palette.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.weight(1f))
                        val (addSource, addPress) = rememberPressScale(0.94f)
                        Text(
                            text = "＋",
                            color = palette.brandStart,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .then(addPress)
                                .clip(RoundedCornerShape(D.chipRadius))
                                .clickable(interactionSource = addSource, indication = LocalIndication.current) {
                                    showAdd = true
                                }
                                .padding(horizontal = 10.dp, vertical = 2.dp),
                        )
                    }

                    // 操作行：推荐 / 订阅（同尺寸胶囊，与标题分层）
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = D.gap),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PillAction(
                            text = if (recommendOpen) "收起推荐" else "推荐",
                            emphasized = recommendOpen,
                            onClick = onToggleRecommend,
                        )
                        PillAction(text = "订阅导入", onClick = { showSub = true })
                        Spacer(Modifier.weight(1f))
                    }

                    // 我的节点：只放自定义节点；官方节点在连接页的节点行里选，
                    // 不在这里占位（用户反馈那张「使用官方节点」卡片碍眼）
                    SectionLabel("已保存的自定义节点")

                    AnimatedVisibility(
                        visible = nodes.isEmpty(),
                        enter = fadeIn(tween(Motion.ENTER, easing = Motion.EASE)),
                        exit = fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT)),
                    ) {
                        Text(
                            text = "暂无自定义节点 · 可用「推荐」或「订阅导入」快速添加",
                            color = palette.textTertiary.copy(alpha = 0.85f),
                            fontSize = 10.sp,
                            modifier = Modifier.padding(top = 2.dp, bottom = 10.dp),
                        )
                    }

                    nodes.forEach { node ->
                        val addr = node.addr
                        key(addr) {
                            // 首次组合先隐藏再展开显示，保证入场动画必然播放（也覆盖进页时「卡片落位」效果）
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
                                val (testSource, testPress) = rememberPressScale(0.94f)
                                val (favSource, favPress) = rememberPressScale(0.94f)
                                val (delSource, delPress) = rememberPressScale(0.94f)
                                AppCard(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(56.dp)
                                        .padding(bottom = 8.dp),
                                    selected = selected,
                                    chip = true,
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(start = D.cardPad, end = D.cardPad),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable { onSelect(node) },
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    text = node.name,
                                                    color = palette.textPrimary,
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false),
                                                )
                                                if (selected) {
                                                    Icon(
                                                        painter = painterResource(R.drawable.ic_check),
                                                        contentDescription = null,
                                                        tint = palette.brandStart,
                                                        modifier = Modifier
                                                            .padding(start = 6.dp)
                                                            .size(14.dp),
                                                    )
                                                }
                                            }
                                            Text(
                                                text = "${node.protoLabel}  ·  ${node.addr}",
                                                color = palette.textTertiary,
                                                fontSize = 10.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(top = 2.dp),
                                            )
                                        }
                                        // 测速结果徽章（点一下重测）
                                        Text(
                                            text = when {
                                                ms == null -> "测速"
                                                else -> "${ms}ms"
                                            },
                                            color = when {
                                                ms == null -> palette.textTertiary
                                                ms < 120 -> palette.stateConnected
                                                ms < 300 -> palette.stateConnecting
                                                else -> palette.stateError
                                            },
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier
                                                .then(testPress)
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable(interactionSource = testSource, indication = LocalIndication.current) {
                                                    onTest(node)
                                                }
                                                .padding(horizontal = 8.dp, vertical = 5.dp),
                                        )
                                        // 收藏
                                        Text(
                                            text = if (node.favorite) "★" else "☆",
                                            color = palette.gold,
                                            fontSize = 15.sp,
                                            modifier = Modifier
                                                .then(favPress)
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable(interactionSource = favSource, indication = LocalIndication.current) {
                                                    onToggleFav(node)
                                                }
                                                .padding(horizontal = 6.dp, vertical = 4.dp),
                                        )
                                        // 删除
                                        Text(
                                            text = "✕",
                                            color = palette.textTertiary,
                                            fontSize = 12.sp,
                                            modifier = Modifier
                                                .then(delPress)
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable(interactionSource = delSource, indication = LocalIndication.current) {
                                                    pendingDelete = node
                                                }
                                                .padding(horizontal = 6.dp, vertical = 4.dp),
                                        )
                                    }
                                }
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

                    Spacer(Modifier.height(16.dp))
                }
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
                error?.let { Text(it, color = androidx.compose.material3.MaterialTheme.colorScheme.error, fontSize = 11.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val raw = address.trim()
                val parsed = if (raw.startsWith("trojan://")) {
                    com.callacat.ourplay.SubscriptionParser.parseTrojanUri(raw)
                } else if (raw.startsWith("ss://")) {
                    com.callacat.ourplay.CustomNodeStore.parseSsUri(raw)
                } else {
                    val host = raw.substringBeforeLast(':', "")
                    val port = raw.substringAfterLast(':', "").toIntOrNull() ?: 0
                    if (host.isBlank() || port <= 0 || password.isBlank()) null
                    else CustomNode(name.ifBlank { host }, host, port, password, method.ifBlank { "aes-256-gcm" })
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
        label = { Text(label, fontSize = 12.sp) },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp),
        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp),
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
                    "支持机场订阅链接（base64 列表或 Clash YAML）。本内核只支持 Shadowsocks，" +
                        "vmess/vless/trojan 会被跳过。",
                    fontSize = 11.sp,
                    color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                Field("订阅链接", url) { url = it }
                Field("备注名（可空，会加到节点名前）", tag) { tag = it }
                error?.let {
                    Text(it, color = androidx.compose.material3.MaterialTheme.colorScheme.error, fontSize = 11.sp)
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
    var showSources by remember { mutableStateOf(false) }
    var showAddSource by remember { mutableStateOf(false) }
    if (showAddSource) {
        var url by remember { mutableStateOf("") }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showAddSource = false },
            title = { Text("添加推荐源") },
            text = {
                Column {
                    Text(
                        "填一个能返回节点列表的 URL（base64 列表或 Clash YAML）。",
                        fontSize = 11.sp,
                        color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text("https://…", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp),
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
    val palette = AppTheme
    Column(Modifier.fillMaxWidth()) {
        // 警示条（紧凑）
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(D.chipRadius))
                .background(palette.stateConnecting.copy(alpha = 0.12f))
                .padding(horizontal = 8.dp, vertical = 5.dp),
        ) {
            Text(
                text = "公开免费节点由陌生人运营，可能记录或篡改流量；仅建议临时试用，不要登录重要账号。",
                color = palette.stateConnecting,
                fontSize = 10.sp,
                lineHeight = 13.sp,
            )
        }
        // 统计与源状态合并为一行，点左侧文字展开源明细
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                if (loading) {
                    RecommendLoading(label = "正在抓取并测速…")
                } else {
                    val ok = sources.count { it.ok }
                    Text(
                        text = buildString {
                            append("可用 ${nodes.size} 个")
                            if (sources.isNotEmpty()) append(" · 源 $ok/${sources.size}")
                            if (poolInfo.isNotBlank()) append(" · $poolInfo")
                        },
                        color = palette.textTertiary,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { showSources = !showSources }
                            .padding(horizontal = 4.dp, vertical = 3.dp),
                    )
                }
            }
            Text(
                text = "＋源",
                color = palette.brandStart,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { showAddSource = true }
                    .padding(horizontal = 6.dp, vertical = 3.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "刷新",
                color = palette.brandStart,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.brandStart.copy(alpha = 0.10f))
                    .clickable(enabled = !loading) { onRefresh() }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        if (showSources && sources.isNotEmpty()) {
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
                        color = if (st.ok && st.ssCount > 0) palette.stateConnected else palette.textTertiary,
                        fontSize = 9.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        // 2×2 网格卡片：随推荐面板整体进出动画
        nodes.take(20).chunked(2).forEach { rowNodes ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowNodes.forEach { rec ->
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(D.chipRadius))
                            .background(palette.bgCard.copy(alpha = 0.7f))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = rec.node.name,
                                color = palette.textPrimary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${rec.node.protoLabel}  ·  ${rec.node.addr}",
                                color = palette.textTertiary,
                                fontSize = 9.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${rec.latencyMs ?: "-"}ms",
                                color = when {
                                    (rec.latencyMs ?: 9999) < 600 -> palette.stateConnected
                                    else -> palette.stateConnecting
                                },
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = "试用",
                                color = palette.brandStart,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(palette.brandStart.copy(alpha = 0.12f))
                                    .clickable { onUse(rec, true) }
                                    .padding(horizontal = 7.dp, vertical = 4.dp),
                            )
                            Text(
                                text = "保存",
                                color = palette.textSecondary,
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .clickable { onUse(rec, false) }
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
                repeat(2 - rowNodes.size) { Spacer(Modifier.weight(1f)) }
            }
            Spacer(Modifier.height(8.dp))
        }
        Spacer(Modifier.height(D.gap))
    }
}

/** 操作胶囊：同尺寸、同层级，放在标题行下方的操作行里。 */
@Composable
private fun PillAction(text: String, emphasized: Boolean = false, onClick: () -> Unit) {
    val palette = AppTheme
    val (pressSource, pressModifier) = rememberPressScale(0.96f)
    Text(
        text = text,
        color = if (emphasized) palette.textPrimary else palette.brandStart,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .then(pressModifier)
            .clip(RoundedCornerShape(D.chipRadius))
            .background(palette.brandStart.copy(alpha = if (emphasized) 0.18f else 0.10f))
            .clickable(interactionSource = pressSource, indication = LocalIndication.current) { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

/** 分组标题：11sp 粗体 + 向右延伸的金色细线，与设置页的分组保持一致。 */
@Composable
private fun SectionLabel(text: String) {
    val palette = AppTheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 14.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = palette.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp,
        )
        Box(
            Modifier
                .padding(start = 8.dp)
                .weight(1f)
                .height(1.dp)
                .background(palette.gold.copy(alpha = 0.22f)),
        )
    }
}

/** 抓取中的指示器：圆弧匀速旋转；「减少动效」开启时静止。 */
@Composable
private fun RecommendLoading(label: String) {
    val palette = AppTheme
    val reduce = AppReduceMotion
    val rotation = rememberInfiniteTransition(label = "rec-load").animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
        label = "rec-load-rotate",
    )
    val angle = if (reduce) 0f else rotation.value
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(14.dp)) {
            val stroke = 2.dp.toPx()
            val r = (size.minDimension - stroke) / 2f
            val c = Offset(size.width / 2f, size.height / 2f)
            drawCircle(
                color = palette.gold.copy(alpha = 0.22f),
                radius = r,
                center = c,
                style = Stroke(stroke * 0.7f),
            )
            drawArc(
                color = palette.gold,
                startAngle = angle,
                sweepAngle = 260f,
                useCenter = false,
                topLeft = Offset(c.x - r, c.y - r),
                size = Size(r * 2f, r * 2f),
                style = Stroke(stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round),
            )
        }
        Text(
            text = label,
            color = palette.textSecondary,
            fontSize = 11.sp,
            modifier = Modifier.padding(start = 6.dp),
        )
    }
}
