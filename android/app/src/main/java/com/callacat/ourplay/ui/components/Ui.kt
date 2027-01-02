package com.callacat.ourplay.ui.components

import kotlinx.collections.immutable.persistentListOf
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.window.core.layout.WindowWidthSizeClass
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import com.callacat.ourplay.ui.theme.AnimatedValueText
import com.callacat.ourplay.ui.theme.AppTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 全应用统一间距令牌（Material 3 基线：16dp 页边距 / 12dp 区块间距）。
 * 间距不是 M3 的 colorScheme/typography/shapes 角色，保留为项目命名令牌供各屏幕引用。
 */
/** FlClash 页面顶栏高度（prism pageToolbarHeight = 72dp）。 */
val TopBarHeight = 72.dp

/**
 * 紧凑布局下顶栏浮在内容上（FlClash FloatingHeader）：滚动内容顶部要补的留白
 * （状态栏 + 顶栏高度），由 AppScaffold 提供；宽屏 Scaffold 正常占位时为 0。
 */
val LocalTopBarInset = androidx.compose.runtime.compositionLocalOf { 0.dp }

object D {
    /** 间距刻度：4 / 8 / 12 / 16 / 24 / 32dp，页面里只用这几档。 */
    val s4: Dp = 4.dp
    val s8: Dp = 8.dp
    val s12: Dp = 12.dp
    val s16: Dp = 16.dp
    /** 宽屏页面边距专用（prism_ui ListInsets.wide）。 */
    val s20: Dp = 20.dp
    val s24: Dp = 24.dp
    val s32: Dp = 32.dp

    /** 页面左右内边距。 */
    val screenH: Dp = s16

    /**
     * 按视图宽度取的页面左右内边距（prism_ui ListInsets 同款分档）：
     * ≤402dp 用 16、更宽用 20——宽屏/平板上卡片不至于贴边。
     */
    fun screenHFor(width: Dp): Dp = if (width > 402.dp) s20 else s16

    /** 卡片之间、区块之间的间距。 */
    val gap: Dp = s12

    /** 卡片内边距。 */
    val cardPad: Dp = s16

    /** 卡片标题到内容的间距。 */
    val titleGap: Dp = s8

    /** 列表项前置图标尺寸（M3 24dp）。 */
    val icon: Dp = 24.dp

}

/**
 * 分区卡片：标题（titleSmall）+ 右侧操作 + 内容。
 *
 * 系统字号放大到 1.3 倍以上时标题与操作改上下两行、操作本身用 [FlowRow] 自动换行，
 * 否则操作按钮会被卡片裁掉、标题被挤没。
 */
/**
 * 平板两栏 / 手机单列：宽 ≥840dp（expanded）且高 ≥480dp（非 compact）才两栏。
 * 手机横屏是「宽 medium + 高 compact」，官方窗口尺寸类指引明确此时两栏不实用；
 * FlClash 也只在平板上切双列。手机横竖屏都用单列，只有平板横屏才并排。
 */
@Composable
fun AdaptiveTwoPane(
    left: @Composable ColumnScope.() -> Unit,
    right: @Composable ColumnScope.() -> Unit,
) {
    // 官方判据：expanded（≥840dp 宽）才并排；medium（600–839，含 10" 平板竖屏 800dp）保持单列
    val widthClass = currentWindowAdaptiveInfo().windowSizeClass.windowWidthSizeClass
    if (widthClass == WindowWidthSizeClass.EXPANDED) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(D.gap),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(D.gap),
                content = left,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(D.gap),
                content = right,
            )
        }
    } else {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(D.gap),
        ) {
            left()
            right()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    /** FlClash 式卡片标题图标（primary 色，24dp）。 */
    @androidx.annotation.DrawableRes icon: Int? = null,
    actions: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val stacked = actions != null && LocalDensity.current.fontScale > 1.3f
    // FlClash 仪表盘卡：填充卡（无描边），标题 title-medium 配 primary 图标。
    // 两种例外：夜间纯黑（AMOLED）时卡片与背景同色，不加描边会「糊」成一整片；
    // 新年浅色是暖纸底 + 白卡，对比只有 1.1:1，靠一档暖描边才立得住。
    val palette = AppTheme
    // 浅色：白卡压 #E9EDF4 只有 1.2:1，给一档极轻描边（55% 透明）+ 1dp 抬升，层次才立得住
    val cardStroke = when {
        palette.isNewYear -> BorderStroke(1.dp, palette.strokeCard)
        palette.isNight -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        else -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    }
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = cardStroke,
        elevation = CardDefaults.cardElevation(defaultElevation = if (palette.isNight || palette.isNewYear) 0.dp else 1.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(D.cardPad),
        ) {
            if (stacked) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (icon != null) {
                        Icon(
                            painter = androidx.compose.ui.res.painterResource(icon),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(D.icon),
                        )
                        Spacer(Modifier.width(D.s8))
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Spacer(Modifier.height(D.titleGap))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(D.s8),
                    verticalArrangement = Arrangement.spacedBy(D.s8),
                ) {
                    actions?.invoke()
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (icon != null) {
                        Icon(
                            painter = androidx.compose.ui.res.painterResource(icon),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(D.icon),
                        )
                        Spacer(Modifier.width(D.s8))
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.weight(1f))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(D.s8),
                    ) {
                        actions?.invoke()
                    }
                }
            }
            Spacer(Modifier.height(D.titleGap))
            content()
        }
    }
}

