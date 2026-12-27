package com.callacat.ourplay

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 订阅（Clash 风格的配置档）。
 *
 * 参照 FlClash 的产品形态：一条订阅 = 一个 URL + 自动更新间隔 + 上次更新时间 +
 * 流量配额（来自响应头 subscription-userinfo）。本项目只取节点，不跑 Clash 内核，
 * 节点解析后统一进 [CustomNodeStore]，连接时由 mihomo 承载。
 */
data class SubscriptionProfile(
    val id: String,
    val name: String,
    val url: String,
    /** 是否参与自动更新。 */
    val autoUpdate: Boolean = true,
    /** 自动更新间隔（小时）。 */
    val updateIntervalHours: Int = 12,
    /** 上次成功更新时间（毫秒）。 */
    val lastUpdatedAt: Long = 0L,
    /** 上次更新得到的节点数。 */
    val nodeCount: Int = 0,
    /** 已用流量（字节），来自 subscription-userinfo 响应头。 */
    val upload: Long = 0L,
    val download: Long = 0L,
    /** 流量总量（字节），0 = 未知。 */
    val total: Long = 0L,
    /** 到期时间（秒级 epoch），0 = 未知。 */
    val expireAt: Long = 0L,
    /** 最近一次更新失败的原因（成功时清空）。 */
    val lastError: String = "",
) {
    /** 已用流量合计。 */
    val used: Long get() = upload + download

    /** 是否有可展示的用量数据（机场没回 subscription-userinfo 就不显示）。 */
    val hasUsage: Boolean get() = used > 0 || total > 0

    /**
     * 到期文案：expireAt=0（机场没给）返回 null；剩余按天向下取整，
     * 超过 60 天改显示具体日期，避免「剩余 365 天」这种长尾。
     */
    fun expireText(now: Long = System.currentTimeMillis()): String? {
        if (expireAt <= 0L) return null
        return when (val days = (expireAt * 1000 - now) / 86_400_000L) {
            in Long.MIN_VALUE..-1 -> "已过期"
            0L -> "今天到期"
            in 1..60 -> "剩余 $days 天"
            else -> {
                val date = java.time.Instant.ofEpochSecond(expireAt)
                    .atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                "$date 到期"
            }
        }
    }

    /** 是否到了该更新的时间。 */
    fun due(now: Long = System.currentTimeMillis()): Boolean {
        if (!autoUpdate) return false
        if (lastUpdatedAt <= 0L) return true
        val intervalMs = updateIntervalHours.coerceAtLeast(1) * 3600_000L
        return now - lastUpdatedAt >= intervalMs
    }
}

object SubscriptionStore {

    private const val KEY_LIST = "subscriptions"

    fun load(ctx: Context): List<SubscriptionProfile> {
        val raw = SecurePrefs.get(ctx, KEY_LIST) ?: "[]"
        val arr = runCatching { JSONArray(raw) }.getOrElse { return emptyList() }
        val out = mutableListOf<SubscriptionProfile>()
        for (i in 0 until arr.length()) {
            runCatching {
                val o = arr.getJSONObject(i)
                SubscriptionProfile(
                    id = o.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                    name = o.optString("name"),
                    url = o.optString("url"),
                    autoUpdate = o.optBoolean("autoUpdate", true),
                    updateIntervalHours = o.optInt("updateIntervalHours", 12),
                    lastUpdatedAt = o.optLong("lastUpdatedAt"),
                    nodeCount = o.optInt("nodeCount"),
                    upload = o.optLong("upload"),
                    download = o.optLong("download"),
                    total = o.optLong("total"),
                    expireAt = o.optLong("expireAt"),
                    lastError = o.optString("lastError"),
                )
            }.getOrNull()?.let { out += it }
        }
        return out
    }

    fun save(ctx: Context, list: List<SubscriptionProfile>) {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("name", s.name)
                    .put("url", s.url)
                    .put("autoUpdate", s.autoUpdate)
                    .put("updateIntervalHours", s.updateIntervalHours)
                    .put("lastUpdatedAt", s.lastUpdatedAt)
                    .put("nodeCount", s.nodeCount)
                    .put("upload", s.upload)
                    .put("download", s.download)
                    .put("total", s.total)
                    .put("expireAt", s.expireAt)
                    .put("lastError", s.lastError),
            )
        }
        SecurePrefs.put(ctx, KEY_LIST, arr.toString())
    }

    fun add(ctx: Context, sub: SubscriptionProfile): SubscriptionProfile {
        val list = load(ctx).toMutableList()
        list += sub
        save(ctx, list)
        return sub
    }

    fun update(ctx: Context, sub: SubscriptionProfile) {
        val list = load(ctx).toMutableList()
        val idx = list.indexOfFirst { it.id == sub.id }
        if (idx >= 0) {
            list[idx] = sub
            save(ctx, list)
        }
    }

    fun remove(ctx: Context, id: String) {
        save(ctx, load(ctx).filterNot { it.id == id })
    }

    fun get(ctx: Context, id: String) : SubscriptionProfile? = load(ctx).firstOrNull { it.id == id }
}
