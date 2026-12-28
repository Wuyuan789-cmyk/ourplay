package com.callacat.ourplay.ui.theme

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.ui.graphics.graphicsLayer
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
    val PRESS_SPRING = spring<Float>(dampingRatio = 0.75f, stiffness = 380f)

    /** 小元素弹出 spring：极轻微回弹，用于图标切换等。 */
    val POP_SPRING = spring<Float>(dampingRatio = 0.68f, stiffness = 620f)
}

/**
 * 页面切换过渡：fade-through（Material 对底栏切页的推荐模式）——
 * 新页淡入、旧页淡出，两层叠加。开启「减少动效」时缩短为短暂淡入淡出。
 */
@Composable
fun pageTransition(): ContentTransform {
    val reduce = AppReduceMotion
    return if (reduce) {
        fadeIn(tween(120)) togetherWith fadeOut(tween(90))
    } else {
        fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) togetherWith
            fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT))
    }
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
