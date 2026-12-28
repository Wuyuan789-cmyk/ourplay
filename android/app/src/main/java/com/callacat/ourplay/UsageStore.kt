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

    /** 最近 [days] 天（含今天，旧→新）的日用量，缺失的日期补 0。 */
    fun recent(ctx: Context, days: Int = 7): List<UsageDay> {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val cal = Calendar.getInstance()
        val out = ArrayList<UsageDay>(days)
        for (i in days - 1 downTo 0) {
            val c = cal.clone() as Calendar
            c.add(Calendar.DAY_OF_YEAR, -i)
            val key = fmt.format(c.time)
            val parts = prefs.getString(PREFIX + key, null)?.split(",")
            out.add(
                UsageDay(
                    date = key,
                    up = parts?.getOrNull(0)?.toLongOrNull() ?: 0L,
                    down = parts?.getOrNull(1)?.toLongOrNull() ?: 0L,
                ),
            )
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
