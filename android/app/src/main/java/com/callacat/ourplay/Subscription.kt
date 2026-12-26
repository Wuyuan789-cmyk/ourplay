package com.callacat.ourplay

import java.net.HttpURLConnection
import java.net.URL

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
    /** 响应体上限：恶意/异常订阅源返回巨大内容时避免 OOM。 */
    private const val MAX_BODY_CHARS = 4 * 1024 * 1024
    /**
     * 绝不能带 "Clash" 字样：多数机场看到 Clash UA 会返回裁剪过的 Clash 配置
     * （实测同一链接只给 6 个 proxy），换普通 UA 才给完整的多协议链接列表。
     */
    private const val UA = "ourplay/1.0 (Android)"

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
        val url = URL(rawUrl)
        // 只允许 http/https：拒绝 file://、content:// 等本地/内容协议，防订阅链接被用来读本地文件或探测内网
        if (url.protocol != "http" && url.protocol != "https") {
            throw java.io.IOException("订阅下载失败：unsupported protocol ${url.protocol}")
        }
        val proxy = ctx?.let { TunnelFetch.proxyOrNull(it) }
        val open = if (proxy != null) url.openConnection(proxy)
        else url.openConnection()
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
            val body = conn.inputStream.bufferedReader().use { reader ->
                val sb = StringBuilder()
                val buf = CharArray(8192)
                var total = 0
                while (true) {
                    val n = reader.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_BODY_CHARS) throw java.io.IOException("响应体超过 4MB 上限")
                    sb.append(buf, 0, n)
                }
                sb.toString()
            }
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
}

/**
 * 解析 subscription-userinfo 响应头：upload=1234; download=5678; total=100000; expire=1735689600。
 * expire 统一归一为秒级 epoch（个别机场回毫秒，>1e11 秒已是公元 5138 年，必是毫秒，换算）；
 * 键大小写不敏感，缺失或非法的项为 0。纯函数，便于单测。
 */
internal fun parseUserInfo(header: String?): Map<String, Long> {
    if (header.isNullOrBlank()) return emptyMap()
    val out = mutableMapOf<String, Long>()
    header.split(';').forEach { part ->
        val kv = part.trim().split('=', limit = 2)
        if (kv.size == 2) {
            val key = kv[0].trim().lowercase()
            if (key.isNotEmpty()) {
                val v = kv[1].trim().toLongOrNull() ?: 0L
                out[key] = if (key == "expire") normalizeExpireSeconds(v) else v
            }
        }
    }
    return out
}

/** expire 归一为秒：负值/零归零，疑似毫秒（>1e11）换算成秒。 */
internal fun normalizeExpireSeconds(v: Long): Long = when {
    v <= 0L -> 0L
    v > 100_000_000_000L -> v / 1000L
    else -> v
}
