package com.callacat.ourplay

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * 外观四档：跟随系统 / 白天 / 夜间 / 新年。
 * setDefaultNightMode 是进程级设置，进程被杀后由 [OurplayApp] 在启动时按持久化值重新应用；
 * 运行中切换会触发 Activity 重建（AppCompat 标准行为，无需重启 App）。
 *
 * 「新年」不是第四种明暗，而是一套节日色板：它仍跟随系统日夜（色板自带明暗两套），
 * 所以 nightModeOf 走 FOLLOW_SYSTEM。
 *
 * 另有「节日主题」开关（默认开）：元旦/春节窗口内，非「新年」档也会自动换成新年色板，
 * 明暗仍按所选档位走。窗口定义见 [SeasonalWindow]。
 */
object Appearance {
    const val PREFS = "ourplay"
    const val KEY_MODE = "theme_mode"
    const val MODE_SYSTEM = "system"
    const val MODE_DAY = "day"
    const val MODE_NIGHT = "night"
    const val MODE_NEW_YEAR = "new_year"

    fun mode(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MODE, MODE_SYSTEM)
            ?: MODE_SYSTEM

    fun setMode(ctx: Context, mode: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_MODE, mode).apply()
        AppCompatDelegate.setDefaultNightMode(nightModeOf(mode))
        LauncherIcon.sync(ctx)
    }

    fun nightModeOf(mode: String): Int = when (mode) {
        MODE_DAY -> AppCompatDelegate.MODE_NIGHT_NO
        MODE_NIGHT -> AppCompatDelegate.MODE_NIGHT_YES
        else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
    }

    fun labelRes(mode: String): Int = when (mode) {
        MODE_DAY -> R.string.appearance_day
        MODE_NIGHT -> R.string.appearance_night
        MODE_NEW_YEAR -> R.string.appearance_new_year
        else -> R.string.appearance_system
    }

    // ---- 节日主题：元旦/春节期间自动换新年色板 ----
    const val KEY_SEASONAL = "seasonal_theme"

    /** 节日主题开关（默认开）。手动选「新年」时不受它影响。 */
    fun seasonalTheme(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_SEASONAL, true)

    fun setSeasonalTheme(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SEASONAL, enabled).apply()
        LauncherIcon.sync(ctx)
    }

    /**
     * 某一外观档在指定时刻是否用新年色板：手动「新年」强制开，其余档看节日窗口 + 开关。
     *
     * 「白天/夜间/跟随系统」只决定明暗，配色由节日开关决定 —— 春节期间用户仍可正常切日夜。
     */
    fun usesNewYear(
        ctx: Context,
        mode: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean = mode == MODE_NEW_YEAR || (seasonalTheme(ctx) && SeasonalWindow.isFestive(nowMs))

    /** 当前是否「新年」色板（决定色板、顶栏/连接卡装饰与窗口背景样式）。 */
    fun isNewYear(ctx: Context): Boolean = usesNewYear(ctx, mode(ctx))

    /** 通知栏小图标：新年档用宫灯剪影，其余档用电源圈。小图标只能是单色剪影。 */
    fun statIconRes(ctx: Context): Int =
        if (isNewYear(ctx)) R.drawable.ic_stat_newyear else R.drawable.ic_stat_power

    // ---- 深色纯黑底（AMOLED 省电）----
    const val KEY_PURE_BLACK = "night_pure_black"

    /**
     * 深色是否用纯黑底。默认关：新年深色是暖黑 #110E0D（更有年味）；
     * 打开后夜间底/卡片换回 AMOLED 纯黑，和普通档一致。
     */
    fun pureBlackNight(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_PURE_BLACK, false)

    /**
     * 外观偏好版本号：改这类「不需要重建 Activity 就能生效」的偏好时自增，
     * Compose 侧以它为 remember key 重算色板（重建 Activity 会整窗重绘、肉眼可见闪一下）。
     */
    var revision by mutableIntStateOf(0)
        private set

    fun bumpRevision() {
        revision++
    }

    fun setPureBlackNight(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_PURE_BLACK, enabled).apply()
        bumpRevision()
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

/** 应用是否在前台：自定义样式的 Toast 在后台会被系统忽略，只能退回系统 Toast。 */
object AppVisibility {
    private val started = java.util.concurrent.atomic.AtomicInteger(0)

    val foreground: Boolean get() = started.get() > 0

    fun onActivityStarted() {
        started.incrementAndGet()
    }

    fun onActivityStopped() {
        started.decrementAndGet()
    }
}

class OurplayApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppCompatDelegate.setDefaultNightMode(Appearance.nightModeOf(Appearance.mode(this)))
        // 桌面图标跟外观档走：进程每次起来对一遍（含节日窗口自动启用的场景）
        LauncherIcon.sync(this)
        applyNewYearWindowTheme()
        installCrashLogger()
        dev.shizzi.AppBridge.init(this)
    }

    /**
     * 「新年」外观档的窗口背景换主题。
     *
     * XML 里的 windowBackground 是静态的，色板一变，冷启动/首帧就会先闪一下原来的蓝灰底；
     * onActivityPreCreated 在 Activity.onCreate 之前，只有这个时机 setTheme 才能作用到本次创建。
     * 放在 Application 里而不是每个 Activity：新增页面也不会漏。
     */
    private fun applyNewYearWindowTheme() {
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
                if (Appearance.isNewYear(activity)) activity.setTheme(R.style.Theme_Ourplay_NewYear)
            }

            // 其余回调只为满足接口：这里只关心「创建前换主题」这一件事。
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) {
                AppVisibility.onActivityStarted()
            }
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) {
                AppVisibility.onActivityStopped()
            }
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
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