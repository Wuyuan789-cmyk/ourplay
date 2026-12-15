package com.callacat.ourplay.ui.theme

import android.app.Activity
import android.content.res.Configuration
import androidx.core.view.WindowCompat

/**
 * 系统栏外观：边到边（enableEdgeToEdge）后系统栏是透明的，只按日夜切换图标深浅。
 * 背景色由 Scaffold / Surface 的 colorScheme.background 提供，不再写 window.statusBarColor。
 */
fun applySystemBars(activity: Activity, style: UiStyle) {
    val night = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
    runCatching {
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }
}
