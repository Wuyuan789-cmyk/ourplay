package com.callacat.ourplay

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 订阅到期提醒：机场的 subscription-userinfo 头里有 expire；到期前 3 天与已到期
 * 各提醒一次（同一个 expire 值不重复打扰），点开进主界面。
 *
 * Android 13+ 没拿到通知权限就静默跳过（设置 → 权限检测里可补授权）；
 * 订阅续费后 expire 变化，会重新进入提醒窗口。
 */
object SubscriptionExpiryNotifier {

    private const val CHANNEL_ID = "ourplay_expiry"
    private const val PREFS = "ourplay"
    /** 已提醒过的「profileId:expireAt」集合，防止每次打开 App 都弹一遍。 */
    private const val PREF_KEY = "sub_expiry_notified"

    /** 提前提醒的天数。 */
    const val WARN_DAYS = 3L

    /**
     * 剩余整天数（向上取整：当天内算 1 天）；已到期 = 0，未知 expire = null。
     * 纯函数，便于单测，也供首页用量行复用。
     */
    fun remainingDays(expireAt: Long, nowMs: Long): Long? {
        if (expireAt <= 0L) return null
        val ms = expireAt * 1000L - nowMs
        return if (ms <= 0L) 0L else (ms + 86_399_999L) / 86_400_000L
    }

    /**
     * 到期提示语；null = 不提醒（未知/还早）。纯函数，便于单测。
     * nowMs 传毫秒级是为了测试能卡着天数边界写用例。
     */
    fun expiryMessage(expireAt: Long, nowMs: Long): String? {
        val days = remainingDays(expireAt, nowMs) ?: return null
        if (days <= 0L) return "已到期，节点可能已失效"
        if (days > WARN_DAYS) return null
        return "${days} 天后到期"
    }

    fun check(ctx: Context, profiles: List<SubscriptionProfile>) {
        val due = profiles.mapNotNull { p ->
            expiryMessage(p.expireAt, System.currentTimeMillis())?.let { msg -> p to msg }
        }
        if (due.isEmpty()) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val seen = prefs.getStringSet(PREF_KEY, emptySet()).orEmpty().toMutableSet()
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val mgr = ctx.getSystemService(NotificationManager::class.java)
        mgr.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "订阅到期", NotificationManager.IMPORTANCE_DEFAULT),
        )
        var changed = false
        due.forEach { (p, msg) ->
            val key = "${p.id}:${p.expireAt}"
            if (key in seen) return@forEach
            val contentIntent = PendingIntent.getActivity(
                ctx, 0,
                Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = Notification.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(Appearance.statIconRes(ctx))
                .setContentTitle("订阅「${p.name}」$msg")
                .setContentText("到期日 ${fmt.format(Date(p.expireAt * 1000L))} · 点开查看订阅")
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .build()
            runCatching { mgr.notify(p.id.hashCode(), n) }
            seen += key
            changed = true
        }
        if (changed) prefs.edit().putStringSet(PREF_KEY, seen).apply()
    }
}
