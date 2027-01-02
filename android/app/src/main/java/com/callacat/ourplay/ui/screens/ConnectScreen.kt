package com.callacat.ourplay.ui.screens

import com.callacat.ourplay.ui.components.LocalTopBarInset
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.callacat.ourplay.R
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.delay
import com.callacat.ourplay.OfficialSource
import com.callacat.ourplay.ui.AppActions
import com.callacat.ourplay.ui.ButtonMode
import com.callacat.ourplay.ui.ConnectUiState
import com.callacat.ourplay.ui.NodeItemUi
import com.callacat.ourplay.ui.RegionUi
import com.callacat.ourplay.ui.ServiceProbeUi
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.components.DelayBadge
import kotlinx.collections.immutable.ImmutableList
import com.callacat.ourplay.ui.components.AdaptiveTwoPane
import com.callacat.ourplay.ui.components.SectionCard
import com.callacat.ourplay.ui.theme.AnimatedValueText
import com.callacat.ourplay.ui.theme.AppReduceMotion
import com.callacat.ourplay.Haptics
import com.callacat.ourplay.ui.theme.AppTheme
import com.callacat.ourplay.ui.theme.digits
import com.callacat.ourplay.ui.theme.rememberPressEffect
import com.callacat.ourplay.ui.theme.Motion
import com.callacat.ourplay.ui.theme.swapTransition

