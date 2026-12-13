package com.callacat.ourplay.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.callacat.ourplay.ui.AppActions
import com.callacat.ourplay.ui.ButtonMode
import com.callacat.ourplay.ui.ConnectUiState
import com.callacat.ourplay.ui.RegionUi
import com.callacat.ourplay.ui.theme.AppTheme
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import androidx.compose.ui.res.painterResource
import com.callacat.ourplay.R
import androidx.compose.foundation.shape.RoundedCornerShape
import com.callacat.ourplay.ui.theme.AppStyle
import com.callacat.ourplay.ui.theme.UiStyle
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.ContentTransform
import com.callacat.ourplay.ui.theme.AppReduceMotion
import com.callacat.ourplay.ui.theme.Motion
import com.callacat.ourplay.ui.theme.rememberPressScale
import androidx.compose.foundation.layout.width
import com.callacat.ourplay.ui.NodeItemUi
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.BoxWithConstraints
import com.callacat.ourplay.ui.components.AppCard
import com.callacat.ourplay.ui.components.SectionCard
import com.callacat.ourplay.ui.components.DelayBadge
import com.callacat.ourplay.ui.components.D

/** 地区宫格：每行 4 格、格间距 6dp、行间距 6dp、单元格高 64dp。 */
private const val GridColumns = 4
private val GridGap = 6.dp
private val CellHeight = 64.dp

/** 大圆按钮几何：160dp 光环 / 140dp 光晕 / 122dp 按钮（与 page_connect.xml 一致）。 */
private val HaloSize = 76.dp
private val GlowSize = 68.dp
private val ButtonSize = 56.dp

/**
 * 连接页（对应 res/layout/page_connect.xml，地区部分已从横向 chips 改成宫格）：
 * 页标题 → 纹章 → 地区宫格 → 弹性留白 → 大圆连接按钮 → 会话信息 → 时长/流量 → 端口信息。
 *
 * 状态全部来自 [ConnectUiState]，本屏只负责画和喊 [AppActions]。
 * 外层自己带横向 24dp 内边距与纵向滚动：`fillMaxSize()` 在 `verticalScroll` 之外，
 * 使内容的最小高度等于视口高度，这样内容不满屏时 `weight(1f)` 仍能提供弹性留白，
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
    val palette = AppTheme
    val reduce = AppReduceMotion
    var nodesExpanded by rememberSaveable { mutableStateOf(true) }

    // 参考 FlClash 的密排布局：内容紧贴页头自上而下排列（不留大块空白），
    // 底部是紧凑的一行式控制面板 —— 而不是「卡片 + 巨大空洞 + 孤立圆钮」。
    androidx.compose.foundation.layout.BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val freeH = maxHeight
        // 滚动容器里 height 无界 → weight 会塌成 0，必须给 minHeight 才有弹性留白。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = freeH)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = D.screenH),
        ) {
        // 上留白：与下面同权重 → 整块内容垂直居中，空白均分而非堆在中间
        Spacer(Modifier.weight(1f))
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(D.gap),
        ) {
            // 地区卡
            SectionCard(
                title = "地区",
                actions = {
                    Text(
                        text = if (state.refreshing) "测速中…" else "刷新",
                        color = if (state.refreshing) {
                            palette.stateConnecting
                        } else {
                            palette.brandStart
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(enabled = !state.refreshing) { actions.onNodeRescan() }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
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
                    modifier = Modifier.animateContentSize(
                        animationSpec = if (reduce) snap() else tween(Motion.ENTER, easing = Motion.EASE),
                    ),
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
                            history = state.latencyHistory,
                            nodeLatency = state.nodeLatency,
                            nodeJitter = state.nodeJitter,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            // 节点卡（空闲态）↔ 连接详情卡（连接态）：互斥内容共用一个 AnimatedContent 槽位做交叉转场 +
            // 高度形变（AnimatedVisibility 放 spacedBy 列里会留下空槽间距，故不用）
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
                modifier = Modifier.animateContentSize(
                    animationSpec = if (reduce) snap() else tween(Motion.ENTER, easing = Motion.EASE),
                ),
            ) { isIdle ->
                if (isIdle) {
                    SectionCard(
                        title = "节点",
                        actions = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = if (nodesExpanded) "收起" else "展开",
                                    color = palette.textTertiary,
                                    fontSize = 12.sp,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { nodesExpanded = !nodesExpanded }
                                        .padding(horizontal = 6.dp, vertical = 3.dp),
                                )
                            }
                        },
                    ) {
                        if (nodesExpanded) {
                            AnimatedContent(
                                targetState = state.inlineNodes.isEmpty(),
                                label = "node-list",
                                transitionSpec = {
                                    if (reduce) {
                                        fadeIn(tween(Motion.MICRO)) togetherWith fadeOut(tween(Motion.MICRO))
                                    } else {
                                        (fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) +
                                            slideInVertically(tween(Motion.ENTER, easing = Motion.EASE)) { it / 10 }) togetherWith
                                            (fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) +
                                                slideOutVertically(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) { -it / 10 })
                                    }
                                },
                            ) { empty ->
                                if (empty) {
                                    Text(
                                        text = if (state.inlineProbing) {
                                            "正在获取该地区节点…"
                                        } else {
                                            "暂无节点数据，点「刷新」重试"
                                        },
                                        color = palette.textTertiary,
                                        fontSize = 11.sp,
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
                            Text(
                                text = if (state.refreshing) "测速中…" else "刷新",
                                color = if (state.refreshing) {
                                    palette.stateConnecting
                                } else {
                                    palette.brandStart
                                },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(enabled = !state.refreshing) {
                                        actions.onNodeRescan()
                                    }
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            )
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
                                    false -> "异常（无法出网）"
                                    null -> "检测中…"
                                },
                                valueColor = when (state.dataPlaneOk) {
                                    true -> palette.stateConnected
                                    false -> palette.stateError
                                    null -> palette.textTertiary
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
                        color = palette.textSecondary,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
        }

        // ── 底部控制面板（一行式，紧凑）───────────────────────────────
        // 文字在左、按钮在右（用户要求）；横向空间用满，不留空洞。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(palette.bgCard)
                .border(1.dp, palette.strokeCard, RoundedCornerShape(18.dp))
                .padding(horizontal = D.cardPad, vertical = D.gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = state.statusText,
                    color = state.statusTextColor,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                val second = state.sessionText.ifBlank { state.nodeText }
                if (second.isNotBlank()) {
                    Text(
                        text = second,
                        color = palette.textTertiary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (state.duration.isNotEmpty()) {
                    Text(
                        text = state.duration,
                        color = palette.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                state.diagnostic?.let { text ->
                    Text(
                        text = text,
                        color = palette.stateError,
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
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

        // 下留白：与上方同权重（内容超高时两者为 0，正常滚动）
        Spacer(Modifier.weight(1f))
        }
    }
}

/**
 * 连接页分区卡片：标题 + 右侧操作 + 内容。
 * 参考 SFA/Clash 的做法——不靠「标题行 + 细线」分层，而是每块功能一张卡，
 * 卡片之间统一 12dp 间距，层级一眼能看清。
 */
