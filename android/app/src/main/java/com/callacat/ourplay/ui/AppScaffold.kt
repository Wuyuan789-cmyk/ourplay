package com.callacat.ourplay.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.callacat.ourplay.R
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.screens.ConnectScreen
import com.callacat.ourplay.ui.screens.SettingsScreen
import com.callacat.ourplay.ui.screens.HotspotScreen
import com.callacat.ourplay.ui.theme.AppTheme
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import androidx.compose.ui.res.painterResource
import com.callacat.ourplay.CustomNode
import com.callacat.ourplay.ui.screens.CustomNodesScreen
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import com.callacat.ourplay.ui.theme.AppStyle
import com.callacat.ourplay.ui.theme.UiStyle
import com.callacat.ourplay.ui.theme.AppReduceMotion
import com.callacat.ourplay.ui.theme.Motion
import com.callacat.ourplay.ui.theme.pageTransition
import com.callacat.ourplay.ui.components.AppBackground
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer

/** 底栏四页：图标为资源文件（Material 24dp 轨迹，见 tools/icons/）。 */
enum class AppTab(val labelRes: Int, @androidx.annotation.DrawableRes val iconRes: Int) {
    Connect(R.string.nav_connect, R.drawable.ic_tab_power),
    Nodes(R.string.nav_nodes, R.drawable.ic_tab_nodes),
    Hotspot(R.string.nav_hotspot, R.drawable.ic_tab_tethering),
    Settings(R.string.nav_settings, R.drawable.ic_tab_settings),
}

/**
 * 主界面骨架：共享页头（应用名 + 状态药丸）+ 穆夏装裱框 + 两页内容 + 底栏。
 * 对应 View 版 activity_main.xml 的结构，两页仍由同一个 Activity 持有。
 */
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
    recommendNodes: List<com.callacat.ourplay.RecommendedNode>,
    recommendLoading: Boolean,
    recommendOpen: Boolean,
    onToggleRecommend: () -> Unit,
    recommendSources: List<com.callacat.ourplay.RecommendFetcher.SourceStat>,
    recommendPoolInfo: String,
    onAddRecommendSource: (String) -> Unit,
) {
    AppBackground(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            PageHeader(
                appName = stringResource(R.string.app_name),
                statusText = connect.statusText,
                statusDotColor = connect.statusDotColor,
                statusTextColor = connect.statusTextColor,
                emphasized = connect.buttonMode == ButtonMode.Connected,
            )
            Box(Modifier.fillMaxWidth().weight(1f)) {
                // 装裱框画在内容之下（内容本身透明，框线只在四周露出）
                // 切页用 fade-through 交叉淡化（Material 对底栏切页的推荐模式），时长走全局 Motion 令牌
                val transition = pageTransition()
                AnimatedContent(
                    targetState = tab,
                    transitionSpec = { transition },
                    label = "tab-pages",
                ) { targetTab ->
                    when (targetTab) {
                        AppTab.Connect -> ConnectScreen(connect, actions, Modifier.fillMaxSize())
                        AppTab.Nodes -> CustomNodesScreen(
                            nodes = customNodes,
                            selectedAddr = customSelected,
                            latencyOf = customLatency,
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
                            modifier = Modifier.fillMaxSize(),
                        )

                        AppTab.Settings -> SettingsScreen(settings, actions, Modifier.fillMaxSize())
                    }
                }
            }
            BottomBar(current = tab, onSelect = onTabSelected)
        }
    }
}

@Composable
private fun PageHeader(
    appName: String,
    statusText: String,
    statusDotColor: androidx.compose.ui.graphics.Color,
    statusTextColor: androidx.compose.ui.graphics.Color,
    emphasized: Boolean = false,
) {
    val palette = AppTheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = D.screenH, end = D.screenH, top = 14.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = appName,
                color = palette.textPrimary,
                style = MaterialTheme.typography.titleLarge,
            )
        }
        StatusPill(statusText, statusDotColor, statusTextColor, emphasized)
    }
}

@Composable
private fun StatusPill(
    text: String,
    dotColor: androidx.compose.ui.graphics.Color,
    textColor: androidx.compose.ui.graphics.Color,
    emphasized: Boolean = false,
) {
    val palette = AppTheme
    val reduce = AppReduceMotion
    // 状态色全部缓动过渡：圆点/文字/药丸底色/描边随连接状态平滑变化
    val colorSpec = tween<Color>(Motion.ENTER, easing = Motion.EASE)
    val animatedDot by animateColorAsState(dotColor, colorSpec, label = "pill-dot")
    val animatedText by animateColorAsState(textColor, colorSpec, label = "pill-text")
    val animatedBg by animateColorAsState(
        // 已连接时药丸带状态色底（视觉层级：状态 > 导航 > 内容）
        if (emphasized) palette.stateConnected.copy(alpha = 0.14f) else palette.bgCard,
        colorSpec,
        label = "pill-bg",
    )
    val animatedBorder by animateColorAsState(
        palette.strokeCard.copy(alpha = 0.75f),
        colorSpec,
        label = "pill-border",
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
    Row(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            }
            .clip(RoundedCornerShape(24.dp))
            .background(animatedBg)
            .border(1.dp, animatedBorder, RoundedCornerShape(24.dp))
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(animatedDot),
        )
        Text(
            text = text,
            color = animatedText,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (emphasized) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Normal,
            modifier = Modifier.padding(start = 7.dp),
        )
    }
}

/**
 * 底栏：羊皮纸底 + 顶部 1dp 金线；图标用官方 Material 24dp 路径（旧的图标太糊，已换）。
 * 选中：赭金图标 + 名称 + 顶部 2dp 金色短线；未选中：弱褐。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BottomBar(current: AppTab, onSelect: (AppTab) -> Unit) {
    val palette = AppTheme
    val material = AppStyle == UiStyle.Material
    // M3 NavigationBar：容器/指示器颜色跟随主题；穆夏下压低高度并去阴影感
    NavigationBar(
        containerColor = if (material) palette.bgCard else palette.bgRoot,
        tonalElevation = if (material) 3.dp else 0.dp,
        modifier = Modifier.height(if (material) 72.dp else 64.dp),
    ) {
        AppTab.entries.forEach { item ->
            val selected = item == current
            NavigationBarItem(
                selected = selected,
                onClick = { onSelect(item) },
                icon = {
                    Icon(
                        painter = painterResource(item.iconRes),
                        contentDescription = stringResource(item.labelRes),
                        modifier = Modifier
                            .size(22.dp),
                    )
                },
                label = {
                    Text(
                        text = stringResource(item.labelRes),
                        fontSize = 10.sp,
                        maxLines = 1,
                    )
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = palette.brandStart,
                    selectedTextColor = palette.brandStart,
                    indicatorColor = palette.brandStart.copy(alpha = if (material) 0.14f else 0.10f),
                    unselectedIconColor = palette.textTertiary,
                    unselectedTextColor = palette.textTertiary,
                ),
            )
        }
    }
}
