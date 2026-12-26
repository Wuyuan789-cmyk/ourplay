package dev.shizzi

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings

object AdbSettings {
    /**
     * 打开无线调试页。[adjacent] 为真时带 FLAG_ACTIVITY_LAUNCH_ADJACENT：
     * Android 12L（API 32）起，全屏应用可以用这个标志**直接进入分屏**，目标页落在另一半窗口——
     * 系统配对码弹窗留在设置侧，应用侧直接输配对码，不用手点最近任务。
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
        for (intent in candidates) {
            if (adjacent && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S_V2) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
            }
            if (runCatching { context.startActivity(intent); true }.getOrDefault(false)) return
        }
    }
}
