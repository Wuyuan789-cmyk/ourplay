package com.callacat.ourplay.ui.components

import kotlinx.collections.immutable.ImmutableList
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.annotation.DrawableRes
import androidx.compose.ui.platform.LocalContext
import com.callacat.ourplay.Haptics
import com.callacat.ourplay.ui.theme.AppReduceMotion
import com.callacat.ourplay.ui.theme.AppTheme
import com.callacat.ourplay.ui.theme.rememberPressScale

/** 底部胶囊 Dock 的一项：图标 + 文字。 */
data class DockDestination(@DrawableRes val iconRes: Int, val label: String)

/**
 * FlClash 胶囊底部 Dock（prism_ui NavigationDock 的 Compose 简化版）：
 * 浮在页面底部的胶囊条（高 62dp、内边距 4dp、左右 21dp、底部 max(21dp, 系统导航栏高度)），
 * 选中项背后是滑动的胶囊 lens（onSurface 8% 叠加），选中图标/文字 primary、未选中 onSurfaceVariant，
 * 10sp 文字。lens 切换用弹簧过渡；减少动效时直接跳位。
 */
@Composable
fun NavigationDock(
    destinations: ImmutableList<DockDestination>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val reduce = AppReduceMotion
    val night = AppTheme.isNight
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val shape = RoundedCornerShape(percent = 50)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = 21.dp,
                end = 21.dp,
                top = 8.dp,
                bottom = maxOf(21.dp, bottomInset),
            ),
        shape = shape,
        color = scheme.surfaceContainerLow,
        border = if (night) BorderStroke(1.dp, scheme.outlineVariant) else null,
        shadowElevation = if (night) 0.dp else 4.dp,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(62.dp)
                .padding(4.dp),
        ) {
            val cellWidth = maxWidth / destinations.size.toFloat()
            val lensPos by animateFloatAsState(
                targetValue = selectedIndex.toFloat(),
                animationSpec = if (reduce) snap() else spring(dampingRatio = 0.8f, stiffness = 300f),
                label = "dock-lens",
            )
            // 滑动胶囊 lens（新年档：朱砂浅底 + 金边）
            val festive = AppTheme.isNewYear
            Box(
                modifier = Modifier
                    .offset(x = cellWidth * lensPos)
                    .size(width = cellWidth, height = 54.dp)
                    .clip(shape)
                    .background(
                        if (festive) AppTheme.bgCardSelected
                        else scheme.onSurface.copy(alpha = 0.08f),
                    )
                    .then(
                        if (festive) Modifier.border(1.dp, AppTheme.goldTrim.copy(alpha = 0.5f), shape)
                        else Modifier,
                    ),
            )
            Row(modifier = Modifier.fillMaxSize()) {
                destinations.forEachIndexed { i, d ->
                    val selected = i == selectedIndex
                    val tint = if (selected) scheme.primary else scheme.onSurfaceVariant
                    val (pressSource, pressModifier) = rememberPressScale(targetScale = 0.9f)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(shape)
                            .then(pressModifier)
                            .clickable(
                                interactionSource = pressSource,
                                indication = null,
                            ) {
                                if (!selected) Haptics.tick(ctx)
                                onSelected(i)
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                    ) {
                        Icon(
                            painter = painterResource(d.iconRes),
                            contentDescription = d.label,
                            tint = tint,
                            modifier = Modifier.size(24.dp),
                        )
                        Spacer(Modifier.height(1.dp))
                        Text(
                            text = d.label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                lineHeight = 12.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            color = tint,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
