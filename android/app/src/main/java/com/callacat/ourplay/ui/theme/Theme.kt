package com.callacat.ourplay.ui.theme

import com.callacat.ourplay.R

import android.content.Context
import android.content.res.Configuration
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
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.callacat.ourplay.Appearance

/**
 * 应用色板（Compose 版）：与 res/values{,-night}/colors.xml 一一对应，
 * 改色时两边一起改（XML 仍给系统主题的窗口背景/状态栏用）。
 */
@Immutable
data class OurplayPalette(
    val bgRoot: Color,
    val bgCard: Color,
    /** 第二层容器底色：surfaceVariant / surfaceContainerHigh 等 M3 角色由它派生。 */
    val bgCardMuted: Color,
    val bgCardSelected: Color,
    val strokeCard: Color,
    val gold: Color,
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
    /** 节日顶栏渐变三段色；非节日档不绘制装饰，填品牌色兜底。 */
    val headerStart: Color,
    val headerMid: Color,
    val headerEnd: Color,
    /** 节日装饰用的金色（金线、徽章描边、宫灯骨架）。 */
    val goldTrim: Color,
    /** 夜间纯黑模式：卡片与页面同为纯黑时，卡片需要细描边保住轮廓（AMOLED 省电模式）。 */
    val isNight: Boolean = false,
    /** 「新年」外观档：配色与顶栏/连接卡装饰层一并启用。 */
    val isNewYear: Boolean = false,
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
val FlClashDay = OurplayPalette(
    // 对比度按 WCAG AA 校准：正文/语义色在页面底(#E9EDF4)上均 ≥4.5:1。
    bgRoot = Color(0xFFE9EDF4),          // 页面底：比卡片明显暗一档，拉开层次
    bgCard = Color(0xFFFFFFFF),
    bgCardMuted = Color(0xFFE9EDF4),     // surfaceVariant / surfaceContainerHigh
    bgCardSelected = Color(0xFFD6E3FF),  // primaryContainer
    strokeCard = Color(0xFFB4B8C2),      // outlineVariant：分隔线/描边可见
    gold = Color(0xFF0061A4),            // 强调色（文本/图标用深蓝，6.5:1）
    goldDeep = Color(0xFF0061A4),
    textPrimary = Color(0xFF14161A),     // onSurface
    textSecondary = Color(0xFF3A3E46),   // onSurfaceVariant（10:1）
    textTertiary = Color(0xFF5F636B),    // 6:1
    brandStart = Color(0xFF007AFF),      // 品牌蓝只用于渐变大色块（图形 3:1 达标）
    brandEnd = Color(0xFFCB30E0),        // 调色板紫（渐变色终点）
    stateIdle = Color(0xFF63666E),       // 4.9:1（页面底 #E9EDF4）
    stateConnecting = Color(0xFFA44A08), // warning 5.0:1（页面底 #E9EDF4）
    stateConnected = Color(0xFF0F7A36),  // success 5.4:1（页面底 4.8）
    stateError = Color(0xFFC62828),      // error 5.6:1
    headerStart = Color(0xFF007AFF),
    headerMid = Color(0xFFCB30E0),
    headerEnd = Color(0xFFCB30E0),
    goldTrim = Color(0xFFB4B8C2),
)

val FlClashNight = OurplayPalette(
    // AMOLED 纯黑：页面与卡片同为纯黑（省电、夜间观感更沉浸），轮廓靠细描边；
    // 语义色沿用 iOS 暗色（对纯黑均 ≥7:1）。
    bgRoot = Color(0xFF000000),
    bgCard = Color(0xFF000000),
    bgCardMuted = Color(0xFF000000),
    bgCardSelected = Color(0xFF00497D),  // primaryContainer(dark)
    strokeCard = Color(0xFF2E3036),
    gold = Color(0xFF9FCAFF),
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
    headerStart = Color(0xFF9FCAFF),
    headerMid = Color(0xFFE8B0FF),
    headerEnd = Color(0xFFE8B0FF),
    goldTrim = Color(0xFF2E3036),
    isNight = true,
)

/**
 * 「宣纸朱砂」新年浅色：暖纸底 + 朱砂点缀。
 *
 * 两条取值约束：金 #C58F32 压白只有 2.86:1，金色只做描边/图形，正文强调一律用朱砂；
 * 错误色压成深绛 #8C1D18（8.5:1），和品牌朱砂拉开明度，状态语义不与品牌红打架。
 */
val NewYearDay = OurplayPalette(
    bgRoot = Color(0xFFF7F1E7),
    bgCard = Color(0xFFFFFFFF),
    bgCardMuted = Color(0xFFEFE3D2),
    bgCardSelected = Color(0xFFFCEFE0),
    strokeCard = Color(0xFFD8C6AE),
    gold = Color(0xFFC9362B),            // 5.2:1（白底）
    goldDeep = Color(0xFFA32A20),
    textPrimary = Color(0xFF231814),     // 16.2:1
    textSecondary = Color(0xFF665349),   // 6.8:1
    textTertiary = Color(0xFF7A695B),   // 4.7:1（暖纸底）
    brandStart = Color(0xFFB52924),
    brandEnd = Color(0xFFCE3E2E),
    stateIdle = Color(0xFF7A6A5E),
    stateConnecting = Color(0xFFA2470A),   // 5.4:1（暖纸底）
    stateConnected = Color(0xFF1F6F47),
    stateError = Color(0xFF8C1D18),
    headerStart = Color(0xFFB52924),
    headerMid = Color(0xFFCE3E2E),
    headerEnd = Color(0xFFDE5A37),
    goldTrim = Color(0xFFEBC778),
    isNewYear = true,
)

/** 「漆墨鎏金」新年深色：暖黑底（#110E0D，非 AMOLED 纯黑）+ 朱砂/鎏金。 */
val NewYearNight = OurplayPalette(
    bgRoot = Color(0xFF110E0D),
    bgCard = Color(0xFF1A1615),
    bgCardMuted = Color(0xFF1E1917),
    bgCardSelected = Color(0xFF3A231D),
    strokeCard = Color(0xFF33261F),
    gold = Color(0xFFE86853),            // 6.0:1
    goldDeep = Color(0xFFFCE4C4),
    textPrimary = Color(0xFFF8F1E8),     // 17.2:1
    textSecondary = Color(0xFFC5B3A4),   // 9.5:1
    textTertiary = Color(0xFF9E8B7D),
    brandStart = Color(0xFFE86853),
    brandEnd = Color(0xFFE9C06B),
    stateIdle = Color(0xFF9E8B7D),
    stateConnecting = Color(0xFFFF9F0A),
    stateConnected = Color(0xFF30D158),
    stateError = Color(0xFFFF8A80),
    headerStart = Color(0xFF4C1210),
    headerMid = Color(0xFF6E1A16),
    headerEnd = Color(0xFF8A251D),
    goldTrim = Color(0xFFD6A856),
    isNight = true,
    isNewYear = true,
)

/** 新年深色的 AMOLED 变体：底与卡片纯黑，其余（朱砂/鎏金/文本）沿用暖黑版。 */
private val NewYearNightAmoled = NewYearNight.copy(
    bgRoot = Color(0xFF000000),
    bgCard = Color(0xFF000000),
    bgCardMuted = Color(0xFF000000),
)

val LocalPalette = staticCompositionLocalOf { FlClashDay }

/** 减少动效：true 时组件不再起呼吸/旋转等持续动画。 */
val LocalReduceMotion = staticCompositionLocalOf { false }

/** 当前是否「减少动效」。 */
val AppReduceMotion: Boolean
    @Composable @ReadOnlyComposable get() = LocalReduceMotion.current

/** 当前色板（随系统日夜 + 外观档切换）。 */
val AppTheme: OurplayPalette
    @Composable @ReadOnlyComposable get() = LocalPalette.current

/**
 * 非组合期的当前色板（Activity 组装 UiState、按状态算色时用）。
 * 组合内用 [AppTheme]；这里读不到 CompositionLocal，所以从持久化的外观档 + 系统日夜推。
 */
fun currentPalette(context: Context): OurplayPalette {
    val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
    val festive = Appearance.isNewYear(context)
    return when {
        festive && night && Appearance.pureBlackNight(context) -> NewYearNightAmoled
        festive && night -> NewYearNight
        festive -> NewYearDay
        night -> FlClashNight
        else -> FlClashDay
    }
}

/** Material 3 形状令牌（原生基线 4 / 8 / 12 / 16 / 28dp）。 */
val OurplayShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/**
 * 延迟着色（全项目唯一实现，FlClash lib/ui/delay_color.dart 同款阈值）：
 * 未测=灰（idle）、失败/负值=红（error）、<600ms=绿（success）、≥600ms=橙（warning）。
 * 之前连接页地区/当前节点/内联节点与自定义节点各用一套（600/800/120-300），
 * 同样的延迟在不同页面颜色不一致。
 */
@Composable
fun latencyColor(ms: Long?): Color = latencyColor(
    ms = ms,
    idle = MaterialTheme.colorScheme.onSurfaceVariant,
    ok = AppTheme.stateConnected,
    slow = AppTheme.stateConnecting,
    fail = AppTheme.stateError,
)

/** 非组合期调用（MainActivity 组装 UiState、按文本反解等场景）。 */
fun latencyColor(ms: Long?, idle: Color, ok: Color, slow: Color, fail: Color): Color = when {
    ms == null -> idle
    ms < 0 -> fail
    ms < LATENCY_SLOW_MS -> ok
    else -> slow
}

private const val LATENCY_SLOW_MS = 600L

/** 把项目色板映射到完整的 Material 3 colorScheme 角色（浅色）。 */
private fun ourplayLightScheme(p: OurplayPalette): ColorScheme = lightColorScheme(
    // 浅色下 primary 用于小号文字/图标，用深蓝保证 4.5:1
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
    surfaceVariant = p.bgCardMuted,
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
    surfaceContainerHigh = p.bgCardMuted,
    surfaceContainerHighest = p.bgCardSelected,
    error = p.stateError,
    onError = Color.White,
    errorContainer = p.stateError.copy(alpha = 0.12f),
    onErrorContainer = p.stateError,
)

/** 把项目色板映射到完整的 Material 3 colorScheme 角色（深色）。 */
private fun ourplayDarkScheme(p: OurplayPalette): ColorScheme = darkColorScheme(
    primary = p.brandStart,
    onPrimary = p.bgRoot,
    primaryContainer = p.bgCardSelected,
    onPrimaryContainer = p.goldDeep,
    secondary = p.goldDeep,
    onSecondary = p.bgRoot,
    secondaryContainer = p.bgCardSelected,
    onSecondaryContainer = p.goldDeep,
    tertiary = p.brandEnd,
    onTertiary = p.bgRoot,
    tertiaryContainer = p.bgCardSelected,
    onTertiaryContainer = p.goldDeep,
    background = p.bgRoot,
    onBackground = p.textPrimary,
    surface = p.bgCard,
    onSurface = p.textPrimary,
    surfaceVariant = p.bgCardMuted,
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
    surfaceContainerHigh = p.bgCardMuted,
    surfaceContainerHighest = p.bgCardSelected,
    error = p.stateError,
    onError = Color(0xFF3A0907),
    errorContainer = p.stateError.copy(alpha = 0.18f),
    onErrorContainer = p.stateError,
)

/**
 * 字号阶梯对齐 FlClash（prism_ui 的 AppTextStyle，即 Apple Dynamic Type 默认档）：
 * 层级靠字号不靠字重，字重只有 w400 / w600 两档；letterSpacing 归零、行高 = leading/size。
 * 对应关系：headlineLarge=title1(28/600，流量页大数字)、titleLarge=pageTitle(24/600)、titleMedium=headline(17/600)、titleSmall=小节标题(15/600)、
 * bodyLarge=body(17/400，列表行标题)、bodyMedium=subheadline(15/400，节点名/详情值)、
 * bodySmall=footnote(13/400，副标题)、labelMedium=caption1(12/400，宫格小字)、
 * labelSmall=caption2(11/400，徽章底字；强调处组件内加 w600)。
 * 未覆盖的档位（labelLarge 等）保持 M3 默认，按钮/chip 等组件内部样式不受影响。
 */
/**
 * 数字字体：JetBrains Mono（与 FlClash 同款，OFL-1.1）。
 * 只用于数字/读数——中文正文继续走系统字体，避免行高与字重不匹配。
 */
val MonoDigits: FontFamily = FontFamily(
    Font(R.font.jetbrains_mono_regular, weight = FontWeight.Normal),
)

/** 数字读数统一样式：等宽字形 + 等宽数字特性，频繁变化时宽度不抖。 */
fun TextStyle.digits(): TextStyle =
    copy(fontFamily = MonoDigits, fontFeatureSettings = "tnum")

private val OurplayTypography = Typography(
    headlineLarge = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
    titleLarge = TextStyle(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
    titleMedium = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
    titleSmall = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
    bodyLarge = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.sp),
    bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.sp),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.sp),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.sp),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.sp),
)

@Composable
fun OurplayTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    reduceMotion: Boolean = false,
    content: @Composable () -> Unit,
) {
    // 外观档切换都会重建 Activity（节日开关切换也会），这里记住一次即可，
    // 避免每次重组都去读一遍 SharedPreferences。
    val context = LocalContext.current
    val festive = remember(context) { Appearance.isNewYear(context) }
    // revision 让「深色纯黑底」这类开关即时生效，不必重建 Activity（重建会闪）
    val pureBlack = remember(context, Appearance.revision) { Appearance.pureBlackNight(context) }
    val palette = when {
        festive && darkTheme && pureBlack -> NewYearNightAmoled
        festive && darkTheme -> NewYearNight
        festive -> NewYearDay
        darkTheme -> FlClashNight
        else -> FlClashDay
    }
    CompositionLocalProvider(
        LocalPalette provides palette,
        LocalReduceMotion provides reduceMotion,
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) ourplayDarkScheme(palette) else ourplayLightScheme(palette),
            typography = OurplayTypography,
            shapes = OurplayShapes,
            content = content,
        )
    }
}
