package com.callacat.ourplay

import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

/**
 * 需要绕开 TUN 的 IP 白名单。
 *
 * 背景（真机实测）：Android 上 **VPN 应用自身的流量无法通过 addDisallowedApplication /
 * 反向白名单排除**（两种策略都试过，egress 直连 1.1.1.1 仍超时），而 VPN 客户端普遍用
 * `VpnService.protect(fd)` 逐 socket 处理——我们的 Go 内核是独立进程，没法 protect。
 *
 * 绕过办法：把内核真正要连的地址（各地区节点 IP、api/接口域名解析出的 IP）用
 * `Builder.excludeRoute` 从 TUN 路由里摘出去。这样即使 UID 仍被 VPN 捕获，
 * 这些目标的包也会因最长前缀匹配走物理网络，内核就能正常出网、隧道不再自环。
 */
object VpnBypass {
    private val ips = ConcurrentHashMap.newKeySet<String>()

    /** 节点 / 接口地址，来自地区探活结果。 */
    fun add(ip: String?) {
        if (ip.isNullOrBlank()) return
        val trimmed = ip.trim()
        // 只接受 IPv4/IPv6 字面量，避免把域名塞进路由表
        if (trimmed.any { it.isLetter() && it != ':' }) return
        ips.add(trimmed)
    }

    fun addAll(list: Collection<String>) = list.forEach { add(it) }

    /** 解析域名并登记（api.ourplay.com.cn、zs 接口等）。阻塞调用，放 IO 线程。 */
    fun seedHosts(hosts: Collection<String>) {
        hosts.forEach { host ->
            runCatching {
                InetAddress.getAllByName(host).forEach { addr ->
                    ips.add(addr.hostAddress ?: return@forEach)
                }
            }
        }
    }

    /** 输出 /32 与 /24 两种前缀：节点每 15 分钟会轮换，/24 能覆盖同段新节点。 */
    fun snapshot(): List<String> {
        val out = LinkedHashSet<String>()
        ips.forEach { ip ->
            out.add("$ip/32")
            val parts = ip.split('.')
            if (parts.size == 4) out.add("${parts[0]}.${parts[1]}.${parts[2]}.0/24")
        }
        return out.toList()
    }
}
