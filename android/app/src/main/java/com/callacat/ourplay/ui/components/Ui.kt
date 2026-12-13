package com.callacat.ourplay.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.callacat.ourplay.ui.theme.AppTheme
import com.callacat.ourplay.ui.components.AppBackground
import com.callacat.ourplay.ui.components.AppCard
import com.callacat.ourplay.ui.components.SectionCard
import com.callacat.ourplay.ui.components.GroupLabel
import com.callacat.ourplay.ui.components.DelayBadge
import com.callacat.ourplay.ui.components.IconAction
import com.callacat.ourplay.ui.components.RowDivider
import com.callacat.ourplay.ui.components.D

/**
 * 全应用统一的密排尺度（参考 FlClash：内容紧凑、留白克制）。
 *
 * 之前每个页面各写一套间距，导致同一屏里出现 6/8/10/12/14/18/24dp 混用、
 * 卡片内边距不一致、行高不统一。这里集中定义，所有页面引用。
 */
object D {
    /** 页面左右内边距。 */
    val screenH: Dp = 12.dp

    /** 卡片之间、区块之间的间距。 */
    val gap: Dp = 10.dp

    /** 卡片内边距。 */
    val cardPad: Dp = 12.dp

    /** 卡片标题到内容的间距。 */
    val titleGap: Dp = 8.dp

    /** 分组标题上方的留白。 */
    val groupTop: Dp = 14.dp

    /** 设置/列表行高。 */
    val rowH: Dp = 48.dp

    /** 小图标底片尺寸。 */
    val iconBox: Dp = 24.dp

    /** 小图标尺寸。 */
    val icon: Dp = 14.dp

    /** 卡片圆角（大卡 / 小格）。 */
    val cardRadius: Dp = 14.dp
    val chipRadius: Dp = 12.dp
}

/** 应用背景：纯色（装饰已移除）。 */
@Composable
fun AppBackground(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier = modifier.background(AppTheme.bgRoot), content = { content() })
}

/**
 * 通用卡片容器：填充色 + 单线描边，选中时换品牌色描边。
 * 不含任何装饰（角花/内框/纹理）。
 */
@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    chip: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val palette = AppTheme
    val shape = RoundedCornerShape(if (chip) D.chipRadius else D.cardRadius)
    Box(
        modifier = modifier
            .background(if (selected) palette.bgCardSelected else palette.bgCard, shape)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) {
                    palette.brandStart.copy(alpha = 0.75f)
                } else {
                    palette.strokeCard
                },
                shape = shape,
            ),
        content = content,
    )
}

/**
 * 分区卡片：标题 + 右侧操作 + 内容。全应用同一套内边距与间距。
 */
@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    actions: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = AppTheme
    AppCard(modifier = modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(D.cardPad),
        ) {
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

/** 分组标题（设置页等用）：11sp 粗体 + 品牌色，不再有装饰线。 */
@Composable
fun GroupLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = AppTheme.brandStart,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.0.sp,
        modifier = modifier,
    )
}

/** 延迟徽章：小色块 + 同色粗体字（FlClash 风格的延迟标识）。 */
@Composable
fun DelayBadge(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = color,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.13f))
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/** 小图标动作（替代原花瓣圆钮）：图标 14dp，触控区 28dp。 */
@Composable
fun IconAction(
    onClick: () -> Unit,
    contentDescription: String,
    @androidx.annotation.DrawableRes iconRes: Int,
    modifier: Modifier = Modifier,
    tint: Color? = null,
) {
    val palette = AppTheme
    Box(
        modifier = modifier
            .size(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = tint ?: palette.brandStart,
            modifier = Modifier.size(D.icon),
        )
    }
}

/** 列表分隔线：左缩进与行内文字对齐。 */
@Composable
fun RowDivider(indent: Dp = 46.dp) {
    Box(
        Modifier
            .padding(start = indent, end = D.screenH)
            .fillMaxWidth()
            .height(1.dp)
            .background(AppTheme.strokeCard.copy(alpha = 0.6f)),
    )
}

/** 剩余空间的弹性留白（用于把内容块居中/推到底部）。 */
@Composable
fun androidx.compose.foundation.layout.ColumnScope.FlexibleSpace() {
    Spacer(Modifier.fillMaxWidth().weight(1f))
}

/** 统一的行容器：固定行高 + 左右内边距。 */
@Composable
fun AppRow(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(D.rowH)
            .let { if (onClick != null) it.clickable { onClick() } else it }
            .padding(start = D.cardPad, end = D.cardPad),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
        content = content,
    )
}

/** 全屏容器（原 MuchaBackground 的替代）。 */
@Composable
fun AppScreen(content: @Composable BoxScope.() -> Unit) {
    AppBackground(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize(), content = content)
    }
}
