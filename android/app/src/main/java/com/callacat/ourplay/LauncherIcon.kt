package com.callacat.ourplay

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * 桌面图标跟随「新年」档。
 *
 * 清单里有两个 activity-alias（`.LauncherDefault` / `.LauncherNewYear`），各自带一个
 * MAIN/LAUNCHER 入口；运行时只启用与当前外观档一致的那个。用 DONT_KILL_APP 切换，
 * 不会杀掉正在运行的进程，桌面在下一次刷新时换图（MIUI 可能要过一两秒）。
 */
object LauncherIcon {

    // 类名 = manifest 的 namespace + alias 名：R8 会把本对象改名（::class.java.name 变成 L1），
    // 所以只能写死常量；包名用 applicationId（BuildConfig.APPLICATION_ID）。
    private const val ALIAS_CLASS_DEFAULT = "com.callacat.ourplay.LauncherDefault"
    private const val ALIAS_CLASS_NEW_YEAR = "com.callacat.ourplay.LauncherNewYear"

    /** 按当前外观档同步启用的入口；重复调用无副作用。 */
    fun sync(context: Context) {
        val app = context.applicationContext
        val wantNewYear = Appearance.isNewYear(app)
        val pm = app.packageManager
        val pkg = BuildConfig.APPLICATION_ID
        setEnabled(pm, ComponentName(pkg, ALIAS_CLASS_DEFAULT), !wantNewYear)
        setEnabled(pm, ComponentName(pkg, ALIAS_CLASS_NEW_YEAR), wantNewYear)
    }

    private fun setEnabled(pm: PackageManager, component: ComponentName, enabled: Boolean) {
        val target = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        // 已经是目标状态就别再设置：反复切换会让桌面图标反复重排、闪一下
        val current = runCatching { pm.getComponentEnabledSetting(component) }
            .getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
        if (current == target) return
        runCatching {
            pm.setComponentEnabledSetting(component, target, PackageManager.DONT_KILL_APP)
        }.onFailure {
            android.util.Log.w("ourplay-main", "LauncherIcon: 切换 $component 失败: $it")
        }
    }
}
