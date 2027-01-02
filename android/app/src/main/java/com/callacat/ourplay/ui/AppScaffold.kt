package com.callacat.ourplay.ui

import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import com.callacat.ourplay.ui.components.LocalTopBarInset
import com.callacat.ourplay.ui.components.TopBarHeight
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.window.core.layout.WindowWidthSizeClass
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.HazeStyle
import com.callacat.ourplay.CustomNode
import com.callacat.ourplay.R
import com.callacat.ourplay.SeasonalWindow
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.components.NewYearHeaderBackdrop
import com.callacat.ourplay.ui.components.NewYearHeaderInk
import com.callacat.ourplay.ui.components.NewYearHeaderSub
import com.callacat.ourplay.ui.screens.ConnectScreen
import com.callacat.ourplay.ui.screens.CustomNodesScreen
import com.callacat.ourplay.ui.screens.HotspotScreen
import com.callacat.ourplay.ui.screens.SettingsScreen
import com.callacat.ourplay.ui.components.DockDestination
import com.callacat.ourplay.ui.components.NavigationDock
import com.callacat.ourplay.ui.theme.AppReduceMotion
import com.callacat.ourplay.ui.theme.AppTheme
import com.callacat.ourplay.ui.theme.Motion
import com.callacat.ourplay.ui.theme.tabTransition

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
    /** 切页动画：true=滑动（FlClash slide），false=淡入淡出（默认）。 */
    tabSlide: Boolean = false,
    customNodes: ImmutableList<CustomNode>,
    customSelected: String?,
    /** 自动选优（url-test 组）是否开启。 */
    customAuto: Boolean = false,
    customLatency: (String) -> Long?,
    /** 自定义节点一键测速进行中。 */
    customTestingAll: Boolean = false,
    /** 一键测速失败的节点地址：卡片延迟位显示红色「失败」。 */
    customTestFailed: ImmutableSet<String> = persistentSetOf(),
    /** 订阅（配置档）列表。 */
    subscriptions: ImmutableList<com.callacat.ourplay.SubscriptionProfile> = persistentListOf(),
    /** 正在更新的订阅 id。 */
    updatingSubscriptions: ImmutableSet<String> = persistentSetOf(),
) {
    PredictiveBackHandler(enabled = tab != AppTab.Connect) { progress ->
        // 必须消费 progress flow，否则返回手势触发时抛 IllegalStateException
        progress.collect { }
        onTabSelected(AppTab.Connect)
    }

    // 官方自适应判据：以窗口尺寸类 + 姿态为准（含折叠屏 tabletop），不再按屏幕宽手写阈值
    val adaptiveInfo = currentWindowAdaptiveInfo()
    val widthClass = adaptiveInfo.windowSizeClass.windowWidthSizeClass
    val tabletop = adaptiveInfo.windowPosture.isTabletop
    // tabletop（半折悬停）按官方建议回退到底栏：上下两半各自完整，侧栏反而破坏姿态
    val compact = widthClass == WindowWidthSizeClass.COMPACT || tabletop

    Box(Modifier.fillMaxSize()) {

        val content: @Composable (Modifier) -> Unit = { contentModifier ->
            val reduce = AppReduceMotion
            // 大屏（平板/横屏）把内容居中并限宽：官方建议 expanded 下限制内容宽度，
            // 否则卡片被拉满整行、阅读行长过长。双栏页面在 1000dp 内仍够分。
            Box(contentModifier, contentAlignment = Alignment.TopCenter) {
            AnimatedContent(
                targetState = tab,
                transitionSpec = {
                    tabTransition(initialState.ordinal, targetState.ordinal, tabSlide, reduce)
                },
                label = "tab-pages",
                modifier = Modifier
                    .then(if (compact) Modifier else Modifier.widthIn(max = 1000.dp))
                    .fillMaxWidth(),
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
                        onSelect = actions.onCustomSelect,
                        autoSelect = customAuto,
                        onSelectAuto = actions.onAutoSelect,
                        onDelete = actions.onCustomDelete,
                        onTestAll = actions.onCustomTestAll,
                        customTestingAll = customTestingAll,
                        failedAddrs = customTestFailed,
                    )
                    AppTab.Hotspot -> HotspotScreen(
                        portMode = portMode,
                        vpnConnected = vpnConnected,
                        // 自动选优也是自定义节点路径（mihomo url-test 组），不能只看手选节点
                        customNodeReady = customSelected != null || customAuto,
                        modifier = Modifier.fillMaxSize(),
                    )
                    AppTab.Settings -> SettingsScreen(settings, actions, Modifier.fillMaxSize())
                }
            }
            }
        }

        if (compact) {
            // 顶栏浮在内容上（FlClash FloatingHeader）：内容不消费 inner 顶部，
            // 各页按 LocalTopBarInset 在滚动内容里留白，滚动时内容从栏下穿过
            val topBarInset = WindowInsets.statusBars
                .asPaddingValues()
                .calculateTopPadding() + TopBarHeight
            CompositionLocalProvider(LocalTopBarInset provides topBarInset) {
                // 顶栏真·背景模糊：内容滚动到栏下时被 RenderEffect 实时模糊（Haze）。
                val hazeState = remember { HazeState() }
                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    topBar = {
                        AppTopBar(
                            title = stringResource(tab.labelRes),
                            connect = connect,
                            hazeState = hazeState,
                        )
                    },
                    bottomBar = {
                        NavigationDock(
                            destinations = AppTab.entries.map {
                                DockDestination(it.iconRes, stringResource(it.labelRes))
                            }.toImmutableList(),
                            selectedIndex = AppTab.entries.indexOf(tab),
                            onSelected = { onTabSelected(AppTab.entries[it]) },
                        )
                    },
                ) { inner ->
                    content(
                        Modifier
                            .hazeSource(hazeState)
                            .padding(
                                start = inner.calculateStartPadding(LocalLayoutDirection.current),
                                end = inner.calculateEndPadding(LocalLayoutDirection.current),
                                bottom = inner.calculateBottomPadding(),
                            )
                            .fillMaxSize(),
                    )
                }
            }
        } else {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                topBar = { AppTopBar(title = stringResource(tab.labelRes), connect = connect) },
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

/**
 * FlClash 顶栏（prism ScaffoldBar / FloatingHeader 的 Compose 版）：
 * 72dp 高、24/600 标题（当前页名）+ 状态药丸；底部用页面底色 90%→0 的渐变遮罩，
 * 浮在内容上让滚动内容从栏下淡出。
 */
@Composable
private fun AppTopBar(
    title: String,
    connect: ConnectUiState,
    hazeState: HazeState? = null,
) {
    if (AppTheme.isNewYear) {
        NewYearTopBar(title, connect, hazeState)
        return
    }
    val scheme = MaterialTheme.colorScheme
    val bg = scheme.background
    val glass = if (hazeState != null) {
        Modifier.hazeEffect(
            state = hazeState,
            style = HazeStyle(
                backgroundColor = bg.copy(alpha = 0.62f),
                tint = null,
                blurRadius = 18.dp,
                noiseFactor = 0.05f,
            ),
        )
    } else {
        Modifier
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(glass)
            .background(
                Brush.verticalGradient(
                    0f to bg.copy(alpha = if (hazeState != null) 0.45f else 0.9f),
                    0.6f to bg.copy(alpha = if (hazeState != null) 0.45f else 0.9f),
                    1f to bg.copy(alpha = 0f),
                ),
            )
            .statusBarsPadding()
            .height(TopBarHeight),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = D.s16, end = D.s12),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            StatusPill(
                text = connect.statusText,
                dotColor = connect.statusDotColor,
                textColor = connect.statusTextColor,
                emphasized = connect.buttonMode == ButtonMode.Connected,
            )
        }
    }
}

