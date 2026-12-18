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

/**
 * 订阅下载的结果（带响应头信息）。
 *
 * 机场普遍用 `subscription-userinfo` 头回传流量配额（upload/download/total/expire），
 * `content-disposition` 里的文件名就是订阅名——微型 FlClash 客户端要把这些显示出来。
 */
data class SubscriptionFetch(
    val body: String,
    val upload: Long = 0L,
    val download: Long = 0L,
    val total: Long = 0L,
    /** 到期时间（秒级 epoch），0 = 未知。 */
    val expireAt: Long = 0L,
    /** 响应头里建议的订阅名，空 = 没有。 */
    val suggestedName: String = "",
)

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
        return downloadDetailed(rawUrl, ctx).body
    }

    /**
     * 下载订阅并解析流量配额等响应头；失败时抛异常，由调用方捕获并写入 lastError。
     */
    fun fetchDetailed(url: String, ctx: android.content.Context?): SubscriptionFetch {
        try {
            return downloadDetailed(url.trim(), ctx)
        } catch (t: Throwable) {
            // 订阅链接常带 query token，而部分异常消息会包含完整 URL（如 MalformedURLException），
            // 对外只保留异常类型或 HTTP 状态码，避免泄漏进日志
            val msg = t.message
            val reason = if (t is IllegalStateException && msg != null && msg.startsWith("HTTP ")) {
                msg
            } else {
                t.javaClass.simpleName
            }
            throw java.io.IOException("订阅下载失败：$reason")
        }
    }

    private fun downloadDetailed(rawUrl: String, ctx: android.content.Context?): SubscriptionFetch {
        val proxy = ctx?.let { TunnelFetch.proxyOrNull(it) }
        val open = if (proxy != null) URL(rawUrl).openConnection(proxy)
        else URL(rawUrl).openConnection()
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
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val info = parseUserInfo(conn.getHeaderField("subscription-userinfo"))
            return SubscriptionFetch(
                body = body,
                upload = info["upload"] ?: 0L,
                download = info["download"] ?: 0L,
                total = info["total"] ?: 0L,
                expireAt = info["expire"] ?: 0L,
                suggestedName = suggestedName(conn.getHeaderField("content-disposition")),
            )
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    /** 从 content-disposition 里取文件名（去掉路径与引号）。 */
    private fun suggestedName(header: String?): String {
        val raw = header ?: return ""
        val m = Regex("""filename\*?=(?:UTF-8'')?["']?([^"';]+)["']?""", RegexOption.IGNORE_CASE)
            .find(raw) ?: return ""
        return m.groupValues[1].trim().substringAfterLast('/').substringAfterLast('\\')
    }

    private fun friendly(t: Throwable): String = when (t) {
        is java.net.UnknownHostException -> "域名解析失败"
        is java.net.SocketTimeoutException -> "连接超时"
        is java.io.IOException -> "网络错误：${t.message ?: t.javaClass.simpleName}"
        else -> t.message ?: t.javaClass.simpleName
    }
}

/**
 * 解析 subscription-userinfo 响应头：upload=1234; download=5678; total=100000; expire=1735689600。
 * expire 是秒级 epoch；键大小写不敏感，缺失或非法的项为 0。纯函数，便于单测。
 */
internal fun parseUserInfo(header: String?): Map<String, Long> {
    if (header.isNullOrBlank()) return emptyMap()
    val out = mutableMapOf<String, Long>()
    header.split(';').forEach { part ->
        val kv = part.trim().split('=', limit = 2)
        if (kv.size == 2) {
            val key = kv[0].trim().lowercase()
            if (key.isNotEmpty()) out[key] = kv[1].trim().toLongOrNull() ?: 0L
        }
    }
    return out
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
