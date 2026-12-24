package com.callacat.ourplay.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.callacat.ourplay.ui.theme.AnimatedValueText
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 全应用统一间距令牌（Material 3 基线：16dp 页边距 / 12dp 区块间距）。
 * 间距不是 M3 的 colorScheme/typography/shapes 角色，保留为项目命名令牌供各屏幕引用。
 */
object D {
    /** 间距刻度：4 / 8 / 12 / 16 / 24 / 32dp，页面里只用这几档。 */
    val s4: Dp = 4.dp
    val s8: Dp = 8.dp
    val s12: Dp = 12.dp
    val s16: Dp = 16.dp
    val s24: Dp = 24.dp
    val s32: Dp = 32.dp

    /** 页面左右内边距。 */
    val screenH: Dp = s16

    /** 卡片之间、区块之间的间距。 */
    val gap: Dp = s12

    /** 卡片内边距。 */
    val cardPad: Dp = s16

    /** 卡片标题到内容的间距。 */
    val titleGap: Dp = s8

    /** 列表项前置图标尺寸（M3 24dp）。 */
    val icon: Dp = 24.dp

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
