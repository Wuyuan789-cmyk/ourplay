package com.callacat.ourplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 额外单测：Trojan URI 解析与 cleanName 清洗。
 * Trojan 协议刚加完（5.4.0），这是它唯一的测试保险。
 */
class SubscriptionParserExtraTest {

    @Test
    fun `trojan 基础形态`() {
        val node = SubscriptionParser.parseTrojanUri(
            "trojan://secret@example.com:443#香港-01",
        )
        assertNotNull(node)
        assertEquals("secret", node!!.password)
        assertEquals("example.com", node.host)
        assertEquals(443, node.port)
        assertEquals("trojan", node.protocol)
        assertEquals("香港-01", node.name)
    }

    @Test
    fun `trojan 带 sni 与 allowInsecure`() {
        val node = SubscriptionParser.parseTrojanUri(
            "trojan://pw@example.com:8443?sni=t.example.com&allowInsecure=1#东京",
        )
        assertNotNull(node)
        assertEquals("t.example.com", node!!.sni)
        assertTrue("allowInsecure=1 应置 insecure", node.insecure)
    }

    @Test
    fun `trojan 密码带 URL 编码`() {
        val node = SubscriptionParser.parseTrojanUri(
            "trojan://pw%40x@example.com:443#节点",
        )
        assertNotNull(node)
        assertEquals("pw@x", node!!.password)
    }

    @Test
    fun `trojan 缺 @ 或端口非法返回 null`() {
        assertNull(SubscriptionParser.parseTrojanUri("trojan://nohostport"))
        assertNull(SubscriptionParser.parseTrojanUri("trojan://pw@host:0#x"))
    }

    @Test
    fun `cleanName 去机场前缀与截断`() {
        // cleanName 是 public，直接调用即可（不需要反射）
        assertEquals("ss-DE-1", SubscriptionParser.cleanName("@lwwwv2nodes.com| ss-DE-1"))
        assertEquals("香港节点", SubscriptionParser.cleanName("香港节点"))
        assertEquals(
            "123456789012345678…",
            SubscriptionParser.cleanName("12345678901234567890123456789"),
        )
        assertEquals("节点", SubscriptionParser.cleanName("   "))
    }

    @Test
    fun `跳过节点按协议分组统计`() {
        val ss = "ss://" + java.util.Base64.getEncoder()
            .encodeToString("aes-256-gcm:pw".toByteArray()).trimEnd('=') + "@1.1.1.1:443#ok"
        val text = listOf(
            ss,
            "vmess://eyJhZGQiOiIyLjIuMi4yIn0=",
            "vmess://eyJhZGQiOiIzLjMuMy4zIn0=",
            "vless://uuid@4.4.4.4:443",
        ).joinToString("\n")
        val parsed = SubscriptionParser.parse(text, "")
        assertNotNull(parsed)
        assertEquals("1 个可用", 1, parsed!!.nodes.size)
        assertEquals("3 个被跳过", 3, parsed.skipped)
        assertEquals("vmess 2 个", 2, parsed.skippedProtocols["vmess"])
        assertEquals("vless 1 个", 1, parsed.skippedProtocols["vless"])
    }
}