@Composable
private fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    actions: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val palette = AppTheme
    AppCard(
        modifier = modifier.fillMaxWidth(),
        chip = false,
        // 卡片内容密集，角花会和标题/内容叠在一起 → 大卡不画角花
        ) {
        Column(Modifier.fillMaxWidth().padding(D.cardPad)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    color = palette.textSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.6.sp,
                )
                Spacer(Modifier.weight(1f))
                actions?.invoke()
            }
            Spacer(Modifier.height(D.titleGap))
            content()
        }
    }
}

/** 节点 chips（无标题行，标题由 SectionCard 提供）：首项「自动」+ 该地区节点。 */
@Composable
private fun NodeChips(
    nodes: List<NodeItemUi>,
    selectedNode: String,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyVerticalGrid(
        modifier = modifier.fillMaxWidth().heightIn(max = 300.dp),
        columns = GridCells.Fixed(2),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "auto") {
            NodeChip(
                label = "自动",
                sub = "最优",
                latency = null,
                selected = selectedNode.isBlank(),
                onClick = { onPick("") },
            )
        }
        items(nodes.take(8), key = { it.addr }) { node ->
            NodeChip(
                label = node.isp,
                sub = node.addr.substringAfterLast(':'),
                latency = node.latency,
                selected = node.selected,
                onClick = { onPick(node.addr) },
            )
        }
    }
}



/** 横向节点 chip（FlClash 风格）：单行「名称 + 延迟徽章」，高 38dp。 */
@Composable
private fun NodeChip(
    label: String,
    sub: String,
    latency: Long?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = AppTheme
    val src = remember { MutableInteractionSource() }
    AppCard(
        modifier = Modifier
            .height(38.dp)
            .clickable(
                interactionSource = src,
                indication = LocalIndication.current,
                onClick = onClick,
            ),
        selected = selected,
        chip = true,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = if (selected) palette.textPrimary else palette.textSecondary,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(6.dp))
            if (latency != null) {
                DelayBadge(
                    text = "${latency}ms",
                    color = when {
                        latency < 600 -> palette.stateConnected
                        else -> palette.stateConnecting
                    },
                )
            } else {
                Text(
                    text = sub,
                    color = palette.textTertiary,
                    fontSize = 10.sp,
                    maxLines = 1,
                )
            }
        }
    }
}



