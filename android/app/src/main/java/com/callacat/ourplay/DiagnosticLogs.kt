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
    val FILES = listOf("vpn.log", "core.log", "crash.log", "session.log")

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

    // DateTimeFormatter 是不可变线程安全的（SimpleDateFormat 不是，日志写入与诊断报告
    // 并发时会出现时间戳错乱/异常）。
    private val STAMP = java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS", Locale.US)
    private val FULL_STAMP = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)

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
            f.appendText((if (withStamp) "${STAMP.format(java.time.LocalDateTime.now())} " else "") + line + "\n")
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
        append("time=${FULL_STAMP.format(java.time.LocalDateTime.now())}\n")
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
            append("==== havePlay 诊断报告 ====\n")
            append(deviceInfo(ctx))

            append("\n\n==== vpn.log（最近 $vpnLines 行）====\n")
            append(tail(dir, "vpn.log", vpnLines))

            append("\n\n==== core.log（最近 $coreLines 行）====\n")
            append(tail(dir, "core.log", coreLines))

            append("\n\n==== crash.log（最近 $crashLines 行）====\n")
            append(tail(dir, "crash.log", crashLines))

            append("\n\n==== session.log（最近 $sessionLines 行）====\n")
            append(tail(dir, "session.log", sessionLines))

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

    /**
     * 页面用：合并后的三段（内核与系统 / 运行与配对 / 应用日志）。
     * 之前 6 个 tab（设备/vpn/core/crash/会话/logcat）一半是空的或两三行，
     * 合并后不用翻页；空段自动隐藏。
     */
    fun sections(ctx: Context): List<Pair<String, String>> {
        val dir = ctx.filesDir
        val coreAndCrash = listOf(
            "==== vpn.log ====" to tail(dir, "vpn.log", 200),
            "==== core.log ====" to tail(dir, "core.log", 300),
            "==== crash.log ====" to tail(dir, "crash.log", 200),
        ).filter { it.second.isNotBlank() && !it.second.startsWith("（无") && !it.second.startsWith("（读取") }
            .joinToString("\n\n") { it.first + "\n" + it.second }
            .ifBlank { tail(dir, "vpn.log", 200) }
        val session = sessionSection(ctx)
        val runtime = listOf(
            "==== 设备与运行状态 ====" to deviceInfo(ctx),
            "==== 会话与配对 ====" to session,
        ).joinToString("\n\n") { it.first + "\n" + it.second }
        return listOf(
            "内核" to coreAndCrash,
            "运行" to runtime,
            "应用日志" to logcatTail(300),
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
    /**
     * 导出诊断包：完整日志 + 诊断报告打进 zip（cacheDir/exports/），经 FileProvider 分享。
     * 文本分享（share()）会被 IM 压进聊天记录且超长截断，文件才能完整带给分析方。
     */
    fun exportBundle(ctx: Context): Boolean = runCatching {
        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        // 清掉旧包，避免堆积
        dir.listFiles()?.forEach { it.delete() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val out = File(dir, "haveplay-diag-$stamp.zip")
        java.util.zip.ZipOutputStream(out.outputStream().buffered()).use { zip ->
            fun put(name: String, content: String) {
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            val report = buildReport(ctx)
            put("report.txt", report)
            // 各日志原文（比报告里的截断版全）
            put("vpn.log", tail(ctx.filesDir, "vpn.log", Int.MAX_VALUE))
            put("core.log", tail(ctx.filesDir, "core.log", Int.MAX_VALUE))
            put("crash.log", tail(ctx.filesDir, "crash.log", Int.MAX_VALUE))
            put("session.log", tail(ctx.filesDir, "session.log", Int.MAX_VALUE))
            val pair = File(ctx.noBackupFilesDir, "adb-pairing-diagnostic.txt")
            if (pair.exists()) put("adb-pairing.txt", pair.readText())
            put("logcat.txt", logcatTail(600))
        }
        val uri = androidx.core.content.FileProvider.getUriForFile(
            ctx, ctx.packageName + ".files", out,
        )
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(Intent.createChooser(send, "分享诊断包").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrDefault(false)

        fun share(ctx: Context, text: String) {
        runCatching {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "havePlay 诊断报告")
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
