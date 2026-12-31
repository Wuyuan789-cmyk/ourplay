package com.callacat.ourplay

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import java.io.File
import java.util.concurrent.TimeUnit

/** Go 核心状态。ready = SOCKS5 已监听，可以承载流量。 */
data class CoreStatus(
    val ready: Boolean = false,
    val node: String = "",
    val region: String = "",
    val isp: String = "",
    /** ready 时刻（epoch ms），0 = 未就绪 */
    val since: Long = 0L,
)

/** `-list-nodes -json` 的一条记录；alive/latencyMs 是 CLI 真实隧道探活值，不是目录字段。 */
data class NodeInfo(
    val server: String,
    val port: Int,
    val isp: String,
    val region: String,
    val alive: Boolean,
    val latencyMs: Long,
    /** false = 本轮没真正测速（取票失败降级），与「测过但不通」不同。 */
    val probed: Boolean = true,
) {
    val addr: String get() = "$server:$port"
}

/**
 * ourplay-cli native 进程管理。
 *
 * 二进制走 jniLibs/<abi>/libourplay.so：APK installer 把它解压到 nativeLibraryDir
 * （/data/app/.../lib/<abi>/），该目录允许 untrusted_app exec；assets → filesDir
 * 的路径在 Android 10+ 会被 SELinux execute_no_trans 拒绝（ccspeed 踩过）。
 */
object OurplayRuntime {
    private const val TAG = "ourplay-runtime"

    /** VPN 模式固定回环：TUN 流量由 hev 转发到本机，不对外开端口。 */
    const val VPN_PORT = 1080
    const val LISTEN = "127.0.0.1:$VPN_PORT"

    @Volatile
    private var process: Process? = null

    private val _running = MutableStateFlow(false)
    val runningFlow = _running.asStateFlow()

    private val _core = MutableStateFlow(CoreStatus())
    val coreFlow = _core.asStateFlow()

    /**
     * 数据面健康态：由看门狗端到端探测维护，ready 只说明 SOCKS5 在听，
     * healthy 才说明经隧道能真正取到数据（CMP-513：内核活着但数据面死了要能区分）。
     */
    private val _healthy = MutableStateFlow(false)
    val healthyFlow = _healthy.asStateFlow()

    val healthy: Boolean
        get() = _healthy.value

    /** 看门狗探测成功时置真，让 UI 从「重连中」切回「已连接」。 */
    fun markHealthy() {
        if (!_healthy.value) {
            _healthy.value = true
            Log.i(TAG, "data plane healthy")
        }
    }

    /** 探测失败时置假；UI 据此显示「重连中（自动恢复）」而非假绿。 */
    fun markUnhealthy(reason: String) {
        if (_healthy.value) Log.w(TAG, "data plane unhealthy: $reason")
        _healthy.value = false
    }

    /** 最近一次看门狗重建原因，真机复现时结合 logcat 的 [watchdog] rebuild 行定位。 */
    @Volatile
    var lastRebuild: String = ""
        private set

    fun noteRebuild(reason: String) {
        lastRebuild = reason
    }

    @Volatile
    var lastLog: String = ""
        private set

    /** 固定节点失效、核心自动回退自动选择时发一条事件（携带失效节点 ip:port）。 */
    private val _pinFallback = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val pinFallback = _pinFallback.asSharedFlow()

    @Volatile
    private var appContext: Context? = null

    /** Android 的 tzdata 目录（不同版本位置不同，取第一个存在的）。 */
    private fun zoneInfoDir(): String? = listOf(
        "/apex/com.android.tzdata/etc/tz",
        "/system/usr/share/zoneinfo",
        "/data/misc/zoneinfo/current/zoneinfo",
    ).firstOrNull { File(it).isDirectory }

    private fun nativeBinary(ctx: Context): File =
        File(ctx.applicationInfo.nativeLibraryDir, "libourplay.so")

    /**
     * 把凭据写进应用私有目录的临时文件（0600），内核启动时读走并删除。
     * 目的：避免凭据出现在进程参数（/proc/<pid>/cmdline 对 root/adb 可见）。
     */
    private fun writeSecretFile(ctx: Context, name: String, content: String): File? = runCatching {
        val dir = File(ctx.filesDir, ".ourplay").apply { mkdirs() }
        val f = File(dir, name)
        f.writeText(content)
        f.setReadable(false, false)
        f.setReadable(true, true)
        f.setWritable(false, false)
        f.setWritable(true, true)
        f
    }.getOrNull()

