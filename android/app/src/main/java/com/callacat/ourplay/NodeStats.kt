package com.callacat.ourplay

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 节点历史记录：延迟采样 + 失效次数，用来判断「抖动」。
 *
 * 只保留最近 [MAX_SAMPLES] 次延迟采样；抖动取标准差（ms），
 * 失效次数记录探活时 alive=false 的累计次数 —— 两者一起看才知道是「慢」还是「不稳」。
 */
data class NodeStat(
    val samples: List<Long> = emptyList(),
    val fails: Int = 0,
) {
    /** 延迟标准差（抖动），样本 <2 时为 null。 */
    val jitter: Long?
        get() {
            if (samples.size < 2) return null
            val mean = samples.average()
            val v = samples.sumOf { (it - mean) * (it - mean) } / samples.size
            return sqrt(v).toLong()
        }

    /** 稳定性评级：0 稳、1 一般、2 抖。 */
    val grade: Int
        get() = when {
            jitter == null -> 0
            jitter!! < 15L -> 0
            jitter!! < 45L -> 1
            else -> 2
        }
}

object NodeStatsStore {

    private const val PREF = "node_stats"
    private const val MAX_SAMPLES = 12

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("ourplay", Context.MODE_PRIVATE)

    fun load(ctx: Context): Map<String, NodeStat> {
        val raw = prefs(ctx).getString(PREF, "{}") ?: "{}"
        val obj = runCatching { JSONObject(raw) }.getOrElse { return emptyMap() }
        val out = mutableMapOf<String, NodeStat>()
        obj.keys().forEach { addr ->
            runCatching {
                val o = obj.getJSONObject(addr)
                val arr = o.optJSONArray("s") ?: JSONArray()
                val samples = (0 until arr.length()).map { arr.optLong(it) }
                out[addr] = NodeStat(samples, o.optInt("f"))
            }
        }
        return out
    }

    fun save(ctx: Context, stats: Map<String, NodeStat>) {
        val obj = JSONObject()
        stats.forEach { (addr, st) ->
            val arr = JSONArray()
            st.samples.forEach { arr.put(it) }
            obj.put(addr, JSONObject().put("s", arr).put("f", st.fails))
        }
        prefs(ctx).edit().putString(PREF, obj.toString()).apply()
    }

    /** 记录一轮探活结果：活着的追加延迟样本，死掉的累加失效次数。 */
    fun record(ctx: Context, results: List<Pair<String, Long?>>): Map<String, NodeStat> {
        val stats = load(ctx).toMutableMap()
        results.forEach { (addr, latency) ->
            val cur = stats[addr] ?: NodeStat()
            stats[addr] = if (latency != null && latency > 0) {
                cur.copy(samples = (cur.samples + latency).takeLast(MAX_SAMPLES))
            } else {
                cur.copy(fails = cur.fails + 1)
            }
        }
        save(ctx, stats)
        return stats
    }
}
