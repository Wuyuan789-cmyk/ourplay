package com.callacat.ourplay.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import com.callacat.ourplay.ui.theme.AppReduceMotion
import com.callacat.ourplay.ui.theme.AppTheme

/** 宫灯摆动角（度）；减少动效时恒为 0，灯保持静止。 */
@Composable
fun rememberLanternSway(reduceMotion: Boolean): Float {
    if (reduceMotion) return 0f
    val transition = rememberInfiniteTransition(label = "lantern-sway")
    val angle by transition.animateFloat(
        initialValue = -2.2f,
        targetValue = 2.2f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "sway",
    )
    return angle
}

/** 祥云：两段中式云头曲线，只用描边，低透明度压在渐变顶上。 */
fun DrawScope.drawAuspiciousClouds(color: Color) {
    val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
    val left = Path().apply {
        moveTo(-12f, size.height * 0.84f)
        cubicTo(
            size.width * 0.08f, size.height * 0.52f,
            size.width * 0.16f, size.height * 0.96f,
            size.width * 0.28f, size.height * 0.74f,
        )
        cubicTo(
            size.width * 0.34f, size.height * 0.62f,
            size.width * 0.40f, size.height * 0.92f,
            size.width * 0.48f, size.height * 0.84f,
        )
    }
    drawPath(left, color = color, style = stroke)

    val right = Path().apply {
        moveTo(size.width * 0.52f, size.height * 0.92f)
        cubicTo(
            size.width * 0.62f, size.height * 0.58f,
            size.width * 0.72f, size.height * 0.98f,
            size.width * 0.84f, size.height * 0.68f,
        )
        cubicTo(
            size.width * 0.90f, size.height * 0.54f,
            size.width * 0.96f, size.height * 0.78f,
            size.width + 12f, size.height * 0.66f,
        )
    }
    drawPath(right, color = color.copy(alpha = color.alpha * 0.85f), style = stroke)
}

/** 金色四芒星点：只用三颗，避免变成"满天星"。 */
fun DrawScope.drawGoldSparkles(color: Color) {
    fun star(cx: Float, cy: Float, r: Float) {
        val path = Path().apply {
            moveTo(cx, cy - r)
            quadraticBezierTo(cx, cy, cx + r, cy)
            quadraticBezierTo(cx, cy, cx, cy + r)
            quadraticBezierTo(cx, cy, cx - r, cy)
            quadraticBezierTo(cx, cy, cx, cy - r)
            close()
        }
        drawPath(path, color = color)
    }
    star(size.width * 0.58f, size.height * 0.26f, 4.0.dp.toPx())
    star(size.width * 0.81f, size.height * 0.72f, 2.4.dp.toPx())
    star(size.width * 0.36f, size.height * 0.62f, 3.0.dp.toPx())
}

/**
 * 一盏宫灯：提绳 + 上下金盖 + 朱红椭圆灯身 + 流苏，整体按 [swayDegrees] 绕挂点摆动。
 */
