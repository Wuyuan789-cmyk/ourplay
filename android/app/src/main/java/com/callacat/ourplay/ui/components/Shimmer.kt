package com.callacat.ourplay.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import com.callacat.ourplay.ui.theme.AppReduceMotion

/**
 * 骨架屏块（prism skeleton 的 Compose 版）：底色上高光扫过的循环动画，
 * 用于加载占位（应用列表等）；「减少动效」时退化为静态色块。
 */
@Composable
fun ShimmerBlock(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.small,
) {
    val scheme = MaterialTheme.colorScheme
    val base = scheme.surfaceContainerHigh
    val highlight = lerp(base, scheme.onSurface, 0.08f)
    val clipped = modifier.clip(shape)
    if (AppReduceMotion) {
        androidx.compose.foundation.layout.Box(clipped.background(base))
        return
    }
    val transition = rememberInfiniteTransition(label = "shimmer")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmer-sweep",
    )
    androidx.compose.foundation.layout.Box(
        clipped.drawBehind {
            val w = size.width.coerceAtLeast(1f)
            val start = -w + progress * 2f * w
            val brush = Brush.linearGradient(
                colors = listOf(base, highlight, base),
                start = Offset(start, 0f),
                end = Offset(start + w, 0f),
            )
            drawRect(brush)
        },
    )
}
