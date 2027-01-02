package com.callacat.ourplay

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * 每日流量统计：按本地日期累计上/下行字节，持久化在 SharedPreferences。
 *
 * 由 OurplayVpnService 的采样线程喂数据（隧道运行期间每 2s 差分一次累计字节），
 * UI 在用量页按天读取。
 */
object UsageStore {
    private const val PREFS = "ourplay_usage"
    private const val PREFIX = "d:"
    private const val KEEP_DAYS = 31

    data class UsageDay(val date: String, val up: Long, val down: Long) {
        val total: Long get() = up + down
    }

    /** 把一次采样增量记到今天。线程安全。 */
    @Synchronized
    fun add(ctx: Context, up: Long, down: Long) {
        if (up <= 0 && down <= 0) return
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = PREFIX + dateKey(System.currentTimeMillis())
        val parts = prefs.getString(key, null)?.split(",")
        val oldUp = parts?.getOrNull(0)?.toLongOrNull() ?: 0L
        val oldDown = parts?.getOrNull(1)?.toLongOrNull() ?: 0L
        prefs.edit().putString(key, "${oldUp + up},${oldDown + down}").apply()
        prune(prefs)
    }

    /**
     * 最近 [days] 天（含今天，旧→新）的日用量。
     *
     * 起点是「有记录的第一天」而不是 days 天前：统计从真正用起来的那天开始，
     * 不用 0 去填安装/使用之前的日子。没有记录时返回空列表（UI 显示空态）。
     */
    fun recent(ctx: Context, days: Int = 7): List<UsageDay> {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val today = Calendar.getInstance()
        val earliest = prefs.all.keys
            .filter { it.startsWith(PREFIX) }
            .minOrNull()
            ?.removePrefix(PREFIX)
            ?: return emptyList()
        val start = fmt.parse(earliest)?.let { parsed ->
            Calendar.getInstance().apply { time = parsed }
        } ?: return emptyList()
        // 只回看 days 天：记录再早也不超过窗口
        val windowStart = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -(days - 1)) }
        if (start.before(windowStart)) start.time = windowStart.time

        val out = ArrayList<UsageDay>(days)
        val cursor = start.clone() as Calendar
        while (!cursor.after(today)) {
            val key = fmt.format(cursor.time)
            val parts = prefs.getString(PREFIX + key, null)?.split(",")
            out.add(
                UsageDay(
                    date = key,
                    up = parts?.getOrNull(0)?.toLongOrNull() ?: 0L,
                    down = parts?.getOrNull(1)?.toLongOrNull() ?: 0L,
                ),
            )
            cursor.add(Calendar.DAY_OF_YEAR, 1)
        }
        return out
    }

    private fun dateKey(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date(ms))

    private fun prune(prefs: android.content.SharedPreferences) {
        val keys = prefs.all.keys.filter { it.startsWith(PREFIX) }.sorted()
        if (keys.size <= KEEP_DAYS) return
        val edit = prefs.edit()
        keys.dropLast(KEEP_DAYS).forEach { edit.remove(it) }
        edit.apply()
    }
}
