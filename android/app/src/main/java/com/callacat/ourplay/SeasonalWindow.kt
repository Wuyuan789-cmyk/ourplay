package com.callacat.ourplay

import java.util.Calendar
import java.util.TimeZone

/**
 * 节令窗口（北京时间）：决定新年主题要不要自动启用、顶栏徽章写什么。
 *
 * 元旦 12/31–1/3（12 月 31 日算下一年）、春节 1/25–2/24（2027 春节在 2/6）。
 * 窗口外主题仍可手动选「新年」，只是不再自动启用、也不再显示徽章。
 */
object SeasonalWindow {

    /** 窗口内的徽章文案；窗口外返回 null。 */
    fun badgeText(nowMs: Long = System.currentTimeMillis()): String? {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai")).apply {
            timeInMillis = nowMs
        }
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH) + 1
        val day = cal.get(Calendar.DAY_OF_MONTH)
        return when {
            month == 12 && day >= 31 -> "${year + 1} 元旦"
            month == 1 && day <= 3 -> "$year 元旦"
            month == 1 && day >= 25 -> "岁启新春"
            month == 2 && day <= 24 -> "岁启新春"
            else -> null
        }
    }

    fun isFestive(nowMs: Long = System.currentTimeMillis()): Boolean = badgeText(nowMs) != null
}
