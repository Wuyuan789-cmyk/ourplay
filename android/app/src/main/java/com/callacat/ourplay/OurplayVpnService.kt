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
import org.json.JSONArray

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
            stopEverything()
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
            // 自定义节点由 mihomo 驱动（进程内），不需要 Go 内核、HEV 出口，也不需要取票
            val customNode = CustomNodeStore.selected(this)
            if (customNode != null) {
                startMihomoVpn(customNode)
                return@Thread
            }
            if (CustomNodeStore.autoEnabled(this)) {
                startMihomoAutoVpn()
                return@Thread
            }
            // 后台放几分钟后回来，节点目录快照已经过期：先丢掉快照，强制重新取一批
            val idle = System.currentTimeMillis() - lastCoreStartAt
            if (lastCoreStartAt > 0L && idle > STALE_SNAPSHOT_MS) {
                runCatching { File(filesDir, ".ourplay/nodes.json").delete() }
                vpnLog("vpn: 距上次连接 ${idle / 1000}s，已丢弃节点快照并强制重新取目录")
            }
            lastCoreStartAt = System.currentTimeMillis()
            vpnLog("vpn: start core first region=$region node=${node.ifEmpty { "auto" }}")
            // 内核每个出站 socket 都要先交给 App 调 VpnService.protect()，否则会被本 App 的
            // TUN 捕获（addDisallowedApplication 在多数 ROM 上不生效），拨号回环导致全部超时。
            // 保护通道必须在启动内核之前就绪。
            startProtectBridge()
            // 每次建链都重新跑一次数据面诊断：原来只在进程内首次连接时跑，
            // 导致后续连接 UI 永远拿不到 diag 结果（表现为一直卡在「连接中」）。
            egressChecked = false
            var started = OurplayRuntime.start(
                this, region, node,
                protectSocket = PROTECT_SOCKET,
                rulesPath = RouteConfig.prepareRulesFile(this, RouteConfig.mode(this)),
                directAll = RouteConfig.mode(this) == RouteMode.Direct,
                cc = ccSource(),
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
                    protectSocket = PROTECT_SOCKET,
                    rulesPath = RouteConfig.prepareRulesFile(this, RouteConfig.mode(this)),
                    directAll = RouteConfig.mode(this) == RouteMode.Direct,
                    cc = ccSource(),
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
                startUsageSampler()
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
            cc = ccSource(),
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
     * 自定义节点路径：mihomo 直接接管 TUN。
     *
     * 不自建 hev、不启 Go 内核：mihomo 内部完成 DNS 劫持、分流与各协议出站。
     */
    private fun startMihomoVpn(node: CustomNode) {
        // 重复 START（例如切节点）时先收掉上一个引擎，避免两个 TUN 抢路由
        if (mihomoRunning) {
            mihomoRunning = false
            runCatching { MihomoEngine.stop(this) }
        }
        vpnLog("mihomo: 启动自定义节点 ${node.name}（${node.protocol} ${node.addr}）")
        val raw = establishTunForMihomo(listOf(node))
        if (raw == null) {
            vpnLog("mihomo: TUN 建立失败")
            sendBroadcast(Intent(ACTION_CORE_FAILED).setPackage(packageName))
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf()
            return
        }
        val ok = MihomoEngine.start(this, this, node, raw)
        vpnLog("mihomo: start=$ok")
        if (ok) {
            broadcastVpnState(true)
            // 先给 UI 一个初始判定，否则它会一直停在「数据面检测中」等第一次状态变化
            sendBroadcast(Intent(ACTION_DATA_PLANE).setPackage(packageName).putExtra("ok", true))
            lastReportedHealthy = true
        }
        if (!ok) {
            isRunning = false
            // fd 已 detach 出 ParcelFileDescriptor，native 又没接走它（start 失败），
            // 不关会一直泄漏 TUN（系统仍显示 VPN 已连接，流量进黑洞）。
            runCatching { ParcelFileDescriptor.adoptFd(raw).close() }
            sendBroadcast(Intent(ACTION_CORE_FAILED).setPackage(packageName))
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf()
            return
        }
        mihomoRunning = true
        vpnWatchdog = true
        registerNetworkCallback()
        healthWake = watchdogWake
        startMihomoWatchdog()
        startUsageSampler()
    }

    /** 自动选优：全部自定义节点交给 mihomo 的 url-test 组，内核自己测速选最快。 */
    private fun startMihomoAutoVpn() {
        if (mihomoRunning) {
            mihomoRunning = false
            runCatching { MihomoEngine.stop(this) }
        }
        val nodes = CustomNodeStore.load(this)
        if (nodes.isEmpty()) {
            vpnLog("mihomo: 自动选优无可用节点")
            sendBroadcast(Intent(ACTION_CORE_FAILED).setPackage(packageName))
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf()
            return
        }
        vpnLog("mihomo: 启动自动选优（${nodes.size} 个节点）")
        val raw = establishTunForMihomo(nodes)
        if (raw == null) {
            vpnLog("mihomo: TUN 建立失败")
            sendBroadcast(Intent(ACTION_CORE_FAILED).setPackage(packageName))
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf()
            return
        }
        val ok = MihomoEngine.startAuto(this, this, nodes, raw)
        vpnLog("mihomo: start=$ok")
        if (ok) {
            broadcastVpnState(true)
            sendBroadcast(Intent(ACTION_DATA_PLANE).setPackage(packageName).putExtra("ok", true))
            lastReportedHealthy = true
        }
        if (!ok) {
            isRunning = false
            // 同上：mihomo 没接走的 TUN fd 必须关闭，否则泄漏。
            runCatching { ParcelFileDescriptor.adoptFd(raw).close() }
            sendBroadcast(Intent(ACTION_CORE_FAILED).setPackage(packageName))
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf()
            return
        }
        mihomoRunning = true
        vpnWatchdog = true
        registerNetworkCallback()
        healthWake = watchdogWake
        startMihomoWatchdog()
        startUsageSampler()
        // 延迟测速只说明「连得上」：等首轮结果出来后按延迟取前 3 个节点实测吞吐，
        // 固定最能跑的那个。纯后台线程，失败也只是一直用 url-test 的选择。
        Thread({
            runCatching { AutoNodePicker.awaitAndPick() }
                .onSuccess { name -> if (name != null) vpnLog("mihomo: 带宽复选选定 $name") }
                .onFailure { vpnLog("mihomo: 带宽复选跳过（${it.message}）") }
        }, "ourplay-bwpick").apply { isDaemon = true }.start()
    }

    /** 建立 TUN 并把 fd 的所有权交给调用方（detachFd）。 */
    private fun establishTunForMihomo(nodes: List<CustomNode>): Int? {
        if (tun != null) return null
        // sing_tun（system 栈）要求网段内至少两个地址：网关 .1 + DNS .2，
        // 与 ClashMetaForAndroid 的 172.19.0.1/30 + 172.19.0.2 一致。
        val builder = Builder()
            .setSession(getString(R.string.app_name))
            .setMtu(MIHOMO_TUN_MTU)
            .addAddress(MIHOMO_TUN_IP, MIHOMO_TUN_PREFIX)
            .addRoute("0.0.0.0", 0)
            .addDnsServer(MIHOMO_DNS)
            .setBlocking(false)
            .setMetered(false)
            .allowBypass()
        // 实测这台 ROM 上 VpnService.protect() 对本进程 socket 返回成功却不生效，
        // 所以内核自己的出网必须靠路由排除：把内核用的 DNS 和节点服务器 IP 从 TUN 摘出去，
        // 这类流量直接走底层网络（Android 13+ 才有 excludeRoute）。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val keep = nodes.flatMap { mihomoBypassAddresses(it) }.distinct()
            for (addr in keep) {
                runCatching { builder.excludeRoute(IpPrefix(addr, 32)) }
                    .onFailure { Log.w(TAG, "mihomo: excludeRoute $addr 失败: $it") }
            }
            vpnLog("mihomo: 路由排除 ${keep.size} 个地址 ${keep.joinToString(",")}")
            // 国内段不进 TUN：内核的 DIRECT 拨号在这台机器上出不去（protect 无效），
            // 干脆让国内流量由系统直接发，内核只看境外的。漏判的国内地址会走节点，仍可用。
            if (RouteConfig.mode(this) == RouteMode.Rule) {
                var cn = 0
                for (cidr in RouteConfig.cnCidrs(this)) {
                    runCatching {
                        val host = cidr.substringBefore('/')
                        val len = cidr.substringAfter('/').toInt()
                        builder.excludeRoute(IpPrefix(InetAddress.getByName(host), len))
                        cn++
                    }
                }
                vpnLog("mihomo: 国内段排除 $cn/${RouteConfig.cnCidrs(this).size} 条")
            }
        }
        // 分应用代理：白名单且有效选中集非空 → 只有选中应用进 TUN；
        // 否则全量 + 把本进程排除出去（内核自己的出网不能被自己的 TUN 吃掉）。
        val allowedApps = if (PerAppConfig.whitelistActive(this)) {
            PerAppConfig.effectiveSelected(this)
        } else {
            emptySet()
        }
        if (allowedApps.isNotEmpty()) {
            for (pkg in allowedApps) runCatching { builder.addAllowedApplication(pkg) }
            vpnLog("mihomo: 分应用白名单 ${allowedApps.size} 个")
        }
        // mihomo 就在本进程里跑，必须把自身排除出 TUN：实测这台 ROM 上
        // VpnService.protect() 对自身进程的 socket 返回成功却不生效，
        // 导致内核的 DNS/直连全部超时（表现为「连上了但上不了网」）。
        if (allowedApps.isEmpty()) runCatching { builder.addDisallowedApplication(packageName) }
            .onSuccess { if (allowedApps.isEmpty()) vpnLog("mihomo: 自身进程已排除出 TUN") }
            .onFailure { Log.w(TAG, "mihomo: addDisallowedApplication 失败: $it") }
        vpnLog("mihomo: tun addr=$MIHOMO_TUN_IP/$MIHOMO_TUN_PREFIX dns=$MIHOMO_DNS mtu=$MIHOMO_TUN_MTU")
        val pfd = runCatching { builder.establish() }.getOrNull()
        if (pfd == null) {
            Log.e(TAG, "mihomo: establish() null —— 授权被拒或接口冲突")
            return null
        }
        // fd 交给 mihomo，本进程不再持有 ParcelFileDescriptor
        val raw = pfd.detachFd()
        isRunning = true
        // 不要在这里 setUnderlyingNetworks(activeNetwork)：establish() 之后
        // activeNetwork 已经是本 VPN 自己，等于把「底层网络」指成自己，
        // 排除出 TUN 的本进程就再也拿不到可用的底层网络（实测所有 dial i/o timeout）。
        // FlClash 同样不做这件事，交给系统用建立时的默认网络。
        return raw
    }

    /** mihomo 模式的数据面看门狗：应用自己的 socket 会进 TUN，正好做端到端探测。 */
    /** 内核自己必须能直连的地址：解析器 + 选中的节点服务器。 */
    private fun mihomoBypassAddresses(node: CustomNode): List<InetAddress> {
        val out = mutableListOf<InetAddress>()
        for (dns in MihomoEngine.resolverAddresses) {
            runCatching { out += InetAddress.getByName(dns) }
        }
        // 节点域名先解析出来；拿不到就退回原值（可能本来就是 IP）
        runCatching {
            out += InetAddress.getAllByName(node.host)
                .filter { it is java.net.Inet4Address }
        }.onFailure { Log.w(TAG, "mihomo: 解析节点域名 ${node.host} 失败: $it") }
        return out.distinct()
    }

    /**
     * 数据面健康度。
     *
     * 主判据是「经代理真实拨号」：内核拿当前节点去连一个境外目标，成功即隧道可用。
     * 不让 App 自己建 socket——为让内核出网，本进程已排除出 TUN，
     * App 的 socket 走的是底层网络，根本测不到隧道。
     * 内核流量计数（statistic.Total）当兜底：它随真实流量单调增长。
     */
    private fun checkMihomoDataPlane(now: Long, probe: Int): Boolean {
        if (probe > 0) {
            lastTrafficBytes = now
            return true
        }
        val last = lastTrafficBytes
        lastTrafficBytes = now
        if (now < 0) return true // 取不到计数不算故障
        if (last < 0) return true // 第一个周期没有对比基准
        return now > last
    }

    @Volatile
    private var lastTrafficBytes: Long = -1

    @Volatile
    private var lastReportedHealthy: Boolean = true

    private fun startMihomoWatchdog() {
        // 切节点会重复 START：先把旧线程停掉再起，否则每切一次多一条常驻轮询线程。
        stopCoreWatchdog()
        watchdogRunning = true
        vpnWatchdog = true
        val thread = Thread({
            var fails = 0
            while (watchdogRunning) {
                runCatching { watchdogWake.tryAcquire(15, TimeUnit.SECONDS) }
                if (!watchdogRunning) break
                val traffic = MihomoEngine.trafficBytes()
                val probe = MihomoEngine.probeRaw()
                vpnLog("mihomo: 数据面 traffic=$traffic probe=$probe")
                val ok = checkMihomoDataPlane(traffic, probe)
                MihomoEngine.healthy = ok
                if (ok) {
                    fails = 0
                } else {
                    fails++
                    vpnLog("mihomo: 数据面无流量 $fails 次")
                }
                // 空闲期（用户没在用网）本来就没有流量，不算故障：
                // 连续 4 个周期（1 分钟）字节都没有增长，才认为隧道没在承载数据。
                // 状态变化时才广播，避免 UI 反复跳。
                val state = fails < HARD_FAIL_LIMIT
                if (state != lastReportedHealthy) {
                    lastReportedHealthy = state
                    runCatching {
                        sendBroadcast(Intent(ACTION_DATA_PLANE).setPackage(packageName).putExtra("ok", state))
                    }
                }
                // 不自动断开：误判后断开一个其实能用的隧道，比误报有害得多。
            }
        }, "ourplay-mihomo-watchdog").apply { isDaemon = true }
        // stopCoreWatchdog() 清空了 healthWake，重新指回本实例的唤醒信号量
        healthWake = watchdogWake
        watchdogThread = thread
        thread.start()
    }

    // ---------------------------------------------------------------- 每日流量统计

    @Volatile
    private var usageRunning = false

    @Volatile
    private var usageThread: Thread? = null

    @Volatile
    private var usageLastUp = -1L

    @Volatile
    private var usageLastDown = -1L

    /** 隧道运行期间每 2s 差分一次累计字节，记到 [UsageStore]（只在 VPN 模式启动）。 */
    private fun startUsageSampler() {
        if (usageRunning) return
        usageRunning = true
        usageLastUp = -1L
        usageLastDown = -1L
        val appCtx = applicationContext
        val t = Thread({
            while (usageRunning) {
                runCatching {
                    val totals = currentTunnelTotals()
                    if (totals != null) {
                        if (usageLastUp >= 0 && usageLastDown >= 0) {
                            val du = (totals.first - usageLastUp).coerceAtLeast(0L)
                            val dd = (totals.second - usageLastDown).coerceAtLeast(0L)
                            if (du > 0 || dd > 0) UsageStore.add(appCtx, du, dd)
                        }
                        usageLastUp = totals.first
                        usageLastDown = totals.second
                    }
                }
                try {
                    Thread.sleep(2000)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "ourplay-usage").apply { isDaemon = true }
        usageThread = t
        t.start()
    }

    private fun stopUsageSampler() {
        usageRunning = false
        usageThread?.interrupt()
        usageThread = null
    }

    /** 当前隧道的累计上/下行字节；取不到返回 null。 */
    private fun currentTunnelTotals(): Pair<Long, Long>? {
        if (MihomoEngine.isRunning) return MihomoEngine.trafficPair()
        if (!runCatching { TProxyService.TProxyIsRunning() }.getOrDefault(false)) return null
        val stats = runCatching { TProxyService.TProxyGetStats() }.getOrNull() ?: return null
        if (stats.size < 4) return null
        return stats[1] to stats[3]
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

                    // 保护通道是内核出网的前提：它没了，内核每条连接都会被自己的 TUN 捕获。
                    // 每轮探测前确认它还在，不在就重建并重启内核（不改策略、不重建 TUN）。
                    if (vpn && !protectBridgeAlive() && watchdogRunning) {
                        startProtectBridge()
                        vpnLog("watchdog: 保护通道失效 -> 重建并重启内核")
                        runCatching { OurplayRuntime.stop() }
                        startVpnCore()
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
                        hardFailRounds = 0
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
                                // 重建后数据面仍然不通：连续几轮都救不回来就别再占着用户的网络，
                                // 宁可没有加速，也别让人彻底上不了网。
                                hardFailRounds++
                                if (hardFailRounds >= HARD_FAIL_LIMIT) {
                                    failOpenTunnel("数据面连续 $hardFailRounds 轮不通")
                                    break
                                }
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
                val budgetMs = probeBudgetMs()
                val deadline = System.nanoTime() + budgetMs * 1_000_000L
                val out = s.getOutputStream()
                val inp = s.getInputStream()
                fun remain(): Int =
                    ((deadline - System.nanoTime()) / 1_000_000L).toInt().coerceIn(1, budgetMs)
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
            val budgetMs = probeBudgetMs()
            val deadline = System.nanoTime() + budgetMs * 1_000_000L
            val out = s.getOutputStream()
            val inp = s.getInputStream()
            fun remain(): Int =
                ((deadline - System.nanoTime()) / 1_000_000L).toInt().coerceIn(1, budgetMs)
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
        startProtectBridge()
        if (!OurplayRuntime.start(
                this, region, node,
                protectSocket = PROTECT_SOCKET,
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

    /**
     * 数据面长时间不通时的兵底：主动断开隧道，把网络还给用户。
     *
     * 背景：分流规则把国内 IP 判成直连，而受保护代理的直连在并发高时会超时；
     * 重建也救不回来时继续挂着，只会让用户彻底上不了网。
     */
    private fun broadcastVpnState(on: Boolean) {
        runCatching {
            sendBroadcast(Intent(ACTION_VPN_STATE).setPackage(packageName).putExtra("on", on))
        }
    }

    private fun failOpenTunnel(reason: String) {
        Log.w(TAG, "[watchdog] fail-open: $reason，断开隧道以恢复网络")
        vpnLog("fail-open: $reason，主动断开隧道以恢复网络")
        stopCoreWatchdog()
        stopProtectBridge()
        OurplayPortKeepalive.cancel(this)
        teardown()
        OurplayRuntime.stop()
        stopForeground(STOP_FOREGROUND_REMOVE)
        sendBroadcast(Intent(ACTION_FAIL_OPEN).setPackage(packageName))
        stopSelf()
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
     * VPN 模式内核启动参数唯一构造入口：分流规则 / directAll / CC 源 / 保护通道必须每次一致，
     * 否则 watchdog 重建、diag 重启会静默丢掉某个参数（行为改变）。
     */
    private fun startVpnCore(): Boolean = OurplayRuntime.start(
        this,
        prefs().getString(PREF_REGION, "hk") ?: "hk",
        prefs().getString(PREF_NODE, "").orEmpty(),
        protectSocket = PROTECT_SOCKET,
        rulesPath = RouteConfig.prepareRulesFile(this, RouteConfig.mode(this)),
        directAll = RouteConfig.mode(this) == RouteMode.Direct,
        cc = ccSource(),
    )

    /**
     * 网络变化回调：VPN 生效时默认网络恒为 VPN 自身，底层 WiFi↔蜂窝切换不一定触发
     * registerDefaultNetworkCallback，所以再注册一条全量 INTERNET 网络回调兜底。
     */
    private fun registerNetworkCallback() {
        if (netCallbackDefault != null || netCallbackAll != null) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                // VPN 自身（TRANSPORT_VPN）也会以 INTERNET 能力出现在网络列表里，
                // 设成底层等于自环（establish 后 activeNetwork 已是本 VPN），一律跳过。
                val isVpn = runCatching {
                    cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
                }.getOrDefault(false)
                if (isVpn) return
                setUnderlying(network)
                wakeWatchdog("available")
            }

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

    /**
     * 把当前物理网络登记为 VPN 的底层网络。
     *
     * 不登记时 underlyingNetworks 为 null（默认 = 系统默认网络），而 VPN 建立后
     * 系统默认网络就是 VPN 自己，部分 ROM 上 protect(fd) 因此等于把 socket 又绑回 TUN，
     * 表现为内核出站连接无限自环、全部 i/o timeout。
     */
    private fun setUnderlying(network: Network) {
        if (tun == null) return
        val ok = runCatching { setUnderlyingNetworks(arrayOf(network)) }.getOrDefault(false)
        if (ok) underlyingNetwork = network else Log.w(TAG, "setUnderlyingNetworks 失败")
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
    /** 停止必须自包含：不依赖 onDestroy（实测可能不执行 → tun0 残留）。 */
    private fun stopEverything() {
        stopCoreWatchdog()
        unregisterNetworkCallback()
        egressChecked = false
        stopProtectBridge()
        // 用户主动停止：看门狗一并停表，否则 30 分钟后会把内核拉回来
        OurplayPortKeepalive.cancel(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        teardown()
        OurplayRuntime.stop()
        // 节点快照里是短租约凭据，用户主动断开后不再需要，留在盘上等于白送
        runCatching { File(filesDir, ".ourplay/nodes.json").delete() }
        stopSelf()
    }

    /**
     * 划掉最近任务：服务照旧活着（VPN 不能被随手掐断），但给一个宽限期——
     * [AUTO_STOP_AFTER_TASK_REMOVED_MS] 内没回到前台就自动断开，避免"清了后台却还在跑隧道"。
     * 回到前台由 [AppVisibility] 的 Activity 计数判断，不需要额外的取消回调。
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        Log.i(TAG, "onTaskRemoved: keep service alive, auto-stop in ${AUTO_STOP_AFTER_TASK_REMOVED_MS}ms if app stays background")
        vpnLog("task removed: 30s 内没回到前台就自动断开")
        autoStopHandler.removeCallbacks(autoStopRunnable)
        autoStopHandler.postDelayed(autoStopRunnable, AUTO_STOP_AFTER_TASK_REMOVED_MS)
    }

    private val autoStopHandler = Handler(Looper.getMainLooper())

    private val autoStopRunnable = Runnable {
        if (AppVisibility.foreground) {
            Log.i(TAG, "auto-stop skipped: app is back in foreground")
            return@Runnable
        }
        vpnLog("task removed 30s ago and app is still in background; auto disconnect")
        // 共享会话跑在独立进程里，VPN 断开它只会暂停（热点留着但没网），这里一起收掉
        runCatching { dev.shizzi.SessionService.stop(this) }
        stopEverything()
    }

    override fun onDestroy() {
        autoStopHandler.removeCallbacks(autoStopRunnable)
        stopCoreWatchdog()
        unregisterNetworkCallback()
        // 保护通道不释放的话，抽象命名空间 socket 会残留，下次 startProtectBridge
        // 因 EADDRINUSE 失败（被 runCatching 吞掉），watchdog 会每轮重建并重启内核。
        stopProtectBridge()
        stopForeground(true)
        teardown()
        OurplayRuntime.stop()
        super.onDestroy()
    }


    /**
     * 官方路径：把内核落盘的节点目录快照（.ourplay/nodes.json）里全部 server IP
     * 登记进 VpnBypass。内核每次取目录都会刷新快照（见 Go 侧 pkgNode），
     * 快照覆盖本地区全部候选节点，/32+/24 前缀也覆盖服务端轮换的同段新节点。
     */
    private fun seedNodeBypassFromSnapshot() {
        runCatching {
            val f = File(filesDir, ".ourplay/nodes.json")
            if (!f.isFile) return
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                VpnBypass.add(arr.getJSONObject(i).optString("server"))
            }
            if (arr.length() > 0) vpnLog("tun: bypass 登记目录节点 ${arr.length()} 个")
        }
    }

    private fun establishTunAndForward(announce: Boolean = true) {
        if (tun != null) return
        // 内核取到的节点目录里全部候选节点 IP 登记进 bypass：UI 侧只播种手选/探活最优
        // 的一个，node=auto 或内核轮换选中的节点不在排除表时，拨号会被自己的 TUN 捕获
        // 自环成 i/o timeout（本 ROM protect() 不生效），看门狗随之无限重建。
        seedNodeBypassFromSnapshot()
        val builder = Builder()
            .setSession(getString(R.string.app_name))
            .setMtu(1500)
            .addAddress("10.200.0.2", 32)
            .addRoute("0.0.0.0", 0)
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
            // 用户看到的就是「点连接突然要权限」。内核自身的出网已由保护通道
            // （每个出站 socket 交给 App 调 protect）解决，不再需要这种反向兜底。
            val r = runCatching { builder.addDisallowedApplication(packageName) }
            vpnLog("tun: disallow self ok=${r.isSuccess}${r.exceptionOrNull()?.let { " err=$it" } ?: ""}")
        }

        // 路由排除（LAN / DNS / 节点 IP）只在 API 33+ 可用：
        // addRoute(IpPrefix) 与 excludeRoute(IpPrefix) 都是 Android 13 引入的，
        // 低版本没有任何等价的排除 API。Android 12 上的替代保障是：
        //   ① 保护通道（ProtectBridge）：内核每个出站 socket 都由 App protect，与 API 无关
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
            // 与 mihomo 路径一致：国内段不进 TUN。本 ROM 上 protect() 不生效，内核的
            // DIRECT 拨号会被自己的 TUN 捕获成超时（连接卡的「站内 IP」就是一次国内直连）。
            if (RouteConfig.mode(this) == RouteMode.Rule) {
                val cnCidrs = RouteConfig.cnCidrs(this)
                var cn = 0
                for (cidr in cnCidrs) {
                    runCatching {
                        val host = cidr.substringBefore('/')
                        val len = cidr.substringAfter('/').toInt()
                        builder.excludeRoute(IpPrefix(InetAddress.getByName(host), len))
                        cn++
                    }
                }
                vpnLog("tun: 国内段排除 $cn/${cnCidrs.size} 条")
            }
        } else {
            Log.i(TAG, "API ${Build.VERSION.SDK_INT} 无 excludeRoute（API 33+ 才有），依赖 protect() 绕过 TUN")
        }
        vpnLog("tun: bypass routes=$bypass (api=${Build.VERSION.SDK_INT})")

        val fd = runCatching { builder.establish() }.getOrNull()
        vpnLog("tun: establish=${fd != null}")
        // 不在这里用 activeNetwork 设底层网络：establish 之后 activeNetwork 已是本 VPN 自己，
        // 把「底层网络」指成 VPN 自身等于自环（mihomo 路径实测全部 dial 超时）。
        // 交给 onAvailable 回调维护，且那里已过滤 TRANSPORT_VPN。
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
        if (ok) {
            // 官方路径同样要通知「已连接」：UI 的自动探测挂在 ACTION_VPN_STATE on=true 上，
            // 此前只有 mihomo 路径发过这条广播，用官方节点时 IP / 站点延迟从不被探测。
            broadcastVpnState(true)
        }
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
                            "protect=${if (protectBridgeAlive()) 1 else 0}" +
                            if (retry > 0) " retry=$retry" else "",
                    )
                    if (!plain && watchdogRunning) {
                        if (!protectBridgeAlive()) {
                            // 保护通道没了 → 内核拨号会被自己的 TUN 捕获，先重建通道再重启内核
                            vpnLog("diag: 保护通道已失效 -> 重建并重启内核")
                            mainHandler.post {
                                if (!watchdogRunning) return@post
                                startProtectBridge()
                                runCatching { OurplayRuntime.stop() }
                                startVpnCore()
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
        stopUsageSampler()
        // 无条件收引擎：状态标志一旦不同步（启动失败、进程重建）就会残留 TUN 和临时配置
        val hadMihomo = mihomoRunning || MihomoEngine.isRunning
        mihomoRunning = false
        runCatching { MihomoEngine.stop(this) }
        if (hadMihomo) {
            isRunning = false
            lastTrafficBytes = -1
            lastReportedHealthy = true
            MihomoEngine.healthy = false
            broadcastVpnState(false)
            sendBroadcast(Intent(ACTION_DATA_PLANE).setPackage(packageName).putExtra("ok", true))
            return
        }
        runCatching { TProxyService.TProxyStopService() }
        runCatching { tun?.close() }
        tun = null
        isRunning = false
        broadcastVpnState(false)
    }

    private fun prefs() = getSharedPreferences("ourplay", MODE_PRIVATE)

    /** 当前官方源是否为 CC 内置源（ccspeed 节点池）。 */
    private fun ccSource(): Boolean =
        prefs().getString(PREF_SOURCE, OfficialSource.OURPLAY.id) == OfficialSource.CC.id

    private fun probeBudgetMs(): Int = if (ccSource()) PROBE_BUDGET_CC_MS else PROBE_BUDGET_MS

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

    /**
     * 数据面连续不通的轮数：重建也救不回来时用来触发「断开隧道、把网络还给用户」。
     */
    @Volatile
    private var hardFailRounds = 0

    /** 连续多少轮重建后数据面仍不通，就主动断开隧道（宁可没加速，也别彻底断网）。 */
    private val HARD_FAIL_LIMIT = 3

    /** 自定义节点是否走 mihomo（此时没有 Go 内核、没有 hev）。 */
    private var mihomoRunning = false

    /** 当前登记的 VPN 底层物理网络。 */
    private var underlyingNetwork: Network? = null

    /** 内核出站 socket 的保护通道（App 侧调 VpnService.protect）。 */
    private var protectBridge: ProtectBridge? = null

    /**
     * 保护通道跟随「服务」而不是「TUN」生命周期：teardown 重建 TUN 时不能关它，
     * 否则重建窗口里内核新开的 socket 会没被 protect，重新回环到自己的隧道。
     */
    @Synchronized
    private fun startProtectBridge() {
        if (protectBridge != null) return
        val bridge = ProtectBridge(this, PROTECT_SOCKET)
        if (bridge.start()) protectBridge = bridge
    }

    @Synchronized
    private fun stopProtectBridge() {
        runCatching { protectBridge?.stop() }
        protectBridge = null
    }

    private fun protectBridgeAlive(): Boolean = protectBridge != null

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
            .setSmallIcon(Appearance.statIconRes(this))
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

        /** mihomo 的 TUN 地址：网段内第一个地址做网关，第二个做 DNS（sing_tun 要求）。 */
        private const val MIHOMO_TUN_IP = "198.18.0.1"
        private const val MIHOMO_TUN_PREFIX = 30
        private const val MIHOMO_DNS = "198.18.0.2"

        /** TUN MTU：必须与 mihomo sing_tun 里的一致（ClashMeta/FlClash 同样用 9000）。 */
        private const val MIHOMO_TUN_MTU = 9000

        /** 内核与 App 之间的保护通道（Unix 抽象命名空间，不出现在文件系统里）。 */
        const val PROTECT_SOCKET = "ourplay-protect"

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
        /** CC 源隧道慢（TLS 握手常 1-4s、抖动时 >8s），看门狗预算放宽避免误判「无响应」。 */
        private const val PROBE_BUDGET_CC_MS = 15000
        /** 两次探测之间的最小间隔（网络回调可能连发）。 */
        private const val PROBE_MIN_GAP_MS = 2000L

        private const val CHANNEL_ID = "ourplay_vpn"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_STOP = "com.callacat.ourplay.action.STOP"

        /** 划掉任务后的宽限期：回到前台就作废，否则自动断开（用户要求 30s）。 */
        private const val AUTO_STOP_AFTER_TASK_REMOVED_MS = 30_000L
        /** 仅端口模式启动（只开 SOCKS5 端口，不建 TUN）。 */
        const val ACTION_START = "com.callacat.ourplay.action.START"
        /** 数据面探测结果回传 UI：extra "ok" = 隧道是否真的能出网。 */
        const val ACTION_DATA_PLANE = "com.callacat.ourplay.action.DATA_PLANE"

        /** 连接状态变化（on=true 已连接 / false 已断开），UI 用它同步「已连接」显示。 */
        const val ACTION_VPN_STATE = "com.callacat.ourplay.action.VPN_STATE"
        const val ACTION_START_PORT = "com.callacat.ourplay.action.START_PORT"
        private const val EXTRA_REGION = "region"
        private const val EXTRA_NODE = "node"
        const val PREF_REGION = "region"
        const val PREF_NODE = "node"
        /** 官方源：ourplay（默认）/ cc（ccspeed 内置公共节点，内核 -cc-nodes）。 */
        const val PREF_SOURCE = "official_source"
        /** 固定节点失效回退自动后留痕：节点列表页据此把该节点标红一次。 */
        const val PREF_NODE_FAILED = "node_failed"

        private const val DNS_PRIMARY = "223.5.5.5"
        private const val DNS_FALLBACK = "1.1.1.1"

        const val ACTION_VPN_CONFLICT = "com.callacat.ourplay.action.VPN_CONFLICT"
        const val ACTION_VPN_REVOKED = "com.callacat.ourplay.action.VPN_REVOKED"
        const val ACTION_CORE_FAILED = "com.callacat.ourplay.action.CORE_FAILED"
        /** 数据面长时间不通，App 主动断开隧道让网络恢复。 */
        const val ACTION_FAIL_OPEN = "com.wuyuan.haveplay.action.FAIL_OPEN"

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