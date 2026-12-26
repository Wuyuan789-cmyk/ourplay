package dev.shizzi

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings

object AdbSettings {
    /**
     * 打开无线调试页。[adjacent] 为真时尝试直接进入分屏：
     * FLAG_ACTIVITY_LAUNCH_ADJACENT 只说「放隔壁窗口」，全屏状态下系统还要知道目标占哪块区域，
     * 所以同时用 ActivityOptions.setLaunchBounds 给出上半屏矩形（本应用留在下半屏输码）。
     * 定制 ROM（MIUI/HyperOS 等）可能静默忽略这两个参数，届时退回普通全屏打开。
     */
    fun open(context: Context, adjacent: Boolean = false) {
        // AOSP and OEM builds differ. Try known pages, then highlight the developer option.
        val candidates = listOf(
            Intent("android.settings.WIRELESS_DEBUGGING_SETTINGS"),
            Intent().setComponent(ComponentName("com.android.settings", "com.android.settings.Settings\$WirelessDebuggingActivity")),
            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                .putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
                .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", "toggle_adb_wireless") }),
            Intent(Settings.ACTION_SETTINGS),
        )
        val adjacentLaunch = adjacent &&
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S_V2
        val dm = context.resources.displayMetrics
        // 目标页（系统配对码弹窗所在）占上半屏，本应用留下半屏
        val options = if (adjacentLaunch) {
            android.app.ActivityOptions.makeBasic()
                .setLaunchBounds(android.graphics.Rect(0, 0, dm.widthPixels, dm.heightPixels / 2))
                .toBundle()
        } else {
            null
        }
        for (intent in candidates) {
            if (adjacentLaunch) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
            }
            val started = runCatching {
                if (options != null) context.startActivity(intent, options) else context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (started) return
        }
    }
}
