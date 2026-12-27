package dev.shizzi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/** mDNS 报文解析：名字提取、压缩指针、服务名跳过、坏包容忍。 */
class MdnsPeerNamesTest {

    private fun name(vararg labels: String): ByteArray {
        val out = ByteArrayOutputStream()
        labels.forEach { label ->
            val bytes = label.toByteArray(Charsets.UTF_8)
            out.write(bytes.size)
            out.write(bytes, 0, bytes.size)
        }
        out.write(0)
        return out.toByteArray()
    }

    private fun header(qd: Int, an: Int, ns: Int = 0, ar: Int = 0): ByteArray {
        // 12 字节 DNS 头：ID=0、FLAGS=0x8400（mDNS 应答）、四段计数
        val b = ByteArray(12)
        b[2] = 0x84.toByte(); b[3] = 0.toByte()
        b[4] = (qd shr 8).toByte(); b[5] = qd.toByte()
        b[6] = (an shr 8).toByte(); b[7] = an.toByte()
        b[8] = (ns shr 8).toByte(); b[9] = ns.toByte()
        b[10] = (ar shr 8).toByte(); b[11] = ar.toByte()
        return b
    }

    private fun u16(v: Int): ByteArray = byteArrayOf((v shr 8).toByte(), v.toByte())

    private fun record(n: ByteArray, type: Int, rdata: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(n, 0, n.size)
        out.write(u16(type), 0, 2)      // TYPE
        out.write(u16(1), 0, 2)        // CLASS IN
        out.write(u16(120), 0, 2)      // TTL（截断到 16 位，够用）
        out.write(u16(0), 0, 2)
        out.write(u16(rdata.size), 0, 2)
        out.write(rdata, 0, rdata.size)
        return out.toByteArray()
    }

    private fun packet(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach { out.write(it, 0, it.size) }
        return out.toByteArray()
    }

    @Test
    fun `A 记录里的 local 名字被提取`() {
        val p = packet(
            header(qd = 0, an = 1),
            record(name("Johns-iPhone", "local"), type = 1, rdata = byteArrayOf(10, 0, 0, 5)),
        )
        assertEquals(listOf("Johns-iPhone"), MdnsPeerNames.parseNames(p, p.size))
    }

    @Test
    fun `PTR 记录取 rdata 里的实例名而服务名被跳过`() {
        val rdata = name("Johns-iPhone", "_companion-link", "_tcp", "local")
        val p = packet(
            header(qd = 0, an = 1),
            record(name("_companion-link", "_tcp", "local"), type = 12, rdata = rdata),
        )
        assertEquals(listOf("Johns-iPhone"), MdnsPeerNames.parseNames(p, p.size))
    }

    @Test
    fun `压缩指针指向已有 label 序列`() {
        // 记录名 _airplay._tcp.local（偏移 12），PTR rdata 用指针 0xC00C 指回它前面
        // 再补一个实例 label：效果等价于 "Johns-iPad._airplay._tcp.local"
        val svc = name("_airplay", "_tcp", "local")
        // rdata 名字序列不带终止符，压缩指针直接接在 label 后：
        // "Johns-iPad" + 指针→12（_airplay._tcp.local）
        val rdata = packet(
            byteArrayOf(10) + "Johns-iPad".toByteArray(Charsets.UTF_8),
            byteArrayOf(0xC0.toByte(), 0x0C),
        )
        val p = packet(
            header(qd = 0, an = 1),
            record(svc, type = 12, rdata = rdata),
        )
        assertEquals(listOf("Johns-iPad"), MdnsPeerNames.parseNames(p, p.size))
    }

    @Test
    fun `question 段被跳过 additional 段也被收集`() {
        val p = packet(
            header(qd = 1, an = 0, ar = 1),
            packet(name("_services", "_dns-sd", "_udp", "local"), u16(12), u16(1)),
            record(name("DESKTOP-ABC123", "local"), type = 1, rdata = byteArrayOf(10, 0, 0, 9)),
        )
        assertEquals(listOf("DESKTOP-ABC123"), MdnsPeerNames.parseNames(p, p.size))
    }

    @Test
    fun `非 local 名字与坏包都返回空`() {
        val v4 = packet(
            header(qd = 0, an = 1),
            record(name("example", "com"), type = 1, rdata = byteArrayOf(1, 1, 1, 1)),
        )
        assertTrue(MdnsPeerNames.parseNames(v4, v4.size).isEmpty())
        assertTrue(MdnsPeerNames.parseNames(ByteArray(5), 5).isEmpty())
        assertTrue(MdnsPeerNames.parseNames(ByteArray(64), 64).isEmpty())
    }
}
