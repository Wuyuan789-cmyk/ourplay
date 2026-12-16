package com.callacat.ourplay.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * 应用色板（Compose 版）：值与 res/values{,-night}/colors.xml 一一对应，
 * 改色时两边一起改（XML 还在给 NodesActivity 等 View 页面用）。
 */
@Immutable
data class MuchaPalette(
    val bgRoot: Color,
    val bgCard: Color,
    val bgCardSelected: Color,
    val strokeCard: Color,
    val gold: Color,
    val goldSoft: Color,
    val goldDeep: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val brandStart: Color,
    val brandEnd: Color,
    val stateIdle: Color,
    val stateConnecting: Color,
    val stateConnected: Color,
    val stateError: Color,
    val btnGradStart: Color,
    val btnGradEnd: Color,
    val btnConnectedBg: Color,
    val btnConnectedStart: Color,
    val btnConnectedEnd: Color,
    val dotInactive: Color,
)

/**
 * FlClash 配色（搬运自 chen08209/FlClash `lib/common/constant.dart`）。
 *
 * 默认主色 0xFF007AFF（iOS 蓝），官方调色板：
 *   007AFF 蓝 / CB30E0 紫 / FF2D55 洋红 / FF383C 红 / FF8D28 橙 / FFCC00 黄 /
 *   34C759 绿 / 8E8E93 灰
 * 其中延迟语义色直接沿用该调色板：success=34C759、warning=FF8D28、error=FF383C。
 * 表面色按 Material 3 从该 seed 生成的蓝调中性色。
 */
val FlClashDay = MuchaPalette(
    // 对比度按 WCAG AA 校准：正文/语义色在页面底(#E9EDF4)上均 ≥4.5:1。
    bgRoot = Color(0xFFE9EDF4),          // 页面底：比卡片明显暗一档，拉开层次
    bgCard = Color(0xFFFFFFFF),
    bgCardSelected = Color(0xFFD6E3FF),  // primaryContainer
    strokeCard = Color(0xFFB4B8C2),      // outlineVariant：分隔线/描边可见
    gold = Color(0xFF0061A4),            // 强调色（文本/图标用深蓝，6.5:1）
    goldSoft = Color(0xFF9FCAFF),
    goldDeep = Color(0xFF0061A4),
    textPrimary = Color(0xFF14161A),     // onSurface
    textSecondary = Color(0xFF3A3E46),   // onSurfaceVariant（10:1）
    textTertiary = Color(0xFF5F636B),    // 6:1
    brandStart = Color(0xFF007AFF),      // 品牌蓝只用于渐变大色块（图形 3:1 达标）
    brandEnd = Color(0xFFCB30E0),        // 调色板紫（渐变色终点）
    stateIdle = Color(0xFF6B6E76),       // 5.1:1
    stateConnecting = Color(0xFFB45309), // warning 5.0:1
    stateConnected = Color(0xFF0F7A36),  // success 5.4:1（页面底 4.8）
    stateError = Color(0xFFC62828),      // error 5.6:1
    btnGradStart = Color(0xFF007AFF),
    btnGradEnd = Color(0xFF4FA9FF),
    btnConnectedBg = Color(0xFFE4F5E9),
    btnConnectedStart = Color(0xFF0F7A36),
    btnConnectedEnd = Color(0xFF2E9E55),
    dotInactive = Color(0xFFB4B8C2),
)

val FlClashNight = MuchaPalette(
    // 纯黑背景保留（AMOLED），卡片抬到 #202226（对纯黑 1.35:1）并加亮描边，
    // 避免卡片「糊」在背景里；语义色沿用 iOS 暗色（对卡片均 ≥5:1）。
    bgRoot = Color(0xFF000000),
    bgCard = Color(0xFF202226),
    bgCardSelected = Color(0xFF00497D),  // primaryContainer(dark)
    strokeCard = Color(0xFF5A5D67),
    gold = Color(0xFF9FCAFF),
    goldSoft = Color(0xFF00497D),
    goldDeep = Color(0xFFD6E3FF),
    textPrimary = Color(0xFFE6E6EA),
    textSecondary = Color(0xFFC9CBD3),
    textTertiary = Color(0xFF9EA0A8),    // 5.7:1
    brandStart = Color(0xFF9FCAFF),
    brandEnd = Color(0xFFE8B0FF),
    stateIdle = Color(0xFF9EA0A8),       // 5.7:1（原 #8E8E93 只有 3.9:1）
    stateConnecting = Color(0xFFFF9F0A), // iOS 暗色橙
    stateConnected = Color(0xFF30D158),  // iOS 暗色绿
    stateError = Color(0xFFFF453A),      // iOS 暗色红
    btnGradStart = Color(0xFF0A84FF),
    btnGradEnd = Color(0xFF5E5CE6),
    btnConnectedBg = Color(0xFF1A2E20),
    btnConnectedStart = Color(0xFF1E8E3E),
    btnConnectedEnd = Color(0xFF34C759),
    dotInactive = Color(0xFF5A5D67),
)

// 两个界面风格共用 FlClash 配色（装饰已全部移除，风格仅剩命名差异）。
val MuchaDay = FlClashDay
val MuchaNight = FlClashNight
val MaterialDay = FlClashDay
val MaterialNight = FlClashNight

/** 从 SharedPreferences 读界面风格（各 Activity 启动时用它初始化主题）。 */
fun loadUiStyle(ctx: android.content.Context): UiStyle {
    val prefs = ctx.getSharedPreferences("ourplay", android.content.Context.MODE_PRIVATE)
    return UiStyle.of(prefs.getString(UI_STYLE_KEY, null))
}

/** 界面风格在 prefs 里的键（MainActivity 写入，其它 Activity 读取）。 */
const val UI_STYLE_KEY = "ui_style"

