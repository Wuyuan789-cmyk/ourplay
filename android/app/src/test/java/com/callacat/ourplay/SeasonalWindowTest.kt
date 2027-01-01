package com.callacat.ourplay

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 节令窗口：新年主题自动启用的边界（北京时间）。 */
class SeasonalWindowTest {

    private fun moment(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai")).apply {
            clear()
            set(year, month - 1, day, hour, 0, 0)
        }.timeInMillis

    @Test
    fun newYearDayWindowCoversCrossYear() {
        assertEquals("2027 元旦", SeasonalWindow.badgeText(moment(2026, 12, 31, 23)))
        assertEquals("2027 元旦", SeasonalWindow.badgeText(moment(2027, 1, 1)))
        assertEquals("2027 元旦", SeasonalWindow.badgeText(moment(2027, 1, 3)))
        assertFalse(SeasonalWindow.isFestive(moment(2027, 1, 4)))
    }

    @Test
    fun springFestivalWindow() {
        assertEquals("岁启新春", SeasonalWindow.badgeText(moment(2027, 1, 25)))
        assertEquals("岁启新春", SeasonalWindow.badgeText(moment(2027, 2, 6)))
        assertEquals("岁启新春", SeasonalWindow.badgeText(moment(2027, 2, 24, 23)))
        assertFalse(SeasonalWindow.isFestive(moment(2027, 1, 24)))
        assertFalse(SeasonalWindow.isFestive(moment(2027, 2, 25)))
    }

    @Test
    fun ordinaryDaysHaveNoBadge() {
        assertFalse(SeasonalWindow.isFestive(moment(2027, 6, 1)))
        assertTrue(SeasonalWindow.isFestive(moment(2027, 1, 1)))
    }
}
