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
    bgRoot = Color(0xFFF7F9FF),          // M3 surface（蓝调白）
    bgCard = Color(0xFFFFFFFF),
    bgCardSelected = Color(0xFFD6E3FF),  // primaryContainer
    strokeCard = Color(0xFFC4C6D0),      // outlineVariant
    gold = Color(0xFF007AFF),            // 品牌强调色（原 gold 字段）
    goldSoft = Color(0xFF9FCAFF),
    goldDeep = Color(0xFF0061A4),
    textPrimary = Color(0xFF1A1C1E),      // onSurface
    textSecondary = Color(0xFF44474F),    // onSurfaceVariant
    textTertiary = Color(0xFF74777F),
    brandStart = Color(0xFF007AFF),
    brandEnd = Color(0xFFCB30E0),        // 调色板紫（渐变色终点）
    stateIdle = Color(0xFF8E8E93),       // 调色板灰
    stateConnecting = Color(0xFFFF8D28), // warning
    stateConnected = Color(0xFF34C759),  // success
    stateError = Color(0xFFFF383C),      // error
    btnGradStart = Color(0xFF007AFF),
    btnGradEnd = Color(0xFF4FA9FF),
    btnConnectedBg = Color(0xFFE8F8EC),
    dotInactive = Color(0xFFC4C6D0),
)

val FlClashNight = MuchaPalette(
    bgRoot = Color(0xFF000000), // 纯黑（AMOLED）：页面背景全黑，卡片保留 bgCard 抬升以维持层次
    bgCard = Color(0xFF1A1C1E),
    bgCardSelected = Color(0xFF00497D),  // primaryContainer(dark)
    strokeCard = Color(0xFF44474F),
    gold = Color(0xFF9FCAFF),
    goldSoft = Color(0xFF00497D),
    goldDeep = Color(0xFFD6E3FF),
    textPrimary = Color(0xFFE2E2E6),
    textSecondary = Color(0xFFC4C6D0),
    textTertiary = Color(0xFF8E9099),
    brandStart = Color(0xFF9FCAFF),
    brandEnd = Color(0xFFE8B0FF),
    stateIdle = Color(0xFF8E8E93),
    stateConnecting = Color(0xFFFF9F0A), // iOS 暗色橙
    stateConnected = Color(0xFF30D158),  // iOS 暗色绿
    stateError = Color(0xFFFF453A),      // iOS 暗色红
    btnGradStart = Color(0xFF0A84FF),
    btnGradEnd = Color(0xFF5E5CE6),
    btnConnectedBg = Color(0xFF16281C),
    dotInactive = Color(0xFF44474F),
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
    primary = p.brandStart,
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
    surfaceVariant = p.bgCard,
    onSurfaceVariant = p.textSecondary,
    surfaceTint = p.brandStart,
    inverseSurface = p.textPrimary,
    inverseOnSurface = p.bgRoot,
    inversePrimary = p.brandStart,
    outline = p.strokeCard,
    outlineVariant = p.strokeCard.copy(alpha = 0.6f),
    scrim = Color.Black,
    surfaceBright = p.bgCard,
    surfaceContainerLowest = p.bgRoot,
    surfaceContainerLow = p.bgCard,
    surfaceContainer = p.bgCard,
    surfaceContainerHigh = p.bgCard,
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
    outlineVariant = p.strokeCard.copy(alpha = 0.6f),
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