fun DrawScope.drawPalaceLantern(
    anchor: Offset,
    cordLength: Float,
    bodyWidth: Float,
    bodyHeight: Float,
    swayDegrees: Float,
    gold: Color,
    isDark: Boolean,
) {
    rotate(degrees = swayDegrees, pivot = anchor) {
        drawLine(
            color = gold.copy(alpha = 0.85f),
            start = anchor,
            end = Offset(anchor.x, anchor.y + cordLength),
            strokeWidth = 1.2.dp.toPx(),
        )

        val capWidth = bodyWidth * 0.52f
        val capHeight = 2.6.dp.toPx()
        val topY = anchor.y + cordLength
        drawRoundRect(
            color = gold,
            topLeft = Offset(anchor.x - capWidth / 2f, topY),
            size = Size(capWidth, capHeight),
            cornerRadius = CornerRadius(capHeight / 2f, capHeight / 2f),
        )

        val bodyTop = topY + capHeight * 0.75f
        val bodyBrush = Brush.radialGradient(
            colors = if (isDark) {
                listOf(Color(0xFFFFAE52), Color(0xFFD93B2B), Color(0xFF8C1D18))
            } else {
                listOf(Color(0xFFFFC168), Color(0xFFE04531), Color(0xFFA62019))
            },
            center = Offset(anchor.x, bodyTop + bodyHeight * 0.45f),
            radius = bodyWidth * 0.78f,
        )
        drawOval(
            brush = bodyBrush,
            topLeft = Offset(anchor.x - bodyWidth / 2f, bodyTop),
            size = Size(bodyWidth, bodyHeight),
        )
        drawOval(
            color = gold.copy(alpha = 0.8f),
            topLeft = Offset(anchor.x - bodyWidth / 2f, bodyTop),
            size = Size(bodyWidth, bodyHeight),
            style = Stroke(width = 0.9.dp.toPx()),
        )

        val bottomCapY = bodyTop + bodyHeight - capHeight * 0.4f
        drawRoundRect(
            color = gold,
            topLeft = Offset(anchor.x - capWidth / 2f, bottomCapY),
            size = Size(capWidth, capHeight),
            cornerRadius = CornerRadius(capHeight / 2f, capHeight / 2f),
        )

        val tasselTop = bottomCapY + capHeight
        val tasselLength = bodyHeight * 0.34f
        drawLine(
            color = gold,
            start = Offset(anchor.x, tasselTop),
            end = Offset(anchor.x, tasselTop + tasselLength),
            strokeWidth = 1.4.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
}

/** 压在朱砂渐变上的字色（标题/图标）：对 headerStart 6.0:1。 */
val NewYearHeaderInk = Color(0xFFFFF8EE)

/** 顶栏副标题色：暖金，压在渐变左段 ≥ 5:1。 */
val NewYearHeaderSub = Color(0xFFFFE5A3)

/**
 * 节日顶栏背景（主页面与二级页共用）：朱砂渐变 + 祥云/宫灯 + 底部金线。
 *
 * [modifier] 传 statusBarsPadding/height 这类布局约束：背景铺满整个容器（含状态栏区域），
 * 装饰与内容画在约束之后的内容区，灯笼不会被状态栏图标压住。
 */
@Composable
fun NewYearHeaderBackdrop(
    gradient: List<Color>,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val palette = AppTheme
    val sway = rememberLanternSway(AppReduceMotion)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(Brush.horizontalGradient(gradient))
            .then(modifier),
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawAuspiciousClouds(palette.goldTrim.copy(alpha = if (palette.isNight) 0.16f else 0.20f))
            drawGoldSparkles(palette.goldTrim.copy(alpha = if (palette.isNight) 0.50f else 0.65f))
            // 宫灯位置随宽度自适应：窄屏（<360dp）不画，免得和标题/状态药丸挤在一起；
            // 宽屏也不越过右侧 200dp 保留区（状态药丸、二级页的 actions 都在那儿）。
            if (size.width >= 360.dp.toPx()) {
                val maxX = size.width - 200.dp.toPx()
                val scale = (size.width / 400.dp.toPx()).coerceIn(0.85f, 1.25f)
                drawPalaceLantern(
                    anchor = Offset((size.width * 0.41f).coerceAtMost(maxX - 20.dp.toPx()), 0f),
                    cordLength = size.height * 0.14f,
                    bodyWidth = 18.dp.toPx() * scale,
                    bodyHeight = 22.dp.toPx() * scale,
                    swayDegrees = sway,
                    gold = palette.goldTrim,
                    isDark = palette.isNight,
                )
                drawPalaceLantern(
                    anchor = Offset((size.width * 0.49f).coerceAtMost(maxX), 0f),
                    cordLength = size.height * 0.26f,
                    bodyWidth = 13.dp.toPx() * scale,
                    bodyHeight = 16.dp.toPx() * scale,
                    swayDegrees = -sway * 0.8f,
                    gold = palette.goldTrim,
                    isDark = palette.isNight,
                )
            }
            drawLine(
                color = palette.goldTrim.copy(alpha = 0.55f),
                start = Offset(0f, size.height - 1f),
                end = Offset(size.width, size.height - 1f),
                strokeWidth = 1.5.dp.toPx(),
            )
        }
        content()
    }
}