/** 地区宫格：每行 4 格。 */
private const val GridColumns = 4
private val GridGap = D.s8
private val CellHeight = 72.dp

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
    val idle = state.buttonMode == ButtonMode.Idle
    val showDetails = !idle

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val freeH = maxHeight
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = freeH)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = D.screenH),
        ) {
            Spacer(Modifier.height(D.gap + LocalTopBarInset.current))
            // 连接卡 → 左栏；节点/详情/端口 → 右栏；竖屏按顺序堆叠
            AdaptiveTwoPane(
                left = {
                // 状态卡：现在需要用户知道/处理的异常（数据面异常、诊断），正常时不占位
                ConnectStatusCards(state = state, modifier = Modifier.fillMaxWidth())
                // 连接卡：大按钮 + 连接后独有的数据（站内/站外 IP、站点连通性）
                ConnectCard(
                    state = state,
                    actions = actions,
                    modifier = Modifier.fillMaxWidth(),
                )

                // 地区卡：自定义节点无「地区」概念，整卡换成「当前节点」卡；
                // 官方节点空闲显示宫格，连接/连接中只显示当前地区（其余隐藏）
                SectionCard(
                    title = if (state.customActive) "当前节点" else "地区",
                    icon = if (state.customActive) R.drawable.ic_nodes else R.drawable.ic_globe,
                    actions = {
                        TextButton(
                            onClick = { actions.onNodeRescan() },
                            enabled = !state.refreshing,
                        ) {
                            Text(if (state.refreshing) "测速中…" else "刷新")
                        }
                    },
                ) {
                    if (state.customActive) {
                        ActiveCustomNodeCard(
                            name = state.customNodeName,
                            protocol = state.customNodeProtocol,
                            insecure = state.customNodeInsecure,
                            mode = state.buttonMode,
                            latency = state.nodeLatency,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        state.quota?.let { q ->
                            q.summary()?.let { text ->
                                Spacer(Modifier.height(D.titleGap))
                                DetailRow(
                                    label = "订阅额度",
                                    value = text,
                                    valueColor = if (q.warn) MaterialTheme.colorScheme.error else null,
                                )
                            }
                        }
                    } else {
                        val regionTransition = if (reduce) {
                            fadeIn(tween(90)) togetherWith fadeOut(tween(60))
                        } else {
                            fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) togetherWith
                                fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT))
                        }
                        AnimatedContent(
                            targetState = idle,
                            transitionSpec = { regionTransition },
                            label = "region-body",
                        ) { isIdle ->
                            if (isIdle) {
                                Column {
                                    SourceSwitch(
                                        source = state.source,
                                        onSelect = actions.onSourceSelect,
                                    )
                                    Spacer(Modifier.height(D.titleGap))
                                    RegionGrid(
                                        regions = state.regions,
                                        onSelect = actions.onRegionSelect,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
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
                }
                },
                right = {
                // 节点卡：仅空闲态显示（连接后隐藏，让位给连接详情）；自定义节点下不显示官方内联节点

                // 节点卡：仅空闲态显示（连接后隐藏，让位给连接详情）；自定义节点下不显示官方内联节点
                AnimatedVisibility(
                    visible = idle && !state.customActive,
                    enter = fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) +
                        expandVertically(tween(Motion.ENTER, easing = Motion.EASE)),
                    exit = fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) +
                        shrinkVertically(tween(Motion.EXIT, easing = Motion.EASE_EXIT)),
                ) {
                    SectionCard(
                        title = "节点",
                        icon = R.drawable.ic_tab_nodes,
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
                            // 测速完成后节点是「出现」而不是瞬间替换：空态 ↔ 列表淡入淡出
                            val nodesTransition = swapTransition()
                            AnimatedContent(
                                targetState = state.inlineNodes.isEmpty(),
                                transitionSpec = { nodesTransition },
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
                                        pinnedAddr = state.pinnedNodeAddr,
                                        onPick = actions.onInlineNodePick,
                                    )
                                }
                            }
                        }
                    }
                }

                // 连接详情：连接/连接中才出现
                AnimatedVisibility(
                    visible = showDetails,
                    enter = fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) +
                        expandVertically(tween(Motion.ENTER, easing = Motion.EASE)),
                    exit = fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) +
                        shrinkVertically(tween(Motion.EXIT, easing = Motion.EASE_EXIT)),
                ) {
                    SectionCard(
                        title = "连接详情",
                        icon = R.drawable.ic_info,
                        actions = {
                            TextButton(
                                onClick = { actions.onNodeRescan() },
                                enabled = !state.refreshing,
                            ) {
                                Text(if (state.refreshing) "测速中…" else "刷新")
                            }
                        },
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(D.s4)) {
                            DetailRow("状态", state.statusText, valueColor = state.statusTextColor)
                            DetailRow("当前节点", state.nodeText.ifBlank { "自动选择" })
                            DetailRow(
                                label = "节点延迟",
                                value = buildString {
                                    append(state.nodeLatency?.let { "${it}ms" } ?: "—")
                                    state.nodeJitter?.let { append("  ±${it}ms") }
                                },
                                mono = true,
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
                                DetailRow("时长", state.duration, mono = true)
                            }
                        }
                    }
                }

                // 仅端口模式：可连地址 + 认证账号
                state.portInfo?.let { info ->
                    SectionCard(title = "端口模式", icon = R.drawable.ic_vpn_key) {
                        Text(
                            text = info,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                        state.portAuth?.let { auth ->
                            // 口令默认打码：屏录、旁观、截屏都不至于直接暴露凭据
                            var revealed by remember { mutableStateOf(false) }
                            TextButton(onClick = { revealed = !revealed }) {
                                Text(if (revealed) "隐藏认证口令" else "显示认证口令")
                            }
                            Text(
                                text = if (revealed) {
                                    stringResource(R.string.port_auth_line, auth)
                                } else {
                                    stringResource(
                                        R.string.port_auth_line,
                                        auth.substringBefore(':') + ":••••••••••••",
                                    )
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                },
            )
            // 底部留白
            Spacer(Modifier.height(D.gap))
        }
    }
}

/**
 * 连接卡（FlClash 状态卡式）：大按钮 + 连接后独有数据。
 * 站内 IP = 国内直连出口（真实 IP）；站外 IP = 代理出口（节点所在地）；
 * 站点格 = Google/GitHub/YouTube/Cloudflare 经当前出口的往返延迟。
 */
@Composable
private fun ConnectCard(
    state: ConnectUiState,
    actions: AppActions,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val reduce = AppReduceMotion
    val connected = state.buttonMode == ButtonMode.Connected
    val connecting = state.buttonMode == ButtonMode.Connecting
    val iconTransition = if (reduce) {
        fadeIn(tween(90)) togetherWith fadeOut(tween(60))
    } else {
        fadeIn(tween(Motion.MICRO, easing = Motion.EASE)) togetherWith
            fadeOut(tween(90, easing = Motion.EASE_EXIT))
    }
    // 底色只带一点状态色（状态色 22% 叠在中性表面上），不抢按钮的视觉重量
    val btnContainer by animateColorAsState(
        targetValue = when {
            connected -> lerp(scheme.surfaceContainerHigh, AppTheme.stateConnected, 0.22f)
            connecting -> lerp(scheme.surfaceContainerHigh, AppTheme.stateConnecting, 0.22f)
            else -> scheme.primaryContainer
        },
        animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
        label = "connect-btn-container",
    )
    val btnContent by animateColorAsState(
        targetValue = when {
            connected -> AppTheme.stateConnected
            connecting -> AppTheme.stateConnecting
            else -> scheme.onPrimaryContainer
        },
        animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
        label = "connect-btn-content",
    )
    SectionCard(
        title = "连接开关",
        icon = R.drawable.ic_power,
        modifier = modifier,
        actions = {
            if (connected) {
                TextButton(
                    onClick = { actions.onSiteProbe() },
                    enabled = !state.siteProbing,
                ) {
                    Text(if (state.siteProbing) "测试中…" else "测试")
                }
            }
        },
    ) {
        // 新年档：空态按钮改成朱砂→朱红渐变 + 金色细描边（白字对朱砂 5.2:1）；
        // 已连接/连接中仍用状态色叠色，只留金边，不让节庆装饰抢状态语义。
        val festiveButton = AppTheme.isNewYear
        val gradientIdle = festiveButton && !connected && !connecting
        // 状态色光晕：底部一层径向底光；连上的一刻底光亮度冲一下再回落（不做几何形状，避免和圆角矩形按钮打架）
        val glowColor = when {
            connected -> AppTheme.stateConnected
            connecting -> AppTheme.stateConnecting
            else -> scheme.primary
        }
        val glowBoost = remember { Animatable(0f) }
        LaunchedEffect(connected, reduce) {
            if (connected && !reduce) {
                glowBoost.snapTo(0f)
                glowBoost.animateTo(1f, tween(260, easing = Motion.EASE))
                glowBoost.animateTo(0f, tween(520, easing = Motion.EASE_EXIT))
            }
        }
        Box(Modifier.fillMaxWidth()) {
            Box(
                Modifier.matchParentSize().drawBehind {
                    val boost = glowBoost.value
                    drawRect(
                        Brush.radialGradient(
                            colors = listOf(
                                glowColor.copy(alpha = 0.16f + 0.26f * boost),
                                Color.Transparent,
                            ),
                            center = Offset(size.width / 2f, size.height / 2f),
                            radius = size.maxDimension * (0.55f + 0.12f * boost),
                        ),
                    )
                },
            )
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val (pressSource, pressModifier) = rememberPressEffect(
                targetScale = 0.98f,
                shape = MaterialTheme.shapes.medium,
                pressedShadow = 2.dp,
            )
            Button(
            onClick = {
                // 连接/断开都是显著动作：给一次「确认」触感
                Haptics.confirm(ctx)
                actions.onConnectClick()
            },
            interactionSource = pressSource,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .then(pressModifier)
                .then(
                    if (gradientIdle) {
                        Modifier.background(
                            Brush.horizontalGradient(listOf(AppTheme.brandStart, AppTheme.brandEnd)),
                            MaterialTheme.shapes.medium,
                        )
                    } else {
                        Modifier
                    },
                )
                .then(
                    if (festiveButton) {
                        Modifier.border(1.dp, AppTheme.goldTrim.copy(alpha = 0.55f), MaterialTheme.shapes.medium)
                    } else {
                        Modifier
                    },
                ),
            shape = MaterialTheme.shapes.medium,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (gradientIdle) Color.Transparent else btnContainer,
                contentColor = if (gradientIdle) Color.White else btnContent,
            ),
        ) {
            AnimatedContent(
                targetState = state.buttonMode,
                transitionSpec = { iconTransition },
                label = "connect-btn-icon",
            ) { mode ->
                when (mode) {
                    ButtonMode.Connecting -> CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = btnContent,
                    )
                    ButtonMode.Connected -> Icon(
                        painter = painterResource(R.drawable.ic_check),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    else -> Icon(
                        painter = painterResource(R.drawable.ic_power),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Spacer(Modifier.width(D.s8))
            // 按钮文案随状态切换（连接/连接中/断开）：与图标同批淡入淡出，不生硬跳变
            val labelTransition = if (reduce) {
                fadeIn(tween(Motion.MICRO)) togetherWith fadeOut(tween(Motion.MICRO))
            } else {
                (fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) +
                    slideInVertically(tween(Motion.ENTER, easing = Motion.EASE)) { it / 2 }) togetherWith
                    (fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) +
                        slideOutVertically(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) { -it / 2 })
            }
            AnimatedContent(
                targetState = state.buttonLabel,
                transitionSpec = { labelTransition },
                label = "connect-btn-label",
            ) { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            }
        }

        AnimatedVisibility(
            visible = connected,
            enter = fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) +
                expandVertically(tween(Motion.ENTER, easing = Motion.EASE)),
            exit = fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) +
                shrinkVertically(tween(Motion.EXIT, easing = Motion.EASE_EXIT)),
        ) {
            // 三层：实时速度块 → 出口 IP → 站点连通性，块间 12dp 拉开层级
            Column(
                modifier = Modifier.padding(top = D.s12),
                verticalArrangement = Arrangement.spacedBy(D.s12),
            ) {
                // IP 结果比连接状态晚到：数值滑动淡入，避免「—」直接跳成 IP
                val reveal = if (reduce) {
                    fadeIn(tween(Motion.MICRO)) togetherWith fadeOut(tween(Motion.MICRO))
                } else {
                    (fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) +
                        slideInVertically(tween(Motion.ENTER, easing = Motion.EASE)) { it / 3 }) togetherWith
                        (fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) +
                            slideOutVertically(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) { -it / 3 })
                }
                Column(verticalArrangement = Arrangement.spacedBy(D.s4)) {
                    DetailRow("站内 IP", state.localIp.ifBlank { "—" }, valueTransition = reveal, mono = true)
                    DetailRow("站外 IP", state.exitIp.ifBlank { "—" }, valueTransition = reveal, mono = true)
                }
                // 站点格由探测结果决定是否出现：整块淡入并撑开，不能凭空插入
                AnimatedVisibility(
                    visible = state.serviceProbes.isNotEmpty(),
                    enter = fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) +
                        expandVertically(tween(Motion.ENTER, easing = Motion.EASE)),
                    exit = fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) +
                        shrinkVertically(tween(Motion.EXIT, easing = Motion.EASE_EXIT)),
                ) {
                    if (state.serviceProbes.isNotEmpty()) {
                        ServiceProbeGrid(
                            probes = state.serviceProbes,
                            probing = state.siteProbing,
                        )
                    }
                }
            }
        }
    }
}

