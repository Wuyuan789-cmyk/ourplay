package com.callacat.ourplay

import android.content.Context
import java.io.File

/**
 * 分流模式：
 * - Global：全部走节点（默认，行为与之前一致）
 * - Rule：内置「国内 IP 段直连」，其余走节点（只做 IP 级，域名规则需要 fake-ip，未做）
 * - Direct：全部直连（调试用，等于关掉代理但仍然占用 TUN）
 */
enum class RouteMode(val key: String, val label: String, val desc: String) {
    Global("global", "全局代理", "所有流量走节点（默认）"),
    Rule("rule", "规则分流", "国内 IP 直连，其余走节点"),
    Direct("direct", "全部直连", "调试用：不走节点");

    companion object {
        fun of(key: String?): RouteMode = entries.firstOrNull { it.key == key } ?: Global
    }
}

object RouteConfig {

    private const val PREF_MODE = "route_mode"
    private const val RULES_FILE = "route-rules.txt"

    /**
     * 内置的国内 IP 段（精简版，覆盖三大运营商与主要 IDC/CDN 大头）。
     * 不是完整 GeoIP：漏判的国内地址会走节点（多消耗流量，但不影响可用性）；
     * 误判的境外地址会直连（可能影响访问）。
     */
    private val CN_CIDRS = listOf(
        "1.0.1.0/24", "1.2.0.0/16", "1.24.0.0/13", "14.0.0.0/12", "27.0.0.0/8",
        "36.0.0.0/10", "39.0.0.0/11", "42.0.0.0/12", "49.0.0.0/12", "58.0.0.0/11",
        "59.32.0.0/13", "60.0.0.0/11", "61.0.0.0/11", "101.0.0.0/10", "106.0.0.0/10",
        "110.0.0.0/10", "111.0.0.0/10", "112.0.0.0/10", "113.0.0.0/12", "114.0.0.0/10",
        "115.0.0.0/11", "116.0.0.0/10", "117.0.0.0/10", "118.0.0.0/10", "119.0.0.0/10",
        "120.0.0.0/10", "121.0.0.0/10", "122.0.0.0/10", "123.0.0.0/11", "124.0.0.0/11",
        "125.0.0.0/11", "139.196.0.0/14", "140.75.0.0/16", "144.7.0.0/16", "150.115.0.0/16",
        "153.0.0.0/12", "157.0.0.0/12", "159.226.0.0/16", "161.207.0.0/16", "171.0.0.0/12",
        "175.0.0.0/11", "180.0.0.0/10", "182.0.0.0/10", "183.0.0.0/10", "202.96.0.0/12",
        "203.0.0.0/16", "210.0.0.0/11", "211.0.0.0/12", "218.0.0.0/11", "219.0.0.0/12",
        "220.0.0.0/11", "221.0.0.0/12", "222.0.0.0/11", "223.0.0.0/11",
    )

    fun mode(ctx: Context): RouteMode = RouteMode.of(ctx.getSharedPreferences("ourplay", Context.MODE_PRIVATE)
        .getString(PREF_MODE, null))

    fun setMode(ctx: Context, mode: RouteMode) {
        ctx.getSharedPreferences("ourplay", Context.MODE_PRIVATE).edit()
            .putString(PREF_MODE, mode.key).apply()
    }

    /** 生成规则文件并返回路径；Global 模式返回 null（不传 -rules）。 */
    fun prepareRulesFile(ctx: Context, mode: RouteMode): String? {
        if (mode != RouteMode.Rule) return null
        val f = File(ctx.filesDir, RULES_FILE)
        val sb = StringBuilder()
        sb.append("# 内置国内 IP 段直连（精简版）\n")
        CN_CIDRS.forEach { sb.append("IP-CIDR,$it,DIRECT\n") }
        f.writeText(sb.toString())
        return f.absolutePath
    }
}
