package dev.shizzi

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

enum class SessionState { IDLE, STARTING, ACTIVE, PAUSED, ERROR }

class TetherSession(private val context: Context) {

    private val testNetworkApi = TestNetworkApi(context)
    private val inspector = UpstreamInspector()

    private var resources: SessionResources? = null
    private var state = SessionState.IDLE
    private var detail = "not started"
    private var interfaceName: String? = null

    private var activeSince: Long = 0
    private var vpnMode = VpnMode.AUTO
    private var watchdog: SessionWatchdog? = null
    private var vpnReturnWatch: Thread? = null
    private var hotspotWatchdog: HotspotWatchdog? = null
    private var batteryGuard: Thread? = null
    private var upstreamMonitor: TetheringUpstreamMonitor? = null
    private var generation = 0L
    private var hotspotClosed = AtomicBoolean(false)
    private val startCancelled = AtomicBoolean(false)
    private var touchedHotspot = false
    /** 会话开始前热点是否已经开着（用户自己开的）。失败收尾时不能把它关掉。 */
    private var hotspotPreexisting = false
    private val control = DownstreamControl(context)
    private val teardown = SessionTeardown(context)
    private val downstream = DownstreamInspector()
    private var vpn = createVpnMonitor(0)

    val isActive: Boolean get() = state == SessionState.ACTIVE
    private val isLive: Boolean get() = state == SessionState.ACTIVE || state == SessionState.PAUSED

    fun requestStop() {
        startCancelled.set(true)
    }

    @Synchronized
    fun start(mode: VpnMode = VpnMode.AUTO): String {
        if (isActive) return status()
        if (state == SessionState.PAUSED) {
            // 暂停中再次请求开始（如用户改了 VPN 节点后重连）：收掉旧会话（不动热点）后完整重建
            finishSession(closeHotspot = false)
        }

        generation++
        hotspotClosed = AtomicBoolean(false)
        startCancelled.set(false)
        touchedHotspot = false
        hotspotPreexisting = control.wifiHotspotState().let {
            it == WifiHotspotState.ENABLED || it == WifiHotspotState.ENABLING
        }
        vpn = createVpnMonitor(generation)
        vpnMode = mode
        state = SessionState.STARTING
        SessionLog.info("session start requested (vpn mode ${mode.name.lowercase()})")

        SessionLog.info(
            "device: ${Build.MANUFACTURER} ${Build.MODEL}, " +
                "android ${Build.VERSION.RELEASE} (sdk ${Build.VERSION.SDK_INT}), " +
                "contract ${TetherService.CONTRACT_VERSION}",
        )

        return runCatching { bringUp() }
            .getOrElse { failure ->
                if (failure !is HotspotClosedException && failure !is StartCancelledException) {
                    Log.e(TAG, "start failed", failure)
                    SessionLog.error(
                        "start failed: ${failure.javaClass.simpleName}: ${failure.message}",
                    )
                }
                // 用户原本就开着热点时，启动失败不能顺手关掉它（touchedHotspot 只表示我们动过）。
                finishSession(
                    closeHotspot = touchedHotspot && !hotspotPreexisting && failure !is HotspotClosedException,
                )
                when (failure) {
                    is HotspotClosedException -> detail = "热点已关闭"
                    is StartCancelledException -> detail = "已取消启动"
                    else -> {
                        state = SessionState.ERROR
                        detail = "${failure.javaClass.simpleName}: ${failure.message}"
                    }
                }
                status()
            }
    }

    private fun checkNotCancelled() {
        if (startCancelled.get()) throw StartCancelledException()
    }

