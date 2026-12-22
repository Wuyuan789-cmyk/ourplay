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

    @Volatile
    private var cnCidrsCache: List<String>? = null

    fun mode(ctx: Context): RouteMode = RouteMode.of(ctx.getSharedPreferences("ourplay", Context.MODE_PRIVATE)
        .getString(PREF_MODE, null))

    fun setMode(ctx: Context, mode: RouteMode) {
        ctx.getSharedPreferences("ourplay", Context.MODE_PRIVATE).edit()
            .putString(PREF_MODE, mode.key).apply()
    }

    /**
     * 国内 IPv4 段全量表：APNIC delegated-apnic-latest 的 CN ipv4 分配，分解成 CIDR
     * 并合并相邻网段后存于 res/raw/cn_cidrs.txt（每行一条），首次读取后缓存。
     *
     * 这台 ROM 上 mihomo 的 DIRECT 拨号会被自己的 TUN 捕获而出不去，国内流量必须靠
     * excludeRoute 摘出 TUN、由系统直接发；mihomo 里的 IP-CIDR,DIRECT 规则只是兜底。
     * 所以这张表的完整性直接决定国内 App 能不能联网。
     */
    fun cnCidrs(ctx: Context): List<String> {
        cnCidrsCache?.let { return it }
        val list = ctx.resources.openRawResource(R.raw.cn_cidrs)
            .bufferedReader()
            .useLines { lines ->
                lines.map { it.trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("#") }
                    .toList()
            }
        cnCidrsCache = list
        return list
    }

    fun prepareRulesFile(ctx: Context, mode: RouteMode): String? {
        if (mode != RouteMode.Rule) return null
        val f = File(ctx.filesDir, RULES_FILE)
        val sb = StringBuilder()
        sb.append("# 内置国内 IP 段直连（APNIC 全量表）\n")
        cnCidrs(ctx).forEach { sb.append("IP-CIDR,$it,DIRECT\n") }
        f.writeText(sb.toString())
        return f.absolutePath
    }
}