val LocalMucha = staticCompositionLocalOf { MuchaDay }

/** 界面风格：仅配色差异（穆夏暖色 / Material 中性色），装饰已全部移除。 */
enum class UiStyle(val key: String, val label: String) {
    Mucha("mucha", "穆夏配色"),
    Material("material", "默认（Material）");

    companion object {
        fun of(key: String?): UiStyle = entries.firstOrNull { it.key == key } ?: Mucha
    }
}

val LocalUiStyle = staticCompositionLocalOf { UiStyle.Mucha }

/** 减少动效：true 时组件不再起呼吸/旋转等持续动画。 */
val LocalReduceMotion = staticCompositionLocalOf { false }

/** 当前是否「减少动效」。 */
val AppReduceMotion: Boolean
    @Composable @ReadOnlyComposable get() = LocalReduceMotion.current

/** 当前风格（组件内部据此决定要不要画装饰）。 */
val AppStyle: UiStyle
    @Composable @ReadOnlyComposable get() = LocalUiStyle.current

/** 当前色板：穆夏风格用穆夏色，默认风格用 Material 中性色。 */
val AppTheme: MuchaPalette
    @Composable @ReadOnlyComposable get() = LocalMucha.current

/** 取当前色板：`MuchaTheme.gold` 这样用。 */
val MuchaTheme: MuchaPalette
    @Composable @ReadOnlyComposable get() = LocalMucha.current

/** Material 3 形状令牌（原生基线 4 / 8 / 12 / 16 / 28dp）。 */
val OurplayShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** 把项目色板映射到完整的 Material 3 colorScheme 角色（浅色）。 */
private fun ourplayLightScheme(p: MuchaPalette): ColorScheme = lightColorScheme(
    // 浅色下 primary 用于小号文字/图标，用深蓝保证 4.5:1；品牌蓝留在渐变（btnGradStart）
    primary = p.gold,
    onPrimary = Color.White,
    primaryContainer = p.bgCardSelected,
    onPrimaryContainer = p.goldDeep,
    secondary = p.goldDeep,
    onSecondary = Color.White,
    secondaryContainer = p.bgCardSelected,
    onSecondaryContainer = p.goldDeep,
    tertiary = p.brandEnd,
    onTertiary = Color.White,
    tertiaryContainer = p.bgCardSelected,
    onTertiaryContainer = p.goldDeep,
    background = p.bgRoot,
    onBackground = p.textPrimary,
    surface = p.bgCard,
    onSurface = p.textPrimary,
    surfaceVariant = Color(0xFFE9EDF4),
    onSurfaceVariant = p.textSecondary,
    surfaceTint = p.brandStart,
    inverseSurface = p.textPrimary,
    inverseOnSurface = p.bgRoot,
    inversePrimary = p.brandStart,
    outline = p.strokeCard,
    outlineVariant = p.strokeCard,
    scrim = Color.Black,
    surfaceBright = p.bgCard,
    surfaceContainerLowest = p.bgRoot,
    surfaceContainerLow = p.bgCard,
    surfaceContainer = p.bgCard,
    surfaceContainerHigh = Color(0xFFE6EAF2),
    surfaceContainerHighest = p.bgCardSelected,
    error = p.stateError,
    onError = Color.White,
    errorContainer = p.stateError.copy(alpha = 0.12f),
    onErrorContainer = p.stateError,
)

/** 把项目色板映射到完整的 Material 3 colorScheme 角色（深色）。 */
private fun ourplayDarkScheme(p: MuchaPalette): ColorScheme = darkColorScheme(
    primary = p.brandStart,
    onPrimary = Color(0xFF00344F),
    primaryContainer = p.bgCardSelected,
    onPrimaryContainer = p.goldDeep,
    secondary = p.goldDeep,
    onSecondary = Color(0xFF00344F),
    secondaryContainer = p.bgCardSelected,
    onSecondaryContainer = p.goldDeep,
    tertiary = p.brandEnd,
    onTertiary = Color(0xFF3A0C52),
    tertiaryContainer = p.bgCardSelected,
    onTertiaryContainer = p.goldDeep,
    background = p.bgRoot,
    onBackground = p.textPrimary,
    surface = p.bgCard,
    onSurface = p.textPrimary,
    surfaceVariant = p.bgCard,
    onSurfaceVariant = p.textSecondary,
    surfaceTint = p.brandStart,
    inverseSurface = p.textPrimary,
    inverseOnSurface = p.bgRoot,
    inversePrimary = p.brandStart,
    outline = p.strokeCard,
    outlineVariant = p.strokeCard,
    scrim = Color.Black,
    surfaceBright = p.bgCard,
    surfaceContainerLowest = p.bgRoot,
    surfaceContainerLow = p.bgCard,
    surfaceContainer = p.bgCard,
    surfaceContainerHigh = p.bgCard,
    surfaceContainerHighest = p.bgCardSelected,
    error = p.stateError,
    onError = Color(0xFF3A0907),
    errorContainer = p.stateError.copy(alpha = 0.18f),
    onErrorContainer = p.stateError,
)

@Composable
fun OurplayTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    style: UiStyle = UiStyle.Mucha,
    reduceMotion: Boolean = false,
    content: @Composable () -> Unit,
) {
    val palette = when (style) {
        UiStyle.Mucha -> if (darkTheme) MuchaNight else MuchaDay
        UiStyle.Material -> if (darkTheme) MaterialNight else MaterialDay
    }
    CompositionLocalProvider(
        LocalMucha provides palette,
        LocalUiStyle provides style,
        LocalReduceMotion provides reduceMotion,
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) ourplayDarkScheme(palette) else ourplayLightScheme(palette),
            typography = Typography(),
            shapes = OurplayShapes,
            content = content,
        )
    }
}