    private fun bringUp(): String {
        checkNotCancelled()
        check(vpnMode != VpnMode.ALWAYS || vpn.isVpnPresent()) { "请先连接 VPN，再开启共享。" }
        val group = SessionResources(testNetworkApi, context.connectivityManager())
        resources = group

        val name = group.acquire(tunAddresses(), TEST_NETWORK_DNS_SERVERS, AVAILABILITY_TIMEOUT_MS)
        interfaceName = name
        SessionLog.info("tun up: $name (mtu $TUN_MTU, $TUN_ADDRESS; IPv4-only: VPN 隧道无 IPv6)")
        checkNotCancelled()

        group.startDatapath(TUN_MTU)
        SessionLog.info("datapath attached to $name")
        followVpn(group)
        checkNotCancelled()

        upstreamMonitor = runCatching {
            TetheringUpstreamMonitor(context, checkNotNull(group.acquiredNetwork), name).also { monitor ->
                try { monitor.start() } catch (failure: Exception) { monitor.close(); throw failure }
            }
        }.onFailure { SessionLog.warn("upstream callback unavailable; using dumpsys") }.getOrNull()
        touchedHotspot = true
        preferTestNetworks()

        // MIUI 热点重启后上游偶发不切 test network（8s 窗口内观察过，实测第二次重启即成功）：
        // 失败先整轮重试一次，不再让用户手动点「开始共享」碰运气。
        var upstreamVerified = false
        for (attempt in 1..2) {
            if (attempt > 1) {
                SessionLog.info("upstream: test network not selected; retrying hotspot handover")
            }
            upstreamVerified = restartAndConfirmTetheringUpstream(
                restartHotspot = {
                    SessionLog.info("preparing downstream: restarting Wi-Fi hotspot before upstream confirmation")
                    restartHotspotForHandover()
                },
                checkSelected = { awaitUpstream(name) },
            )
            if (upstreamVerified) break
        }
        check(upstreamVerified) { "verifyUpstream: test network was not selected after hotspot restart" }
        SessionLog.info("upstream verified: $name is sole upstream")
        checkNotCancelled()
        requireHotspotOpen()

        state = SessionState.ACTIVE
        activeSince = System.currentTimeMillis()
        detail = "tethered clients routing through $name"

        teardown.installShutdownHook()
        startWatchdog(name)
        MdnsPeerNames.start()
        return status()
    }

    private fun followVpn(group: SessionResources) {
        if (vpnMode == VpnMode.NEVER) {
            SessionLog.info("vpn mode never: datapath left unbound")
            return
        }

        check(vpnMode != VpnMode.ALWAYS || vpn.isVpnPresent()) {
            "请先连接 VPN，再开启共享。"
        }
        vpn.follow(group, requireVpn = vpnMode == VpnMode.ALWAYS)
    }

    private fun startWatchdog(name: String) {
        val attempt = generation
        val guard = SessionWatchdog(name, observe = ::observeUpstream) { problem ->
            synchronized(this) {
                if (attempt == generation && isActive) {
                    val hotspot = control.wifiHotspotState()
                    if (hotspot.isStopped) onHotspotStopped(hotspot)
                    else {
                        SessionLog.warn("upstream drift: $problem")
                        tearDownAfter(problem)
                    }
                }
            }
        }
        watchdog = guard
        guard.start()
        startBatteryGuard()
    }

    /**
     * 共享期间盯住「电池优化豁免」。
     *
     * MIUI 的 DeviceIdleController 在 com.miui.powerkeeper 进程里，它会按自己那份省电策略重写
     * deviceidle 白名单——实测开共享（网络变化触发一轮策略同步）就把本应用从白名单里删了
     * （logcat: DeviceIdleController removeList=[10356]），前台服务随后会被冻。这里每 60s 查一次，
     * 掉了就用 shell 通道补回去（本进程是 shell/root，有 DEVICE_POWER）。
     */
    private fun startBatteryGuard() {
        batteryGuard?.interrupt()
        batteryGuard = Thread({
            while (true) {
                ensureBatteryExempt()
                try {
                    Thread.sleep(BATTERY_GUARD_INTERVAL_MS)
                } catch (_: InterruptedException) {
                    return@Thread
                }
            }
        }, "battery-guard").apply { isDaemon = true; start() }
    }

    private fun ensureBatteryExempt() {
        val power = context.getSystemService(PowerManager::class.java) ?: return
        val pkg = context.packageName
        val ignoring = runCatching { power.isIgnoringBatteryOptimizations(pkg) }.getOrDefault(true)
        if (ignoring) return
        runCatching {
            ProcessBuilder("cmd", "deviceidle", "whitelist", "+$pkg")
                .redirectErrorStream(true)
                .start()
                .waitFor(2, TimeUnit.SECONDS)
        }
        val restored = runCatching { power.isIgnoringBatteryOptimizations(pkg) }.getOrDefault(false)
        if (restored) {
            SessionLog.warn("battery: 系统撤销了电池优化豁免，已重新加回白名单")
        } else {
            SessionLog.warn("battery: 电池优化豁免丢失且补回失败（需要 shell/root 通道）")
        }
    }

