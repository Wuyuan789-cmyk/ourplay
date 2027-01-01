package com.callacat.ourplay.theme

import androidx.compose.ui.graphics.Color
import com.callacat.ourplay.ui.theme.FlClashDay
import com.callacat.ourplay.ui.theme.FlClashNight
import com.callacat.ourplay.ui.theme.NewYearDay
import com.callacat.ourplay.ui.theme.NewYearNight
import com.callacat.ourplay.ui.theme.OurplayPalette
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

/**
 * 色板对比度回归（WCAG AA）。
 *
 * 这几版色板一直靠人肉算，漏过两次：金色 #C58F32 压白只有 2.86:1、空闲灰 #6B6E76 压页面底
 * 只有 4.34:1。这里把「正文/次要/语义色在页面底与卡片上」的最低对比度钉死，改色时自动拦。
 */
class PaletteContrastTest {

    private fun luminance(color: Color): Double {
        fun channel(value: Float): Double {
            val v = value.toDouble()
            return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
    }

    private fun contrast(a: Color, b: Color): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private fun assertContrast(name: String, fg: Color, bg: Color, min: Double) {
        val ratio = contrast(fg, bg)
        assertTrue("%s 对比度 %.2f 低于 %.1f:1".format(name, ratio, min), ratio >= min)
    }

    private fun checkPalette(palette: OurplayPalette, name: String) {
        assertContrast("$name textPrimary/bgRoot", palette.textPrimary, palette.bgRoot, 7.0)
        assertContrast("$name textSecondary/bgRoot", palette.textSecondary, palette.bgRoot, 4.5)
        assertContrast("$name textSecondary/bgCard", palette.textSecondary, palette.bgCard, 4.5)
        assertContrast("$name textTertiary/bgRoot", palette.textTertiary, palette.bgRoot, 4.5)
        assertContrast("$name gold/bgCard", palette.gold, palette.bgCard, 4.5)
        assertContrast("$name goldDeep/bgCardSelected", palette.goldDeep, palette.bgCardSelected, 4.5)
        assertContrast("$name stateIdle/bgRoot", palette.stateIdle, palette.bgRoot, 4.5)
        assertContrast("$name stateConnecting/bgRoot", palette.stateConnecting, palette.bgRoot, 4.5)
        assertContrast("$name stateConnected/bgRoot", palette.stateConnected, palette.bgRoot, 4.5)
        assertContrast("$name stateError/bgRoot", palette.stateError, palette.bgRoot, 4.5)
    }

    @Test
    fun flclashPalettesMeetAa() {
        checkPalette(FlClashDay, "FlClashDay")
        checkPalette(FlClashNight, "FlClashNight")
    }

    @Test
    fun newYearPalettesMeetAa() {
        checkPalette(NewYearDay, "NewYearDay")
        checkPalette(NewYearNight, "NewYearNight")
    }
}
