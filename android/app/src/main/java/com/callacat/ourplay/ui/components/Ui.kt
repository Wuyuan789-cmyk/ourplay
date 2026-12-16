package com.callacat.ourplay.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.callacat.ourplay.ui.theme.AnimatedValueText
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 全应用统一间距令牌（Material 3 基线：16dp 页边距 / 12dp 区块间距 / 56dp 双行列表项）。
 * 间距不是 M3 的 colorScheme/typography/shapes 角色，保留为项目命名令牌供各屏幕引用。
 */
object D {
    /** 页面左右内边距。 */
    val screenH: Dp = 16.dp

    /** 卡片之间、区块之间的间距。 */
    val gap: Dp = 12.dp

    /** 卡片内边距。 */
    val cardPad: Dp = 16.dp

    /** 卡片标题到内容的间距。 */
    val titleGap: Dp = 8.dp

    /** 分组标题上方的留白。 */
    val groupTop: Dp = 16.dp

    /** 双行列表项最小高度（M3 ListItem 基线）。 */
    val rowH: Dp = 56.dp

    /** 小图标底片尺寸。 */
    val iconBox: Dp = 24.dp

    /** 列表项前置图标尺寸（M3 24dp）。 */
    val icon: Dp = 24.dp

    /** 卡片圆角（保留给 SpaceBanner 等非 M3 表面使用）。 */
    val cardRadius: Dp = 12.dp
    val chipRadius: Dp = 8.dp
}

/** 应用背景：colorScheme.background。 */
@Composable
fun AppBackground(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier = modifier.background(MaterialTheme.colorScheme.background)) { content() }
}

/**
 * 通用卡片容器：M3 Card（tonal container，无阴影），选中态用 secondaryContainer。
 * 触控/选中反馈由调用方的 clickable/selectable 提供（Material indication）。
 */
@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    chip: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Card(
        modifier = modifier,
        shape = if (chip) MaterialTheme.shapes.small else MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) scheme.secondaryContainer else scheme.surfaceContainerLow,
            contentColor = if (selected) scheme.onSecondaryContainer else scheme.onSurface,
        ),
    ) {
        Box(content = content)
    }
}

/** 分区卡片：标题（titleSmall）+ 右侧操作 + 内容。 */
@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    actions: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(D.cardPad),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                actions?.invoke()
            }
            Spacer(Modifier.height(D.titleGap))
            content()
        }
    }
}

/** 分组标题：labelLarge + primary。 */
@Composable
fun GroupLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier,
    )
}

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
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** 图标按钮：M3 IconButton（48dp 触控目标 + 原生 indication）。 */
@Composable
fun IconAction(
    onClick: () -> Unit,
    contentDescription: String,
    @androidx.annotation.DrawableRes iconRes: Int,
    modifier: Modifier = Modifier,
    tint: Color? = null,
) {
    IconButton(onClick = onClick, modifier = modifier) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = tint ?: MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(D.icon),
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

/** 剩余空间的弹性留白（用于把内容块居中/推到底部）。 */
@Composable
fun ColumnScope.FlexibleSpace() {
    Spacer(Modifier.fillMaxWidth().weight(1f))
}

/** 统一的行容器：最小 48dp 触控高度 + 左右内边距。 */
@Composable
fun AppRow(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .let { if (onClick != null) it.clickable { onClick() } else it }
            .padding(horizontal = D.cardPad),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** 全屏容器。 */
@Composable
fun AppScreen(content: @Composable BoxScope.() -> Unit) {
    AppBackground(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize(), content = content)
    }
}
