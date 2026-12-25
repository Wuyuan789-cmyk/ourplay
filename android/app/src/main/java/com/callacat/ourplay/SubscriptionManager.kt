package com.callacat.ourplay

import android.content.Context
import android.util.Log

/**
 * 订阅（配置档）的更新编排：下载 → 解析 → 覆盖节点 → 回写配额与时间。
 *
 * 参照 FlClash 的产品形态，但只做「节点」这一层：不引入 Clash 内核、不跑规则组，
 * 解析出来的节点统一进 [CustomNodeStore]，连接时由 mihomo 承载。
 */
object SubscriptionManager {

    private const val TAG = "ourplay-sub"

    data class UpdateResult(
        val ok: Boolean,
        val message: String,
        val profile: SubscriptionProfile,
    )

    /**
     * 更新一条订阅。
     *
     * 订阅正文有两种常见形态：Clash/Mihomo YAML，或 base64/明文的协议链接列表；
     * 另有 YAML 里只给 `proxy-providers` 的机场，会再逐个拉取 provider。
     */
    fun update(ctx: Context, profile: SubscriptionProfile): UpdateResult {
        val fetched = runCatching { Subscription.fetchDetailed(profile.url, ctx) }
            .getOrElse { return fail(ctx, profile, "下载失败：${it.message ?: it.javaClass.simpleName}") }
        if (fetched.body.isBlank()) return fail(ctx, profile, "订阅内容为空")

        val tag = profile.name.ifBlank { "订阅" }
        val parsed = parseBody(fetched.body, tag)
        // 只打结构信息，不打正文（正文含节点凭据）
        val schemes = Regex("""(?m)^([a-z0-9]+)://""").findAll(fetched.body)
            .groupingBy { it.groupValues[1] }.eachCount()
        Log.i(
            TAG,
            "body=${fetched.body.length}B lines=${fetched.body.count { it == '\n' }} " +
                "proxiesKey=${fetched.body.contains("proxies:")} " +
                "providersKey=${fetched.body.contains("proxy-providers:")} " +
                "schemes=$schemes",
        )
        Log.i(
            TAG,
            "parse nodes=${parsed.nodes.size} skipped=${parsed.skipped} " +
                "skippedBy=${parsed.skippedProtocols} byProto=${parsed.nodes.groupingBy { it.protocol }.eachCount()}",
        )
        if (parsed.nodes.isEmpty() && parsed.providers.isEmpty()) {
            return fail(ctx, profile, "没解析出可用节点（跳过 ${parsed.skipped} 个）")
        }

        // provider 形态：正文里只有 proxy-providers，逐个拉取再合并
        val nodes = parsed.nodes.toMutableList()
        var skipped = parsed.skipped
        parsed.providers.forEach { provider ->
            val pf = runCatching { Subscription.fetchDetailed(provider.url, ctx) }.getOrNull()
            if (pf == null || pf.body.isBlank()) return@forEach
            val sub = parseBody(pf.body, "$tag·${provider.name}")
            nodes += sub.nodes
            skipped += sub.skipped
        }
        if (nodes.isEmpty()) return fail(ctx, profile, "没解析出可用节点（跳过 $skipped 个）")

        // 同一订阅的旧节点先移除再补新批（归属按 subId，旧数据回退前缀），
        // 手动添加且不属该订阅的节点不受影响
        val merged = CustomNodeStore.load(ctx)
            .filterNot { CustomNodeStore.belongsTo(it, profile) }
            .plus(nodes.map { it.copy(subId = profile.id) })
            // 同一 host:port 上可能同时挂 ss 与 hysteria2，去重必须带上协议
            .distinctBy { "${it.protocol}|${it.addr}|${it.password}" }
        CustomNodeStore.save(ctx, merged)

        val updated = profile.copy(
            name = profile.name.ifBlank { fetched.suggestedName.ifBlank { tag } },
            lastUpdatedAt = System.currentTimeMillis(),
            nodeCount = nodes.size,
            upload = fetched.upload,
            download = fetched.download,
            total = fetched.total,
            expireAt = fetched.expireAt,
            lastError = "",
        )
        SubscriptionStore.update(ctx, updated)
        val msg = if (skipped > 0) "已更新 ${nodes.size} 个节点（跳过 $skipped 个）" else "已更新 ${nodes.size} 个节点"
        return UpdateResult(true, msg, updated)
    }

    /** 解析正文：Clash YAML 走专用解析器，其余走链接列表解析器。 */
    private fun parseBody(body: String, tag: String): ClashConfigParser.Result {
        if (Regex("""(?m)^\s*(proxies|proxy-providers)\s*:""").containsMatchIn(body)) {
            val r = ClashConfigParser.parse(body, tag)
            return r
        }
        val p = SubscriptionParser.parse(body, tag)
        return ClashConfigParser.Result(p?.nodes ?: emptyList(), p?.skipped ?: 0, p?.skippedProtocols ?: emptyMap())
    }

    private fun fail(ctx: Context, profile: SubscriptionProfile, message: String): UpdateResult {
        val failed = profile.copy(lastError = message)
        SubscriptionStore.update(ctx, failed)
        return UpdateResult(false, message, failed)
    }
}
