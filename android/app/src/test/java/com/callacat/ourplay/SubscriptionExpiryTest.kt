package com.callacat.ourplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 订阅到期提醒的判定边界：未知不提醒、已到期、3 天窗口、跨天向上取整。
 */
class SubscriptionExpiryTest {

    private val day = 86_400_000L

    @Test
    fun `expire 未知不提醒`() {
        assertNull(SubscriptionExpiryNotifier.expiryMessage(0L, 1000L))
    }

    @Test
    fun `已到期提示失效`() {
        assertEquals("已到期，节点可能已失效", SubscriptionExpiryNotifier.expiryMessage(100L, 200_000L))
        // 恰好到期那一毫秒也算已到期
        assertEquals("已到期，节点可能已失效", SubscriptionExpiryNotifier.expiryMessage(1L, 1000L))
    }

    @Test
    fun `窗口内按剩余天数提醒`() {
        // 剩 2 天 23:59:59 → 向上取整为 3 天
        assertEquals("3 天后到期", SubscriptionExpiryNotifier.expiryMessage(2L * 86_400L + 86_399L, 0L))
        assertEquals("1 天后到期", SubscriptionExpiryNotifier.expiryMessage(1L, 0L))
    }

    @Test
    fun `不足一天向上取整为 1 天`() {
        // now = 1970-01-02，到期在 2 秒后
        assertEquals("1 天后到期", SubscriptionExpiryNotifier.expiryMessage(86_400L + 2L, day))
    }

    @Test
    fun `超过 3 天不提醒`() {
        assertNull(SubscriptionExpiryNotifier.expiryMessage(4L * 86_400L, 0L))
    }

    @Test
    fun `第 3 天边界`() {
        // 剩 3 天零 1 秒 → 取整为 4 天，不提醒
        assertNull(SubscriptionExpiryNotifier.expiryMessage(3L * 86_400L + 1L, 0L))
        // 剩正好 3 天 → 提醒
        assertEquals("3 天后到期", SubscriptionExpiryNotifier.expiryMessage(3L * 86_400L, 0L))
    }
}
