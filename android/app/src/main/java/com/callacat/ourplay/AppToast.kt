package com.callacat.ourplay

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.toArgb
import com.callacat.ourplay.ui.theme.currentPalette

/**
 * 统一 Toast 入口。
 *
 * 常规外观下保持系统 Toast 的样子（不折腾用户熟悉的反馈）；「新年」档换成朱砂渐变 + 金边的
 * 节日样式，和顶栏/按钮同一套视觉。自定义 view 的 Toast 在后台会被系统忽略，因此这里只在
 * 应用可见时使用，失败就退回系统 Toast。
 */
object AppToast {

    fun show(context: Context, text: CharSequence, long: Boolean = false) {
        val appContext = context.applicationContext
        val duration = if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
        if (!Appearance.isNewYear(appContext) || !AppVisibility.foreground) {
            Toast.makeText(appContext, text, duration).show()
            return
        }
        val styled = runCatching { buildFestiveToast(appContext, text, duration) }.getOrNull()
        if (styled != null) styled.show() else Toast.makeText(appContext, text, duration).show()
    }

    fun show(context: Context, @StringRes resId: Int, long: Boolean = false) {
        show(context, context.getString(resId), long)
    }

    private fun buildFestiveToast(context: Context, text: CharSequence, duration: Int): Toast {
        val palette = currentPalette(context)
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val label = TextView(context).apply {
            this.text = text
            setTextColor(FESTIVE_INK)
            textSize = 14f
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = GradientDrawable().apply {
                orientation = GradientDrawable.Orientation.LEFT_RIGHT
                colors = intArrayOf(palette.brandStart.toArgb(), palette.brandEnd.toArgb())
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), palette.goldTrim.toArgb())
            }
        }
        return Toast(context).apply {
            this.duration = duration
            view = label
            setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, dp(96))
        }
    }

    /** 朱砂渐变上的字色，与节日顶栏标题同一个色值。 */
    private const val FESTIVE_INK = 0xFFFFF8EE.toInt()
}
