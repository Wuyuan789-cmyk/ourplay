package com.callacat.ourplay

import java.net.HttpURLConnection
import java.net.URL

/**
 * 拉取推荐源并测速。纯逻辑 + 网络，可在后台线程调用。
 *
 * 流程：并发拉所有源（限 3）→ parseLenient 提取 SS 节点 → 按 host:port 去重
 * → 取前 [MAX_CANDIDATES] 个做 TCP 建连测速（限 8）→ 只保留可达的，按延迟升序。
 */
object RecommendFetcher {

    private const val TIMEOUT_MS = 12000
    private const val MAX_CANDIDATES = 60
    private const val FETCH_CONCURRENCY = 3
    private const val TEST_CONCURRENCY = 8
    private const val UA = "ClashforAndroid/2.5.12 Clash/v1.18.0"

    /** 单个源的结果（用于在面板里显示「哪个源活、抓到几个 SS」）。 */
    data class SourceStat(
        val url: String,
        val ok: Boolean,
        val ssCount: Int,
        val error: String? = null,
    )

    data class Result(
        val nodes: List<RecommendedNode>,
        val fetchedSources: Int,
        val totalParsed: Int,
        val error: String? = null,
        val sources: List<SourceStat> = emptyList(),
        /** 去重后的候选池大小（可能远大于本次抽测数量）。 */
        val poolSize: Int = 0,
        /** 下一次刷新用的轮转偏移，避免每次都抽同一批。 */
        val nextOffset: Int = 0,
    )

    fun collect(
        sources: List<String> = RecommendSources.DEFAULT,
        offset: Int = 0,
        ctx: android.content.Context? = null,
    ): Result {
        val stats = java.util.Collections.synchronizedList(mutableListOf<SourceStat>())
        val parsed = mutableListOf<CustomNode>()
        var okSources = 0
        val chunks = sources.chunked(FETCH_CONCURRENCY)
        for (chunk in chunks) {
            val threads = chunk.map { url ->
                Thread {
                    runCatching {
                        val body = download(url, ctx)
                        val list = SubscriptionParser.parseLenient(body)
                        synchronized(parsed) {
                            okSources++
                            parsed += list
                        }
                        stats += SourceStat(url, true, list.size)
                    }.onFailure { e ->
                        stats += SourceStat(url, false, 0, e.javaClass.simpleName)
                    }
                }.apply { isDaemon = true; start() }
            }
            threads.forEach { runCatching { it.join(TIMEOUT_MS.toLong() + 2000) } }
        }
        if (parsed.isEmpty()) {
            return Result(
                emptyList(), okSources, 0,
                if (okSources == 0) "所有推荐源都拉取失败" else "推荐源里没有 SS 节点（公共源多为 vmess/trojan）",
                stats.sortedByDescending { it.ssCount },
            )
        }
        // 去重
        val seen = HashSet<String>()
        val pool = parsed.filter { seen.add(it.addr) }
        if (pool.isEmpty()) {
            return Result(emptyList(), okSources, 0, "推荐源里没有可用节点格式", stats)
        }
        // 轮转抽样：池子大于抽测上限时，每次从不同位置开始取，
        // 这样连续刷新能覆盖到池子里不同的节点（原来固定取前 60 个，看着永远一样）
        val start = if (pool.size <= MAX_CANDIDATES) 0 else offset % pool.size
        val rotated = if (start == 0) pool else pool.drop(start) + pool.take(start)
        val unique = rotated.take(MAX_CANDIDATES)
        val nextOffset = if (pool.size <= MAX_CANDIDATES) 0 else (start + MAX_CANDIDATES) % pool.size

        // 并发 TCP 建连测速（快速过滤掉连不上的）
        val tested = java.util.Collections.synchronizedList(mutableListOf<RecommendedNode>())
        unique.chunked(TEST_CONCURRENCY).forEach { chunk ->
            chunk.map { node ->
                Thread {
                    val ms = tcpLatency(node.host, node.port)
                    if (ms != null) tested += RecommendedNode(node, ms, "公开源")
                }.apply { isDaemon = true; start() }
            }.forEach { runCatching { it.join(3500) } }
        }
        // 真实可用性探测：TCP 通不代表节点活着（免费源大量已失效），
        // 经 Xray 临时实例实际发一个 HTTP 请求，只保留真能通的节点。
        val alive: List<RecommendedNode> = if (ctx == null || tested.isEmpty()) {
            tested.toList()
        } else {
            val ports = java.util.concurrent.ConcurrentLinkedQueue(listOf(13000, 13001, 13002))
            val probed = java.util.Collections.synchronizedList(mutableListOf<RecommendedNode>())
            tested.toList().map { rec ->
                Thread {
                    val port = ports.poll() ?: return@Thread
                    try {
                        val ms = XrayRunner.probe(ctx, rec.node, port)
                        if (ms != null) probed += rec.copy(latencyMs = ms)
                    } finally {
                        ports.offer(port)
                    }
                }.apply { isDaemon = true; start() }
            }.forEach { runCatching { it.join(9000) } }
            probed.toList()
        }
        return Result(
            nodes = alive.sortedBy { it.latencyMs ?: Long.MAX_VALUE },
            fetchedSources = okSources,
            totalParsed = unique.size,
            error = if (alive.isEmpty()) "TCP 可达 ${tested.size} 个，但真实探测全部失败（免费节点多已失效）" else null,
            sources = stats.sortedByDescending { it.ssCount },
            poolSize = pool.size,
            nextOffset = nextOffset,
        )
    }

    private fun tcpLatency(host: String, port: Int): Long? = runCatching {
        val started = System.currentTimeMillis()
        java.net.Socket().use { s -> s.connect(java.net.InetSocketAddress(host, port), 2500) }
        System.currentTimeMillis() - started
    }.getOrNull()

    private fun download(rawUrl: String, ctx: android.content.Context?): String {
        // 缓存穿透：GitHub raw 会被 CDN 缓存，加 no-cache 头 + 时间戳参数
        val busted = rawUrl + (if (rawUrl.contains('?')) "&" else "?") + "t=" + System.currentTimeMillis()
        // VPN 起来时经内核 SOCKS5 抓取：远端解析域名，避免 Android 12 无 excludeRoute 时 DNS 被 TUN 吃掉
        val proxy = ctx?.let { TunnelFetch.proxyOrNull(it) }
        val open = if (proxy != null) URL(busted).openConnection(proxy) else URL(busted).openConnection()
        val conn = (open as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            instanceFollowRedirects = true
            useCaches = false
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Cache-Control", "no-cache, no-store")
            setRequestProperty("Pragma", "no-cache")
        }
        try {
            if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            runCatching { conn.disconnect() }
        }
    }
}
