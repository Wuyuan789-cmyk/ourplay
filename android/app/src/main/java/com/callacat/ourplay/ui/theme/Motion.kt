package com.callacat.ourplay.ui.theme

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow

/**
 * 全局动画令牌：全应用共用一套时长与曲线（参考 FlClash 的 commonDuration），
 * 避免各页面各拼各的动画节奏。时长遵循 Material 惯例：进入略长于退出。
 * 所有助手在「减少动效」（[LocalReduceMotion]）开启时自动降级：
 * 持续动画停止、大位移变短淡入。
 */
object Motion {
    /** 标准进入时长（ms）。 */
    const val ENTER = 300

    /** 标准退出时长（ms）。 */
    const val EXIT = 200

    /** 微交互（按压反馈、小状态切换）。 */
    const val MICRO = 150

    /** Material 标准曲线：快起慢收。 */
    val EASE: Easing = FastOutSlowInEasing

    /** 退出曲线：快起略快收。 */
    val EASE_EXIT: Easing = FastOutLinearInEasing

    /** 按压/状态 spring：无回弹、紧凑利落。 */
    /**
     * 按压回弹（prism_ui dropletSpring 的柔和版）：比原来的临界阻尼 1000 更软，
     * 松手时带一点回弹，接近 iOS 触感；ratio 0.75 保证不抖。
     */
    /** 数值滚动/计数回弹用：比页面 spring 更稳，避免数字抖动。 */
    val VALUE_SPRING = spring<Float>(dampingRatio = 0.92f, stiffness = 380f)

    val PRESS_SPRING = spring<Float>(dampingRatio = 0.75f, stiffness = 380f)

    /** 小元素弹出 spring：极轻微回弹，用于图标切换等。 */
    val POP_SPRING = spring<Float>(dampingRatio = 0.68f, stiffness = 620f)

    /** FlClash TabAnimation 参数：slide 300ms（Curves.easeOut）/ fade 220ms（Curves.easeInOut）。 */
    const val TAB_SLIDE = 300
    const val TAB_FADE = 220
    val TAB_EASE: Easing = CubicBezierEasing(0f, 0f, 0.58f, 1f)
    val TAB_FADE_EASE: Easing = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)
}

/**
 * 切页过渡（FlClash TabAnimation 的 Compose 版，AppScaffold 底栏切页用）：
 * - slide：新页从侧边滑入、旧页滑出（方向按 tab 顺序），300ms easeOut（同 PageView 翻页）；
 * - fade：交叉淡入淡出 220ms easeInOut（FlClash 默认）；
 * - 减少动效：固定短淡入淡出。
 */
fun tabTransition(
    initialOrdinal: Int,
    targetOrdinal: Int,
    slide: Boolean,
    reduce: Boolean,
): ContentTransform {
    if (reduce) return fadeIn(tween(120)) togetherWith fadeOut(tween(90))
    if (!slide) {
        val spec = tween<Float>(Motion.TAB_FADE, easing = Motion.TAB_FADE_EASE)
        return fadeIn(spec) togetherWith fadeOut(spec)
    }
    val forward = targetOrdinal > initialOrdinal
    // shared-axis（横向）：新旧页同向轻移 + 交叉淡入，比整页滑入更克制、也更连贯
    val slideSpec = tween<IntOffset>(Motion.TAB_SLIDE, easing = Motion.TAB_EASE)
    val fadeSpec = tween<Float>(Motion.TAB_FADE, easing = Motion.TAB_FADE_EASE)
    return (fadeIn(fadeSpec) + slideInHorizontally(slideSpec) { w -> if (forward) w / 6 else -w / 6 }) togetherWith
        (fadeOut(fadeSpec) + slideOutHorizontally(slideSpec) { w -> if (forward) -w / 6 else w / 6 })
}

