package com.callacat.ourplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 订阅数据层单元测试：Clash/Mihomo YAML 解析 + subscription-userinfo 响应头解析。 */
class ClashConfigParserTest {

    @Test
    fun `解析块式 ss 节点`() {
        val yaml = """
proxies:
  - name: "香港 01"
    type: ss
    server: hk.example.com
    port: 443
    cipher: aes-256-gcm
    password: "s3cret"
""".trimIndent()
        val r = ClashConfigParser.parse(yaml, "机场A")
        assertEquals(1, r.nodes.size)
        val n = r.nodes.first()
        assertEquals("ss", n.protocol)
        assertEquals("hk.example.com", n.host)
        assertEquals(443, n.port)
        assertEquals("s3cret", n.password)
        assertEquals("aes-256-gcm", n.method)
        assertEquals("机场A·香港 01", n.name)
    }

    @Test
    fun `解析行内式 ss 节点`() {
        val yaml = """
proxies:
  - {name: "JP", type: ss, server: jp.example.com, port: 8443, cipher: chacha20-ietf-poly1305, password: pw}
""".trimIndent()
        val r = ClashConfigParser.parse(yaml, "")
        assertEquals(1, r.nodes.size)
        assertEquals("JP", r.nodes.first().name)
        assertEquals("chacha20-ietf-poly1305", r.nodes.first().method)
    }

    @Test
    fun `解析 vmess 并映射 ws 与 tls`() {
        val yaml = """
proxies:
  - name: "VM"
    type: vmess
    server: vm.example.com
    port: 443
    uuid: 11111111-2222-3333-4444-555555555555
    alterId: 4
    cipher: auto
    tls: true
    servername: vm.example.com
    skip-cert-verify: true
    network: ws
    ws-opts:
      path: /ray
      headers:
        Host: cdn.example.com
""".trimIndent()
        val r = ClashConfigParser.parse(yaml, "")
        val n = r.nodes.first()
        assertEquals("vmess", n.protocol)
        assertEquals("11111111-2222-3333-4444-555555555555", n.password)
        assertEquals(4, n.aid)
        assertEquals("ws", n.net)
        assertEquals("/ray", n.path)
        assertEquals("cdn.example.com", n.hostHdr)
        assertTrue(n.tls)
        assertTrue(n.insecure)
        assertEquals("vm.example.com", n.sni)
    }

    @Test
    fun `解析 vless 的 reality 参数`() {
        val yaml = """
proxies:
  - name: "VL"
    type: vless
    server: vl.example.com
    port: 443
    uuid: uuid-1
    flow: xtls-rprx-vision
    servername: www.microsoft.com
    client-fingerprint: chrome
    reality-opts:
      public-key: PBK
      short-id: SID
""".trimIndent()
        val n = ClashConfigParser.parse(yaml, "").nodes.first()
        assertEquals("vless", n.protocol)
        assertEquals("xtls-rprx-vision", n.flow)
        assertEquals("reality", n.security)
        assertEquals("PBK", n.pbk)
        assertEquals("SID", n.sid)
        assertEquals("chrome", n.fp)
    }

    @Test
    fun `解析 trojan`() {
        val yaml = """
proxies:
  - name: "TJ"
    type: trojan
    server: tj.example.com
    port: 443
    password: "trojan-pw"
    sni: tj.example.com
    skip-cert-verify: true
""".trimIndent()
        val n = ClashConfigParser.parse(yaml, "").nodes.first()
        assertEquals("trojan", n.protocol)
        assertEquals("trojan-pw", n.password)
        assertEquals("tj.example.com", n.sni)
        assertTrue(n.insecure)
    }

    @Test
    fun `不支持的协议被计数而不是丢弃得无声无息`() {
        val yaml = """
proxies:
  - {name: "HY", type: hysteria2, server: a.com, port: 443, password: p}
  - {name: "TU", type: tuic, server: b.com, port: 443, password: p}
  - {name: "OK", type: ss, server: c.com, port: 443, cipher: aes-256-gcm, password: p}
""".trimIndent()
        val r = ClashConfigParser.parse(yaml, "")
        // 未建模的协议不再丢弃：只取展示字段，原始 YAML 留在 raw 里交给内核
        assertEquals(3, r.nodes.size)
        assertEquals(0, r.skipped)
        val hy = r.nodes.first { it.host == "a.com" }
        assertEquals("hysteria2", hy.protocol)
        assertNotNull("hysteria2 应保留原始 YAML", hy.raw)
    }

