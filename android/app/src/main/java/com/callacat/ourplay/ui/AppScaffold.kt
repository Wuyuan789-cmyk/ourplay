package com.callacat.ourplay.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.callacat.ourplay.CustomNode
import com.callacat.ourplay.R
import com.callacat.ourplay.ui.screens.ConnectScreen
import com.callacat.ourplay.ui.screens.CustomNodesScreen
import com.callacat.ourplay.ui.screens.HotspotScreen
import com.callacat.ourplay.ui.screens.SettingsScreen
import com.callacat.ourplay.ui.theme.AppReduceMotion
import com.callacat.ourplay.ui.theme.AppTheme
import com.callacat.ourplay.ui.theme.Motion
import com.callacat.ourplay.ui.theme.pageTransition

/** 底栏四个目的地：连接 / 节点 / 共享 / 设置。 */
enum class AppTab(@StringRes val labelRes: Int, @DrawableRes val iconRes: Int) {
    Connect(R.string.nav_connect, R.drawable.ic_tab_power),
    Nodes(R.string.nav_nodes, R.drawable.ic_tab_nodes),
    Hotspot(R.string.nav_hotspot, R.drawable.ic_tab_tethering),
    Settings(R.string.nav_settings, R.drawable.ic_tab_settings),
}

/**
 * 主界面骨架：M3 Scaffold + TopAppBar（应用名 + 状态药丸）+ 自适应导航
 * （compact 用 NavigationBar，medium/expanded 用 NavigationRail）。
 * 系统栏 insets 由 Scaffold 的 innerPadding 处理；返回手势用 PredictiveBackHandler：
 * 非连接页时返回先回到连接页。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppScaffold(
    connect: ConnectUiState,
    settings: SettingsUiState,
    actions: AppActions,
    portMode: Boolean,
    vpnConnected: Boolean,
    tab: AppTab,
    onTabSelected: (AppTab) -> Unit,
    customNodes: List<CustomNode>,
    customSelected: String?,
    customLatency: (String) -> Long?,
    /** 订阅（配置档）列表。 */
    subscriptions: List<com.callacat.ourplay.SubscriptionProfile> = emptyList(),
    /** 正在更新的订阅 id。 */
    updatingSubscriptions: Set<String> = emptySet(),
    recommendNodes: List<com.callacat.ourplay.RecommendedNode>,
    recommendLoading: Boolean,
    recommendOpen: Boolean,
    onToggleRecommend: () -> Unit,
    recommendSources: List<com.callacat.ourplay.RecommendFetcher.SourceStat>,
    recommendPoolInfo: String,
    onAddRecommendSource: (String) -> Unit,
) {
    PredictiveBackHandler(enabled = tab != AppTab.Connect) { progress ->
        // 必须消费 progress flow，否则返回手势触发时抛 IllegalStateException
        progress.collect { }
        onTabSelected(AppTab.Connect)
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxWidth < 600.dp

        val content: @Composable (Modifier) -> Unit = { contentModifier ->
            val transition = pageTransition()
            AnimatedContent(
                targetState = tab,
                transitionSpec = { transition },
                label = "tab-pages",
                modifier = contentModifier,
            ) { targetTab ->
                when (targetTab) {
                    AppTab.Connect -> ConnectScreen(connect, actions, Modifier.fillMaxSize())
                    AppTab.Nodes -> CustomNodesScreen(
                        nodes = customNodes,
                        selectedAddr = customSelected,
                        latencyOf = customLatency,
                        subscriptions = subscriptions,
                        updatingSubscriptions = updatingSubscriptions,
                        onSubscriptionAdd = actions.onSubscriptionAdd,
                        onSubscriptionUpdate = actions.onSubscriptionUpdate,
                        onSubscriptionUpdateAll = actions.onSubscriptionUpdateAll,
                        onSubscriptionDelete = actions.onSubscriptionDelete,
                        onSubscriptionToggleAuto = actions.onSubscriptionToggleAuto,
                        onAdd = actions.onCustomAdd,
                        onSelect = actions.onCustomSelect,
                        onDelete = actions.onCustomDelete,
                        onToggleFav = actions.onCustomFav,
                        onTest = actions.onCustomTest,
                        onTestAll = actions.onCustomTestAll,
                        onImportSubscription = actions.onCustomImportSubscription,
                        recommend = recommendNodes,
                        recommendLoading = recommendLoading,
                        recommendOpen = recommendOpen,
                        onToggleRecommend = onToggleRecommend,
                        recommendSources = recommendSources,
                        recommendPoolInfo = recommendPoolInfo,
                        onAddRecommendSource = onAddRecommendSource,
                        onRefreshRecommend = actions.onRefreshRecommend,
                        onUseRecommend = actions.onUseRecommend,
                    )
                    AppTab.Hotspot -> HotspotScreen(
                        portMode = portMode,
                        vpnConnected = vpnConnected,
                        customNodeReady = customSelected != null,
                        modifier = Modifier.fillMaxSize(),
                    )
                    AppTab.Settings -> SettingsScreen(settings, actions, Modifier.fillMaxSize())
                }
            }
        }

        if (compact) {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                topBar = { AppTopBar(connect) },
                bottomBar = {
                    NavigationBar {
                        AppTab.entries.forEach { item ->
                            NavigationBarItem(
                                selected = item == tab,
                                onClick = { onTabSelected(item) },
                                icon = {
                                    Icon(
                                        painter = painterResource(item.iconRes),
                                        contentDescription = stringResource(item.labelRes),
                                    )
                                },
                                label = { Text(stringResource(item.labelRes), maxLines = 1) },
                            )
                        }
                    }
                },
            ) { inner ->
                content(Modifier.padding(inner).fillMaxSize())
            }
        } else {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                topBar = { AppTopBar(connect) },
            ) { inner ->
                Row(Modifier.padding(inner).fillMaxSize()) {
                    NavigationRail {
                        AppTab.entries.forEach { item ->
                            NavigationRailItem(
                                selected = item == tab,
                                onClick = { onTabSelected(item) },
                                icon = {
                                    Icon(
                                        painter = painterResource(item.iconRes),
                                        contentDescription = stringResource(item.labelRes),
                                    )
                                },
                                label = { Text(stringResource(item.labelRes), maxLines = 1) },
                            )
                        }
                    }
                    content(Modifier.weight(1f).fillMaxSize())
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppTopBar(connect: ConnectUiState) {
    TopAppBar(
        title = {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge,
            )
        },
        actions = {
            StatusPill(
                text = connect.statusText,
                dotColor = connect.statusDotColor,
                textColor = connect.statusTextColor,
                emphasized = connect.buttonMode == ButtonMode.Connected,
            )
            Spacer(Modifier.width(12.dp))
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
        ),
    )
}

@Composable
private fun StatusPill(
    text: String,
    dotColor: Color,
    textColor: Color,
    emphasized: Boolean = false,
) {
    val reduce = AppReduceMotion
    val colorSpec = tween<Color>(Motion.ENTER, easing = Motion.EASE)
    val animatedDot by animateColorAsState(dotColor, colorSpec, label = "pill-dot")
    val animatedText by animateColorAsState(textColor, colorSpec, label = "pill-text")
    val animatedBg by animateColorAsState(
        if (emphasized) AppTheme.stateConnected.copy(alpha = 0.14f)
        else MaterialTheme.colorScheme.surfaceContainerHigh,
        colorSpec,
        label = "pill-bg",
    )
    // 状态翻面（连上/断开）时药丸轻微「pop」一下：小幅 spring，有反馈感但不吵
    val scale = remember { Animatable(1f) }
    LaunchedEffect(emphasized) {
        if (emphasized && !reduce) {
            scale.snapTo(1f)
            scale.animateTo(1.06f, Motion.POP_SPRING)
            scale.animateTo(1f, Motion.PRESS_SPRING)
        }
    }
    Surface(
        modifier = Modifier.graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
        },
        shape = MaterialTheme.shapes.extraLarge,
        color = animatedBg,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(animatedDot),
            )
            Text(
                text = text,
                color = animatedText,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (emphasized) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.padding(start = 6.dp),
            )
        }
    }
}