    private fun createVpnMonitor(attempt: Long) = VpnUpstream(context) { problem ->
        synchronized(this) {
            if (attempt != generation) return@synchronized
            val hotspot = control.wifiHotspotState()
            if (hotspot.isStopped) {
                onHotspotStopped(hotspot)
                return@synchronized
            }
            when (state) {
                // VPN 掉线：fail-closed 暂停（V4War pauseForVpnDrop 思路）——停 datapath 让
                // 客户端流量进黑洞不泄漏，热点与 test network 保留，VPN 回来自动恢复
                SessionState.ACTIVE -> pauseForVpnDrop(problem)
                SessionState.PAUSED, SessionState.IDLE -> Unit
                else -> tearDownAfter(problem)
            }
        }
    }

    /** VPN 掉线：停 datapath（黑洞），保留热点与 test network，等 VPN 回来再恢复。 */
    private fun pauseForVpnDrop(problem: String) {
        SessionLog.warn("vpn lost: $problem; pausing sharing (datapath stopped, hotspot kept)")
        runCatching { resources?.pauseDatapath() }
            .onFailure { SessionLog.warn("pause datapath failed: ${it.message}") }
        state = SessionState.PAUSED
        detail = "VPN 已断开，共享已暂停（热点保留，恢复 VPN 后自动继续）"
        startVpnReturnWatch(generation)
    }

    /** 暂停期间每 2s 查一次 VPN 是否回来；回来则 [resumeAfterVpnDrop]。
     *  重配（awaitUpstream / 热点重启确认）最长可阻塞 30s+，必须在对象锁外执行：
     *  否则 status()/stop()（都 @Synchronized）会被拖死。锁只用于状态迁移与校验。 */
    private fun startVpnReturnWatch(attempt: Long) {
        vpnReturnWatch?.interrupt()
        vpnReturnWatch = Thread({
            while (true) {
                try {
                    Thread.sleep(VPN_RETURN_POLL_MS)
                } catch (_: InterruptedException) {
                    return@Thread
                }
                synchronized(this@TetherSession) {
                    if (attempt != generation || state != SessionState.PAUSED) return@Thread
                }
                if (vpn.isVpnPresent()) resumeAfterVpnDrop(attempt)
            }
        }, "vpn-return-watch").apply { isDaemon = true; start() }
    }

    /** VPN 恢复：重新挂 datapath、重新绑定 VPN handle、确认上游仍是 test network。
     *  在锁外执行（见 startVpnReturnWatch），每步之前用 generation 校验会话是否仍有效。 */
    private fun resumeAfterVpnDrop(attempt: Long) {
        synchronized(this) {
            if (attempt != generation || state != SessionState.PAUSED) return
        }
        val group = resources ?: return
        val name = interfaceName ?: return
        val hotspot = control.wifiHotspotState()
        if (hotspot.isStopped) {
            synchronized(this) { if (attempt == generation) onHotspotStopped(hotspot) }
            return
        }
        synchronized(this) { if (attempt != generation || state != SessionState.PAUSED) return }
        val ok = runCatching {
            group.startDatapath(TUN_MTU)
            vpn.follow(group, requireVpn = true)
            true
        }.getOrElse { failure ->
            SessionLog.warn("resume after vpn return failed: ${failure.message}")
            false
        }
        if (!ok) {
            runCatching { resources?.pauseDatapath() }
            return
        }
        val upstreamOk = runCatching { awaitUpstream(name) }.getOrDefault(false)
        if (!upstreamOk) {
            SessionLog.warn("resume: test network not upstream; re-confirming handover")
            var verified = false
            for (round in 1..2) {
                synchronized(this) { if (attempt != generation || state != SessionState.PAUSED) return }
                verified = runCatching {
                    restartAndConfirmTetheringUpstream(
                        restartHotspot = { restartHotspotForHandover() },
                        checkSelected = { awaitUpstream(name) },
                    )
                }.getOrDefault(false)
                if (verified) break
            }
            if (!verified) {
                SessionLog.warn("resume: handover re-confirm failed; staying paused")
                runCatching { resources?.pauseDatapath() }
                return
            }
        }
        synchronized(this) {
            if (attempt != generation) return
            state = SessionState.ACTIVE
            detail = "tethered clients routing through $name"
        }
        SessionLog.info("vpn restored; sharing resumed on $name")
    }

