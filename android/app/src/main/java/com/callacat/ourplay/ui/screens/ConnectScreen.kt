package com.callacat.ourplay.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.callacat.ourplay.R
import com.callacat.ourplay.ui.AppActions
import com.callacat.ourplay.ui.ButtonMode
import com.callacat.ourplay.ui.ConnectUiState
import com.callacat.ourplay.ui.NodeItemUi
import com.callacat.ourplay.ui.RegionUi
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.components.DelayBadge
import com.callacat.ourplay.ui.components.SectionCard
import com.callacat.ourplay.ui.components.SpaceBanner
import com.callacat.ourplay.ui.theme.AnimatedValueText
import com.callacat.ourplay.ui.theme.AppReduceMotion
import com.callacat.ourplay.ui.theme.AppTheme
import com.callacat.ourplay.ui.theme.Motion
import com.callacat.ourplay.ui.theme.swapTransition

/** 地区宫格：每行 4 格。 */
private const val GridColumns = 4
private val GridGap = 8.dp
private val CellHeight = 72.dp

/** 大圆按钮几何：76dp 光环 / 68dp 光晕 / 56dp 按钮。 */
private val HaloSize = 76.dp
private val GlowSize = 68.dp
private val ButtonSize = 56.dp

/**
 * 连接页（Material 3）：地区卡 → 节点/连接详情卡 → 端口信息卡 → 底部控制面板。
 *
 * 状态全部来自 [ConnectUiState]，本屏只负责画和喊 [AppActions]。
 * 外层自己带纵向滚动与 heightIn(min = 视口高度)：内容不满屏时 weight 弹性留白，
 * 内容超高时整体滚动。
 */
@Composable
fun ConnectScreen(
    state: ConnectUiState,
    actions: AppActions,
    modifier: Modifier = Modifier,
) {
    ConnectScreenBody(state, actions, modifier)
}

