package dev.shizzi

import java.net.DatagramPacket
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * mDNS 设备名监听（跑在 shell 进程里）。
 *
 * MIUI/HyperOS 的热点 dnsmasq 带 --dhcp-ignore-names 且不写租约文件，DHCP 路线拿不到
 * 主机名；Apple/Windows 客户端连上热点后会持续组播 mDNS（_companion-link/_airplay/
 * workstation 等），从报文里解析「<设备名>.local」并按报文源 IP 映射，供设备表显示
 * 真实名字。Android 客户端大多不播 mDNS，此时仍回退 MAC OUI 猜测。
 */
object MdnsPeerNames {
    private const val GROUP = "224.0.0.251"
    private const val PORT = 5353
    private const val ENTRY_TTL_MS = 10 * 60 * 1000L

    /** ip → (设备名, 最后听到时间)。 */
    private val names = ConcurrentHashMap<String, Pair<String, Long>>()

    @Volatile private var running = false
    @Volatile private var socket: MulticastSocket? = null
    private var worker: Thread? = null

    fun start() {
        if (running) return
        running = true
        worker = thread(isDaemon = true, name = "mdns-names") { listen() }
    }

    fun stop() {
        running = false
        // close 会唤醒阻塞在 receive 上的监听线程
        socket?.close()
        worker = null
        names.clear()
    }

    /** 未过期的 ip → 设备名；没听到过（或已过期）返回 null。 */
    fun nameOf(ip: String, now: Long = System.currentTimeMillis()): String? {
        val (name, at) = names[ip] ?: return null
        return if (now - at <= ENTRY_TTL_MS) name else null
    }

    private fun listen() {
        val s = runCatching {
            MulticastSocket(null).also { sock ->
                sock.reuseAddress = true
                sock.bind(InetSocketAddress(PORT))
            }
        }.getOrNull() ?: run {
            SessionLog.warn("mdns: port $PORT unavailable; device names disabled")
            running = false
            return
        }
        socket = s
        try {
            val group = InetAddress.getByName(GROUP)
            // 热点子网与家庭网都加入组播组：按报文源 IP 区分，多余的名字不会进设备表
            val joined = runCatching {
                Collections.list(NetworkInterface.getNetworkInterfaces())
                    .filter { it.isUp && !it.isLoopback && it.supportsMulticast() }
                    .onEach { s.joinGroup(InetSocketAddress(group, PORT), it) }
                    .joinToString { it.name }
            }.getOrDefault("")
            SessionLog.info("mdns: listening on [$joined]")
            val buf = ByteArray(1500)
            while (running) {
                val packet = DatagramPacket(buf, buf.size)
                if (runCatching { s.receive(packet) }.isFailure) break
                val ip = packet.address?.hostAddress ?: continue
                val heard = parseNames(packet.data, packet.length)
                if (heard.isNotEmpty()) names[ip] = heard.first() to System.currentTimeMillis()
            }
        } finally {
            runCatching { s.close() }
            socket = null
        }
    }

    /**
     * 解析一个 mDNS 报文里出现的设备名：收集所有记录名与 PTR 的 rdata 名，
     * 形如「名字.local」且首 label 不以 _ 开头（跳过服务名）。
     * 纯函数（无副作用、无 IO），单测覆盖压缩指针、服务名跳过与坏包。
     */
    fun parseNames(data: ByteArray, length: Int): List<String> {
        if (length < 12 || length > data.size) return emptyList()
        val questions = u16(data, 4)
        val answers = u16(data, 6)
        val authorities = u16(data, 8)
        val additionals = u16(data, 10)
        var offset = 12
        repeat(questions) {
            val (_, after) = readName(data, offset, length) ?: return emptyList()
            offset = after + 4 // TYPE + CLASS
            if (offset > length) return emptyList()
        }
        val found = LinkedHashSet<String>()
        repeat(answers + authorities + additionals) {
            val (name, after) = readName(data, offset, length) ?: return found.toList()
            offset = after
            if (offset + 10 > length) return found.toList()
            val type = u16(data, offset)
            offset += 8 // TYPE + CLASS + TTL
            val rdlen = u16(data, offset)
            offset += 2
            if (offset + rdlen > length) return found.toList()
            if (type == 12) {
                // PTR 的 rdata 本身是个名字，实例名（设备名）在 rdata 里而不是记录名里
                readName(data, offset, offset + rdlen)?.let { (rname, _) -> collectName(rname, found) }
            }
            collectName(name, found)
            offset += rdlen
        }
        return found.toList()
    }

    /** 「Johns-iPhone.local」/「Johns-iPhone._airplay._tcp.local」→ Johns-iPhone；服务名丢弃。 */
    private fun collectName(name: String, out: MutableSet<String>) {
        val n = name.trimEnd('.')
        if (!n.endsWith(".local")) return
        val first = n.substringBefore('.')
        if (first.isBlank() || first.startsWith("_")) return
        out += first
    }

    private fun u16(data: ByteArray, at: Int): Int =
        ((data[at].toInt() and 0xFF) shl 8) or (data[at + 1].toInt() and 0xFF)

    /** 读一个 DNS 名（支持 0xC0 压缩指针），返回 (名字, 记录里名字结束后的偏移)。 */
    private fun readName(data: ByteArray, from: Int, limit: Int): Pair<String, Int>? {
        val labels = StringBuilder()
        var offset = from
        var jumped = false
        var next = -1
        var hops = 0
        while (true) {
            if (offset < 0 || offset >= limit || hops++ > 64) return null
            when (val len = data[offset].toInt() and 0xFF) {
                0 -> {
                    if (!jumped) next = offset + 1
                    return labels.toString() to next
                }
                // 0xC0 开头的压缩指针：跳到报文前段已有的 label 序列
                in 0xC0..0xFF -> {
                    if (offset + 1 >= limit) return null
                    if (!jumped) next = offset + 2
                    offset = ((len and 0x3F) shl 8) or (data[offset + 1].toInt() and 0xFF)
                    jumped = true
                }
                else -> {
                    if (offset + 1 + len > limit) return null
                    if (labels.isNotEmpty()) labels.append('.')
                    labels.append(String(data, offset + 1, len, Charsets.UTF_8))
                    offset += 1 + len
                }
            }
        }
    }
}