    private fun startHotspotWatchdog(attempt: Long, closed: AtomicBoolean) {
        lateinit var guard: HotspotWatchdog
        guard = HotspotWatchdog(context, control) { observed ->
            // Mark cancellation before taking the lock, so startup can stop between steps.
            closed.set(true)
            synchronized(this) {
                if (attempt == generation && hotspotWatchdog === guard && state != SessionState.IDLE) onHotspotStopped(observed)
            }
        }
        hotspotWatchdog = guard
        guard.start()
    }

    private fun onHotspotStopped(observed: WifiHotspotState) {
        SessionLog.info("Wi-Fi hotspot closed; stopping sharing")
        finishSession(closeHotspot = false)
        detail = "热点已关闭"
        if (observed == WifiHotspotState.FAILED) {
            state = SessionState.ERROR
            detail = "系统热点异常，已停止共享。"
        }
    }

    private fun requireHotspotOpen() {
        val observed = control.wifiHotspotState()
        check(observed != WifiHotspotState.FAILED) { "系统热点异常" }
        if (hotspotClosed.get() || observed.isStopped) throw HotspotClosedException()
    }

    private fun tearDownAfter(problem: String) {
        stop()

        val teardownProblem = detail.takeIf { state == SessionState.ERROR }
        state = SessionState.ERROR
        detail = when (teardownProblem) {
            null -> problem
            else -> "$problem; teardown incomplete: $teardownProblem"
        }
    }

    private fun preferTestNetworks() {
        val api = TetheringPreferenceApi(context)
        runCatching { api.setPreferTestNetworks(false) }
            .onFailure { SessionLog.warn("could not clear the stale test-network preference: ${it.message}") }
        api.setPreferTestNetworks(true)
    }

    private fun ensureDownstreamStarted() {
        val deadline = SystemClock.elapsedRealtime() + DOWNSTREAM_SETTLE_MS
        var observed = control.wifiHotspotState()
        // A start issued while the previous AP is disabling can otherwise be rejected.
        while (observed == WifiHotspotState.DISABLING && SystemClock.elapsedRealtime() < deadline) {
            checkNotCancelled()
            Thread.sleep(DOWNSTREAM_POLL_MS)
            observed = control.wifiHotspotState()
        }
        checkNotCancelled()
        if (observed == WifiHotspotState.ENABLED || observed == WifiHotspotState.ENABLING) {
            SessionLog.info("Wi-Fi hotspot already enabled or enabling; reusing downstream")
        } else {
            val (didStart, startDetail) = control.startWifiTethering()
            // The user or system may have enabled it between the state read and start request.
            check(didStart || control.isWifiHotspotStarted()) {
                "ensureDownstreamStarted: hotspot did not start ($startDetail)"
            }
        }

        awaitDownstreamReady()
    }

    private fun awaitDownstreamReady() {
        val deadline = SystemClock.elapsedRealtime() + DOWNSTREAM_SETTLE_MS
        var sawEnabling = false
        while (SystemClock.elapsedRealtime() < deadline) {
            checkNotCancelled()
            when (control.wifiHotspotState()) {
                WifiHotspotState.ENABLED -> {
                    SessionLog.info("Wi-Fi hotspot ready")
                    return
                }
                WifiHotspotState.ENABLING -> sawEnabling = true
                WifiHotspotState.DISABLING -> throw HotspotClosedException()
                WifiHotspotState.DISABLED -> if (sawEnabling) throw HotspotClosedException()
                WifiHotspotState.FAILED -> error("热点启动失败")
                WifiHotspotState.UNKNOWN -> Unit
            }
            Thread.sleep(DOWNSTREAM_POLL_MS)
        }
        error("等待热点开启超时，请检查系统热点设置。")
    }