/** 连接页顶部的状态卡：只在有异常时出现。 */
@Composable
private fun ConnectStatusCards(
    state: ConnectUiState,
    modifier: Modifier = Modifier,
) {
    val diagnostic = state.diagnostic
    val dataPlaneBad = state.buttonMode == ButtonMode.Connected && state.dataPlaneOk == false
    AnimatedVisibility(
        visible = diagnostic != null || dataPlaneBad,
        enter = fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) +
            expandVertically(tween(Motion.ENTER, easing = Motion.EASE)),
        exit = fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) +
            shrinkVertically(tween(Motion.EXIT, easing = Motion.EASE_EXIT)),
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(D.s8)) {
            if (dataPlaneBad) {
                StatusBanner(
                    text = "数据面异常，正在自动重连…",
                    tone = AppTheme.stateConnecting,
                    iconRes = R.drawable.ic_info,
                )
            }
            if (diagnostic != null) {
                StatusBanner(
                    text = diagnostic,
                    tone = AppTheme.stateError,
                    iconRes = R.drawable.ic_info,
                )
            }
        }
    }
}

/** 一条状态卡：图标 + 文案，底色按语气着色（错误/警示）。 */
@Composable
private fun StatusBanner(
    text: String,
    tone: Color,
    iconRes: Int,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = tone.copy(alpha = 0.12f)),
        border = BorderStroke(1.dp, tone.copy(alpha = 0.25f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = D.s12, vertical = D.s8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = tone,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(D.s8))
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 站点连通性：2 列小格，每格一站名 + 延迟（超时红色）。 */
@Composable
private fun ServiceProbeGrid(
    probes: ImmutableList<ServiceProbeUi>,
    probing: Boolean,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(GridGap),
    ) {
        probes.chunked(2).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(GridGap),
            ) {
                row.forEach { probe ->
                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp),
                        shape = MaterialTheme.shapes.small,
                        colors = CardDefaults.cardColors(
                            containerColor = scheme.surfaceContainerLow,
                            contentColor = scheme.onSurface,
                        ),
                        border = BorderStroke(1.dp, scheme.outlineVariant),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = D.s8),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = probe.name,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.weight(1f))
                            // 延迟数字切换（… → 892ms → 51ms）：与地区宫格延迟同款动效
                            val reduce = AppReduceMotion
                            val labelTransition = if (reduce) {
                                fadeIn(tween(Motion.MICRO)) togetherWith fadeOut(tween(Motion.MICRO))
                            } else {
                                (fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) +
                                    slideInVertically(tween(Motion.ENTER, easing = Motion.EASE)) { it / 2 }) togetherWith
                                    (fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) +
                                        slideOutVertically(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) { -it / 2 })
                            }
                            AnimatedContent(
                                targetState = Triple(
                                    probe.latencyMs,
                                    probe.latencyMs != null && probe.latencyMs >= 0,
                                    probing,
                                ),
                                transitionSpec = { labelTransition },
                                label = "probe-latency",
                            ) { (ms, ok, busy) ->
                                when {
                                    ms == null -> Text(
                                        text = if (busy) "…" else "—",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = scheme.onSurfaceVariant,
                                    )
                                    !ok -> Text(
                                        text = "超时",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = scheme.error,
                                    )
                                    else -> DelayBadge(
                                        text = "${ms}ms",
                                        color = com.callacat.ourplay.ui.theme.latencyColor(ms.toLong()),
                                    )
                                }
                            }
                        }
                    }
                }
                repeat(2 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun NodeChips(
    nodes: ImmutableList<NodeItemUi>,
    pinnedAddr: String,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // 「自动」= 没有固定节点；具体节点按 addr 比对（之前拿展示文案判断，永远选不中）
    val items = buildList {
        add(
            NodeItemUi(
                isp = "自动",
                addr = "",
                latency = null,
                selected = pinnedAddr.isBlank(),
            ),
        )
        addAll(nodes.take(5).map { it.copy(selected = it.addr == pinnedAddr) })
    }
    val reduce = AppReduceMotion
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(GridGap),
    ) {
        items.chunked(2).forEachIndexed { rowIdx, row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(GridGap),
            ) {
                row.forEachIndexed { colIdx, node ->
                    // 逐个淡入（每格 40ms 错峰）：测速结果一批到达时不会整块「啪」地出现
                    var shown by remember(node.addr) { mutableStateOf(false) }
                    LaunchedEffect(node.addr) {
                        if (!reduce) delay((rowIdx * 2 + colIdx) * 40L)
                        shown = true
                    }
                    AnimatedVisibility(
                        visible = shown,
                        enter = fadeIn(tween(Motion.MICRO, easing = Motion.EASE)),
                        exit = fadeOut(tween(90, easing = Motion.EASE_EXIT)),
                        modifier = Modifier.weight(1f),
                    ) {
                        NodeChip(
                            label = node.isp,
                            sub = if (node.addr.isBlank()) "最优" else node.addr.substringAfterLast(':'),
                            latency = node.latency,
                            selected = node.selected,
                            onClick = { onPick(node.addr) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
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
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) scheme.primary else scheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = D.s8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(D.s4))
            if (latency != null) {
                DelayBadge(
                    text = "${latency}ms",
                    color = com.callacat.ourplay.ui.theme.latencyColor(latency.toLong()),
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

/** 连接中/已连接时的地区卡：只显示当前地区（国旗 / 名称 / 状态或延迟）。 */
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
        colors = CardDefaults.cardColors(
            containerColor = scheme.surfaceContainerHigh,
            contentColor = scheme.onSurface,
        ),
        border = BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = D.s16),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(text = region.flag, style = MaterialTheme.typography.titleLarge)
            Column(
                modifier = Modifier.padding(start = D.s12),
                horizontalAlignment = Alignment.Start,
            ) {
                Text(
                    text = region.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = scheme.onSurface,
                )
                val status = when (mode) {
                    ButtonMode.Connected -> buildString {
                        append("已连接")
                        nodeLatency?.let { append(" · ${it}ms") }
                        nodeJitter?.let { append(" ±${it}ms") }
                    }
                    ButtonMode.Connecting -> "连接中…"
                    else -> region.latency
                }
                AnimatedValueText(
                    text = status,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (mode == ButtonMode.Connected) {
                        AppTheme.stateConnected
                    } else {
                        scheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}

/** 自定义节点的「当前节点」卡：节点名 / 协议徽标 / 状态或延迟（无地区概念）。 */
@Composable
private fun ActiveCustomNodeCard(
    name: String,
    protocol: String,
    insecure: Boolean,
    mode: ButtonMode,
    latency: Long?,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Card(
        modifier = modifier.height(84.dp),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = scheme.surfaceContainerHigh,
            contentColor = scheme.onSurface,
        ),
        border = BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = D.s16),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name.ifBlank { "自定义节点" },
                    style = MaterialTheme.typography.titleMedium,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(D.s4))
                val status = when (mode) {
                    ButtonMode.Connected -> buildString {
                        append("已连接")
                        latency?.let { append(" · ${it}ms") }
                    }
                    ButtonMode.Connecting -> "连接中…"
                    else -> "未连接"
                }
                AnimatedValueText(
                    text = status,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (mode == ButtonMode.Connected) {
                        AppTheme.stateConnected
                    } else {
                        scheme.onSurfaceVariant
                    },
                )
            }
            if (protocol.isNotBlank()) {
                Spacer(Modifier.width(D.s8))
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (insecure) scheme.errorContainer else scheme.surfaceContainerHighest,
                    contentColor = if (insecure) scheme.onErrorContainer else scheme.onSurface,
                ) {
                    Text(
                        text = if (insecure) "$protocol · 跳过证书校验" else protocol,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = D.s4, vertical = D.s4),
                    )
                }
            }
        }
    }
}

/**
 * 官方源切换（OurPlay / CC）：放在地区宫格上方。切源由 MainActivity 重置地区与探测缓存。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SourceSwitch(
    source: OfficialSource,
    onSelect: (OfficialSource) -> Unit,
    modifier: Modifier = Modifier,
) {
    SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
        val options = OfficialSource.entries
        options.forEachIndexed { i, src ->
            SegmentedButton(
                selected = source == src,
                onClick = { onSelect(src) },
                shape = SegmentedButtonDefaults.itemShape(index = i, count = options.size),
            ) { Text(src.label, maxLines = 1) }
        }
    }
}

/**
 * 地区宫格：4 列等宽；格子按延迟升序排布，排序变化时平滑滑向新位置。
 * 渲染顺序按 code 固定，remember 槽位不随排序漂移。
 */
@Composable
private fun RegionGrid(
    regions: ImmutableList<RegionUi>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduce = AppReduceMotion
    // 系统字号放大时改两列并让格子跟着长高：四列下名字只剩省略号、72dp 装不下两行字
    val fontScale = LocalDensity.current.fontScale
    val columns = if (fontScale >= 1.4f) 2 else GridColumns
    val cellH = CellHeight * fontScale.coerceAtLeast(1f)
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val cellW = (maxWidth - GridGap * (columns - 1)) / columns
        val rows = ((regions.size + columns - 1) / columns).coerceAtLeast(1)
        val pitchX = with(LocalDensity.current) { (cellW + GridGap).toPx() }
        val pitchY = with(LocalDensity.current) { (cellH + GridGap).toPx() }
        val spec: AnimationSpec<Float> = if (reduce) snap() else tween(Motion.ENTER, easing = Motion.EASE)
        val rankOf = regions.withIndex().associate { (i, r) -> r.code to i }
        Box(
            Modifier
                .fillMaxWidth()
                .height(cellH * rows + GridGap * (rows - 1)),
        ) {
            regions.sortedBy { it.code }.forEach { region ->
                val rank = rankOf[region.code] ?: 0
                val cellX = animateFloatAsState(
                    targetValue = (rank % columns) * pitchX,
                    animationSpec = spec,
                    label = "cell-x",
                ).value
                val cellY = animateFloatAsState(
                    targetValue = (rank / columns) * pitchY,
                    animationSpec = spec,
                    label = "cell-y",
                ).value
                RegionCell(
                    region = region,
                    onClick = { onSelect(region.code) },
                    modifier = Modifier
                        .size(width = cellW, height = cellH)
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
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        colors = CardDefaults.cardColors(
            containerColor = if (region.selected) scheme.secondaryContainer else scheme.surfaceContainerLow,
            contentColor = if (region.selected) scheme.onSecondaryContainer else scheme.onSurface,
        ),
        // 选中态与节点 chip 对齐：primary 描边加粗 + 文字 SemiBold（此前只有填充色，没有描边变化）
        border = BorderStroke(
            if (region.selected) 1.5.dp else 1.dp,
            if (region.selected) scheme.primary else scheme.outlineVariant,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = D.s4, vertical = D.s4),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = region.flag, style = MaterialTheme.typography.labelMedium)
                Text(
                    text = region.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (region.selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = D.s4),
                )
            }
            Spacer(Modifier.height(D.s4))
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

/** 连接详情的一行：左标签、右值（值可着色）。 */
@Composable
private fun DetailRow(
    label: String,
    value: String,
    valueColor: Color? = null,
    valueTransition: ContentTransform? = null,
    mono: Boolean = false,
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
            style = if (mono) MaterialTheme.typography.bodyMedium.digits() else MaterialTheme.typography.bodyMedium,
            color = animatedColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            transition = valueTransition,
        )
    }
}