@Composable
private fun ConnectScreenBody(
    state: ConnectUiState,
    actions: AppActions,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val reduce = AppReduceMotion
    var nodesExpanded by rememberSaveable { mutableStateOf(true) }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val freeH = maxHeight
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = freeH)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = D.screenH),
        ) {
            Spacer(Modifier.weight(1f))
            SpaceBanner(visible = state.buttonMode == ButtonMode.Connected)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(D.gap),
            ) {
                // 地区卡
                SectionCard(
                    title = "地区",
                    actions = {
                        TextButton(
                            onClick = { actions.onNodeRescan() },
                            enabled = !state.refreshing,
                        ) {
                            Text(if (state.refreshing) "测速中…" else "刷新")
                        }
                    },
                ) {
                    AnimatedContent(
                        targetState = state.buttonMode == ButtonMode.Idle,
                        label = "region-body",
                        transitionSpec = {
                            if (reduce) {
                                fadeIn(tween(Motion.MICRO)) togetherWith fadeOut(tween(Motion.MICRO))
                            } else {
                                fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) togetherWith
                                    fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT))
                            }
                        },
                    ) { isIdle ->
                        if (isIdle) {
                            RegionGrid(
                                regions = state.regions,
                                onSelect = actions.onRegionSelect,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            ActiveRegionCard(
                                region = state.regions.firstOrNull { it.selected }
                                    ?: state.regions.firstOrNull(),
                                mode = state.buttonMode,
                                nodeLatency = state.nodeLatency,
                                nodeJitter = state.nodeJitter,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                // 节点卡（空闲态）↔ 连接详情卡（连接态）
                AnimatedContent(
                    targetState = state.buttonMode == ButtonMode.Idle,
                    label = "idle-cards",
                    transitionSpec = {
                        if (reduce) {
                            fadeIn(tween(Motion.MICRO)) togetherWith fadeOut(tween(Motion.MICRO))
                        } else {
                            fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) togetherWith
                                fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT))
                        }
                    },
                ) { isIdle ->
                    if (isIdle) {
                        SectionCard(
                            title = "节点",
                            actions = {
                                TextButton(onClick = { nodesExpanded = !nodesExpanded }) {
                                    Text(if (nodesExpanded) "收起" else "展开")
                                }
                            },
                        ) {
                            AnimatedVisibility(
                                visible = nodesExpanded,
                                enter = fadeIn(tween(Motion.MICRO, easing = Motion.EASE)) +
                                    expandVertically(tween(Motion.ENTER, easing = Motion.EASE)),
                                exit = fadeOut(tween(90, easing = Motion.EASE_EXIT)) +
                                    shrinkVertically(tween(Motion.EXIT, easing = Motion.EASE_EXIT)),
                            ) {
                                val emptyTransition = swapTransition()
                                AnimatedContent(
                                    targetState = state.inlineNodes.isEmpty(),
                                    transitionSpec = { emptyTransition },
                                    label = "inline-nodes",
                                ) { empty ->
                                if (empty) {
                                    Text(
                                        text = if (state.inlineProbing) {
                                            "正在获取该地区节点…"
                                        } else {
                                            "暂无节点数据，点「刷新」重试"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = scheme.onSurfaceVariant,
                                    )
                                } else {
                                    NodeChips(
                                        nodes = state.inlineNodes,
                                        selectedNode = state.nodeText,
                                        onPick = actions.onInlineNodePick,
                                    )
                                }
                                }
                            }
                        }
                    } else {
                        SectionCard(
                            title = "连接详情",
                            actions = {
                                TextButton(
                                    onClick = { actions.onNodeRescan() },
                                    enabled = !state.refreshing,
                                ) {
                                    Text(if (state.refreshing) "测速中…" else "刷新")
                                }
                            },
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                DetailRow("当前节点", state.nodeText.ifBlank { "自动选择" })
                                DetailRow(
                                    "节点延迟",
                                    buildString {
                                        append(state.nodeLatency?.let { "${it}ms" } ?: "—")
                                        state.nodeJitter?.let { append("  ±${it}ms") }
                                    },
                                )
                                DetailRow(
                                    "数据面",
                                    when (state.dataPlaneOk) {
                                        true -> "正常"
                                        false -> "异常，正在自动重连…"
                                        null -> "检测中…"
                                    },
                                    valueColor = when (state.dataPlaneOk) {
                                        true -> AppTheme.stateConnected
                                        false -> scheme.error
                                        null -> scheme.onSurfaceVariant
                                    },
                                )
                                DetailRow("会话", state.sessionText.ifBlank { "—" })
                                if (state.duration.isNotEmpty()) {
                                    DetailRow("时长", state.duration)
                                }
                            }
                        }
                    }
                }

                // 仅端口模式：可连地址 + 认证账号
                state.portInfo?.let { info ->
                    SectionCard(title = "端口模式") {
                        Text(
                            text = info,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }

            }

            // ── 底部控制面板 ────────────────────────────────
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = D.gap, bottom = 8.dp),
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerLow),
                border = BorderStroke(1.dp, scheme.outlineVariant),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = D.cardPad, vertical = D.gap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        val statusColor by animateColorAsState(
                            targetValue = state.statusTextColor,
                            animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
                            label = "status-text-color",
                        )
                        AnimatedValueText(
                            text = state.statusText,
                            style = MaterialTheme.typography.titleMedium,
                            color = statusColor,
                            maxLines = 1,
                        )
                        val second = state.sessionText.ifBlank { state.nodeText }
                        if (second.isNotBlank()) {
                            AnimatedValueText(
                                text = second,
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                        if (state.duration.isNotEmpty()) {
                            AnimatedValueText(
                                text = state.duration,
                                style = MaterialTheme.typography.titleSmall,
                                color = scheme.onSurface,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                        state.diagnostic?.let { text ->
                            Text(
                                text = text,
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.error,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                    Spacer(Modifier.width(D.gap))
                    ConnectButtonArea(
                        state = state,
                        onClick = actions.onConnectClick,
                        modifier = Modifier.size(HaloSize),
                    )
                }
            }

            Spacer(Modifier.weight(1f))
        }
    }
}

/** 节点 chips：首项「自动」+ 该地区节点，2 列网格。 */
@Composable
private fun NodeChips(
    nodes: List<NodeItemUi>,
    selectedNode: String,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val items = buildList {
        add(NodeItemUi(isp = "自动", addr = "", latency = null, selected = selectedNode.isBlank(), unavailable = false, probed = true))
        addAll(nodes.take(8))
    }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(GridGap),
    ) {
        items.chunked(2).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(GridGap),
            ) {
                row.forEach { node ->
                    NodeChip(
                        label = node.isp,
                        sub = if (node.addr.isBlank()) "最优" else node.addr.substringAfterLast(':'),
                        latency = node.latency,
                        selected = node.selected,
                        onClick = { onPick(node.addr) },
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(2 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun NodeChip(
    label: String,
    sub: String,
    latency: Long?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val container by animateColorAsState(
        targetValue = if (selected) scheme.secondaryContainer else scheme.surfaceContainerLow,
        animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
        label = "chip-container",
    )
    val content by animateColorAsState(
        targetValue = if (selected) scheme.onSecondaryContainer else scheme.onSurface,
        animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
        label = "chip-content",
    )
    Card(
        onClick = onClick,
        modifier = modifier.height(48.dp),
        shape = MaterialTheme.shapes.small,
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
        border = BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(6.dp))
            if (latency != null) {
                DelayBadge(
                    text = "${latency}ms",
                    color = if (latency < 600) AppTheme.stateConnected else AppTheme.stateConnecting,
                )
            } else {
                Text(
                    text = sub,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 连接中/已连接时替代宫格的单卡：只展示当前地区（国旗 / 名称 / 延迟或状态）。 */
@Composable
private fun ActiveRegionCard(
    region: RegionUi?,
    mode: ButtonMode,
    nodeLatency: Long? = null,
    nodeJitter: Long? = null,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    if (region == null) {
        Spacer(modifier.height(84.dp))
        return
    }
    Card(
        modifier = modifier.height(84.dp),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = scheme.secondaryContainer),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(text = region.flag, style = MaterialTheme.typography.titleLarge)
            Column(
                modifier = Modifier.padding(start = 12.dp),
                horizontalAlignment = Alignment.Start,
            ) {
                Text(
                    text = region.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = scheme.onSecondaryContainer,
                )
                Text(
                    text = when (mode) {
                        ButtonMode.Connecting -> "正在连接…"
                        else -> buildString {
                            append("已连接")
                            nodeLatency?.let { append(" · ${it}ms") }
                            nodeJitter?.let { append(" ±${it}ms") }
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = when (mode) {
                        ButtonMode.Connecting -> AppTheme.stateConnecting
                        else -> AppTheme.stateConnected
                    },
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

/**
 * 地区宫格：4 列等宽；格子按延迟升序排布，排序变化时平滑滑向新位置。
 * 渲染顺序按 code 固定，remember 槽位不随排序漂移。
 */
@Composable
private fun RegionGrid(
    regions: List<RegionUi>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduce = AppReduceMotion
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val cellW = (maxWidth - GridGap * (GridColumns - 1)) / GridColumns
        val rows = (regions.size + GridColumns - 1) / GridColumns
        val pitchX = with(LocalDensity.current) { (cellW + GridGap).toPx() }
        val pitchY = with(LocalDensity.current) { (CellHeight + GridGap).toPx() }
        val spec: AnimationSpec<Float> = if (reduce) snap() else tween(Motion.ENTER, easing = Motion.EASE)
        val rankOf = regions.withIndex().associate { (i, r) -> r.code to i }
        Box(
            Modifier
                .fillMaxWidth()
                .height(CellHeight * rows + GridGap * (rows - 1)),
        ) {
            regions.sortedBy { it.code }.forEach { region ->
                val rank = rankOf[region.code] ?: 0
                val cellX = animateFloatAsState(
                    targetValue = (rank % GridColumns) * pitchX,
                    animationSpec = spec,
                    label = "cell-x",
                ).value
                val cellY = animateFloatAsState(
                    targetValue = (rank / GridColumns) * pitchY,
                    animationSpec = spec,
                    label = "cell-y",
                ).value
                RegionCell(
                    region = region,
                    onClick = { onSelect(region.code) },
                    modifier = Modifier
                        .size(width = cellW, height = CellHeight)
                        .graphicsLayer {
                            translationX = cellX
                            translationY = cellY
                        },
                )
            }
        }
    }
}

/** 一格地区：国旗 / 名字 / 延迟，点击选区；测速中显示「…」。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RegionCell(
    region: RegionUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val reduce = AppReduceMotion
    val cellSource = remember { MutableInteractionSource() }
    Card(
        onClick = onClick,
        interactionSource = cellSource,
        modifier = modifier.height(CellHeight),
        shape = MaterialTheme.shapes.small,
        colors = CardDefaults.cardColors(
            containerColor = if (region.selected) scheme.secondaryContainer else scheme.surfaceContainerLow,
            contentColor = if (region.selected) scheme.onSecondaryContainer else scheme.onSurface,
        ),
        border = BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp, vertical = 5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = region.flag, style = MaterialTheme.typography.labelMedium)
                Text(
                    text = region.name,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
            Spacer(Modifier.height(3.dp))
            val label = if (region.probing) "…" else region.latency.trim()
            val bottomColor = if (region.probing) scheme.onSurfaceVariant else region.latencyColor
            AnimatedContent(
                targetState = label to bottomColor,
                label = "region-latency",
                transitionSpec = {
                    if (reduce) {
                        fadeIn(tween(Motion.MICRO)) togetherWith fadeOut(tween(Motion.MICRO))
                    } else {
                        (fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) +
                            slideInVertically(tween(Motion.ENTER, easing = Motion.EASE)) { it / 2 }) togetherWith
                            (fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) +
                                slideOutVertically(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) { -it / 2 })
                    }
                },
            ) { (text, color) ->
                if (text.isNotEmpty() && text != "—") {
                    DelayBadge(text = text, color = color)
                } else {
                    Text(
                        text = "—",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * 大圆按钮：状态驱动的动效表达（走全局 Motion 动画系统）。
 * 空闲：primary 圆 + 电源图标；连接中：轨道环 + 弧旋转；已连接：整圈 + 绿描边 + 勾图标 + 呼吸光晕。
 * 「减少动效」开启时所有动画降级为短过渡或即时切换。
 */
@Composable
private fun ConnectButtonArea(
    state: ConnectUiState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val reduce = AppReduceMotion
    val connecting = state.buttonMode == ButtonMode.Connecting
    val connected = state.buttonMode == ButtonMode.Connected

    val accent by animateColorAsState(
        targetValue = if (connected) AppTheme.stateConnected else scheme.primary,
        animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
        label = "btn-accent",
    )
    // 空闲/已连接都用渐变，且两端亮度接近：切换时只换色相，不出现「亮→暗」的突兀闪变
    val bgStart by animateColorAsState(
        if (connected) AppTheme.btnConnectedStart else AppTheme.btnGradStart,
        tween(Motion.ENTER, easing = Motion.EASE),
        label = "btn-bg-start",
    )
    val bgEnd by animateColorAsState(
        if (connected) AppTheme.btnConnectedEnd else AppTheme.btnGradEnd,
        tween(Motion.ENTER, easing = Motion.EASE),
        label = "btn-bg-end",
    )
    val ringSweep by animateFloatAsState(
        targetValue = when {
            connected -> 360f
            connecting -> 86f
            else -> 0f
        },
        animationSpec = if (reduce) tween(Motion.MICRO, easing = Motion.EASE) else Motion.PRESS_SPRING,
        label = "btn-ring",
    )
    val borderAlpha by animateFloatAsState(
        targetValue = if (connected) 0.75f else 0f,
        animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
        label = "btn-border",
    )
    val glowBase by animateFloatAsState(
        targetValue = if (connected) 0.62f else 0.30f,
        animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
        label = "btn-glow",
    )
    val breathe = if (connected && !reduce) {
        rememberInfiniteTransition(label = "btn-breathe").animateFloat(
            initialValue = 1f,
            targetValue = 1.25f,
            animationSpec = infiniteRepeatable(tween(2200, easing = Motion.BREATHE_EASE), RepeatMode.Reverse),
            label = "btn-breathe-value",
        )
    } else null
    val glowAlpha = glowBase * (breathe?.value ?: 1f)
    val spin = if (connecting && !reduce) {
        rememberInfiniteTransition(label = "btn-spin").animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(1300, easing = LinearEasing)),
            label = "btn-spin-value",
        )
    } else null
    val spinAngle = spin?.value ?: 0f

    val interactionSource = remember { MutableInteractionSource() }
    val ringPx = with(LocalDensity.current) { 1.6.dp.toPx() }

    Box(
        modifier = modifier
            .size(HaloSize)
            .clip(CircleShape)
            .clickable(interactionSource = interactionSource, indication = androidx.compose.foundation.LocalIndication.current, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        // 1. 光晕
        Box(
            modifier = Modifier
                .size(GlowSize)
                .background(
                    brush = Brush.radialGradient(
                        listOf(accent.copy(alpha = glowAlpha), accent.copy(alpha = 0f)),
                    ),
                    shape = CircleShape,
                ),
        )

        // 2. 进度环
        androidx.compose.foundation.Canvas(Modifier.size(GlowSize)) {
            val radius = (size.minDimension - ringPx) / 2f
            if (!connected) {
                drawCircle(
                    color = accent.copy(alpha = 0.18f),
                    radius = radius,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = ringPx * 0.7f),
                )
            }
            if (ringSweep > 0.5f) {
                drawArc(
                    color = accent.copy(alpha = 0.95f),
                    startAngle = -90f + spinAngle,
                    sweepAngle = ringSweep.coerceIn(0f, 360f),
                    useCenter = false,
                    topLeft = androidx.compose.ui.geometry.Offset(center.x - radius, center.y - radius),
                    size = androidx.compose.ui.geometry.Size(radius * 2f, radius * 2f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        width = ringPx,
                        cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    ),
                )
            }
        }

        // 3. 主体按钮
        Box(
            modifier = Modifier
                .size(ButtonSize)
                .background(
                    brush = Brush.linearGradient(listOf(bgStart, bgEnd)),
                    shape = CircleShape,
                )
                .border(2.dp, AppTheme.stateConnected.copy(alpha = borderAlpha), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            val iconTint = Color.White
            AnimatedContent(
                targetState = connected,
                transitionSpec = {
                    if (reduce) {
                        fadeIn(tween(Motion.MICRO)) togetherWith fadeOut(tween(Motion.MICRO / 2))
                    } else {
                        (
                            fadeIn(tween(Motion.MICRO)) +
                                slideInVertically(tween(Motion.MICRO, easing = Motion.EASE)) { it / 3 }
                        ) togetherWith
                            (
                                fadeOut(tween(Motion.MICRO / 2)) +
                                    slideOutVertically(tween(Motion.MICRO / 2, easing = Motion.EASE_EXIT)) { -it / 3 }
                            )
                    }
                },
                label = "btn-icon",
            ) { isConn ->
                Icon(
                    painter = painterResource(if (isConn) R.drawable.ic_check else R.drawable.ic_power),
                    contentDescription = if (connecting) "取消连接" else state.buttonLabel,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/** 连接详情的一行：左标签、右值（值可着色）。 */
@Composable
private fun DetailRow(
    label: String,
    value: String,
    valueColor: Color? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.weight(1f))
        val scheme = MaterialTheme.colorScheme
        val target = valueColor ?: scheme.onSurface
        val animatedColor by animateColorAsState(
            targetValue = target,
            animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
            label = "detail-row-color",
        )
        AnimatedValueText(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = animatedColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