    private fun awaitUpstream(name: String): Boolean {
        val deadline = SystemClock.elapsedRealtime() + UPSTREAM_SETTLE_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            checkNotCancelled()
            requireHotspotOpen()
            val observation = observeUpstream()
            val observed = observation.liveInterfaceNames(name)
            if (!observation.didTimeout && observed.isNotEmpty() && observed.all { it == name }) return true
            Thread.sleep(UPSTREAM_POLL_MS)
        }
        return false
    }

    private fun observeUpstream(): UpstreamObservation = upstreamMonitor?.observe() ?: inspector.observe()

    private fun restartHotspotForHandover() {
        // Ignore our deliberate AP transition; an old callback must not stop the new session.
        val previous = hotspotWatchdog
        hotspotWatchdog = null
        previous?.stop()
        hotspotClosed = AtomicBoolean(false)
        awaitHotspotStopped(
            readState = control::wifiHotspotState,
            stopHotspot = control::stopWifiTethering,
            isCancelled = startCancelled::get,
            nowMs = SystemClock::elapsedRealtime,
            sleepMs = Thread::sleep,
            timeoutMs = DOWNSTREAM_SETTLE_MS,
            pollMs = DOWNSTREAM_POLL_MS,
        )
        ensureDownstreamStarted()
        startHotspotWatchdog(generation, hotspotClosed)
    }

    @Synchronized
    fun stop(): String {
        startCancelled.set(true)
        finishSession(closeHotspot = true)
        return status()
    }

    private fun finishSession(closeHotspot: Boolean) {
        generation++
        val returnWatch = vpnReturnWatch
        vpnReturnWatch = null
        if (returnWatch != null && returnWatch != Thread.currentThread()) returnWatch.interrupt()
        MdnsPeerNames.stop()
        hotspotWatchdog?.stop()
        hotspotWatchdog = null
        watchdog?.stop()
        watchdog = null
        batteryGuard?.interrupt()
        batteryGuard = null
        vpn.stop()
        teardown.removeShutdownHook()

        val summary = if (activeSince == 0L) null else sessionSummary()

        val downstreamProblem = if (closeHotspot) teardown.releaseDownstream() else null

        upstreamMonitor?.close()
        upstreamMonitor = null

        // No downstream is using the TUN after a normal stop, so no route-settle wait is needed.
        teardown.releaseUpstreamSelection(if (downstreamProblem == null) null else interfaceName)

        val releaseProblems = resources?.release().orEmpty()
        resources = null

        interfaceName = null
        activeSince = 0
        state = if (downstreamProblem == null) SessionState.IDLE else SessionState.ERROR
        detail = downstreamProblem ?: "stopped"

        when (downstreamProblem) {
            null -> SessionLog.info("session stopped; downstream confirmed down")
            else -> SessionLog.error("teardown: $downstreamProblem")
        }
        if (releaseProblems.isNotEmpty()) {
            SessionLog.warn("${releaseProblems.size} resource(s) not released cleanly")
        }
        summary?.let(SessionLog::info)
    }

    private fun sessionSummary(): String {
        val traffic = interfaceName?.let(InterfaceCounters::read) ?: Traffic()
        val elapsed = when (activeSince) {
            0L -> 0L
            else -> System.currentTimeMillis() - activeSince
        }

        return "session summary: active ${formatDuration(elapsed)}, " +
            "${Traffic.format(traffic.up)} up, ${Traffic.format(traffic.down)} down"
    }

    private fun formatDuration(millis: Long): String {
        val totalSeconds = millis / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60

        return when {
            hours > 0 -> "${hours}h ${minutes}m"
            minutes > 0 -> "${minutes}m ${seconds}s"
            else -> "${seconds}s"
        }
    }

    @Synchronized
    fun status(): String {
        // 热点关闭检测交给 HotspotWatchdog 的独立线程（这里曾直接 onHotspotStopped：
        // finishSession 含停热点重试 + dumpsys，全程在本锁内，1s 轮询会把 RPC 拖死数秒，
        // 用户点「停止」也要排队等锁）。
        return JSONObject().apply {
        put("state", state.name)
        put("detail", detail)
        put("interface", interfaceName ?: JSONObject.NULL)

        put("isVpnBound", vpn.isBound)
        put("isVpnBypassed", isVpnBypassed())

        val traffic = interfaceName?.let(InterfaceCounters::read) ?: Traffic()
        put("bytesUp", traffic.up)
        put("bytesDown", traffic.down)
        val clients = if (isActive) hotspotClients() else emptyList()
        put("clientCount", if (isActive) {
            // 以 tethering 的真实已连客户端数为准；拿不到时退回 dumpsys wifi 的计数
            if (clients.isNotEmpty()) clients.size else downstream.countDevices()
        } else 0)
        put("clients", if (isActive) clientsJSON(clients) else "[]")
        }.toString()
    }

    /** 一台热点客户端的快照：tethering 的真实 IP/MAC + iw 的每站字节计数。 */
    private data class HotspotClient(
        val ip: String,
        val mac: String,
        val up: Long,
        val down: Long,
        val idleMs: Long,
    )

    private data class StationStat(val rx: Long, val tx: Long, val inactiveMs: Long)

    private var clientCache: Pair<Long, List<HotspotClient>>? = null
    private val clientCacheLock = Object()

    /**
     * 已连接客户端表（2s 缓存）。数据来源必须是 tethering 的 Client Information：
     * 热点的下游流量会被 NAT 成 TUN 地址（192.0.2.2）再进 datapath，datapath 统计里
     * 只有这一个假客户端，所有设备会合成一行。真实客户端 IP/MAC 只有 tethering 知道，
     * 每站流量用 iw station dump 的 rx/tx 字节（rx=客户端上传，tx=发给客户端=下载）。
     */
    private fun hotspotClients(): List<HotspotClient> {
        synchronized(clientCacheLock) {
            clientCache?.let { (at, list) ->
                if (System.currentTimeMillis() - at < 2_000L) return list
            }
        }
        val fresh = runCatching { loadHotspotClients() }.getOrDefault(emptyList())
        synchronized(clientCacheLock) { clientCache = System.currentTimeMillis() to fresh }
        return fresh
    }

    private fun loadHotspotClients(): List<HotspotClient> {
        val tethering = procOutput("dumpsys", "tethering") ?: return emptyList()
        val ipMac = Regex("""client:\s*/([0-9.]+)\s*\(([0-9a-fA-F:]{17})\)""").findAll(tethering)
            .map { it.groupValues[1] to it.groupValues[2].uppercase() }
            .distinct()
            .toList()
        if (ipMac.isEmpty()) return emptyList()
        val stations = readStationStats()
        return ipMac.map { (ip, mac) ->
            val st = stations[mac]
            HotspotClient(
                ip = ip,
                mac = mac,
                up = st?.rx ?: 0L,
                down = st?.tx ?: 0L,
                idleMs = st?.inactiveMs ?: 0L,
            )
        }
    }

    /** `iw dev <apIface> station dump` → MAC → 字节计数。AP 接口名从 `iw dev` 的 type AP 得到。 */
    private fun readStationStats(): Map<String, StationStat> {
        val ap = findApInterface() ?: return emptyMap()
        val out = procOutput("iw", "dev", ap, "station", "dump") ?: return emptyMap()
        val map = mutableMapOf<String, StationStat>()
        var mac: String? = null
        var rx = 0L
        var tx = 0L
        var inactive = 0L
        fun flush() {
            mac?.let { map[it] = StationStat(rx, tx, inactive) }
        }
        out.lineSequence().forEach { raw ->
            val line = raw.trim()
            when {
                line.startsWith("Station ") -> {
                    flush()
                    mac = line.removePrefix("Station ").substringBefore(" ").uppercase()
                    rx = 0L; tx = 0L; inactive = 0L
                }
                line.startsWith("rx bytes:") -> rx = line.substringAfter(":").trim().toLongOrNull() ?: rx
                line.startsWith("tx bytes:") -> tx = line.substringAfter(":").trim().toLongOrNull() ?: tx
                line.startsWith("inactive time:") ->
                    inactive = line.substringAfter(":").trim().removeSuffix("ms").trim().toLongOrNull() ?: inactive
            }
        }
        flush()
        return map
    }

    private fun findApInterface(): String? {
        val out = procOutput("iw", "dev") ?: return null
        var current: String? = null
        for (raw in out.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("Interface ")) {
                current = line.removePrefix("Interface ").trim()
            } else if (line == "type AP" && !current.isNullOrBlank()) {
                return current
            }
        }
        return null
    }

    private fun procOutput(vararg cmd: String): String? = runCatching {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val out = p.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)
        out
    }.getOrNull()

    /** 设备表 JSON。优先用 tethering 真实客户端表；拿不到时退回 datapath（仅聚合到一个 TUN 地址）。 */
    private fun clientsJSON(clients: List<HotspotClient>): String {
        val out = org.json.JSONArray()
        if (clients.isNotEmpty()) {
            for (c in clients) {
                out.put(
                    JSONObject()
                        .put("ip", c.ip)
                        .put("mac", c.mac)
                        .put("hostname", MdnsPeerNames.nameOf(c.ip) ?: JSONObject.NULL)
                        .put("up", c.up)
                        .put("down", c.down)
                        .put("idleMs", c.idleMs),
                )
            }
            return out.toString()
        }
        val stats = resources?.datapathStatsJSON() ?: "[]"
        val entries = runCatching { org.json.JSONArray(stats) }.getOrNull() ?: return "[]"
        val macByIP = arpTable()
        for (i in 0 until entries.length()) {
            val entry = entries.optJSONObject(i) ?: continue
            val ip = entry.optString("ip")
            if (ip.isBlank() || ip == TUN_ADDRESS) continue
            out.put(
                JSONObject()
                    .put("ip", ip)
                    .put("mac", macByIP[ip] ?: JSONObject.NULL)
                    .put("hostname", MdnsPeerNames.nameOf(ip) ?: JSONObject.NULL)
                    .put("up", entry.optLong("up"))
                    .put("down", entry.optLong("down"))
                    .put("idleMs", entry.optLong("idleMs")),
            )
        }
        return out.toString()
    }

    private var arpCache: Pair<Long, Map<String, String>>? = null
    private var arpCacheLock = Object()
    /** ARP 表：IP → MAC。热点客户端连上后才会出现条目。每 2s 缓存，避免每秒 status() 都起进程。 */
    private fun arpTable(): Map<String, String> {
        synchronized(arpCacheLock) {
            val cached = arpCache
            if (cached != null && System.currentTimeMillis() - cached.first < 2_000L) return cached.second
        }
        val fresh = runCatching {
            val process = ProcessBuilder("ip", "neigh", "show").start()
            val output = process.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            process.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)
            val pattern = Regex("""^(\S+)\s+dev\s+\S+\s+lladdr\s+([0-9a-fA-F:]+)""")
            output.lineSequence().mapNotNull { line ->
                pattern.find(line)?.let { it.groupValues[1] to it.groupValues[2].uppercase() }
            }.toMap()
        }.getOrDefault(emptyMap())
        synchronized(arpCacheLock) { arpCache = System.currentTimeMillis() to fresh }
        return fresh
    }

    private fun isVpnBypassed(): Boolean {
        if (vpnMode != VpnMode.NEVER) return false
        if (!isActive) return false

        return vpn.isVpnPresent()
    }

    /**
     * 测试 TUN 只配 IPv4。
     *
     * VPN 隧道（mihomo / 官方 Go 内核）都只有 IPv4：tun0 没有 IPv6 地址，IPv6 路由是
     * unreachable；而 tethering 的 IPv6 协调器只要上游有 IPv6 就会给热点客户端发 RA + 编
     * IPv6 DNS。iPhone 优先用 IPv6（含 IPv6 DNS），于是解析/连接全部失败，表现「连着但不
     * 能用」；安卓机回退 IPv4 快，才看起来正常。上游不给 IPv6 → 下游自动退回纯 IPv4。
     */
    private fun tunAddresses() = listOf(
        buildLinkAddress(java.net.InetAddress.getByName(TUN_ADDRESS), TUN_PREFIX_LENGTH),
    )

    private companion object {
        const val TAG = "TetherSession"
        const val TUN_ADDRESS = "192.0.2.2"
        const val TUN_PREFIX_LENGTH = 24

        const val TUN_MTU = 1500
        const val AVAILABILITY_TIMEOUT_MS = 10_000
        const val UPSTREAM_SETTLE_MS = 8_000L
        const val UPSTREAM_POLL_MS = 500L

        const val DOWNSTREAM_SETTLE_MS = 20_000L
        const val DOWNSTREAM_POLL_MS = 200L

        const val VPN_RETURN_POLL_MS = 2_000L

        /** MIUI 的省电策略同步没有固定周期，60s 查一次足够，代价只是一次 binder 查询。 */
        const val BATTERY_GUARD_INTERVAL_MS = 60_000L
    }
}
