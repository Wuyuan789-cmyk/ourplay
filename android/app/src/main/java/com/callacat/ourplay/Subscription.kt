package com.callacat.ourplay

import java.net.HttpURLConnection
import java.net.URL

/**
 * 订阅拉取（只做网络）。解析逻辑在 [SubscriptionParser]：
 * 纯 JVM、无 Android 依赖，因此可以被单元测试覆盖。
 */
data class SubscriptionResult(
    val nodes: List<CustomNode>,
    val skipped: Int,
    val error: String? = null,
) {
    val ok: Boolean get() = error == null
}

object Subscription {

    private const val TIMEOUT_MS = 15000
    private const val UA = "ourplay/1.0 (Android) ClashforAndroid/2.5.12"

    fun fetch(url: String, tag: String, ctx: android.content.Context? = null): SubscriptionResult {
        val body = runCatching { download(url, ctx) }
            .getOrElse { return SubscriptionResult(emptyList(), 0, friendly(it)) }
        if (body.isBlank()) return SubscriptionResult(emptyList(), 0, "订阅内容为空")
        val parsed = SubscriptionParser.parse(body, tag)
            ?: return SubscriptionResult(emptyList(), 0, "无法识别的订阅格式")
        if (parsed.nodes.isEmpty()) {
            return SubscriptionResult(
                emptyList(),
                parsed.skipped,
                skipMessage(parsed),
            )
        }
        return SubscriptionResult(parsed.nodes, parsed.skipped)
    }

    private fun download(rawUrl: String, ctx: android.content.Context?): String {
        val proxy = ctx?.let { TunnelFetch.proxyOrNull(it) }
        val open = if (proxy != null) URL(rawUrl.trim()).openConnection(proxy)
        else URL(rawUrl.trim()).openConnection()
        val conn = (open as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Accept", "*/*")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun friendly(t: Throwable): String = when (t) {
        is java.net.UnknownHostException -> "域名解析失败"
        is java.net.SocketTimeoutException -> "连接超时"
        is java.io.IOException -> "网络错误：${t.message ?: t.javaClass.simpleName}"
        else -> t.message ?: t.javaClass.simpleName
    }
}

/** 按协议生成准确的跳过提示：Trojan/SS 已支持，其余（vmess 等）明确说明不支持。 */
private fun skipMessage(parsed: SubscriptionParser.Parsed): String {
    if (parsed.skipped == 0) return "订阅里没有可用节点"
    val groups = parsed.skippedProtocols.entries
        .sortedByDescending { it.value }
        .joinToString("、") { "${it.key} ${it.value} 个" }
    return if (groups.isEmpty()) {
        "订阅里 ${parsed.skipped} 个节点解析失败（格式不完整）"
    } else {
        "订阅里 $groups 暂不支持（本应用仅支持 Shadowsocks 与 Trojan）"
    }
}
