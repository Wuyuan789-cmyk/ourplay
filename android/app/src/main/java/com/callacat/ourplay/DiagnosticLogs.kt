package com.callacat.ourplay

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Process
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 诊断日志：统一读写 filesDir 下的 vpn.log / core.log / crash.log / session.log，
 * 并生成含设备与运行状态的排障报告（可复制 / 分享）。
 */
object DiagnosticLogs {

    /** 由「诊断日志」弹窗管理（清除）的日志文件。 */
    val FILES = listOf("vpn.log", "core.log", "crash.log", "session.log", "xray.log")

    /**
     * 日志里的订阅链接脱敏。
     *
     * 订阅链接常把机场凭据放在 path 或 query 里，而日志会随「诊断报告」一键分享出去；
     * 只保留 scheme + host，path/query 整段丢掉。
     */
    fun redactUrl(url: String): String = runCatching {
        val u = java.net.URI(url.trim())
        val host = u.host ?: return@runCatching "订阅"
        val scheme = u.scheme ?: "https"
        val path = u.path.orEmpty()
        if (path.isEmpty() || path == "/") "$scheme://$host" else "$scheme://$host/…"
    }.getOrElse { "订阅" }

    private val STAMP = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val FULL_STAMP = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    /** 追加一行并滚动截断：超过 [maxBytes] 时保留最后 [keepLines] 行。[withStamp] 为 false 用于本身带时间戳的 core.log。 */
    @Synchronized
    fun append(
        dir: File,
        name: String,
        line: String,
        maxBytes: Long = 64 * 1024,
        keepLines: Int = 300,
        withStamp: Boolean = true,
    ) {
        runCatching {
            val f = File(dir, name)
            if (f.length() > maxBytes) {
                val tail = f.readLines().takeLast(keepLines)
                f.writeText(tail.joinToString("\n") + "\n")
            }
            f.appendText((if (withStamp) "${STAMP.format(Date())} " else "") + line + "\n")
        }
    }

    /** 读取某日志文件的最后 [lines] 行；不存在 / 为空 / 失败都返回可读说明。 */
    fun tail(dir: File, name: String, lines: Int): String = runCatching {
        val f = File(dir, name)
        if (!f.exists()) "（无 $name）"
        else {
            val all = f.readLines().filter { it.isNotBlank() }
            if (all.isEmpty()) "（$name 为空）" else all.takeLast(lines).joinToString("\n")
        }
    }.getOrDefault("（读取失败）")

    /** 设备与当前运行状态（不包含任何凭据 / 节点密码 / 票据）。 */
    fun deviceInfo(ctx: Context): String = buildString {
        val prefs = ctx.getSharedPreferences("ourplay", Context.MODE_PRIVATE)
        append("app=${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n")
        append("android=${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n")
        append("device=${Build.MANUFACTURER} ${Build.MODEL}\n")
        append("abi=${Build.SUPPORTED_ABIS.joinToString()}\n")
        append("time=${FULL_STAMP.format(Date())}\n")
        append("conn_mode=${ConnMode.mode(ctx)}\n")
        append("route_mode=${RouteConfig.mode(ctx).key}\n")
        append("region=${prefs.getString(OurplayVpnService.PREF_REGION, "")}\n")
        append("node=${prefs.getString(OurplayVpnService.PREF_NODE, "")}\n")
        append("network=${networkType(ctx)}\n")
        append("vpn_running=${OurplayVpnService.isRunning}\n")
        append("core_running=${OurplayRuntime.running}\n")
    }

    /** 生成完整诊断报告文本：设备信息 + 各日志尾部 + 本进程 logcat。 */
    fun buildReport(
        ctx: Context,
        vpnLines: Int = 80,
        coreLines: Int = 120,
        crashLines: Int = 40,
        sessionLines: Int = 60,
        logcatLines: Int = 120,
    ): String {
        val dir = ctx.filesDir
        return buildString {
            append("==== OurPlay 诊断报告 ====\n")
            append(deviceInfo(ctx))

            append("\n\n==== vpn.log（最近 $vpnLines 行）====\n")
            append(tail(dir, "vpn.log", vpnLines))

            append("\n\n==== core.log（最近 $coreLines 行）====\n")
            append(tail(dir, "core.log", coreLines))

            append("\n\n==== crash.log（最近 $crashLines 行）====\n")
            append(tail(dir, "crash.log", crashLines))

            append("\n\n==== session.log（最近 $sessionLines 行）====\n")
            append(tail(dir, "session.log", sessionLines))

            append("\n\n==== xray.log（最近 $sessionLines 行）====\n")
            append(tail(dir, "xray.log", sessionLines))

            val pair = File(ctx.noBackupFilesDir, "adb-pairing-diagnostic.txt")
            if (pair.exists()) {
                append("\n\n==== 配对诊断 ====\n")
                append(runCatching { pair.readText() }.getOrDefault("（读取失败）"))
            }

            append("\n\n==== logcat（本进程最近 $logcatLines 行）====\n")
            append(logcatTail(logcatLines))
            append("\n")
        }
    }

    /** 页面用：按 Tab 拆好的各段文本（设备信息 / vpn / core / crash / 会话 / logcat）。 */
    fun sections(ctx: Context): List<Pair<String, String>> {
        val dir = ctx.filesDir
        return listOf(
            "设备" to deviceInfo(ctx),
            "vpn.log" to tail(dir, "vpn.log", 200),
            "core.log" to tail(dir, "core.log", 300),
            "crash.log" to tail(dir, "crash.log", 200),
            "xray.log" to tail(dir, "xray.log", 200),
            "会话" to sessionSection(ctx),
            "logcat" to logcatTail(300),
        )
    }

    private fun sessionSection(ctx: Context): String = buildString {
        append(tail(ctx.filesDir, "session.log", 120))
        val pair = File(ctx.noBackupFilesDir, "adb-pairing-diagnostic.txt")
        if (pair.exists()) {
            append("\n\n==== 配对诊断 ====\n")
            append(runCatching { pair.readText() }.getOrDefault("（读取失败）"))
        }
    }

    /** 分享诊断报告（系统分享面板）。 */
    fun share(ctx: Context, text: String) {
        runCatching {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "OurPlay 诊断报告")
                putExtra(Intent.EXTRA_TEXT, text)
            }
            ctx.startActivity(
                Intent.createChooser(send, "分享诊断报告").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /** 清空所有诊断日志文件。 */
    fun clear(ctx: Context) {
        FILES.forEach { name ->
            runCatching { File(ctx.filesDir, name).writeText("") }
        }
    }

    /** 本进程 logcat 尾部（Android 4.1+ 应用只能读到自己 uid 的日志）。 */
    private fun logcatTail(lines: Int): String = runCatching {
        val p = ProcessBuilder(
            "logcat", "-d", "-t", lines.toString(), "--pid", Process.myPid().toString(),
        ).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().use { it.readText() }
        p.waitFor()
        if (out.isBlank()) "（无 logcat 输出）" else out.trimEnd()
    }.getOrDefault("（读取 logcat 失败）")

    private fun networkType(ctx: Context): String = runCatching {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return "unknown"
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "none"
        when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            else -> "other"
        }
    }.getOrDefault("unknown")
}
