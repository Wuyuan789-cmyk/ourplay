package com.callacat.ourplay

import android.app.Application
import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

/**
 * 外观三档：跟随系统 / 白天 / 夜间。
 * setDefaultNightMode 是进程级设置，进程被杀后由 [OurplayApp] 在启动时按持久化值重新应用；
 * 运行中切换会触发 Activity 重建（AppCompat 标准行为，无需重启 App）。
 */
object Appearance {
    const val PREFS = "ourplay"
    const val KEY_MODE = "theme_mode"
    const val MODE_SYSTEM = "system"
    const val MODE_DAY = "day"
    const val MODE_NIGHT = "night"

    fun mode(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MODE, MODE_SYSTEM)
            ?: MODE_SYSTEM

    fun setMode(ctx: Context, mode: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_MODE, mode).apply()
        AppCompatDelegate.setDefaultNightMode(nightModeOf(mode))
    }

    fun nightModeOf(mode: String): Int = when (mode) {
        MODE_DAY -> AppCompatDelegate.MODE_NIGHT_NO
        MODE_NIGHT -> AppCompatDelegate.MODE_NIGHT_YES
        else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
    }

    fun labelRes(mode: String): Int = when (mode) {
        MODE_DAY -> R.string.appearance_day
        MODE_NIGHT -> R.string.appearance_night
        else -> R.string.appearance_system
    }

    // ---- 切页动画（FlClash TabAnimation）：slide 滑动 / fade 淡入淡出（默认 fade） ----
    const val KEY_TAB_ANIM = "tab_anim"
    const val TAB_SLIDE = "slide"
    const val TAB_FADE = "fade"

    fun tabAnim(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TAB_ANIM, TAB_FADE)
            ?: TAB_FADE

    fun setTabAnim(ctx: Context, anim: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_TAB_ANIM, anim).apply()
    }
}

class OurplayApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppCompatDelegate.setDefaultNightMode(Appearance.nightModeOf(Appearance.mode(this)))
        installCrashLogger()
        dev.shizzi.AppBridge.init(this)
    }

    /**
     * 崩溃日志：写到 filesDir/crash.log（设置 → 诊断日志里可查看/复制）。
     * 之前这个文件被当成死代码删掉了，导致闪退后完全没线索。
     */
    private fun installCrashLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val stamp = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US)
                    .format(java.util.Date())
                val body = buildString {
                    append("=== $stamp 线程=${thread.name} ===\n")
                    append(DiagnosticLogs.deviceInfo(this@OurplayApp))
                    append(error.stackTraceToString())
                    append("\n\n")
                }
                val f = java.io.File(filesDir, "crash.log")
                if (f.length() > 64 * 1024) {
                    f.writeText(f.readLines().takeLast(200).joinToString("\n") + "\n")
                }
                f.appendText(body)
            }
            previous?.uncaughtException(thread, error)
        }
    }
}