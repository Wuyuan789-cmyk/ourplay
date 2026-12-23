package com.callacat.ourplay

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.sqrt

/**
 * 节点历史记录：最近几次探活的延迟采样，用来判断「抖动」。
 *
 * 抖动取标准差（ms），样本 <2 时为 null —— 只看单次延迟分不出「慢」还是「不稳」。
 */
data class NodeStat(
    val samples: List<Long> = emptyList(),
) {
    /** 延迟标准差（抖动），样本 <2 时为 null。 */
    val jitter: Long?
        get() {
            if (samples.size < 2) return null
            val mean = samples.average()
            val v = samples.sumOf { (it - mean) * (it - mean) } / samples.size
            return sqrt(v).toLong()
        }
}

object NodeStatsStore {

    private const val PREF = "node_stats"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("ourplay", Context.MODE_PRIVATE)

    fun load(ctx: Context): Map<String, NodeStat> {
        val raw = prefs(ctx).getString(PREF, "{}") ?: "{}"
        val obj = runCatching { JSONObject(raw) }.getOrElse { return emptyMap() }
        val out = mutableMapOf<String, NodeStat>()
        obj.keys().forEach { addr ->
            runCatching {
                val o = obj.getJSONObject(addr)
                val arr = o.optJSONArray("s") ?: JSONArray()
                out[addr] = NodeStat((0 until arr.length()).map { arr.optLong(it) })
            }
        }
        return out
    }
}