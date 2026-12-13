package com.callacat.ourplay.ui.theme

import android.app.Activity
import android.content.res.Configuration
import android.os.Build
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat

/**
 * 状态栏 / 导航栏跟随「当前风格 + 日夜」。
 *
 * 之前只有 MainActivity 调用了这套逻辑，节点页与分应用代理页沿用 themes.xml 里的
 * 穆夏色（羊皮纸/墨褐），所以在 Material 风格下这两页状态栏颜色是错的。
 */
fun applySystemBars(activity: Activity, style: UiStyle) {
    val night = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
    val palette = when (style) {
        UiStyle.Mucha -> if (night) MuchaNight else MuchaDay
        UiStyle.Material -> if (night) MaterialNight else MaterialDay
    }
    runCatching {
        activity.window.statusBarColor = palette.bgRoot.toArgb()
        activity.window.navigationBarColor = palette.bgRoot.toArgb()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // 关掉手势导航条的高对比遮罩，否则底部会出现一条突兀的小白条
            activity.window.isNavigationBarContrastEnforced = false
        }
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }
}
