package com.callacat.ourplay.ui.theme

import android.app.Activity
import android.content.res.Configuration
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/**
 * 系统栏外观：边到边（enableEdgeToEdge）后系统栏是透明的，只按日夜切换图标深浅。
 * 背景色由 Scaffold / Surface 的 colorScheme.background 提供，不再写 window.statusBarColor。
 *
 * 同时重申系统栏可见：本机分屏配对退出、主任务全屏回来时系统偶发把状态栏留在隐藏状态，
 * 回到前台/离开分屏时再 show() 一次把它拉回来。
 */
fun applySystemBars(activity: Activity, darkHeader: Boolean = false) {
    val night = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
    runCatching {
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
            // 新年档主页面顶栏是深朱砂底，状态栏图标必须用浅色；其余页面仍按日夜来
            isAppearanceLightStatusBars = if (darkHeader) false else !night
            isAppearanceLightNavigationBars = !night
            show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

/**
 * HyperOS 分屏退出后系统偶发不清 DynamicIsland 的 STATUS_BAR_DISAPPEARANCE 临时隐藏：
 * 状态栏窗口仍停在屏幕外（input NOT_VISIBLE），但 WMS 的 statusBars InsetsSource 仍报可见，
 * 所以 onResume 里 show(systemBars()) 是空操作。hide→show 切换一次可见请求能让 WMS 重算
 * 系统栏可见性并清掉这个状态。
 *
 * 时机要等分屏收尾（SoSc 关闭过渡 + 配对任务移除，实测回主界面后约 1.4s），太早发出的 insets
 * 请求会被系统忽略：用 hide 后 statusBars insets 是否变不可见判断是否被受理，未受理就稍后重试。
 */
fun restoreStatusBarAfterSplit(activity: Activity) {
    val decor = activity.window.decorView
    decor.postDelayed({ toggleStatusBarVisibility(activity, decor, attempt = 0) }, 1200)
}

private fun toggleStatusBarVisibility(activity: Activity, decor: View, attempt: Int) {
    if (decor.windowToken == null || activity.isFinishing || activity.isDestroyed) return
    if (!activity.hasWindowFocus()) {
        if (attempt < 10) decor.postDelayed({ toggleStatusBarVisibility(activity, decor, attempt + 1) }, 200)
        return
    }
    runCatching {
        val controller = WindowCompat.getInsetsController(activity.window, decor)
        controller.hide(WindowInsetsCompat.Type.statusBars())
        decor.postDelayed({
            val insets = ViewCompat.getRootWindowInsets(decor)
            val stillVisible = insets?.isVisible(WindowInsetsCompat.Type.statusBars()) != false
            if (stillVisible && attempt < 10) {
                decor.postDelayed({ toggleStatusBarVisibility(activity, decor, attempt + 1) }, 250)
            } else {
                controller.show(WindowInsetsCompat.Type.statusBars())
            }
        }, 250)
    }
}

