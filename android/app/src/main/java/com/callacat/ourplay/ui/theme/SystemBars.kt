package com.callacat.ourplay.ui.theme

import android.app.Activity
import android.content.res.Configuration
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/**
 * 系统栏外观：边到边（enableEdgeToEdge）后系统栏是透明的，只按日夜切换图标深浅。
 * 背景色由 Scaffold / Surface 的 colorScheme.background 提供，不再写 window.statusBarColor。
 *
 * 同时重申系统栏可见：本机分屏配对退出、主任务全屏回来时系统偶发把状态栏留在隐藏状态，
 * 回到前台/离开分屏时再 show() 一次把它拉回来。
 */
fun applySystemBars(activity: Activity) {
    val night = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
    runCatching {
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
            show(WindowInsetsCompat.Type.systemBars())
        }
    }
}
