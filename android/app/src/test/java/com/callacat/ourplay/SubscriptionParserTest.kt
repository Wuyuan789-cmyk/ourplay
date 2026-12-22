package com.callacat.ourplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * 订阅解析的不变量：三种机场常见格式都必须能解出 SS 节点，
 * 且非 SS 协议要被统计为 skipped 而不是静默丢弃或解析成错误节点。
 */
class SubscriptionParserTest {

    private fun b64(s: String): String = Base64.getEncoder().encodeToString(s.toByteArray())

    /** ss://base64(aes-256-gcm:pass)@host:port#name（SIP002 形态）。 */
    private fun ssUri(userPass: String, host: String, port: Int, name: String): String {
        val userInfo = Base64.getEncoder().encodeToString(userPass.toByteArray()).trimEnd('=')
        return "ss://$userInfo@$host:$port#${java.net.URLEncoder.encode(name, "UTF-8")}"
    }

    @Test
    fun `base64 列表格式`() {
        val list = listOf(
            ssUri("aes-256-gcm:pw1", "1.1.1.1", 443, "香港01"),
            ssUri("aes-256-gcm:pw2", "2.2.2.2", 8443, "日本02"),
            "vmess://eyJhZGQiOiIzLjMuMy4zIn0=",
        ).joinToString("\n")
        val parsed = SubscriptionParser.parse(b64(list), "一元机场")
        assertNotNull("base64 列表应能识别", parsed)
        assertEquals("应解出 2 个 SS 节点", 2, parsed!!.nodes.size)
        assertEquals("vmess 应计入 skipped", 1, parsed.skipped)
        assertEquals("1.1.1.1", parsed.nodes[0].host)
        assertEquals(443, parsed.nodes[0].port)
        assertEquals("pw1", parsed.nodes[0].password)
        assertTrue("备注名应加前缀", parsed.nodes[0].name.startsWith("一元机场·"))
    }

    @Test
    fun `明文列表格式`() {
        val text = ssUri("aes-256-gcm:pw", "5.5.5.5", 8388, "node-a")
        val parsed = SubscriptionParser.parse(text, "")
        assertNotNull(parsed)
        assertEquals(1, parsed!!.nodes.size)
        assertEquals("5.5.5.5", parsed.nodes[0].host)
        assertEquals(8388, parsed.nodes[0].port)
    }

    @Test
    fun `clash yaml 块式与行内混排`() {
        val yaml = """
            port: 7890
            proxies:
              - name: "香港-A"
                type: ss
                server: 6.6.6.6
                port: 443
                cipher: aes-256-gcm
                password: "pa"
              - {name: 日本-B, type: ss, server: 7.7.7.7, port: 8443, cipher: aes-128-gcm, password: pb}
              - name: trojan-c
                type: trojan
                server: 8.8.8.8
                port: 443
                password: pc
            proxy-groups:
              - name: auto
        """.trimIndent()
        val parsed = SubscriptionParser.parse(yaml, "机场X")
        assertNotNull("Clash YAML 应能识别", parsed)
        // trojan 现在也会保留（原样 YAML 交给内核），不再计入跳过
        assertEquals("块式 + 行内两个 SS + trojan", 3, parsed!!.nodes.size)
        assertEquals("没有节点被丢弃", 0, parsed.skipped)
        assertTrue("trojan 协议保留", parsed.nodes.any { it.protocol == "trojan" })
        val block = parsed.nodes.first { it.host == "6.6.6.6" }
        assertEquals("香港-A", block.name.removePrefix("机场X·"))
        assertEquals("pa", block.password)
        val inline = parsed.nodes.first { it.host == "7.7.7.7" }
        assertEquals(8443, inline.port)
        assertEquals("aes-128-gcm", inline.method)
    }

    @Test
    fun `无法识别的内容返回 null`() {
        assertEquals(null, SubscriptionParser.parse("hello world", "x"))
    }

    @Test
    fun `去重同一 host_port`() {
        val uri = ssUri("aes-256-gcm:pw", "9.9.9.9", 443, "dup")
        val parsed = SubscriptionParser.parse("$uri\n$uri", "")
        assertEquals("同一 addr 只保留一条", 1, parsed!!.nodes.size)
    }
}