    private fun verifyBinary(bin: File): Boolean {
        if (!bin.exists()) {
            Log.e(TAG, "native binary not found: ${bin.absolutePath}")
            return false
        }
        if (!bin.canExecute()) {
            Log.e(TAG, "native binary not executable: ${bin.absolutePath}")
            return false
        }
        return true
    }

    @Synchronized
    fun start(
        ctx: Context,
        region: String,
        node: String,
        listen: String = LISTEN,
        auth: String = "",
        parentWatch: Boolean = true,
        upstreamProxy: String = "",
        upstreamProxyToken: String = "",
        protectSocket: String = "",
        rulesPath: String? = null,
        directAll: Boolean = false,
        cc: Boolean = false,
    ): Boolean {
        if (process?.alive() == true) return true
        appContext = ctx.applicationContext
        startupFailed = false
        killStale()
        val bin = nativeBinary(ctx)
        if (!verifyBinary(bin)) return false

        val args = mutableListOf(bin.absolutePath, "-listen", listen, "-region", region)
        if (cc) args += listOf("-cc-nodes")
        if (directAll) args += listOf("-direct-all")
        // Android：内核出自己的 socket 必须交给 App 调 VpnService.protect，否则会被本 App 的 TUN 捕获
        if (protectSocket.isNotBlank()) args += listOf("-protect-socket", protectSocket)
        if (!rulesPath.isNullOrBlank()) args += listOf("-rules", rulesPath)
        if (auth.isNotBlank()) {
            val f = writeSecretFile(ctx, "auth", auth)
            if (f == null) {
                Log.e(TAG, "写 SOCKS5 认证凭据文件失败")
                return false
            }
            args += listOf("-auth-file", f.absolutePath)
        }
        if (node.isNotBlank()) {
            args += listOf("-node", node)
        }
        val pb = ProcessBuilder(args).apply {
            directory(ctx.filesDir)
            redirectErrorStream(true)
            environment()["HOME"] = ctx.filesDir.absolutePath
            // Go 只认 TZ 环境变量；不注入时 core.log 会打 UTC，和 vpn.log 看起来差 8 小时
            environment()["TZ"] = java.util.TimeZone.getDefault().id
            // Go 在 Android 上找不到 /usr/share/zoneinfo，只认 ZONEINFO 指向的目录；
            // 不设的话 core.log 会一直是 UTC（与 vpn.log 差 8 小时）。
            zoneInfoDir()?.let { environment()["ZONEINFO"] = it }
            // 兜底：Android 的 tzdata 是打包文件，Go 读不了；直接给偏移（分钟，含夏令时）
            val tz = java.util.TimeZone.getDefault()
            environment()["OURPLAY_TZ_OFFSET_MIN"] =
                (tz.getOffset(System.currentTimeMillis()) / 60000).toString()
            // Android 无 /etc/resolv.conf：纯 Go 解析器会退到 [::1]:53 被拒。
            // 注入可达 DNS（核心 resolver.go 读取），进程已 addDisallowedApplication，可直连。
            environment()["OURPLAY_DNS"] = "223.5.5.5:53"
            // 父进程（本 App）被杀后内核不得留成孤儿占着端口不响应：核心检测到被收养即自退。
            // 闹钟兜底路径可能没有前台服务陪着壳进程，这种「故意脱离监护」由调用方显式关闭。
            if (parentWatch) environment()["OURPLAY_PARENT_WATCH"] = "1"
            // 受保护出口代理：内核所有 TCP 出网改走本机代理，由 App 侧 protect() 放行
            if (upstreamProxy.isNotBlank()) environment()["OURPLAY_UPSTREAM_PROXY"] = upstreamProxy
            // 代理的会话密钥：没有它，同设备任意 App 扫到回环端口就能借代理绕出隧道
            if (upstreamProxyToken.isNotBlank()) environment()["OURPLAY_PROXY_TOKEN"] = upstreamProxyToken
        }
        val started = runCatching { pb.start() }
            .onFailure { Log.e(TAG, "ProcessBuilder.start failed: $it", it) }
            .getOrNull() ?: return false
        process = started
        _core.value = CoreStatus()
        _healthy.value = false
        _running.value = true
        Thread({ drainLog(started) }, "ourplay-log").apply { isDaemon = true }.start()
        lastLog = if (node.isBlank()) "started region=$region" else "started region=$region node=$node"
        Log.i(TAG, lastLog)
        return true
    }

