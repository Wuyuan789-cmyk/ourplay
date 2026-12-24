package com.callacat.ourplay

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings
import java.net.NetworkInterface

/**
 * DNS 泄漏自查：验证「其它应用的明文 DNS 是否全部进入隧道、由内核接管」。
 *
 * 不依赖第三方测漏服务，全部用本机可观测的状态判定：
 * 1) VPN 在跑且存在 TUN 接口；
 * 2) 系统里存在已登记 DNS 的 VPN 网络（其它应用默认走它）；
 * 3) 系统「私人 DNS」（DoT）只提示不判失败：它走 853 加密端口，不经 any:53 劫持，
 *    但连接本身仍按路由进隧道，运营商看不到明文。
 *
 * 本 App 自身被排除在 TUN 外（见 OurplayVpnService 的 addDisallowedApplication），
 * 两个观测限制：从本进程看 activeNetwork 永远是底层网络，只能枚举 allNetworks 找
 * VPN 网络；也无法从本进程发一个「穿过 TUN 的 53 端口包」实测劫持——能证明的是
 * 「其它应用的系统解析确实进了 VPN 网络」。
 */
object DnsLeakCheck {

    data class Result(
        val ok: Boolean,
        val summary: String,
        val detail: String,
    )

    fun run(ctx: Context): Result = runCatching { doRun(ctx) }
        .getOrElse { e -> Result(false, "检测异常", e.javaClass.simpleName) }

    private fun doRun(ctx: Context): Result {
        if (ConnMode.mode(ctx) == ConnMode.MODE_PORT) {
            return Result(
                true,
                "端口模式：系统 DNS 不经代理",
                "仅端口模式只给显式配置代理的应用开 SOCKS5 口，不接管系统 DNS——这是端口模式的设计，" +
                    "要用 DNS 接管请切回 VPN 模式。",
            )
        }
        if (!OurplayVpnService.isRunning) {
            return Result(
                false,
                "未连接：无法检测",
                "VPN 未连接时，应用的明文 DNS 直连运营商（可被记录）。连接后再测。",
            )
        }
        val lines = mutableListOf<String>()
        val tun = NetworkInterface.getNetworkInterfaces().asSequence()
            .filter { it.isUp }
            .firstOrNull { it.name.startsWith("tun") }
        if (tun == null) {
            return Result(
                false,
                "有风险：没有 TUN 接口",
                "VPN 显示运行中，但系统里找不到 TUN 接口，流量（含 DNS）可能没进隧道。" +
                    "通常是隧道异常残留，试试断开重连。",
            )
        }
        lines += "TUN 接口：${tun.name} 已建立"

        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        // 本进程被排除在 VPN 外，activeNetwork 是底层网络；VPN 网络只能枚举找
        val vpnNet = cm?.allNetworks
            ?.firstOrNull { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
        if (vpnNet == null) {
            return Result(
                false,
                "有风险：找不到 VPN 网络",
                "系统里没有已登记的 VPN 网络，其它应用的 DNS 会绕过隧道直连运营商。" +
                    "通常是隧道异常残留，试试断开重连。",
            )
        }
        lines += "VPN 网络：已登记"
        val lp = cm.getLinkProperties(vpnNet)
        val dns = lp?.dnsServers.orEmpty().joinToString("、") { it.hostAddress ?: "?" }
        if (dns.isBlank()) {
            return Result(
                false,
                "有风险：VPN 未登记 DNS",
                "VPN 网络存在但没有登记 DNS，系统解析器可能回落到运营商 DNS。试试断开重连。",
            )
        }
        lines += "系统 DNS：$dns（VPN 登记，进隧道由内核接管）"
        lines += privateDnsLine(ctx)

        return Result(true, "无泄漏迹象", lines.joinToString("\n"))
    }

    /**
     * 私人 DNS 的键是 hidden API（Settings.Global.PRIVATE_DNS_MODE），只能用字面量读。
     * off = 明文 53 全部进隧道被劫持；hostname = 用户指定的 DoT（加密，不经劫持）。
     */
    private fun privateDnsLine(ctx: Context): String {
        val mode = Settings.Global.getString(ctx.contentResolver, "private_dns_mode")
        return when (mode) {
            "off" -> "私人 DNS：关闭（明文 DNS 全部进隧道被劫持）"
            "hostname" -> {
                val host = Settings.Global.getString(ctx.contentResolver, "private_dns_specifier").orEmpty()
                "私人 DNS：$host（加密 DNS 不经劫持，但连接仍进隧道出网，运营商看不到明文）"
            }
            else -> "私人 DNS：自动（可用加密时用加密；加密查询同样经隧道出网）"
        }
    }
}
