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
            "hysteria2://pw@4.4.4.4:443",
        ).joinToString("\n")
        val parsed = SubscriptionParser.parse(text, "")
        assertNotNull(parsed)
        // hysteria2 的 URI 现在会被解析，不再计入跳过
        assertEquals("2 个可用（ss + hysteria2）", 2, parsed!!.nodes.size)
        assertEquals("2 个被跳过", 2, parsed.skipped)
        assertEquals("vmess 2 个（缺 port/id）", 2, parsed.skippedProtocols["vmess"])
        assertNull("hysteria2 不再被跳过", parsed.skippedProtocols["hysteria2"])
    }

    @Test
    fun `vless 基础形态与参数`() {
        val node = SubscriptionParser.parseVlessUri(
            "vless://b831381d-6324-4d53-ad4f-8cda48b30811@example.com:443" +
                "?encryption=none&security=tls&sni=cdn.example.com&type=ws&host=h.example.com&path=%2Fws&allowInsecure=1#VLESS-01",
        )
        assertNotNull(node)
        assertEquals("vless", node!!.protocol)
        assertEquals("b831381d-6324-4d53-ad4f-8cda48b30811", node.password)
        assertEquals("example.com", node.host)
        assertEquals(443, node.port)
        assertEquals("cdn.example.com", node.sni)
        assertEquals("ws", node.net)
        assertEquals("h.example.com", node.hostHdr)
        assertEquals("/ws", node.path)
        assertTrue(node.insecure)
        assertTrue(node.tls)
    }

    @Test
    fun `vless reality 与 flow 解析`() {
        val node = SubscriptionParser.parseVlessUri(
            "vless://b831381d-6324-4d53-ad4f-8cda48b30811@example.com:443?security=reality" +
                "&sni=www.microsoft.com&flow=xtls-rprx-vision&fp=chrome&pbk=abc123&sid=deadbeef&type=tcp#R",
        )
        assertNotNull(node)
        assertEquals("reality", node!!.security)
        assertEquals("xtls-rprx-vision", node.flow)
        assertEquals("chrome", node.fp)
        assertEquals("abc123", node.pbk)
        assertEquals("deadbeef", node.sid)
        assertEquals("www.microsoft.com", node.sni)
    }

    @Test
    fun `vmess 基础形态`() {
        val json = """{"v":"2","ps":"VM-01","add":"2.2.2.2","port":"443","id":"b831381d-6324-4d53-ad4f-8cda48b30811","aid":"0","scy":"auto","net":"tcp","tls":"tls","sni":"s.example.com"}"""
        val b64 = java.util.Base64.getEncoder().encodeToString(json.toByteArray())
        val node = SubscriptionParser.parseVmessUri("vmess://$b64")
        assertNotNull(node)
        assertEquals("vmess", node!!.protocol)
        assertEquals("2.2.2.2", node.host)
        assertEquals(443, node.port)
        assertEquals("b831381d-6324-4d53-ad4f-8cda48b30811", node.password)
        assertEquals("auto", node.scy)
        assertTrue(node.tls)
        assertEquals("s.example.com", node.sni)
    }

    @Test
    fun `parseLenient 支持 vless 与 vmess`() {
        val vless = "vless://uuid@4.4.4.4:443?security=tls&sni=a.com#v"
        val vmessJson = """{"v":"2","ps":"m","add":"5.5.5.5","port":443,"id":"uuid2","aid":0,"scy":"auto","net":"tcp"}"""
        val vmess = "vmess://" + java.util.Base64.getEncoder().encodeToString(vmessJson.toByteArray())
        val list = SubscriptionParser.parseLenient("$vless\n$vmess")
        assertEquals(2, list.size)
        assertEquals("vless", list[0].protocol)
        assertEquals("vmess", list[1].protocol)
    }
    @Test
    fun `hysteria v1 URI 解析为 mihomo 配置`() {
        val parsed = SubscriptionParser.parse(
            "hysteria://5.6.7.8:443/?auth=pw123&peer=sni.example.com&upmbps=50&downmbps=200&alpn=h3&insecure=1&obfs=salamander&obfs-param=obsecret&protocol=wechat-video#HY1",
            "",
        )
        assertNotNull(parsed)
        assertEquals(1, parsed!!.nodes.size)
        val n = parsed.nodes.first()
        assertEquals("hysteria", n.protocol)
        assertEquals("5.6.7.8", n.host)
        assertEquals(443, n.port)
        assertEquals("pw123", n.password)
        val raw = n.raw!!
        assertTrue(raw.contains("type: hysteria"))
        assertTrue(raw.contains("auth-str: pw123"))
        assertTrue(raw.contains("up: 50 Mbps"))
        assertTrue(raw.contains("down: 200 Mbps"))
        assertTrue(raw.contains("sni: sni.example.com"))
        assertTrue(raw.contains("alpn: [h3]"))
        assertTrue(raw.contains("skip-cert-verify: true"))
        assertTrue(raw.contains("obfs: obsecret"))
        assertTrue(raw.contains("protocol: wechat-video"))
    }

    @Test
    fun `hysteria v1 缺省带宽默认 100 Mbps`() {
        val parsed = SubscriptionParser.parse("hysteria://1.2.3.4:8443", "")
        assertNotNull(parsed)
        assertEquals(1, parsed!!.nodes.size)
        assertTrue(parsed.nodes[0].raw!!.contains("up: 100 Mbps"))
        assertTrue(parsed.nodes[0].raw!!.contains("down: 100 Mbps"))
    }

    @Test
    fun `anytls URI 解析为 mihomo 配置`() {
        val parsed = SubscriptionParser.parse(
            "anytls://secretpw@9.9.9.9:8443/?sni=t.example.com&insecure=1&udp=1&fp=chrome#AT1",
            "",
        )
        assertNotNull(parsed)
        assertEquals(1, parsed!!.nodes.size)
        val n = parsed.nodes.first()
        assertEquals("anytls", n.protocol)
        assertEquals("9.9.9.9", n.host)
        assertEquals(8443, n.port)
        assertEquals("secretpw", n.password)
        val raw = n.raw!!
        assertTrue(raw.contains("type: anytls"))
        assertTrue(raw.contains("password: secretpw"))
        assertTrue(raw.contains("sni: t.example.com"))
        assertTrue(raw.contains("skip-cert-verify: true"))
        assertTrue(raw.contains("udp: true"))
        assertTrue(raw.contains("client-fingerprint: chrome"))
    }

    @Test
    fun `anytls 无密码跳过`() {
        val parsed = SubscriptionParser.parse("anytls://8.8.8.8:443#nope", "")
        assertNotNull(parsed)
        assertEquals(0, parsed!!.nodes.size)
        assertEquals(1, parsed.skipped)
        assertEquals(1, parsed.skippedProtocols["anytls"])
    }
}
