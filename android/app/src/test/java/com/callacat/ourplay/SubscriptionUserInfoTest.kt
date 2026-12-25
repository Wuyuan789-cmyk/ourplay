package com.callacat.ourplay

import org.junit.Assert.assertEquals
import org.junit.Test

/** 订阅响应头不变量：expire 统一为秒级 epoch，机场回毫秒时归一。 */
class SubscriptionUserInfoTest {

    @Test
    fun `秒级原样保留`() {
        assertEquals(1735689600L, parseUserInfo("expire=1735689600")["expire"])
    }

    @Test
    fun `毫秒换算成秒`() {
        // 1.7e12 秒已是公元 55000+ 年，只可能是毫秒
        assertEquals(
            1735689600L,
            normalizeExpireSeconds(1_735_689_600_000L),
        )
        assertEquals(1735689600L, parseUserInfo("expire=1735689600000")["expire"])
    }

    @Test
    fun `负值与非法值归零`() {
        assertEquals(0L, normalizeExpireSeconds(-5L))
        assertEquals(0L, parseUserInfo("expire=-5")["expire"])
        assertEquals(0L, parseUserInfo("expire=abc")["expire"])
    }

    @Test
    fun `其余键不受归一影响`() {
        val info = parseUserInfo("upload=1073741824; download=6442450944; total=10737418240; expire=1798357762")
        assertEquals(1073741824L, info["upload"])
        assertEquals(6442450944L, info["download"])
        assertEquals(1798357762L, info["expire"])
    }
}
