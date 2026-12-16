package com.callacat.ourplay.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import com.callacat.ourplay.ui.theme.AppReduceMotion
import com.callacat.ourplay.ui.theme.AppTheme
import com.callacat.ourplay.ui.theme.Motion
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 连接完成态顶部的装饰性「深空」横幅。
 *
 * 视觉主体是一片静谧的深空星场：靛蓝→紫罗兰渐变底 + 三团缓慢明灭的星云
 * （紫 / 品红 / 青蓝），其上覆盖三色温发光星场——白 / 蓝 / 暖三种星色（约 70/18/12），
 * 每颗星画「外层光晕 + 实心核」两层，远星闪烁更明显、近星更稳定；另有两颗带渐变
 * 长尾的流星周期性划过。
 *
 * 整个场景由一条 [SpaceLoopMs] 的主时钟驱动，所有周期性运动（闪烁、星云明灭、流星）
 * 的周期均取整数或绑定主循环窗口，保证循环衔接处完全无缝。开启「减少动效」时主时钟
 * 放慢 5 倍、各运动幅度压到 40%，仅保留轻微动态（此装饰横幅为减少动效约定的例外，
 * 经用户确认）。
 */
@Composable
fun SpaceBanner(
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    val reduce = AppReduceMotion
    AnimatedVisibility(
        visible = visible,
        // 延后 120ms 再展开：连接成功时卡片内容先切换，横幅随后铺开，避免整页同时跳动
        enter = if (reduce) {
            fadeIn(tween(Motion.MICRO, easing = Motion.EASE))
        } else {
            fadeIn(tween(Motion.ENTER, easing = Motion.EASE, delayMillis = 120)) +
                expandVertically(
                    animationSpec = tween(Motion.ENTER, easing = Motion.EASE, delayMillis = 120),
                    expandFrom = androidx.compose.ui.Alignment.Top,
                )
        },
        exit = if (reduce) {
            fadeOut(tween(Motion.MICRO, easing = Motion.EASE_EXIT))
        } else {
            fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) +
                shrinkVertically(
                    animationSpec = tween(Motion.EXIT, easing = Motion.EASE_EXIT),
                    shrinkTowards = androidx.compose.ui.Alignment.Top,
                )
        },
        modifier = modifier,
    ) {
        // 间距写在 AnimatedVisibility 内容里：shrinkVertically 收起时间距会一起被裁掉，
        // 避免在 spacedBy 容器里留下一个空槽。
        SpaceBannerScene(Modifier.padding(bottom = D.gap))
    }
}

@Composable
private fun SpaceBannerScene(modifier: Modifier = Modifier) {
    val palette = AppTheme
    val reduce = AppReduceMotion
    val stars = remember { buildStars() }
    val meteors = remember { buildMeteors() }

    // 无条件创建主时钟，使用处按 reduce 放慢并压幅度（与 RecommendLoading 的写法一致）。
    val drift = rememberInfiniteTransition(label = "space-drift").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(if (reduce) SpaceLoopSlowMs else SpaceLoopMs, easing = LinearEasing),
            RepeatMode.Restart,
        ),
        label = "space-drift-t",
    )
    val t = drift.value
    val amp = if (reduce) SpaceReduceAmp else 1f

    val shape = RoundedCornerShape(D.cardRadius)
    Box(
        modifier
            .fillMaxWidth()
            .height(SpaceBannerHeight)
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF0B102E), Color(0xFF1B1450), Color(0xFF080C26)),
                ),
            )
            .border(1.dp, palette.strokeCard, shape),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawScene(t, stars, meteors, amp)
        }
    }
}

private const val SpaceBannerHeightDp = 84
private val SpaceBannerHeight = SpaceBannerHeightDp.dp
private const val SpaceLoopMs = 24_000
private const val SpaceLoopSlowMs = 120_000
private const val SpaceReduceAmp = 0.4f
private const val TAU = 6.2831853f

// 三种星色温度（参考真实星空：多数白，少量蓝，少量暖）。
private val StarWhite = Color.White
private val StarBlue = Color(0xFFCAD8FF)
private val StarWarm = Color(0xFFFFE6C2)

/** 背景星点：坐标为相对宽高比例，便于随横幅尺寸自适应。 */
private class Star(
    val x: Float,
    val y: Float,
    val sizeDp: Float,
    val tint: Color,
    val baseAlpha: Float,
    val twinkleDepth: Float,
    val cycles: Int,
    val phase: Float,
)

/** 流星：在主循环的 [startPhase, startPhase + durationFrac] 窗口内从 (x0,y0) 划到 (x1,y1)。 */
private class Meteor(
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
    val startPhase: Float,
    val durationFrac: Float,
    val lengthDp: Float,
    val thicknessDp: Float,
)

