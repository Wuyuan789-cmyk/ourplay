package com.callacat.ourplay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import hev.htproxy.TProxyService
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * 薄壳 VpnService：建 TUN → 写 hev yml → libhev-socks5-tunnel 把 TUN 流量
 * 转发到本机 ourplay-cli 的 SOCKS5（127.0.0.1:1080）。
 *
 * DNS 策略：ourplay 隧道仅 TCP，UDP 不上隧道。因此不把 DNS 放进 TUN，
 * 而是显式指定公共 DNS 并用 excludeRoute 让 53 流量走底层网络直连；
 * LAN / CGNAT 网段同样排除，保证 adb / 内网管理面不失联。
 */
class OurplayVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null

    /** 内核看门狗（两种模式共用）：定期探测，连续无响应则重建。 */
    @Volatile
    private var watchdogRunning = false
    /** 连续「探测失败 → 重建」的轮数；用于判定固定节点失效并自动换点。 */
    private var probeFailRebuilds = 0
    private var watchdogThread: Thread? = null

    /** VPN 模式网络变化唤醒：onAvailable/onLost 时 release 让看门狗立即探测，不等 15s 轮询。 */
    private val watchdogWake = Semaphore(0)
    /** 网络变化只影响 VPN 模式；端口模式不注册回调。 */
    @Volatile
    private var vpnWatchdog = false
    private var netCallbackDefault: ConnectivityManager.NetworkCallback? = null
    private var netCallbackAll: ConnectivityManager.NetworkCallback? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.i(TAG, "onStartCommand enter action=${intent?.action}")
        if (intent?.action == ACTION_STOP) {
            // 停止必须自包含：不依赖 onDestroy（实测可能不执行 → tun0 残留）
            stopCoreWatchdog()
            unregisterNetworkCallback()
            egressChecked = false
            runCatching { protectedProxy?.stop() }
            protectedProxy = null
            // 用户主动停止：看门狗一并停表，否则 30 分钟后会把内核拉回来
            OurplayPortKeepalive.cancel(this)
            stopForeground(STOP_FOREGROUND_REMOVE)
            teardown()
            OurplayRuntime.stop()
            // 节点快照里是短租约凭据，用户主动断开后不再需要，留在盘上等于白送
            runCatching { File(filesDir, ".ourplay/nodes.json").delete() }
            stopSelf()
            return START_NOT_STICKY
        }
        // 仅端口模式：意图显式指定 ACTION_START_PORT；系统重启（intent=null）时按持久化模式恢复。
        val portMode = intent?.action == ACTION_START_PORT ||
            (intent?.action == null && ConnMode.mode(this) == ConnMode.MODE_PORT)
        if (portMode) {
            return startPortMode(intent)
        }
        // 切回 VPN 模式：绝不与 VpnService 抢端口，看门狗停表
        OurplayPortKeepalive.cancel(this)
        unregisterNetworkCallback()
        startForegroundNotify()
        val region = intent?.getStringExtra(EXTRA_REGION)
            ?: prefs().getString(PREF_REGION, "hk")
            ?: "hk"
        val node = intent?.getStringExtra(EXTRA_NODE)
            ?: prefs().getString(PREF_NODE, "").orEmpty()

        // 关键顺序：先起内核、等它取到节点并监听 SOCKS5，再建 TUN + 启 hev。
        // 反过来（先建 TUN）时，内核自己的出网流量可能被自己的 TUN 捕获 → 它等 SOCKS5、
        // SOCKS5 等它取节点，形成死锁，表现就是「一直连接中 + [resolve] 反复重试」。
        watchdogRunning = true
        Thread({
            // 后台放几分钟后回来，节点目录快照已经过期：先丢掉快照，强制重新取一批
            val idle = System.currentTimeMillis() - lastCoreStartAt
            if (lastCoreStartAt > 0L && idle > STALE_SNAPSHOT_MS) {
                runCatching { File(filesDir, ".ourplay/nodes.json").delete() }
                vpnLog("vpn: 距上次连接 ${idle / 1000}s，已丢弃节点快照并强制重新取目录")
            }
            lastCoreStartAt = System.currentTimeMillis()
            vpnLog("vpn: start core first region=$region node=${node.ifEmpty { "auto" }}")
            // 方案 A：先起「受保护出口代理」，再让内核把 TCP 出网都拨到它（loopback 不进 VPN，
            // 代理侧对每个上游 socket 调 protect()）——这样节点 IP 轮换也不受影响。
            val proxyAddr = ensureProxy()
            // 每次建链都重新跑一次数据面诊断：原来只在进程内首次连接时跑，
            // 导致后续连接 UI 永远拿不到 diag 结果（表现为一直卡在「连接中」）。
            egressChecked = false
            vpnLog("vpn: protected proxy=$proxyAddr")
            var started = OurplayRuntime.start(
                this, region, node,
                upstreamProxy = proxyAddr,
                upstreamProxyToken = proxyToken(),
                customNode = CustomNodeStore.selected(this)?.coreArg,
                rulesPath = RouteConfig.prepareRulesFile(this, RouteConfig.mode(this)),
                directAll = RouteConfig.mode(this) == RouteMode.Direct,
            )
            vpnLog("vpn: core start=$started state=${OurplayRuntime.processState()}")
            var ready = started && waitCoreReady(CORE_READY_TIMEOUT_MS)
            vpnLog("vpn: core ready=$ready")
            if (!ready && watchdogRunning) {
                // 首轮取节点可能整批撞上抖动节点（实测 [resolve] 探活失败 connection reset）。
                // 重起一次内核 = 服务端重新下发一批短租约节点，成功率显著提高。
                vpnLog("vpn: first attempt not ready, retry with a fresh node set")
                runCatching { OurplayRuntime.stop() }
                Thread.sleep(600)
                started = OurplayRuntime.start(
                    this, region, node,
                    upstreamProxy = proxyAddr,
                    upstreamProxyToken = proxyToken(),
                    customNode = CustomNodeStore.selected(this)?.coreArg,
                )
                ready = started && waitCoreReady(CORE_READY_TIMEOUT_MS)
                vpnLog("vpn: retry core start=$started ready=$ready")
            }
            mainHandler.post {
                if (!watchdogRunning) return@post
                if (!ready) {
                    vpnLog("vpn: abort, core never became ready")
                    sendBroadcast(Intent(ACTION_CORE_FAILED).setPackage(packageName))
                    teardown()
                    runCatching { OurplayRuntime.stop() }
                    runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                    stopSelf()
                    return@post
                }
                establishTunAndForward()
                if (tun == null) {
                    vpnLog("vpn: tun establish failed")
                    runCatching { OurplayRuntime.stop() }
                    return@post
                }
                vpnLog("vpn: tun up, core already listening")
                // CMP-513：VPN 模式也要数据面看门狗——内核活着不代表经隧道能取到数据。
                healthWake = watchdogWake
                startCoreWatchdog(OurplayRuntime.VPN_PORT, vpn = true)
                registerNetworkCallback()
            }
        }, "ourplay-vpn-boot").start()
        return START_STICKY
    }

    /** 仅端口模式：只起 Go 内核监听 0.0.0.0:<端口>，不建 TUN、不接管流量。 */
    private fun startPortMode(intent: Intent?): Int {
        val port = ConnMode.port(this)
        // 端口模式不建 TUN，不需要网络变化回调（VPN 模式专属）
        unregisterNetworkCallback()
        startForegroundNotify(port)
        val region = intent?.getStringExtra(EXTRA_REGION)
            ?: prefs().getString(PREF_REGION, "hk")
            ?: "hk"
        val node = intent?.getStringExtra(EXTRA_NODE)
            ?: prefs().getString(PREF_NODE, "").orEmpty()
        val started = OurplayRuntime.start(
            this,
            region,
            node,
            listen = ConnMode.listenAddr(this),
            auth = ConnMode.auth(this),
        )
        if (!started) {
            Log.e(TAG, "core start failed (port mode)")
            sendBroadcast(Intent(ACTION_CORE_FAILED).setPackage(packageName))
            stopCoreWatchdog()
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf()
            return START_NOT_STICKY
        }
        // 屏幕熄灭/省电策略可能冻结进程或让内核假死：看门狗连续 3 次探测失败就重启内核。
        startCoreWatchdog(port, vpn = false)
        // 进程级兜底：ColorOS 收掉整个 App 时上面的线程一起死，靠 AlarmManager 30 分钟检查拉起内核。
        OurplayPortKeepalive.arm(this)
        Log.i(TAG, "port mode listening 0.0.0.0:$port region=$region node=${node.ifEmpty { "auto" }}")
        return START_STICKY
    }

    /**
     * 数据面看门狗（VPN / 端口共用）：探测失败连续 3 次即重建。
     * VPN 模式探测换成端到端（经 SOCKS5 CONNECT 真正建连目标并读回数据），
     * 因为「内核 accept 正常」不等于「经隧道能出网」；网络变化唤醒的那一拍失败立即重建。
     */
    private fun startCoreWatchdog(port: Int, vpn: Boolean) {
        stopCoreWatchdog()
        watchdogRunning = true
        vpnWatchdog = vpn
        watchdogThread = Thread({
            var fails = 0
            var woken = false
            var startedAt = System.currentTimeMillis()
            var lastProbeEnd = 0L
            try {
                while (watchdogRunning) {
                    // 内核启动宽限期：ready 之前不计数，避免把「正在启动」误判成故障
                    if (!OurplayRuntime.coreFlow.value.ready &&
                        System.currentTimeMillis() - startedAt < START_GRACE_MS
                    ) {
                        Thread.sleep(500)
                        continue
                    }
                    // 探测节流：网络回调可能连发，最少隔 2s 再探，避免惊群把失败次数瞬间叠满
                    val gap = System.currentTimeMillis() - lastProbeEnd
                    if (gap < PROBE_MIN_GAP_MS) Thread.sleep(PROBE_MIN_GAP_MS - gap)

                    // 代理是内核唯一的出网出口：任何时刻它没了，内核就全链路 i/o timeout。
                    // 这里每轮探测前先确认，死掉就地复活并重启内核（不改策略、不重建 TUN）。
                    // 仅 VPN 模式：端口模式从不创建出口代理，protectedProxy 恒为 null，
                    // 不加 vpn 门控会被误判成「代理失效」，进而带着分流参数重启端口内核。
                    val proxyPort = protectedProxy?.port ?: 0
                    if (vpn && proxyPort == 0 && watchdogRunning) {
                        runCatching { protectedProxy?.stop() }
                        protectedProxy = null
                        val addr = ensureProxy()
                        vpnLog("watchdog: 出口代理失效 -> 复活 $addr 并重启内核")
                        runCatching { OurplayRuntime.stop() }
                        OurplayRuntime.start(
                            this,
                            prefs().getString(PREF_REGION, "hk") ?: "hk",
                            prefs().getString(PREF_NODE, "").orEmpty(),
                            upstreamProxy = addr,
                            upstreamProxyToken = proxyToken(),
                            customNode = CustomNodeStore.selected(this)?.coreArg,
                            rulesPath = RouteConfig.prepareRulesFile(this, RouteConfig.mode(this)),
                            directAll = RouteConfig.mode(this) == RouteMode.Direct,
                        )
                    }

                    val wasHealthy = OurplayRuntime.healthy
                    val settled = System.currentTimeMillis() - startedAt > START_GRACE_MS
                    // 端口模式也做端到端 TLS 探活：否则「SOCKS5 打招呼成功」会被当成健康，
                    // 掩盖「节点接了连接但数据回不来」这种数据面故障
                    val ok = if (vpn) probeDataPlane(port) else probeDataPlaneAuthed(port)
                    lastProbeEnd = System.currentTimeMillis()
                    if (ok) {
                        fails = 0
                        probeFailRebuilds = 0
                        OurplayRuntime.markHealthy()
                    } else {
                        Log.w(TAG, "core watchdog: 无响应 mode=${if (vpn) "vpn" else "port"} woken=$woken fails=${fails + 1}/3")
                        // 本来健康、被网络变化唤醒后探测失败 → 立即重建（换网/底层隧道已坏）。
                        // 定时轮询（非唤醒）失败才累计计数，连续 3 次重建；
                        // 唤醒但本来就不健康（启动/重建中）不计数，靠定时轮询稳步判定，避免抖动惊群。
                        if (woken && wasHealthy && settled) {
                            fails = 0
                            OurplayRuntime.markUnhealthy("network-change probe failed")
                            val rebuilt = if (vpn) rebuildVpn("network-change") else restartPortCore()
                            Log.i(TAG, "[watchdog] rebuild reason=network-change ok=$rebuilt")
                            if (rebuilt) {
                                startedAt = System.currentTimeMillis()
                                woken = false
                                continue
                            }
                        } else if (!woken) {
                            fails++
                            // 连续 2 次失败（≈30s）就先把 UI 拉到「重连中」，别再假绿；
                            // 第 3 次才真正重建，避免单次抖动误重建。
                            if (fails >= FAIL_THRESHOLD - 1) {
                                OurplayRuntime.markUnhealthy("probe-fail")
                            }
                            if (fails >= FAIL_THRESHOLD) {
                                fails = 0
                                OurplayRuntime.markUnhealthy("probe-fail")
                                val rebuilt = if (vpn) rebuildVpn("probe-fail") else restartPortCore()
                                Log.i(TAG, "[watchdog] rebuild reason=probe-fail ok=$rebuilt")
                                if (rebuilt) {
                                    startedAt = System.currentTimeMillis()
                                    woken = false
                                    continue
                                }
                            }
                        }
                    }
                    woken = waitNext(vpn)
                }
            } catch (_: InterruptedException) {
                // 正常停止
            }
        }, "ourplay-core-watchdog").apply {
            isDaemon = true
            start()
        }
    }

    /** 等下一轮探测：VPN 模式可被网络变化唤醒，端口模式固定轮询。返回 true=被唤醒。 */
    private fun waitNext(vpn: Boolean): Boolean = if (vpn) {
        val woken = watchdogWake.tryAcquire(PROBE_INTERVAL_MS, TimeUnit.MILLISECONDS)
        if (woken) watchdogWake.drainPermits()
        woken
    } else {
        Thread.sleep(PROBE_INTERVAL_MS)
        false
    }

    private fun stopCoreWatchdog() {
        watchdogRunning = false
        vpnWatchdog = false
        watchdogThread?.interrupt()
        watchdogThread = null
        watchdogWake.drainPermits()
        healthWake = null
    }

    /** 端口模式端到端探针：SOCKS5 用户名密码认证 + CONNECT + TLS（认证方式见 ConnMode.auth）。 */
    private fun probeDataPlaneAuthed(port: Int): Boolean {
        val auth = ConnMode.auth(this)
        val parts = auth.split(':', limit = 2)
        val user = parts.getOrElse(0) { "" }
        val pass = parts.getOrElse(1) { "" }
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress("127.0.0.1", port), 3000)
                val deadline = System.nanoTime() + PROBE_BUDGET_NS
                val out = s.getOutputStream()
                val inp = s.getInputStream()
                fun remain(): Int =
                    ((deadline - System.nanoTime()) / 1_000_000L).toInt().coerceIn(1, PROBE_BUDGET_MS)
                fun readN(n: Int): ByteArray? {
                    val buf = ByteArray(n); var got = 0
                    while (got < n) {
                        s.soTimeout = remain()
                        val r = inp.read(buf, got, n - got)
                        if (r < 0) return null
                        got += r
                    }
                    return buf
                }
                out.write(byteArrayOf(5, 2, 0, 2)); out.flush()
                val hello = readN(2) ?: return false
                if (hello[0].toInt() != 5) return false
                if (hello[1].toInt() == 2) {
                    val ab = ByteArray(3 + user.length + pass.length)
                    ab[0] = 1
                    ab[1] = user.length.toByte()
                    user.toByteArray(Charsets.UTF_8).copyInto(ab, 2)
                    ab[2 + user.length] = pass.length.toByte()
                    pass.toByteArray(Charsets.UTF_8).copyInto(ab, 3 + user.length)
                    out.write(ab); out.flush()
                    val asr = readN(2) ?: return false
                    if (asr[0].toInt() != 1 || asr[1].toInt() != 0) return false
                }
                out.write(byteArrayOf(5, 1, 0, 3, PROBE_HOST.length.toByte()))
                out.write(PROBE_HOST.toByteArray(Charsets.US_ASCII))
                out.write(byteArrayOf(0x01, 0xBB.toByte())); out.flush()
                val resp = readN(4) ?: return false
                if (resp[1].toInt() != 0) return false
                val addrLen = when (resp[3].toInt() and 0xFF) {
                    1 -> 4; 4 -> 16
                    3 -> (readN(1)?.get(0)?.toInt() ?: return false) and 0xFF
                    else -> return false
                }
                if (readN(addrLen + 2) == null) return false
                s.soTimeout = remain()
                val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                    .createSocket(s, PROBE_HOST, PROBE_PORT, true) as SSLSocket
                try {
                    tls.soTimeout = remain()
                    tls.startHandshake()
                } finally {
                    runCatching { tls.close() }
                }
                true
            }
        } catch (e: Throwable) {
            Log.d(TAG, "probeDataPlaneAuthed failed: $e")
            false
        }
    }

    /** 端口模式：只做 SOCKS5 打招呼（不建连目标），能读回 0x05 即说明内核在 accept/响应。 */
    /**
     * VPN 模式端到端探针：SOCKS5 CONNECT www.gstatic.com:443 → 在其上做一次真实 TLS 握手。
     * 拿到 ServerHello/证书即证明「内核在听 + 隧道能真正出网 + 数据面能回包」，
     * 避免「CONNECT 成功但数据黑洞」的假活。总预算 8s。
     */
    private fun probeDataPlane(port: Int): Boolean = try {
        Socket().use { s ->
            // 必须在 connect 之后取流：Android 的 Socket.getInputStream/OutputStream 在未连接时抛
            // SocketException（会被下面的 catch 吞成假失败，redroid 实锤）。
            s.connect(InetSocketAddress("127.0.0.1", port), 3000)
            val deadline = System.nanoTime() + PROBE_BUDGET_NS
            val out = s.getOutputStream()
            val inp = s.getInputStream()
            fun remain(): Int =
                ((deadline - System.nanoTime()) / 1_000_000L).toInt().coerceIn(1, PROBE_BUDGET_MS)
            fun readN(n: Int): ByteArray? {
                val buf = ByteArray(n)
                var got = 0
                while (got < n) {
                    s.soTimeout = remain()
                    val r = inp.read(buf, got, n - got)
                    if (r < 0) return null
                    got += r
                }
                return buf
            }
            // 无认证握手（VPN 模式内核只听回环）
            out.write(byteArrayOf(5, 1, 0))
            out.flush()
            val hello = readN(2) ?: return false
            if (hello[0].toInt() != 5 || hello[1].toInt() != 0) return false
            // CONNECT 域名:443（443 = 0x01BB）
            out.write(byteArrayOf(5, 1, 0, 3, PROBE_HOST.length.toByte()))
            out.write(PROBE_HOST.toByteArray(Charsets.US_ASCII))
            out.write(byteArrayOf(0x01, 0xBB.toByte()))
            out.flush()
            val resp = readN(4) ?: return false
            if (resp[0].toInt() != 5 || resp[1].toInt() != 0) return false
            val addrLen = when (resp[3].toInt() and 0xFF) {
                1 -> 4
                4 -> 16
                3 -> {
                    val l = readN(1) ?: return false
                    l[0].toInt() and 0xFF
                }
                else -> return false
            }
            if (readN(addrLen + 2) == null) return false
            // TLS 握手（默认信任库校验 gstatic 证书）——真正读回数据才算活
            s.soTimeout = remain()
            val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(s, PROBE_HOST, PROBE_PORT, true) as SSLSocket
            try {
                tls.soTimeout = remain()
                tls.startHandshake()
            } finally {
                runCatching { tls.close() }
            }
            true
        }
    } catch (e: Throwable) {
        Log.d(TAG, "probeDataPlane failed: $e")
        false
    }

    /** VPN 模式完全重建：停 hev + 关旧 TUN + 停内核 → 重新建 TUN + 起内核（region/node 读 prefs）。 */
    private fun rebuildVpn(reason: String): Boolean {
        if (!watchdogRunning) return false
        Log.w(TAG, "[watchdog] rebuild start reason=$reason")
        OurplayRuntime.noteRebuild(reason)
        teardown()
        OurplayRuntime.stop()
        if (!watchdogRunning) return false
        val region = prefs().getString(PREF_REGION, "hk") ?: "hk"
        var node = prefs().getString(PREF_NODE, "").orEmpty()
        // 与首次连接同序：先内核、等就绪，再建 TUN（否则同样会自捕获死锁）
        val idle = System.currentTimeMillis() - lastCoreStartAt
        if (reason == "probe-fail") probeFailRebuilds++
        // 连续两轮「探测失败重建」仍不通：多半是当前固定节点已失效，
        // 丢掉固定节点与节点快照，让内核重新取目录、换一个节点再试。
        if (probeFailRebuilds >= 2 && CustomNodeStore.selected(this) == null) {
            runCatching { File(filesDir, ".ourplay/nodes.json").delete() }
            if (node.isNotBlank()) {
                prefs().edit().putString(PREF_NODE, "").apply()
                vpnLog("rebuild: 连续 $probeFailRebuilds 轮数据面不通，丢弃固定节点 $node 与节点快照，重新选点")
                node = ""
            }
            probeFailRebuilds = 0
        } else if (lastCoreStartAt > 0L && idle > STALE_SNAPSHOT_MS) {
            runCatching { File(filesDir, ".ourplay/nodes.json").delete() }
            vpnLog("rebuild: 空闲 ${idle / 1000}s，丢弃节点快照重新取目录")
        }
        lastCoreStartAt = System.currentTimeMillis()
        vpnLog("rebuild: start core first")
        val proxyAddr = ensureProxy()
        if (!OurplayRuntime.start(
                this, region, node,
                upstreamProxy = proxyAddr,
                upstreamProxyToken = proxyToken(),
                customNode = CustomNodeStore.selected(this)?.coreArg,
                rulesPath = RouteConfig.prepareRulesFile(this, RouteConfig.mode(this)),
                directAll = RouteConfig.mode(this) == RouteMode.Direct,
            )
        ) return false
        if (!waitCoreReady(CORE_READY_TIMEOUT_MS)) {
            vpnLog("rebuild: core never ready")
            return false
        }
        establishTunAndForward(announce = false)
        if (tun == null) {
            Log.e(TAG, "[watchdog] rebuild: tun 重建失败")
            return false
        }
        return true
    }

    private fun restartPortCore(): Boolean {
        if (!watchdogRunning) return false
        val region = prefs().getString(PREF_REGION, "hk") ?: "hk"
        val node = prefs().getString(PREF_NODE, "").orEmpty()
        OurplayRuntime.stop()
        return OurplayRuntime.start(
            this,
            region,
            node,
            listen = ConnMode.listenAddr(this),
            auth = ConnMode.auth(this),
        )
    }

    /**
     * 网络变化回调：VPN 生效时默认网络恒为 VPN 自身，底层 WiFi↔蜂窝切换不一定触发
     * registerDefaultNetworkCallback，所以再注册一条全量 INTERNET 网络回调兜底。
     */
    private fun registerNetworkCallback() {
        if (netCallbackDefault != null) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = wakeWatchdog("available")
            override fun onLost(network: Network) = wakeWatchdog("lost")
        }
        runCatching { cm.registerDefaultNetworkCallback(cb) }
            .onSuccess {
                netCallbackDefault = cb
                Log.i(TAG, "network callback(default) registered")
            }
            .onFailure { Log.w(TAG, "registerDefaultNetworkCallback failed: $it") }
        runCatching {
            cm.registerNetworkCallback(
                NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build(),
                cb,
            )
        }.onSuccess {
            netCallbackAll = cb
            Log.i(TAG, "network callback(all) registered")
        }.onFailure { Log.w(TAG, "registerNetworkCallback failed: $it") }
    }

    private fun unregisterNetworkCallback() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        netCallbackDefault?.let { cb ->
            netCallbackDefault = null
            runCatching { cm.unregisterNetworkCallback(cb) }
        }
        netCallbackAll?.let { cb ->
            netCallbackAll = null
            runCatching { cm.unregisterNetworkCallback(cb) }
        }
    }

    private fun wakeWatchdog(why: String) {
        if (!watchdogRunning || !vpnWatchdog) return
        Log.i(TAG, "[watchdog] network $why -> prompt probe")
        watchdogWake.release()
    }

    /** 用户在系统状态栏/设置里断开 VPN 时回调，必须自包含收尾。 */
    override fun onRevoke() {
        Log.i(TAG, "onRevoke: vpn revoked by system/user")
        stopCoreWatchdog()
        unregisterNetworkCallback()
        teardown()
        OurplayRuntime.stop()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        sendBroadcast(Intent(ACTION_VPN_REVOKED).setPackage(packageName))
        stopSelf()
    }

    /** 划掉 App 不销毁 VPN，否则一划就断网。 */
    override fun onTaskRemoved(rootIntent: Intent?) {
        Log.i(TAG, "onTaskRemoved: keep service alive, vpn stays up")
    }

    override fun onDestroy() {
        stopCoreWatchdog()
        unregisterNetworkCallback()
        stopForeground(true)
        teardown()
        OurplayRuntime.stop()
        super.onDestroy()
    }


    private fun establishTunAndForward(announce: Boolean = true) {
        if (tun != null) return
        val builder = Builder()
            .setSession(getString(R.string.app_name))
            .setMtu(1500)
            .addAddress("10.200.0.2", 32)
            .addRoute("0.0.0.0", 0)
            .addRoute("::", 0)
            .addDnsServer(DNS_PRIMARY)
            .addDnsServer(DNS_FALLBACK)
            .setBlocking(false)
            .setMetered(false)

        // 分应用代理（移植 ccspeed）：白名单且有效选中集非空 → 只有选中应用进 VPN；
        // 否则全量。全量模式必须把本 App（含同 UID 的 ourplay-cli 子进程）排除出 TUN，
        // 否则 dial 节点会被自身回环捕获；白名单模式不能与 addAllowedApplication 混用，
        // 而自身不在 allowed 列表里本就不进 VPN，天然满足直连条件。
        val mode = PerAppConfig.mode(this)
        val allowed = if (PerAppConfig.whitelistActive(this)) PerAppConfig.effectiveSelected(this) else emptySet()
        vpnLog("tun: route mode=$mode allowed=${allowed.size} [${allowed.joinToString(",")}]")
        if (mode == PerAppConfig.MODE_WHITELIST && allowed.isEmpty()) {
            Log.i(TAG, "whitelist selected but effective empty (0 apps) -> fallback to full")
        }
        allowed.forEach { pkg ->
            runCatching { builder.addAllowedApplication(pkg) }
                .onFailure { Log.w(TAG, "addAllowedApplication($pkg) failed: $it") }
        }
        if (allowed.isEmpty()) {
            // 注意：这里绝不能再枚举已安装应用（getInstalledApplications）——
            // MIUI / HyperOS 等 ROM 会因此弹「读取已安装应用列表」的系统授权框，
            // 用户看到的就是「点连接突然要权限」。内核自身的出网已由 ProtectedProxy
            // 的 protect() 保护，不再需要 allowlist-others 这种反向兜底。
            val r = runCatching { builder.addDisallowedApplication(packageName) }
            vpnLog("tun: disallow self ok=${r.isSuccess}${r.exceptionOrNull()?.let { " err=$it" } ?: ""}")
        }

        // 路由排除（LAN / DNS / 节点 IP）只在 API 33+ 可用：
        // addRoute(IpPrefix) 与 excludeRoute(IpPrefix) 都是 Android 13 引入的，
        // 低版本没有任何等价的排除 API。Android 12 上的替代保障是：
        //   ① ProtectedProxy 的 protect()（与 API 无关，内核所有 TCP 出网都绕过 TUN）
        //   ② 内核 DNS 走 TCP 经同一个出口代理（resolver.go），不依赖路由排除
        //   ③ Java 侧的订阅/推荐抓取经内核 SOCKS5（远端解析域名）
        var bypass = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val exclude = listOf(
                "192.168.0.0/16", "172.16.0.0/12", "100.64.0.0/10",
                "$DNS_PRIMARY/32", "$DNS_FALLBACK/32",
            )
            for (cidr in exclude) {
                runCatching {
                    val (addr, len) = cidr.split("/")
                    builder.excludeRoute(IpPrefix(InetAddress.getByName(addr), len.toInt()))
                }.onFailure { Log.w(TAG, "excludeRoute $cidr failed: $it") }
            }
            // 把内核要连的节点/接口 IP 也从 TUN 摘出去（VPN 自身流量无法靠 UID 排除，
            // 只能靠最长前缀匹配让这些目标走物理网络，否则内核连节点会自环成 i/o timeout）
            VpnBypass.snapshot().forEach { entry ->
                runCatching {
                    val ip = entry.substringBefore('/')
                    val bits = entry.substringAfter('/', "32").toIntOrNull() ?: 32
                    builder.excludeRoute(IpPrefix(InetAddress.getByName(ip), bits))
                    bypass++
                }
            }
        } else {
            Log.i(TAG, "API ${Build.VERSION.SDK_INT} 无 excludeRoute（API 33+ 才有），依赖 protect() 绕过 TUN")
        }
        vpnLog("tun: bypass routes=$bypass (api=${Build.VERSION.SDK_INT})")

        val fd = runCatching { builder.establish() }.getOrNull()
        vpnLog("tun: establish=${fd != null}")
        if (fd == null) {
            Log.e(TAG, "establish() null —— 授权被拒或接口冲突（如其他 VPN 占用）")
            if (announce) {
                sendBroadcast(Intent(ACTION_VPN_CONFLICT).setPackage(packageName))
                runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                stopSelf()
            }
            return
        }
        tun = fd
        isRunning = true
        Log.i(TAG, "tun up fd=${fd.fd}")

        val yml = writeHevConfig()
        val ok = runCatching { TProxyService.TProxyStartService(yml, fd.fd) }
            .onFailure { Log.e(TAG, "hev start failed: $it", it) }
            .getOrDefault(false)
        vpnLog("tun: hev start=$ok")
        if (ok && !egressChecked) {
            egressChecked = true
            Thread({
                // 分层诊断（3s 后跑一次）：tunnelPlain / tls / dns 三个数字即可定位断点
                Thread.sleep(3000)
                if (watchdogRunning) {
                    var plain = probeTunnelPlain(vpnPortOrDefault())
                    var tls = probeDataPlane(vpnPortOrDefault())
                    // 节点抖动时单次探测很容易误判：失败再补两轮，仍失败才下「不通」的结论
                    var retry = 0
                    while (!plain && retry < 2 && watchdogRunning) {
                        retry++
                        Thread.sleep(1500)
                        plain = probeTunnelPlain(vpnPortOrDefault())
                        tls = probeDataPlane(vpnPortOrDefault())
                    }
                    val dnsMs = resolveMs("api.ourplay.com.cn")
                    // 把「内核 ready ≠ 数据面可用」的真实结果回传 UI
                    runCatching {
                        sendBroadcast(
                            Intent(ACTION_DATA_PLANE)
                                .setPackage(packageName)
                                .putExtra("ok", plain),
                        )
                    }
                    vpnLog(
                        "diag: tunnelPlain=$plain tls=$tls dnsMs=$dnsMs " +
                            "bypass=${VpnBypass.snapshot().size} " +
                            "proxy=${protectedProxy?.port ?: 0}" +
                            if (retry > 0) " retry=$retry" else "",
                    )
                    if (!plain && watchdogRunning) {
                        val proxyAlive = protectedProxy?.port ?: 0 > 0
                        if (!proxyAlive) {
                            // 代理没了 → 内核的拨号目标已经失效，先复活代理再重启内核
                            vpnLog("diag: 出口代理已失效 -> 重建代理并重启内核")
                            mainHandler.post {
                                if (!watchdogRunning) return@post
                                runCatching { protectedProxy?.stop() }
                                protectedProxy = null
                                val addr = ensureProxy()
                                vpnLog("diag: 新代理=$addr，重启内核")
                                runCatching { OurplayRuntime.stop() }
                                OurplayRuntime.start(
                                    this,
                                    prefs().getString(PREF_REGION, "hk") ?: "hk",
                                    prefs().getString(PREF_NODE, "").orEmpty(),
                                    upstreamProxy = addr,
                                    upstreamProxyToken = proxyToken(),
                                )
                            }
                        } else {
                            // 代理活着但隧道不通：如果用的是自定义节点，多半是节点本身死了
                            // （公共免费节点寿命很短），连续多轮就明确写出来，便于用户判断。
                            if (CustomNodeStore.selected(this) != null) {
                                customFailRounds++
                                if (customFailRounds == 3) {
                                    vpnLog(
                                        "diag: 自定义节点 ${CustomNodeStore.selected(this)?.addr} " +
                                            "连续 3 轮不通 —— 节点可能已失效，建议在「节点」页换一个",
                                    )
                                }
                            }
                            // 交给看门狗下一轮/下次重建处理。
                            // （不再切「反向白名单」策略——它会枚举已安装应用并触发 ROM 授权框）
                            vpnLog("diag: 代理存活但数据面不通，等待下一轮探测")
                        }
                    } else if (plain) {
                        customFailRounds = 0
                        vpnLog("diag: 数据面正常")
                    }
                }
            }, "ourplay-diag").apply { isDaemon = true }.start()
        }
        if (!ok) {
            Log.e(TAG, "hev TProxyStartService 返回 false")
            runCatching { fd.close() }
            tun = null
            isRunning = false
            if (announce) {
                sendBroadcast(Intent(ACTION_CORE_FAILED).setPackage(packageName))
                runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                stopSelf()
            }
            return
        }
        Log.i(TAG, "hev started config=$yml")
    }

    /**
     * hev yml：SOCKS5 指向 ourplay-cli。
     * 不启用 socks5.udp：实测本项目的 zs 节点不接受 UDP（裸 SS UDP 与
     * preamble+SS UDP 均无回包，见 4.7.2 联调日志），所以 UDP 直接丢弃 ——
     * 这样 QUIC 会快速失败并回退 TCP，而不是被中继拖住 8 秒。
     * 内核的 UDP 中继代码（udp.go）保留：将来接自定义节点（支持 UDP 的 SS 服务端）可直接用。
     * mtu 与 VpnService.Builder 对齐 1500。
     */
    private fun writeHevConfig(): String {
        val f = File(filesDir, "hev.yml").apply { parentFile?.mkdirs() }
        f.writeText(
            """
            tunnel:
              mtu: 1500
              multi-queue: false
              ipv4: 10.200.0.2
              ipv6: 'fc00::2'

            socks5:
              port: 1080
              address: 127.0.0.1
              pipeline: false

            misc:
              log-level: info
              log-file: ${File(filesDir, "hev.log").absolutePath}
              connect-timeout: 10000
              read-write-timeout: 60000
            """.trimIndent(),
        )
        return f.absolutePath
    }

    private fun teardown() {
        // 注意：这里绝不能停掉出口代理——内核进程还活着并持有旧端口，一停就全线 i/o timeout
        runCatching { TProxyService.TProxyStopService() }
        runCatching { tun?.close() }
        tun = null
        isRunning = false
    }

    private fun prefs() = getSharedPreferences("ourplay", MODE_PRIVATE)

    /** VPN 模式下内核 SOCKS5 端口；端口模式读用户设定端口。 */
    private fun vpnPortOrDefault(): Int =
        if (OurplayRuntime.running) {
            ConnMode.port(this).let {
                if (ConnMode.mode(this) == ConnMode.MODE_PORT) it else OurplayRuntime.VPN_PORT
            }
        } else {
            OurplayRuntime.VPN_PORT
        }

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * TUN 自排除策略：
     * false = addDisallowedApplication(自己)（标准做法）
     * true  = 反向：逐个 addAllowedApplication(其它所有应用)，自己因不在名单里而不进 TUN
     * 实测本机出现「TUN 起来后内核连节点 i/o timeout」= 自身流量被自己的 TUN 捕获，
     * 此时自动切到 true 重建，见 establishTunAndForward 末尾的 egress 自测。
     */

    /** 上次启动内核的时间：空闲很久后重连时，旧节点目录快照里的节点多半已失效。 */
    @Volatile
    private var lastCoreStartAt = 0L

    /** 自定义节点连续不通的轮数（用于提示"节点已失效"）。 */
    @Volatile
    private var customFailRounds = 0

    /** 受保护出口代理（方案 A：逐 socket protect 的落地实现）。 */
    private var protectedProxy: ProtectedProxy? = null

    /** 受保护代理的会话密钥：内核出示它才能用代理（没有密钥的连接会被拒）。 */
    private fun proxyToken(): String = protectedProxy?.token.orEmpty()

    /** 代理跟随「服务」而不是「TUN」生命周期：teardown 重建 TUN 时不能关它。 */
    @Synchronized
    private fun ensureProxy(): String {
        val p = protectedProxy ?: ProtectedProxy(this).also { protectedProxy = it }
        if (p.port == 0) runCatching { p.start() }
        return if (p.port > 0) "127.0.0.1:${p.port}" else ""
    }

    /** 本次连接是否已做过 egress 自测（避免每次重建都测）。 */
    @Volatile
    private var egressChecked = false

    /**
     * 分层诊断：分别测「隧道裸 TCP（不依赖 DNS/证书）」「隧道内 TLS」「本机 DNS 解析」，
     * 用来定位数据面到底断在哪一层。
     */
    private fun probeTunnelPlain(port: Int, ip: String = "1.1.1.1"): Boolean = try {
        java.net.Socket().use { sock ->
            sock.connect(java.net.InetSocketAddress("127.0.0.1", port), 3000)
            sock.soTimeout = 5000
            val out = sock.getOutputStream()
            val inp = sock.getInputStream()
            out.write(byteArrayOf(5, 1, 0)); out.flush()
            if (inp.read() != 5) return false
            inp.read()
            val host = ip.split(".").map { it.toInt().toByte() }.toByteArray()
            out.write(byteArrayOf(5, 1, 0, 1) + host + byteArrayOf(0, 80)); out.flush()
            val rep = ByteArray(4)
            var g = 0
            while (g < 4) {
                val r = inp.read(rep, g, 4 - g); if (r < 0) return false; g += r
            }
            if (rep[1].toInt() != 0) return false
            val skip = ByteArray(6)
            g = 0
            while (g < 6) {
                val r = inp.read(skip, g, 6 - g); if (r < 0) break; g += r
            }
            out.write("GET / HTTP/1.0\r\nHost: $ip\r\n\r\n".toByteArray()); out.flush()
            val buf = ByteArray(64)
            inp.read(buf) > 0
        }
    } catch (_: Throwable) {
        false
    }

    private fun resolveMs(host: String): Long = runCatching {
        val t0 = System.currentTimeMillis()
        java.net.InetAddress.getByName(host)
        System.currentTimeMillis() - t0
    }.getOrDefault(-1L)

    

    

    /** VPN 启动链路日志：落 filesDir/vpn.log（滚动 32KB），真机排障时界面直接显示尾部。 */
    private fun vpnLog(msg: String) {
        Log.i(TAG, msg)
        DiagnosticLogs.append(filesDir, "vpn.log", msg, maxBytes = 32 * 1024, keepLines = 200)
    }

    /** 等内核进入 ready（SOCKS5 已监听）；期间不建 TUN，避免内核出网流量被自己的 TUN 捕获。 */
    private fun waitCoreReady(timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (!watchdogRunning && tun == null && !isRunning && !OurplayRuntime.running) {
                // 用户已取消 / 内核已退出
                return false
            }
            if (OurplayRuntime.coreFlow.value.ready) return true
            try {
                Thread.sleep(200)
            } catch (_: InterruptedException) {
                return false
            }
        }
        return false
    }

    private fun startForegroundNotify(port: Int? = null) {
        val mgr = getSystemService(NotificationManager::class.java)
        mgr.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.vpn_notification_channel),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, OurplayVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n: Notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_power)
            .setContentTitle(
                getString(
                    if (port == null) R.string.vpn_notification_title
                    else R.string.port_notification_title,
                ),
            )
            .setContentText(
                if (port == null) getString(R.string.vpn_notification_text)
                else getString(R.string.port_notification_text, port),
            )
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(null, getString(R.string.btn_disconnect), stopIntent).build(),
            )
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
    }

    companion object {
        private const val TAG = "ourplay-vpn"

        /** 空闲超过这个时长再连接，就认为节点目录快照已过期。 */
        private const val STALE_SNAPSHOT_MS = 120_000L

        /** 看门狗信号量：回前台时用它立刻触发一次体检，而不是干等 15s。 */
        @Volatile
        private var healthWake: java.util.concurrent.Semaphore? = null

        @Volatile
        private var appContextStatic: android.content.Context? = null

        /** 供 UI 追加一行 vpn.log（UDP 自检等一次性结果）。 */
        @JvmStatic
        fun appendLog(line: String) {
            val dir = appContextStatic?.filesDir ?: return
            DiagnosticLogs.append(dir, "vpn.log", line, maxBytes = 32 * 1024, keepLines = 200)
        }

        /** 由 Activity 在回到前台时调用：让看门狗立即体检一次。 */
        @JvmStatic
        fun requestHealthCheck() {
            runCatching { healthWake?.release() }
        }


        /** egress 探测目标：纯 IP，不依赖 DNS */
        private val EGRESS_PROBES = listOf("1.1.1.1" to 443, "8.8.8.8" to 443)
        /** 内核就绪等待上限（先内核后 TUN：取节点首轮失败是 5/10/15s 退避，长尾要留够）。 */
        private const val CORE_READY_TIMEOUT_MS = 45_000L
        private const val PROBE_INTERVAL_MS = 15_000L
        private const val FAIL_THRESHOLD = 3
        private const val START_GRACE_MS = 30_000L
        /**
         * 端到端探针：CONNECT www.gstatic.com:443 后做一次真实 TLS 握手，总预算 8s。
         * 不用 80 端口：实测加速节点对 80 支持不一致（同一节点 443 通、80 不通），
         * 拿 80 当判据会假失败并触发重建风暴（redroid 2026-12-01 实锤）。
         */
        private const val PROBE_HOST = "www.gstatic.com"
        private const val PROBE_PORT = 443
        private const val PROBE_BUDGET_MS = 8000
        private const val PROBE_BUDGET_NS = 8_000_000_000L
        /** 两次探测之间的最小间隔（网络回调可能连发）。 */
        private const val PROBE_MIN_GAP_MS = 2000L

        private const val CHANNEL_ID = "ourplay_vpn"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_STOP = "com.callacat.ourplay.action.STOP"
        /** 仅端口模式启动（只开 SOCKS5 端口，不建 TUN）。 */
        const val ACTION_START = "com.callacat.ourplay.action.START"
        /** 数据面探测结果回传 UI：extra "ok" = 隧道是否真的能出网。 */
        const val ACTION_DATA_PLANE = "com.callacat.ourplay.action.DATA_PLANE"
        const val ACTION_START_PORT = "com.callacat.ourplay.action.START_PORT"
        private const val EXTRA_REGION = "region"
        private const val EXTRA_NODE = "node"
        const val PREF_REGION = "region"
        const val PREF_NODE = "node"
        /** 固定节点失效回退自动后留痕：节点列表页据此把该节点标红一次。 */
        const val PREF_NODE_FAILED = "node_failed"

        private const val DNS_PRIMARY = "223.5.5.5"
        private const val DNS_FALLBACK = "1.1.1.1"

        const val ACTION_VPN_CONFLICT = "com.callacat.ourplay.action.VPN_CONFLICT"
        const val ACTION_VPN_REVOKED = "com.callacat.ourplay.action.VPN_REVOKED"
        const val ACTION_CORE_FAILED = "com.callacat.ourplay.action.CORE_FAILED"

        /** TUN 是否已建立 */
        @Volatile
        var isRunning = false
            private set

        fun start(context: Context, region: String, node: String) {
            context.getSharedPreferences("ourplay", Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_REGION, region)
                .putString(PREF_NODE, node)
                .apply()
            val i = Intent(context, OurplayVpnService::class.java)
                .putExtra(EXTRA_REGION, region)
                .putExtra(EXTRA_NODE, node)
            context.startForegroundService(i)
        }

        /** 仅端口模式：只起 Go 内核开 SOCKS5 端口（0.0.0.0:<端口>，带认证），不建 TUN。 */
        fun startPort(context: Context, region: String, node: String) {
            context.getSharedPreferences("ourplay", Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_REGION, region)
                .putString(PREF_NODE, node)
                .apply()
            val i = Intent(context, OurplayVpnService::class.java)
                .setAction(ACTION_START_PORT)
                .putExtra(EXTRA_REGION, region)
                .putExtra(EXTRA_NODE, node)
            context.startForegroundService(i)
        }

        fun stop(context: Context) {
            val i = Intent(context, OurplayVpnService::class.java)
            // 双路停止：ACTION_STOP 让 service 自包含 teardown；stopService 兜底
            runCatching { context.startService(i.setAction(ACTION_STOP)) }
                .onFailure { Log.w(TAG, "stop via ACTION_STOP failed: $it") }
            runCatching { context.stopService(Intent(context, OurplayVpnService::class.java)) }
                .onFailure { Log.w(TAG, "stopService failed: $it") }
        }
    }
}