/** 分组标题：prism ListHeader 样式（headline/17 w600，onSurfaceVariant 灰）。 */
@Composable
fun GroupLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

/**
 * FlClash NullStatus 式空态：圆角图标井 + 标题 + 说明，居中。
 * 连接页、实时连接页、日志页等空列表/空数据均用它，不要再写散装「暂无内容」两行字。
 */
@Composable
fun EmptyState(
    @androidx.annotation.DrawableRes iconRes: Int,
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = modifier.fillMaxSize().padding(D.screenH),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .background(scheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = androidx.compose.ui.res.painterResource(iconRes),
                    contentDescription = null,
                    tint = scheme.onSurfaceVariant,
                    modifier = Modifier.size(28.dp),
                )
            }
            Spacer(Modifier.height(D.s12))
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurface,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(D.s4))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * 页面顶栏：返回 + 标题（可带副标题）+ 操作。
 *
 * 不用 M3 TopAppBar：它高度固定 64dp，系统字号放大后标题会被上下裁掉。
 */
@Composable
fun PageHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actions: (@Composable () -> Unit)? = null,
) {
    if (AppTheme.isNewYear) {
        NewYearPageHeader(title, onBack, modifier, subtitle, actions)
        return
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            // 与主界面顶栏同高（TopBarHeight = 72dp）；之前 heightIn(56) 标题位置偏高
            .height(TopBarHeight)
            .padding(start = D.s4, end = D.s8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        actions?.invoke()
    }
}

/**
 * 「新年」档的二级页顶栏：与主页面同一个朱砂渐变 + 金线 + 祥云/宫灯，只是少一段渐变色。
 * 返回按钮与 actions 一起换成浅色 —— 否则默认 onSurface 图标压在深朱砂上几乎看不见。
 */
@Composable
private fun NewYearPageHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier,
    subtitle: String?,
    actions: (@Composable () -> Unit)?,
) {
    val palette = AppTheme
    NewYearHeaderBackdrop(
        gradient = persistentListOf(palette.headerStart, palette.headerMid),
        modifier = modifier
            .statusBarsPadding()
            .height(TopBarHeight)
            .padding(start = D.s4, end = D.s8),
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回",
                    tint = NewYearHeaderInk,
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = NewYearHeaderInk,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = NewYearHeaderSub,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (actions != null) {
                CompositionLocalProvider(LocalContentColor provides NewYearHeaderInk) {
                    actions()
                }
            }
        }
    }
}

/** 新年档卡片描边：暖纸底与白卡只有 1.1:1，需要一档暖描边把卡片立住轮廓；其它外观档不加。 */
@Composable
fun newYearCardBorder(): BorderStroke? =
    if (AppTheme.isNewYear) BorderStroke(1.dp, AppTheme.strokeCard) else null

/** 延迟徽章：M3 Surface + labelSmall。 */
@Composable
fun DelayBadge(text: String, color: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = color.copy(alpha = 0.14f),
        contentColor = color,
    ) {
        AnimatedValueText(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = D.s4, vertical = D.s4),
        )
    }
}

/** 列表分隔线：M3 HorizontalDivider，左缩进与行内文字对齐。 */
@Composable
fun RowDivider(indent: Dp = D.cardPad) {
    HorizontalDivider(
        modifier = Modifier.padding(start = indent),
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}