/** 固定种子生成三层星场（远/中/近），保证每次组合一致且无缝循环。 */
private fun buildStars(): List<Star> {
    val rnd = kotlin.random.Random(0x5EED)
    val stars = mutableListOf<Star>()

    fun tint(): Color {
        val r = rnd.nextFloat()
        return if (r < 0.70f) StarWhite else if (r < 0.88f) StarBlue else StarWarm
    }

    // 远层：多而细小暗淡，闪烁更明显
    repeat(22) {
        stars += Star(
            x = 0.02f + rnd.nextFloat() * 0.96f,
            y = 0.05f + rnd.nextFloat() * 0.90f,
            sizeDp = 0.4f + rnd.nextFloat() * 0.3f,
            tint = tint(),
            baseAlpha = 0.30f + rnd.nextFloat() * 0.25f,
            twinkleDepth = 0.35f + rnd.nextFloat() * 0.15f,
            cycles = 4 + rnd.nextInt(5),
            phase = rnd.nextFloat() * TAU,
        )
    }
    // 中层
    repeat(15) {
        stars += Star(
            x = 0.02f + rnd.nextFloat() * 0.96f,
            y = 0.05f + rnd.nextFloat() * 0.90f,
            sizeDp = 0.7f + rnd.nextFloat() * 0.4f,
            tint = tint(),
            baseAlpha = 0.50f + rnd.nextFloat() * 0.25f,
            twinkleDepth = 0.22f + rnd.nextFloat() * 0.13f,
            cycles = 3 + rnd.nextInt(4),
            phase = rnd.nextFloat() * TAU,
        )
    }
    // 近层：少而大亮，稳定少闪
    repeat(7) {
        stars += Star(
            x = 0.03f + rnd.nextFloat() * 0.94f,
            y = 0.08f + rnd.nextFloat() * 0.84f,
            sizeDp = 1.1f + rnd.nextFloat() * 0.5f,
            tint = tint(),
            baseAlpha = 0.75f + rnd.nextFloat() * 0.20f,
            twinkleDepth = 0.10f + rnd.nextFloat() * 0.08f,
            cycles = 2 + rnd.nextInt(3),
            phase = rnd.nextFloat() * TAU,
        )
    }
    return stars
}

/** 两颗流星，错开主循环窗口与方向；窗口均不跨越循环边界，保证无缝。 */
private fun buildMeteors(): List<Meteor> = listOf(
    Meteor(0.95f, 0.06f, 0.12f, 0.82f, startPhase = 0.14f, durationFrac = 0.12f, lengthDp = 48f, thicknessDp = 1.4f),
    Meteor(0.04f, 0.12f, 0.88f, 0.70f, startPhase = 0.58f, durationFrac = 0.10f, lengthDp = 38f, thicknessDp = 1.1f),
)

private fun DrawScope.drawScene(
    t: Float,
    stars: List<Star>,
    meteors: List<Meteor>,
    amp: Float,
) {
    // 星云：三团缓慢明灭（2 个整数周期，无缝）
    val b1 = 0.8f + 0.2f * amp * sin(TAU * 2f * t)
    val b2 = 0.8f + 0.2f * amp * sin(TAU * 2f * t + 2.1f)
    val b3 = 0.8f + 0.2f * amp * sin(TAU * 2f * t + 4.2f)
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(Color(0xFF8E6FE8).copy(alpha = 0.15f * b1), Color.Transparent),
            center = Offset(size.width * 0.82f, size.height * 0.10f),
            radius = size.width * 0.5f,
        ),
    )
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(Color(0xFFC2559A).copy(alpha = 0.12f * b2), Color.Transparent),
            center = Offset(size.width * 0.16f, size.height * 0.92f),
            radius = size.width * 0.45f,
        ),
    )
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(Color(0xFF3FA8A8).copy(alpha = 0.08f * b3), Color.Transparent),
            center = Offset(size.width * 0.55f, size.height * 0.5f),
            radius = size.width * 0.4f,
        ),
    )

    // 星场：光晕 + 实心核两层，就地闪烁（整数周期），amp 压幅度
    for (s in stars) {
        val tw = 1f - s.twinkleDepth * amp * (0.5f + 0.5f * sin(TAU * (s.cycles * t) + s.phase))
        val alpha = (s.baseAlpha * tw).coerceIn(0f, 1f)
        val center = Offset(s.x * size.width, s.y * size.height)
        val coreR = s.sizeDp.dp.toPx()
        drawCircle(
            color = s.tint.copy(alpha = alpha * 0.22f),
            radius = coreR * 1.8f,
            center = center,
        )
        drawCircle(
            color = s.tint.copy(alpha = alpha),
            radius = coreR,
            center = center,
        )
    }

    // 流星
    for (m in meteors) {
        drawMeteor(m, t)
    }
}

private fun DrawScope.drawMeteor(m: Meteor, t: Float) {
    val start = m.startPhase
    val end = m.startPhase + m.durationFrac
    if (t < start || t > end) return

    val p = (t - start) / m.durationFrac
    // 快速淡入淡出，避免突兀出现/消失
    val env = (minOf(p, 1f - p) / 0.15f).coerceIn(0f, 1f)

    val hx = (m.x0 + (m.x1 - m.x0) * p) * size.width
    val hy = (m.y0 + (m.y1 - m.y0) * p) * size.height
    val dx = m.x1 - m.x0
    val dy = m.y1 - m.y0
    val len = sqrt(dx * dx + dy * dy)
    val ux = dx / len
    val uy = dy / len
    val tailLen = m.lengthDp.dp.toPx()
    val head = Offset(hx, hy)
    val tail = Offset(hx - ux * tailLen, hy - uy * tailLen)
    val thickness = m.thicknessDp.dp.toPx()

    // 外层光晕（粗、柔）
    drawLine(
        brush = Brush.linearGradient(
            0.0f to Color.White.copy(alpha = 0.30f * env),
            0.6f to Color.White.copy(alpha = 0.15f * env),
            1.0f to Color.Transparent,
            start = head,
            end = tail,
        ),
        start = head,
        end = tail,
        strokeWidth = thickness * 4f,
        cap = StrokeCap.Round,
    )
    // 核心轨迹（细、亮）
    drawLine(
        brush = Brush.linearGradient(
            0.0f to Color.White.copy(alpha = 0.95f * env),
            0.5f to Color.White.copy(alpha = 0.6f * env),
            1.0f to Color.Transparent,
            start = head,
            end = tail,
        ),
        start = head,
        end = tail,
        strokeWidth = thickness,
        cap = StrokeCap.Round,
    )
}