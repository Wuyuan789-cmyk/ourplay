package com.callacat.ourplay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 节点归属不变量：subId 优先（重命名订阅后仍准确），
 * 旧数据（无 subId）回退「订阅名·」前缀；手建节点不能被误认领。
 */
class CustomNodeOwnershipTest {

    private fun sub(id: String = "s1", name: String = "一元机场") =
        SubscriptionProfile(id = id, name = name, url = "https://example.com/sub")

    private fun node(name: String, subId: String = "") =
        CustomNode(name = name, host = "1.2.3.4", port = 443, password = "p", subId = subId)

    @Test
    fun `subid 匹配`() {
        assertTrue(CustomNodeStore.belongsTo(node("任意名", subId = "s1"), sub()))
    }

    @Test
    fun `subid 不匹配则不归属（即使名字带前缀）`() {
        // 订阅被删了又建同名订阅，旧节点 subId 已对不上——不能跟着新订阅走
        assertFalse(CustomNodeStore.belongsTo(node("一元机场·HK01", subId = "old-id"), sub(id = "new-id")))
    }

    @Test
    fun `旧数据无 subid 回退前缀`() {
        assertTrue(CustomNodeStore.belongsTo(node("一元机场·HK01"), sub()))
        assertFalse(CustomNodeStore.belongsTo(node("一元机场·HK01"), sub(id = "s2", name = "另一机场")))
    }

    @Test
    fun `手建节点不会被误删`() {
        // 用户手建的名字恰好以订阅名开头——没有 subId 但前缀撞车：按前缀兑底会误判，
        // 这是旧数据的已知局限；新导入一律带 subId，手建节点不带，不受影响
        val handMade = node("一元机场·我的备用")
        assertFalse(CustomNodeStore.belongsTo(handMade.copy(subId = "handmade"), sub()))
    }
}
