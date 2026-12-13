package com.callacat.ourplay

import android.content.Context
import java.net.InetSocketAddress
import java.net.Proxy

/**
 * Java 侧出网辅助（订阅 / 推荐源抓取用）。
 *
 * 为什么需要：Android 12 及以下没有 `VpnService.excludeRoute`（API 33 才有），
 * TUN 起来后本进程的 UDP DNS 会被自己的 TUN 吃掉（hev 不转发 UDP）→ 域名解析失败。
 * 解决办法是把这类抓取交给内核的 SOCKS5：SOCKS5 支持 ATYP=3（域名），
 * 由内核在远端解析，绕开本机 DNS。
 *
 * VPN 未运行时（没有 TUN）直连即可，本机 DNS 正常。
 */
object TunnelFetch {

    /** 内核 SOCKS5 的本地端口；内核没在跑时返回 null（调用方直连）。 */
    fun localSocksPort(ctx: Context): Int? {
        if (!OurplayRuntime.running) return null
        return if (ConnMode.mode(ctx) == ConnMode.MODE_PORT) {
            ConnMode.port(ctx)
        } else {
            OurplayRuntime.VPN_PORT
        }
    }

    /** 给 URL.openConnection 用的 SOCKS 代理；内核没在跑时返回 null。 */
    fun proxyOrNull(ctx: Context): Proxy? =
        localSocksPort(ctx)?.let { Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", it)) }
}