    @Synchronized
    fun stop() {
        val p = process
        process = null
        _running.value = false
        _healthy.value = false
        _core.value = CoreStatus()
        if (p != null) {
            runCatching { p.destroy() }
            val exited = runCatching { p.waitFor(2, TimeUnit.SECONDS) }.getOrDefault(false)
            if (!exited) {
                Log.w(TAG, "core 未响应 SIGTERM，强制结束")
                runCatching { p.destroyForcibly() }
            }
        }
        // SIGSTOP/卡死的内核不响应 SIGTERM，会一直占着 1080 让新内核 bind 失败；
        // pkill -9 兜底按名字清理本 App 的内核进程。
        killStale()
        lastLog = "stopped"
        Log.i(TAG, lastLog)
    }

    val running: Boolean
        get() = process?.alive() == true

    /** 诊断用：内核进程是否还在，已退出则给出退出码（-1 = 还在跑/取不到）。 */
    fun processState(): String {
        val p = process
        if (p == null) return "未启动"
        return try {
            if (p.isAlive) "运行中"
            else "已退出(code ${runCatching { p.exitValue() }.getOrNull() ?: "?"})"
        } catch (_: Throwable) {
            "未知"
        }
    }

    /** 诊断用：最近几行内核输出。 */
    fun recentLogLines(ctx: Context, limit: Int = 3): List<String> = runCatching {
        File(ctx.filesDir, "core.log").readLines()
            .filter { it.isNotBlank() }
            .takeLast(limit)
    }.getOrDefault(emptyList())

    private fun killStale() {
        runCatching {
            ProcessBuilder("sh", "-c", "pkill -9 -f libourplay.so")
                .redirectErrorStream(true).start().waitFor()
        }
    }

    private fun Process.alive(): Boolean =
        try { isAlive } catch (_: Throwable) { false }

    private val nodeRe = Regex("""节点 (\S+) region=(\S*) isp=(\S*)""")
    private val readyRe = Regex("""SOCKS5 监听""")

    /**
     * 内核启动失败标记：无网络时官方路径取不到节点，内核仍照常打印「SOCKS5 监听」，
     * 但那不是可用的连接——此前直接把 ready 置真，UI 假装「已连接」。
     * 见到「[startup] 初始取节点失败」即置位；之后必须等到任一「拿到节点」的日志
     * （CC 源 / 自定义节点 / 固定节点 / 选定节点 / 换节点 / 启动成功）才放行 ready。
     * 网络恢复时 refresh 成功会打印「换节点」，ready 随之放行。
     */
    @Volatile
    var startupFailed: Boolean = false
        private set
    private val pinFallbackRe = Regex("""\[node\] 固定节点 (\S+) .*回退自动""")
    private val zsApiRe = Regex("""\[zs\] api=([0-9a-fA-F:.]+):\d+""")

    /** 内核 stdout 也落一份到 filesDir/core.log（保留最近 64KB），真机排障可直接取用。 */
    private fun appendCoreLog(line: String) {
        val ctx = appContext ?: return
        DiagnosticLogs.append(
            ctx.filesDir, "core.log", line,
            maxBytes = 64 * 1024, keepLines = 300, withStamp = false,
        )
    }