/**
 * 「新年」档顶栏：朱砂渐变 + 金线 + 祥云/宫灯矢量（跟随减少动效）+ 节令徽章。
 *
 * 装饰全部低透明度压在背后，标题与状态药丸仍在原位、层级不变 —— 顶栏首先得能读。
 * 徽章只在节令窗口内出现（见 [SeasonalWindow]）。
 */
@Composable
private fun NewYearTopBar(title: String, connect: ConnectUiState, hazeState: HazeState? = null) {
    val palette = AppTheme
    val badge = remember { SeasonalWindow.badgeText() }
    // 新年档也一样：底**半透明**，栏下内容透上来做模糊，再叠朱砂渐变保住年味
    val glass = if (hazeState != null) {
        Modifier.hazeEffect(
            state = hazeState,
            style = HazeStyle(
                backgroundColor = palette.headerMid.copy(alpha = 0.72f),
                tint = null,
                blurRadius = 18.dp,
                noiseFactor = 0.05f,
            ),
        )
    } else {
        Modifier
    }
    NewYearHeaderBackdrop(
        gradient = persistentListOf(
            palette.headerStart.copy(alpha = 0.9f),
            palette.headerMid.copy(alpha = 0.9f),
            palette.headerEnd.copy(alpha = 0.9f),
        ),
        // 注意顺序：glass 在 padding 之外，模糊要盖住状态栏那一条，
        // 否则「状态栏区域不模糊、栏内模糊」，上下看着像被切开
        modifier = Modifier.then(glass).statusBarsPadding().height(TopBarHeight),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = D.s16, end = D.s12),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = NewYearHeaderInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (badge != null) {
                SeasonalBadgePill(badge, palette.goldTrim)
                Spacer(Modifier.width(D.s8))
            }
            StatusPill(
                text = connect.statusText,
                dotColor = connect.statusDotColor,
                textColor = connect.statusTextColor,
                emphasized = connect.buttonMode == ButtonMode.Connected,
                festive = true,
            )
        }
    }
}

/** 节令徽章：半透黑底 + 金描边 + 浅金文字（渐变右端的橙红上仍 ≥ 6.6:1）。 */
@Composable
private fun SeasonalBadgePill(text: String, gold: Color) {
    Surface(
        color = Color(0x66000000),
        shape = MaterialTheme.shapes.extraLarge,
        border = BorderStroke(0.8.dp, gold.copy(alpha = 0.72f)),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = NewYearHeaderSub,
            modifier = Modifier.padding(horizontal = D.s8, vertical = 2.dp),
        )
    }
}

@Composable
private fun StatusPill(
    text: String,
    dotColor: Color,
    textColor: Color,
    emphasized: Boolean = false,
    festive: Boolean = false,
) {
    val reduce = AppReduceMotion
    val colorSpec = tween<Color>(Motion.ENTER, easing = Motion.EASE)
    val animatedDot by animateColorAsState(dotColor, colorSpec, label = "pill-dot")
    val animatedText by animateColorAsState(if (festive) NewYearHeaderInk else textColor, colorSpec, label = "pill-text")
    val animatedBg by animateColorAsState(
        when {
            festive -> Color(0x66000000)
            emphasized -> AppTheme.stateConnected.copy(alpha = 0.14f)
            else -> MaterialTheme.colorScheme.surfaceContainerHigh
        },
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
        border = BorderStroke(
            1.dp,
            if (festive) AppTheme.goldTrim.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = D.s12, vertical = D.s4),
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
                fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.padding(start = D.s4),
            )
        }
    }
}
