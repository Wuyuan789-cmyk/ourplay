package com.callacat.ourplay

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings

/**
 * 轻量触感反馈：走系统预置效果（不需要自定义波形），并且尊重系统「触感反馈」总开关。
 *
 * 只在明确的动作上用：选择/切换用 [tick]，成功用 [confirm]，失败用 [reject]。
 * 高频滚动、动画过程里不要调用——那种连续震会被系统压制，观感也差。
 */
object Haptics {
    private var cached: Vibrator? = null

    private fun vibrator(ctx: Context): Vibrator? {
        cached?.let { return it }
        val v = ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator
        cached = v
        return v
    }

    private fun enabled(ctx: Context): Boolean = runCatching {
        Settings.System.getInt(
            ctx.contentResolver,
            Settings.System.HAPTIC_FEEDBACK_ENABLED,
            1,
        ) == 1
    }.getOrDefault(true)

    private fun play(ctx: Context, effect: Int) {
        if (!enabled(ctx)) return
        val v = vibrator(ctx) ?: return
        if (!v.hasVibrator()) return
        runCatching { v.vibrate(VibrationEffect.createPredefined(effect)) }
    }

    /** 轻点：列表选择、开关切换。 */
    fun tick(ctx: Context) = play(ctx, VibrationEffect.EFFECT_TICK)

    /** 确认：连接、开始共享、复制成功。 */
    fun confirm(ctx: Context) = play(ctx, VibrationEffect.EFFECT_CLICK)

    /** 失败/拒绝：连不上、参数非法。 */
    fun reject(ctx: Context) = play(ctx, VibrationEffect.EFFECT_HEAVY_CLICK)
}