/**
 * 按压反馈：返回 (interactionSource, modifier)。
 * interactionSource 传给 clickable，modifier 套在元素外层：
 * 按下时整体轻微缩小、松手 spring 回弹，让点击有「捏实」的手感。
 * 开启「减少动效」时只保留水波纹、不缩放。
 */
@Composable
fun rememberPressScale(targetScale: Float = 0.97f): Pair<MutableInteractionSource, Modifier> {
    val reduce = AppReduceMotion
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduce) targetScale else 1f,
        animationSpec = Motion.PRESS_SPRING,
        label = "press-scale",
    )
    val modifier = if (reduce) Modifier else Modifier.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
    return source to modifier
}

/**
 * 按压物理（升级版）：按下时轻微缩小 + 阴影收敛，松手 spring 弹回。
 * 比 [rememberPressScale] 多一个「被按实」的阴影变化，用在按钮/卡片这类有体积感的元素上。
 */
@Composable
fun rememberPressEffect(
    targetScale: Float = 0.97f,
    shape: Shape = RectangleShape,
    pressedShadow: Dp = 2.dp,
): Pair<MutableInteractionSource, Modifier> {
    val reduce = AppReduceMotion
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduce) targetScale else 1f,
        animationSpec = Motion.PRESS_SPRING,
        label = "press-scale2",
    )
    val shadow by animateDpAsState(
        targetValue = if (pressed && !reduce) pressedShadow else 0.dp,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 900f),
        label = "press-shadow",
    )
    val modifier = if (reduce) Modifier else Modifier.graphicsLayer {
        scaleX = scale
        scaleY = scale
        this.shape = shape
        shadowElevation = shadow.toPx()
        clip = false
    }
    return source to modifier
}

/**
 * 数值滚动：把新旧值按 spring 补间，格式化函数每帧取当前值——
 * 流量/延迟这类读数看起来是「滚上去」的，而不是整数跳变。
 */
@Composable
fun AnimatedSpeedText(
    bytesPerSec: Long,
    format: (Long) -> String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
) {
    val target = bytesPerSec.coerceAtLeast(0L).toFloat()
    val animated by animateFloatAsState(
        targetValue = target,
        animationSpec = Motion.VALUE_SPRING,
        label = "speed-roll",
    )
    Text(
        text = format(animated.toLong()),
        modifier = modifier,
        style = style,
        color = color,
        fontWeight = fontWeight,
        maxLines = 1,
    )
}

/**
 * 小范围内容切换过渡（状态值、计数、开关文案）：短淡入淡出，不产生位移。
 * 比页面切换更快，避免同一屏内多处数值变化时视觉过重。
 */
@Composable
fun swapTransition(): ContentTransform {
    val reduce = AppReduceMotion
    return if (reduce) {
        fadeIn(tween(90)) togetherWith fadeOut(tween(60))
    } else {
        fadeIn(tween(Motion.MICRO, easing = Motion.EASE)) togetherWith
            fadeOut(tween(90, easing = Motion.EASE_EXIT))
    }
}

/**
 * 数值/状态文本切换：内容变化时淡入淡出（「数据增加/消失」的统一表现）。
 * 用法与 Text 一致；布局尺寸取新旧文本的较大者，避免切换瞬间跳动。
 * 数字固定为等宽字形（tnum）：延迟/时长/IP 等值频繁变化，比例数字会宽度抖动。
 */
@Composable
fun AnimatedValueText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    fontWeight: FontWeight? = null,
    transition: ContentTransform? = null,
) {
    val effective = transition ?: swapTransition()
    AnimatedContent(
        targetState = text,
        transitionSpec = { effective },
        contentAlignment = Alignment.CenterStart,
        label = "value-text",
        modifier = modifier,
    ) { value ->
        Text(
            text = value,
            style = style.copy(fontFeatureSettings = "tnum"),
            color = color,
            maxLines = maxLines,
            overflow = overflow,
            fontWeight = fontWeight,
        )
    }
}