/**
 * 连接中/已连接时替代宫格的单卡：只展示当前地区（国旗 / 名称 / 延迟或状态）。
 */
@Composable
private fun ActiveRegionCard(
    region: RegionUi?,
    mode: ButtonMode,
    history: List<Long> = emptyList(),
    nodeLatency: Long? = null,
    nodeJitter: Long? = null,
    modifier: Modifier = Modifier,
) {
    val palette = AppTheme
    if (region == null) {
        Spacer(modifier.height(84.dp))
        return
    }
    AppCard(
        modifier = modifier.height(84.dp),
        selected = true,
        chip = false,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(text = region.flag, fontSize = 22.sp)
            Column(
                modifier = Modifier.padding(start = 12.dp),
                horizontalAlignment = Alignment.Start,
            ) {
                Text(
                    text = region.name,
                    color = palette.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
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
                    color = when (mode) {
                        ButtonMode.Connecting -> palette.stateConnecting
                        else -> palette.stateConnected
                    },
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

/**
 * 地区宫格：4 列等宽；格子按延迟升序排布，排序变化时平滑滑向新位置
 * （tween 单调插值不过冲，严格收在卡片内）。渲染顺序按 code 固定，remember 槽位不随排序漂移。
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
        // 延迟排名 → 目标槽位；渲染序按 code 固定，槽位稳定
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

/** 一格地区：国旗 / 名字 / 延迟，点击选区；测速中显示「测速中…」。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RegionCell(
    region: RegionUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = AppTheme
    val reduce = AppReduceMotion
    val (cellSource, pressModifier) = rememberPressScale(0.96f)
    AppCard(
        modifier = modifier
            .height(CellHeight)
            .then(pressModifier)
            .clickable(
                interactionSource = cellSource,
                indication = LocalIndication.current,
                onClick = onClick,
            ),
        selected = region.selected,
        chip = true,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp, vertical = 5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = region.flag, fontSize = 12.sp)
                Text(
                    text = region.name,
                    color = palette.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
            Spacer(Modifier.height(3.dp))
            // 延迟做成小色块（FlClash 的延迟徽章做法）：比纯文字更容易扫读；
            // 状态切换时淡入 + 轻微上移，测速结果「冒出来」的瞬间有反馈
            val label = if (region.probing) "…" else region.latency.trim()
            val bottomColor = if (region.probing) palette.textTertiary else region.latencyColor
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
                    Text(text = "—", color = palette.textTertiary, fontSize = 11.sp)
                }
            }
        }
    }
}

/** 延迟徽章：小色块 + 同色文字（FlClash 风格的延迟标识）。 */
@Composable
private fun DelayBadge(text: String, color: androidx.compose.ui.graphics.Color) {
    Text(
        text = text,
        color = color,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.13f))
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/**
 * 大圆按钮：状态驱动的动效表达（统一走全局 Motion 动画系统）。
 * - 空闲：品牌色圆 + 电源图标
 * - 连接中：轨道环 + 86° 弧顺时针旋转（「减少动效」开启时：静态 24% 弧）
 * - 已连接：弧扫成整圈 + 绿描边 + 勾图标弹出 + 呼吸光晕
 * 「减少动效」开启时所有动画降级为短过渡或即时切换。
 */
@Composable
private fun ConnectButtonArea(
    state: ConnectUiState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = AppTheme
    val materialStyle = AppStyle == UiStyle.Material
    val reduce = AppReduceMotion
    val connecting = state.buttonMode == ButtonMode.Connecting
    val connected = state.buttonMode == ButtonMode.Connected

    // 强调色：品牌金 ↔ 成功绿，平滑过渡
    val accent by animateColorAsState(
        targetValue = if (connected) palette.stateConnected else palette.gold,
        animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
        label = "btn-accent",
    )
    // 按钮主体渐变端点：空闲渐变 / Material 纯色 / 已连接浅绿
    val (bgStartTarget, bgEndTarget) = when {
        connected -> palette.btnConnectedBg to palette.btnConnectedBg
        materialStyle -> palette.brandStart to palette.brandStart
        else -> palette.btnGradStart to palette.btnGradEnd
    }
    val bgStart by animateColorAsState(bgStartTarget, tween(Motion.ENTER, easing = Motion.EASE), label = "btn-bg-start")
    val bgEnd by animateColorAsState(bgEndTarget, tween(Motion.ENTER, easing = Motion.EASE), label = "btn-bg-end")
    // 环扫角：0 → 86°（连接中）→ 360°（已连接），spring 扫弧
    val ringSweep by animateFloatAsState(
        targetValue = when {
            connected -> 360f
            connecting -> 86f
            else -> 0f
        },
        animationSpec = if (reduce) tween(Motion.MICRO, easing = Motion.EASE) else Motion.PRESS_SPRING,
        label = "btn-ring",
    )
    // 已连接描边：alpha 淡入淡出
    val borderAlpha by animateFloatAsState(
        targetValue = if (connected) 0.75f else 0f,
        animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
        label = "btn-border",
    )
    // 光晕底亮度：已连接更亮，上面再叠呼吸
    val glowBase by animateFloatAsState(
        targetValue = if (connected) 0.62f else 0.30f,
        animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
        label = "btn-glow",
    )
    // 已连接呼吸光晕：持续动画，「减少动效」开启时停止
    val breathe = if (connected && !reduce) {
        rememberInfiniteTransition(label = "btn-breathe").animateFloat(
            initialValue = 1f,
            targetValue = 1.25f,
            animationSpec = infiniteRepeatable(tween(2200, easing = Motion.BREATHE_EASE), RepeatMode.Reverse),
            label = "btn-breathe-value",
        )
    } else null
    val glowAlpha = glowBase * (breathe?.value ?: 1f)
    // 连接中弧线旋转：持续动画，「减少动效」开启时停止
    val spin = if (connecting && !reduce) {
        rememberInfiniteTransition(label = "btn-spin").animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(1300, easing = LinearEasing)),
            label = "btn-spin-value",
        )
    } else null
    val spinAngle = spin?.value ?: 0f

    // 按压反馈：按下时整体轻微缩小
    val (interactionSource, pressModifier) = rememberPressScale(0.96f)
    val ringPx = with(LocalDensity.current) { 1.6.dp.toPx() }

    Box(
        modifier = modifier
            .size(HaloSize)
            // 连接中必须可点：点击 = 取消（之前 enabled=!connecting 会把用户锁死在「连接中」）
            .then(pressModifier)
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        // 1. 光晕（已连接时呼吸）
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

        // 2. 进度环（扫角动画；连接中旋转）
        Canvas(Modifier.size(GlowSize)) {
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

        // 3. 主体按钮（渐变端点平滑过渡）
        Box(
            modifier = Modifier
                .size(ButtonSize)
                .background(
                    brush = Brush.linearGradient(listOf(bgStart, bgEnd)),
                    shape = CircleShape,
                )
                .border(2.dp, palette.stateConnected.copy(alpha = borderAlpha), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            // 按钮面上的花瓣纹理（穆夏专用）
            if (!materialStyle) {
                Canvas(Modifier.matchParentSize()) {
                    val c = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f)
                    val maxR = size.minDimension / 2f
                    for (k in 0 until 10) {
                        val a = (2.0 * Math.PI * k / 10).toFloat() - (Math.PI / 2).toFloat()
                        val path = androidx.compose.ui.graphics.Path()
                        val len = maxR * 0.92f
                        val halfW = maxR * 0.16f
                        val steps = 12
                        for (i in 0..steps) {
                            val t = i.toFloat() / steps
                            val w = halfW * kotlin.math.sin(Math.PI * t).toFloat()
                            val px = c.x + len * t * kotlin.math.cos(a) - w * kotlin.math.sin(a)
                            val py = c.y + len * t * kotlin.math.sin(a) + w * kotlin.math.cos(a)
                            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                        }
                        for (i in steps downTo 0) {
                            val t = i.toFloat() / steps
                            val w = halfW * kotlin.math.sin(Math.PI * t).toFloat()
                            val px = c.x + len * t * kotlin.math.cos(a) + w * kotlin.math.sin(a)
                            val py = c.y + len * t * kotlin.math.sin(a) - w * kotlin.math.cos(a)
                            path.lineTo(px, py)
                        }
                        path.close()
                        drawPath(
                            path,
                            color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.10f),
                        )
                    }
                    drawCircle(
                        color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.20f),
                        radius = maxR * 0.72f,
                        center = c,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.2f),
                    )
                }
            }

            // 图标：电源 ↔ 勾，弹出式切换
            val iconTint = if (connected) palette.stateConnected else androidx.compose.ui.graphics.Color.White
            AnimatedContent(
                targetState = connected,
                transitionSpec = {
                    if (reduce) {
                        fadeIn(tween(Motion.MICRO)) togetherWith fadeOut(tween(Motion.MICRO / 2))
                    } else {
                        // 新图标从下方轻微上浮淡入，旧图标继续上浮淡出，方向一致更顺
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
    valueColor: androidx.compose.ui.graphics.Color? = null,
) {
    val palette = AppTheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = palette.textTertiary,
            fontSize = 12.sp,
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = value,
            color = valueColor ?: palette.textPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