    private fun drainLog(p: Process) {
        try {
            p.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    lastLog = line
                    Log.i(TAG, line)
                    appendCoreLog(line)
                    when {
                        line.contains("[startup] 初始取节点失败") -> startupFailed = true
                        // 任一「拿到节点」的日志都解除失败标记
                        line.contains("[node] 内置 CC 源") ||
                            line.contains("[node] 自定义节点") ||
                            line.contains("[node] 使用固定节点") ||
                            line.contains("[resolve] 选定节点") ||
                            line.contains("[refresh] 换节点") ||
                            nodeRe.containsMatchIn(line) -> startupFailed = false
                    }
                    if (readyRe.containsMatchIn(line) && !startupFailed) {
                        val cur = _core.value
                        if (!cur.ready) _core.value = cur.copy(ready = true, since = System.currentTimeMillis())
                    }
                    nodeRe.find(line)?.let { m ->
                        _core.value = _core.value.copy(
                            node = m.groupValues[1],
                            region = m.groupValues[2],
                            isp = m.groupValues[3],
                        )
                    }
                    zsApiRe.find(line)?.let { m ->
                        // 取票服务器不在 TUN 排除表里时，核心自己的取票请求会绕回隧道（protect 失效机型），
                        // 表现为「节点连上但不转发数据」。这里学到地址后补进排除表，下次建 TUN 生效。
                        VpnBypass.add(m.groupValues[1])
                    }
                    pinFallbackRe.find(line)?.let { m ->
                        val addr = m.groupValues[1]
                        // 回退事实先落盘：UI 不在前台/已销毁时也不能留着失效的固定节点
                        appContext?.getSharedPreferences("ourplay", Context.MODE_PRIVATE)?.edit()
                            ?.putString(OurplayVpnService.PREF_NODE, "")
                            ?.putString(OurplayVpnService.PREF_NODE_FAILED, addr)
                            ?.apply()
                        _pinFallback.tryEmit(addr)
                    }
                }
            }
        } catch (_: Throwable) {
            // 进程被杀时 read 抛异常，走 finally 统一收尾
        } finally {
            if (process === p) {
                process = null
                _running.value = false
                _healthy.value = false
                _core.value = CoreStatus()
            }
        }
    }

    /**
     * 调 `<bin> -list-nodes -json -region <code>` 取实测节点列表（含 alive/latency）。
     * 阻塞调用，必须在 IO 线程。CLI 同时把节点快照写到 `$HOME/.ourplay/nodes.json`
     * （HOME=filesDir，与应用私有目录同源），随后 `-node` 起进程时靠快照解析租约凭据。
     */
    fun listNodes(ctx: Context, region: String, timeoutSec: Long = 150, cc: Boolean = false): List<NodeInfo> {
        val bin = nativeBinary(ctx)
        if (!verifyBinary(bin)) throw IllegalStateException("native binary 不可用")
        val cmd = mutableListOf(bin.absolutePath, "-list-nodes", "-json", "-region", region)
        if (cc) cmd += "-cc-nodes"
        val pb = ProcessBuilder(cmd).apply {
            directory(ctx.filesDir)
            environment()["HOME"] = ctx.filesDir.absolutePath
            // Go 只认 TZ 环境变量；不注入时 core.log 会打 UTC，和 vpn.log 看起来差 8 小时
            environment()["TZ"] = java.util.TimeZone.getDefault().id
            // Go 在 Android 上找不到 /usr/share/zoneinfo，只认 ZONEINFO 指向的目录；
            // 不设的话 core.log 会一直是 UTC（与 vpn.log 差 8 小时）。
            zoneInfoDir()?.let { environment()["ZONEINFO"] = it }
            // 兜底：Android 的 tzdata 是打包文件，Go 读不了；直接给偏移（分钟，含夏令时）
            val tz = java.util.TimeZone.getDefault()
            environment()["OURPLAY_TZ_OFFSET_MIN"] =
                (tz.getOffset(System.currentTimeMillis()) / 60000).toString()
            environment()["OURPLAY_DNS"] = "223.5.5.5:53"
        }
        val p = pb.start()
        val errBuf = StringBuilder()
        Thread({
            runCatching { p.errorStream.bufferedReader().forEachLine { errBuf.appendLine(it) } }
        }, "ourplay-list-err").apply { isDaemon = true }.start()
        // stdout 读取必须放独立线程：readText() 阻塞到子进程关 stdout，
        // 若子进程卡死不退出，后面的 waitFor 超时永远到不了（探测协程永久挂起）。
        var out = ""
        var readFailure: Throwable? = null
        val outThread = Thread({
            try {
                out = p.inputStream.bufferedReader().use { it.readText() }
            } catch (t: Throwable) {
                readFailure = t
            }
        }, "ourplay-list-out").apply { isDaemon = true; start() }
        val finished = p.waitFor(timeoutSec.toLong(), TimeUnit.SECONDS)
        if (!finished) {
            p.destroy()
            runCatching { p.waitFor(2, TimeUnit.SECONDS) }
            if (p.isAlive) p.destroyForcibly()
            runCatching { p.outputStream.close() }
            runCatching { p.errorStream.close() }
            outThread.join(2000)
            throw IllegalStateException("节点探测超时（${timeoutSec}s）")
        }
        outThread.join(2000)
        if (p.exitValue() != 0) {
            val last = errBuf.lineSequence().lastOrNull { it.isNotBlank() } ?: "exit ${p.exitValue()}"
            throw IllegalStateException("节点探测失败：$last")
        }
        val arr = JSONArray(out)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            NodeInfo(
                server = o.getString("server"),
                port = o.getInt("port"),
                isp = o.optString("isp"),
                region = o.optString("region"),
                alive = o.optBoolean("alive"),
                latencyMs = o.optLong("latency_ms"),
                probed = o.optBoolean("probed", true),
            )
        }
    }

}
