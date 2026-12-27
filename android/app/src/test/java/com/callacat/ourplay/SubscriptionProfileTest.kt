package com.callacat.ourplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 订阅用量字段与到期文案（SubscriptionProfile 的纯函数部分）。 */
class SubscriptionProfileTest {

    private fun profile(
        upload: Long = 0,
        download: Long = 0,
        total: Long = 0,
        expireAt: Long = 0,
    ) = SubscriptionProfile(
        id = "sub1",
        name = "机场",
        url = "https://example.com/sub",
        upload = upload,
        download = download,
        total = total,
        expireAt = expireAt,
    )

    @Test
    fun `用量来自上下行合计与 hasUsage 判定`() {
        val p = profile(upload = 100, download = 240, total = 1024)
        assertEquals(340L, p.used)
        assertTrue(p.hasUsage)
        val empty = profile()
        assertEquals(0L, empty.used)
        assertFalse(empty.hasUsage)
        // 只有 total 机场也会给（还没用量的新号）
        assertTrue(profile(total = 1024).hasUsage)
    }

    @Test
    fun `expireText 各档位`() {
        val now = 1_800_000_000_000L // 固定「当前时间」
        assertEquals("已过期", profile(expireAt = (now - 90_000_000) / 1000).expireText(now))
        assertEquals("已过期", profile(expireAt = (now - 3 * 86_400_000) / 1000).expireText(now))
        assertEquals("今天到期", profile(expireAt = (now + 3_600_000) / 1000).expireText(now))
        assertEquals("剩余 1 天", profile(expireAt = (now + 36 * 3_600_000) / 1000).expireText(now))
        assertEquals("剩余 2 天", profile(expireAt = (now + 2 * 86_400_000) / 1000).expireText(now))
        assertEquals("剩余 30 天", profile(expireAt = (now + 30L * 86_400_000) / 1000).expireText(now))
        assertNull("机场没给 expireAt 返回 null", profile().expireText(now))
        // 61 天起显示日期而不是长尾天数
        val d = profile(expireAt = (now + 61L * 86_400_000) / 1000).expireText(now)
        assertTrue("61 天起给日期：$d", d != null && Regex("""\d{4}-\d{2}-\d{2} 到期""").matches(d))
    }
}
