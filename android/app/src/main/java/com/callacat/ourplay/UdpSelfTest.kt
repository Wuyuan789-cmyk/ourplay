package com.callacat.ourplay

import java.io.DataInputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.math.roundToInt

/**
 * UDP 端到端自检：完全走「内核的 SOCKS5 UDP 中继」这条真实链路。
 *
 *   本测试 --UDP ASSOCIATE--> 内核 127.0.0.1:1080 --SS UDP--> 节点 --UDP--> 8.8.8.8:53
 *
 * 收到 DNS 应答即说明：内核 UDP 中继 + 节点侧 UDP 转发都通。
 * （注意：它不覆盖 hev 的 TUN→SOCKS 那一段，那一段只有真实 App 流量才能验证。）
 */
object UdpSelfTest {

    data class Result(
        val ok: Boolean,
        val rttMs: Long,
        val detail: String,
    )

    private const val SOCKS_HOST = "127.0.0.1"
    private const val SOCKS_PORT = 1080
    private const val DNS_SERVER = "8.8.8.8"
    private const val DNS_PORT = 53
    private const val QUERY_NAME = "example.com"
    private const val TIMEOUT_MS = 4500

    fun run(): Result = runCatching { doRun() }
        .getOrElse { e -> Result(false, 0, "异常：${e.javaClass.simpleName} ${e.message ?: ""}".trim()) }

    private fun doRun(): Result {
        Socket().use { ctl ->
            ctl.connect(InetSocketAddress(SOCKS_HOST, SOCKS_PORT), TIMEOUT_MS)
            ctl.soTimeout = TIMEOUT_MS
            val out = ctl.getOutputStream()
            val inp = DataInputStream(ctl.getInputStream())

            // 1) 握手：无认证
            out.write(byteArrayOf(5, 1, 0)); out.flush()
            val greeting = ByteArray(2).also { inp.readFully(it) }
            if (greeting[0].toInt() != 5 || greeting[1].toInt() != 0) {
                return Result(false, 0, "SOCKS5 握手被拒（${greeting.contentToString()}）")
            }

            // 2) UDP ASSOCIATE
            out.write(byteArrayOf(5, 3, 0, 1, 0, 0, 0, 0, 0, 0)); out.flush()
            val rep = ByteArray(10).also { inp.readFully(it) }
            if (rep[1].toInt() != 0) {
                return Result(false, 0, "UDP ASSOCIATE 被拒 REP=${rep[1].toInt()}")
            }
            val relayIp = InetAddress.getByAddress(byteArrayOf(rep[4], rep[5], rep[6], rep[7]))
            val relayPort = ((rep[8].toInt() and 0xFF) shl 8) or (rep[9].toInt() and 0xFF)

            // 3) 通过中继发一个 DNS 查询
            val query = buildDnsQuery(QUERY_NAME, id = 0x4F50)
            val hdr = socksUdpHeader(InetAddress.getByName(DNS_SERVER), DNS_PORT)
            val payload = hdr + query

            DatagramSocket().use { udp ->
                udp.soTimeout = TIMEOUT_MS
                val started = System.currentTimeMillis()
                udp.send(
                    DatagramPacket(
                        payload, payload.size,
                        InetAddress.getByName(SOCKS_HOST), relayPort,
                    ),
                )
                val buf = ByteArray(1500)
                val pkt = DatagramPacket(buf, buf.size)
                udp.receive(pkt)
                val rtt = System.currentTimeMillis() - started
                if (pkt.length < 10 + 12) {
                    return Result(false, rtt, "回包过短 ${pkt.length}B")
                }
                // 跳过 SOCKS5 UDP 头（ATYP=1 时 10B）
                val off = 3 + 1 + 4 + 2
                if (pkt.length < off + 12) return Result(false, rtt, "DNS 应答过短")
                val id = ((buf[off].toInt() and 0xFF) shl 8) or (buf[off + 1].toInt() and 0xFF)
                val anCount = ((buf[off + 6].toInt() and 0xFF) shl 8) or (buf[off + 7].toInt() and 0xFF)
                if (id != 0x4F50) return Result(false, rtt, "DNS 事务 ID 不匹配（id=$id）")
                if (anCount <= 0) return Result(false, rtt, "DNS 无应答记录（ANCOUNT=0）")
                return Result(true, rtt, "UDP 通：DNS $QUERY_NAME 解析成功，${rtt}ms，答案 ${anCount} 条")
            }
        }
    }

    /** SOCKS5 UDP 请求头：RSV(2) FRAG(1) + 地址 + 端口。 */
    private fun socksUdpHeader(addr: InetAddress, port: Int): ByteArray {
        val ip = addr.address
        val h = ByteArray(3 + 1 + ip.size + 2)
        h[0] = 0; h[1] = 0; h[2] = 0
        h[3] = if (ip.size == 4) 1 else 4
        System.arraycopy(ip, 0, h, 4, ip.size)
        h[4 + ip.size] = ((port shr 8) and 0xFF).toByte()
        h[5 + ip.size] = (port and 0xFF).toByte()
        return h
    }

    /** 最小 DNS 查询报文（A 记录，递归）。 */
    private fun buildDnsQuery(name: String, id: Int): ByteArray {
        val out = ArrayList<Byte>(64)
        out.add(((id shr 8) and 0xFF).toByte())
        out.add((id and 0xFF).toByte())
        out.add(0x01); out.add(0x00)          // flags: 标准查询、递归
        out.add(0); out.add(1)                // QDCOUNT=1
        out.add(0); out.add(0); out.add(0); out.add(0) // AN/NS/AR=0
        name.split('.').forEach { label ->
            out.add(label.length.toByte())
            label.toByteArray().forEach { out.add(it) }
        }
        out.add(0)                            // 结束符
        out.add(0); out.add(1)                // QTYPE=A
        out.add(0); out.add(1)                // QCLASS=IN
        return out.toByteArray()
    }
}
