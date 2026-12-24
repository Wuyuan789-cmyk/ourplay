package com.callacat.ourplay

import com.callacat.ourplay.ui.SubscriptionQuotaUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 首页「订阅额度」行的判定：无数据不显示、百分比、剩余天数、警示阈值（≤3 天 / ≥80%）。
 */
class SubscriptionQuotaTest {

    private fun profile(
        upload: Long = 0L,
        download: Long = 0L,
        total: Long = 0L,
        expireAt: Long = 0L,
    ) = SubscriptionProfile(
        id = "t", name = "一元机场", url = "https://example.com/sub",
        upload = upload, download = download, total = total, expireAt = expireAt,
    )

    @Test
    fun `无配额无到期不显示`() {
        assertNull(SubscriptionQuotaUi.from(profile(), 0L))
    }

    @Test
    fun `只有配额显示百分比`() {
        val q = SubscriptionQuotaUi.from(profile(download = 60, total = 100), 0L)!!
        assertEquals(60, q.usedPercent)
        assertNull(q.remainingDays)
        assertFalse(q.warn)
        assertEquals("已用 60%", q.summary())
    }

    @Test
    fun `只有到期显示剩余天数`() {
        val q = SubscriptionQuotaUi.from(profile(expireAt = 12L * 86_400L), 0L)!!
        assertEquals(12L, q.remainingDays)
        assertEquals("剩 12 天", q.summary())
    }

    @Test
    fun `两边都有拼接成一行`() {
        val q = SubscriptionQuotaUi.from(
            profile(download = 30, total = 50, expireAt = 12L * 86_400L), 0L,
        )!!
        assertEquals("剩 12 天 · 已用 60%", q.summary())
    }

    @Test
    fun `剩余不足三天标警示`() {
        val q = SubscriptionQuotaUi.from(profile(expireAt = 2L * 86_400L), 0L)!!
        assertTrue(q.warn)
    }

    @Test
    fun `已用超过八成标警示`() {
        val q = SubscriptionQuotaUi.from(profile(download = 81, total = 100), 0L)!!
        assertTrue(q.warn)
        // 恰好 80% 也算
        assertTrue(
            SubscriptionQuotaUi.from(profile(download = 80, total = 100), 0L)!!.warn,
        )
    }

    @Test
    fun `已到期显示已到期并标警示`() {
        val q = SubscriptionQuotaUi.from(profile(total = 100, expireAt = 10L), 20_000L)!!
        assertTrue(q.expired)
        assertTrue(q.warn)
        assertEquals("已到期 · 已用 0%", q.summary())
    }

    @Test
    fun `百分比向下取整并封顶`() {
        assertEquals(
            0,
            SubscriptionQuotaUi.from(profile(download = 1, total = 200), 0L)!!.usedPercent,
        )
        // 已用超过 total（机场头偶尔给错）也封在 100
        assertEquals(
            100,
            SubscriptionQuotaUi.from(profile(download = 999, total = 100), 0L)!!.usedPercent,
        )
    }
}