    @Test
    fun `缺关键字段的条目被跳过`() {
        val yaml = """
proxies:
  - {name: "NO-PW", type: ss, server: a.com, port: 443, cipher: aes-256-gcm}
  - {name: "OK", type: ss, server: b.com, port: 443, cipher: aes-256-gcm, password: p}
""".trimIndent()
        val r = ClashConfigParser.parse(yaml, "")
        assertEquals(1, r.nodes.size)
        assertEquals(1, r.skipped)
    }

    @Test
    fun `同地址节点去重`() {
        val yaml = """
proxies:
  - {name: "A", type: ss, server: a.com, port: 443, cipher: aes-256-gcm, password: p}
  - {name: "B", type: ss, server: a.com, port: 443, cipher: aes-256-gcm, password: q}
""".trimIndent()
        val r = ClashConfigParser.parse(yaml, "")
        assertEquals(1, r.nodes.size)
    }

    @Test
    fun `解析 proxy-providers`() {
        val yaml = """
proxy-providers:
  airport:
    type: http
    url: https://example.com/sub.yaml
    interval: 3600
proxies:
  - {name: "A", type: ss, server: a.com, port: 443, cipher: aes-256-gcm, password: p}
""".trimIndent()
        val r = ClashConfigParser.parse(yaml, "")
        assertEquals(1, r.providers.size)
        assertEquals("airport", r.providers.first().name)
        assertEquals("https://example.com/sub.yaml", r.providers.first().url)
        assertEquals(1, r.providers.first().intervalHours)
    }

    @Test
    fun `非 YAML 正文不抛异常`() {
        assertEquals(0, ClashConfigParser.parse("这不是 yaml {{{", "").nodes.size)
        assertEquals(0, ClashConfigParser.parse("", "").nodes.size)
    }

    @Test
    fun `vless tls false 不被强制成 TLS`() {
        val yaml = """
proxies:
  - name: "VL-plain"
    type: vless
    server: vl.example.com
    port: 80
    uuid: uuid-plain
    tls: false
""".trimIndent()
        val n = ClashConfigParser.parse(yaml, "").nodes.first()
        assertFalse("tls: false 必须保留", n.tls)
        assertEquals("none", n.security)
    }

    @Test
    fun `vless tls true 时 security 为 tls`() {
        val yaml = """
proxies:
  - name: "VL-tls"
    type: vless
    server: vl.example.com
    port: 443
    uuid: uuid-tls
    tls: true
""".trimIndent()
        val n = ClashConfigParser.parse(yaml, "").nodes.first()
        assertTrue(n.tls)
        assertEquals("tls", n.security)
    }

    @Test
    fun `trojan 的 tls 字段以配置为准且 security 恒为 tls`() {
        val yaml = """
proxies:
  - name: "TJ"
    type: trojan
    server: tj.example.com
    port: 443
    password: "tj-pw"
    tls: false
""".trimIndent()
        val n = ClashConfigParser.parse(yaml, "").nodes.first()
        assertFalse(n.tls)
        assertEquals("tls", n.security)
    }

    @Test
    fun `密码含引号不被破坏`() {
        val yaml = """
proxies:
  - name: "Q1"
    type: ss
    server: q1.example.com
    port: 8388
    cipher: aes-256-gcm
    password: "\"quoted-pw\""
  - name: "Q2"
    type: ss
    server: q2.example.com
    port: 8388
    cipher: aes-256-gcm
    password: "'single-pw'"
""".trimIndent()
        val r = ClashConfigParser.parse(yaml, "")
        assertEquals(2, r.nodes.size)
        assertEquals("\"quoted-pw\"", r.nodes[0].password)
        assertEquals("'single-pw'", r.nodes[1].password)
    }

    @Test
    fun `parseUserInfo 解析 subscription-userinfo 头`() {
        val m = parseUserInfo("upload=1234; download=5678; total=100000; expire=1735689600")
        assertEquals(1234L, m["upload"])
        assertEquals(5678L, m["download"])
        assertEquals(100000L, m["total"])
        assertEquals(1735689600L, m["expire"])
    }

    @Test
    fun `parseUserInfo 容错：缺失与非法项`() {
        assertEquals(emptyMap<String, Long>(), parseUserInfo(null))
        assertEquals(emptyMap<String, Long>(), parseUserInfo(""))
        val m = parseUserInfo("upload=abc; TOTAL=999; junk")
        assertEquals(0L, m["upload"])
        assertEquals(999L, m["total"])
        assertNull(m["download"])
        assertFalse(m.containsKey("junk"))
    }
}
