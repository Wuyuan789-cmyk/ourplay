package com.callacat.ourplay

import kotlinx.collections.immutable.toImmutableSet
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.util.Log
import android.widget.EditText
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.callacat.ourplay.ui.AppActions
import com.callacat.ourplay.ui.AppScaffold
import com.callacat.ourplay.ui.AppTab
import com.callacat.ourplay.ui.ButtonMode
import com.callacat.ourplay.ui.ConnectUiState
import com.callacat.ourplay.ui.NodeItemUi
import com.callacat.ourplay.ui.PermissionUi
import com.callacat.ourplay.ui.RegionUi
import com.callacat.ourplay.ui.ServiceProbeUi
import com.callacat.ourplay.ui.SettingsUiState
import com.callacat.ourplay.ui.SubscriptionQuotaUi
import com.callacat.ourplay.ui.components.FirstRunTermsDialog
import com.callacat.ourplay.ui.theme.currentPalette
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import com.callacat.ourplay.ui.theme.OurplayTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Proxy
import java.net.Socket
import java.net.URL
import java.util.Collections
import java.util.Locale
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * 主界面（Compose 版）：共享页头 + 底栏两页（连接 / 设置）。
 * 连接 = VpnService 全流量接管 → hev 转发 → ourplay-cli SOCKS5。
 *
 * 本类只保留业务逻辑（VPN 控制、地区/节点、检查更新、计时与流量）；界面由 ui/ 下的
 * Compose 屏幕渲染，状态以单向数据流（ConnectUiState / SettingsUiState）流入。
 */
class MainActivity : AppCompatActivity() {

    // ---------------------------------------------------------------- Compose 状态

    private var connectState by mutableStateOf(
        ConnectUiState(
            statusText = "",
            statusDotColor = Color.Transparent,
            statusTextColor = Color.Transparent,
            buttonLabel = "",
            sessionText = "",
        ),
    )

    private var settingsState by mutableStateOf(
        SettingsUiState(
            perAppText = "",
            appearanceText = "",
            modeText = "",

        ),
    )

    private var tab by mutableStateOf(AppTab.Connect)

    /** 屏幕只喊动作，业务仍在本类里跑。 */
    private val actions = AppActions(
        onConnectClick = { if (wantVpn || OurplayRuntime.running || MihomoEngine.isRunning) onStopClicked() else onStartClicked() },
        onRegionSelect = { code -> onRegionClicked(Regions.byCode(code, selectedSource)) },
        onSourceSelect = { src -> onSourceClicked(src) },
        onPerAppClick = { startActivity(Intent(this, PerAppProxyActivity::class.java)) },
        onAppearanceClick = { showAppearanceDialog() },
        onModeClick = { showModeDialog() },
        onUdpTest = { runUdpSelfTest() },
        onDnsTest = { runDnsLeakCheck() },
        onRouteClick = { showRouteDialog() },
        onCustomSelect = { node ->
            CustomNodeStore.select(this, node)
            reloadCustomNodes()
            nodeStats = NodeStatsStore.load(this)
            // 节点页切换（含切回官方）后立即刷新连接页，否则 connectState 会停在旧节点
            render()
            // 切换节点需要重连才生效
            if (isOn()) {
                AppToast.show(this, "已切换，断开重连后生效")
            }
        },
        onAutoSelect = {
            CustomNodeStore.setAutoEnabled(this, true)
            reloadCustomNodes()
            nodeStats = NodeStatsStore.load(this)
            render()
            if (isOn()) {
                AppToast.show(this, "已切换，断开重连后生效")
            }
        },
        onCustomDelete = { node ->
            CustomNodeStore.remove(this, node)
            reloadCustomNodes()
            nodeStats = NodeStatsStore.load(this)
        },
        onCustomTestAll = { testAllCustomNodes() },
        onSubscriptionAdd = { name, url, intervalHours -> addSubscription(name, url, intervalHours) },
        onSubscriptionUpdate = { id -> updateSubscription(id) },
        onSubscriptionUpdateAll = { updateAllSubscriptions() },
        onSubscriptionDelete = { id -> deleteSubscription(id) },
        onSubscriptionToggleAuto = { id, enabled -> toggleSubscriptionAuto(id, enabled) },
        onReduceMotionToggle = {
            reduceMotion = !reduceMotion
            prefs().edit().putBoolean(PREF_REDUCE_MOTION, reduceMotion).apply()
            render()
        },
        onTabAnimToggle = {
            tabSlide = !tabSlide
            Appearance.setTabAnim(this, if (tabSlide) Appearance.TAB_SLIDE else Appearance.TAB_FADE)
            render()
        },
        onPureBlackNightToggle = {
            Appearance.setPureBlackNight(this, !Appearance.pureBlackNight(this))
            render()
            // 色板选择在 OurplayTheme 里 remember，改完重建一次
            recreate()
        },
        onSeasonalThemeToggle = {
            val before = Appearance.isNewYear(this)
            Appearance.setSeasonalTheme(this, !Appearance.seasonalTheme(this))
            render()
            // 节日窗口内切换会直接换色板：AppCompat 不重建（日夜映射没变），自己重建一次
            if (before != Appearance.isNewYear(this)) recreate()
        },
        onNodeRescan = {
            // 自定义节点下「刷新」重测该节点延迟，而不是重扫官方地区
            val custom = CustomNodeStore.selected(this)
            if (custom != null) testCustomNode(custom) else rescanBestNode()
        },
        onInlineNodePick = { addr -> pickInlineNode(addr) },
        onPermissionClick = { key -> onPermissionClicked(key) },
        onSiteProbe = { probeConnectivity(manual = true) },
    )

    // ---------------------------------------------------------------- 业务状态

    private var selectedSource: OfficialSource = OfficialSource.OURPLAY
    private var selectedRegion: Region = Regions.ALL.first()
    /** 固定的节点 ip:port；空 = 自动选择（默认）。 */
    private var selectedNode: String = ""
    /** 当前连接模式：VPN（默认）/ 仅端口。 */
    private var mode by mutableStateOf(ConnMode.MODE_VPN)
    private var wantVpn by mutableStateOf(OurplayRuntime.running || MihomoEngine.isRunning)
    private var latencyMs: Int? = null
    private var latencyJob: Job? = null

    // ---- 连接卡：站内/站外 IP 与站点连通性（数据走应用网络路径，不另开探测通道）
    private var localIp by mutableStateOf("")
    private var exitIp by mutableStateOf("")
    private var serviceProbes by mutableStateOf<List<ServiceProbeUi>>(emptyList())
    private var siteProbing by mutableStateOf(false)

    /**
     * 数据面转好后允许的补测轮数：官方内核建连比 mihomo 慢，连接广播后 2.5s 的首测
     * 常落在建连窗口里、必然超时，之后再无探测。数据面判定可用时补测；限制次数避免
     * 探测持续失败（如出口 IP 服务不可达）被数据面广播无限重触发。
     */
    private var probeRetriesLeft = 0

    /** 探测进行中收到「数据面已通」：等这一轮结束再补测，否则这条广播正好落在探测窗口里会被吞掉。 */
    private var probeAfterCurrent = false
    private var siteProbeJob: Job? = null


    // ---- 全区自动测速：走 <libourplay.so> -list-nodes 的真实探活（每区一次，~1s）
    /** region code -> 该区可用节点里最低的实测延迟（null = 暂无/不可用）。 */
    private var regionLatency by mutableStateOf<Map<String, Long?>>(emptyMap())
    /** region code -> 该区实测最优节点 ip:port（探活时顺手记下，连接时直接指定给内核）。 */
    private var regionBestNode: Map<String, String> = emptyMap()
    private var probingRegions by mutableStateOf<Set<String>>(emptySet())
    private var probeJob: Job? = null
    private var probedAt = 0L

    /** 各地区探测到的可用节点列表（连接页内联展示用）。 */
    private var regionNodeList by mutableStateOf<Map<String, List<NodeInfo>>>(emptyMap())

    /** 节点页：自定义节点列表与选中项。 */
    private var customNodes by mutableStateOf<List<CustomNode>>(emptyList())
    private var customSelected by mutableStateOf<String?>(null)
    private var customLatency by mutableStateOf<Map<String, Long>>(emptyMap())
    /** 一键测速进行中：节点页测速控件显示转圈。 */
    private var customTestingAll by mutableStateOf(false)
    /** 一键测速失败的节点地址：卡片延迟位显示红色「失败」。 */
    private var customTestFailed by mutableStateOf<Set<String>>(emptySet())

    /** 节点页：订阅（配置档）列表与正在更新的 id。 */
    private var subscriptions by mutableStateOf<List<SubscriptionProfile>>(emptyList())
    private var updatingSubscriptions by mutableStateOf<Set<String>>(emptySet())

    /** 节点统计缓存（延迟抖动），连接后在地区卡上显示。 */
    private var nodeStats by mutableStateOf<Map<String, NodeStat>>(emptyMap())

    /** 当前节点连续采样失败次数（≥3 自动断开）。 */
    private var nodeSampleFails = 0

    /** 数据面是否真的能出网（由 Service 的 diag 回传；null=还没测）。 */
    private var dataPlaneOk by mutableStateOf<Boolean?>(null)

    /** 连接卡探测是否还缺结果。Global（默认）模式下 App 直连也被 TUN 接走，站内 IP 不查、
     * localIp 恒空：不能拿它判断未完成，否则 Global 下这个条件恒真，数据面广播、回前台、
     * 连接后的 2.5s 补测都会再测一遍（表现就是连接卡片偶尔测试两次）。 */
    private fun probeResultIncomplete(): Boolean =
        exitIp.isBlank() || (RouteConfig.mode(this) != RouteMode.Global && localIp.isBlank())

    private val dataPlaneReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(ctx: android.content.Context?, intent: android.content.Intent?) {
            dataPlaneOk = intent?.getBooleanExtra("ok", true)
            if (dataPlaneOk == true && probeResultIncomplete() && isOn()) {
                if (siteProbing) {
                    probeAfterCurrent = true
                } else if (probeRetriesLeft > 0) {
                    probeRetriesLeft--
                    probeConnectivity()
                }
            }
            render()
        }
    }

    /** 连接期间对当前节点的实时采样（addr → 最近 12 次 TCP 建连耗时）。 */
    private var liveSamples by mutableStateOf<Map<String, List<Long>>>(emptyMap())

    /** 减少动效：关闭呼吸/旋转等持续动画（无障碍与省电）。 */
    private var reduceMotion by mutableStateOf(false)

    /** 底栏切页动画：FlClash TabAnimation——滑动（slide）/ 淡入淡出（fade，默认）。 */
    private var tabSlide by mutableStateOf(false)
    /** 首次安装的免责声明是否已接受：接受后写入 prefs，之后不再弹。 */
    private var termsAccepted by mutableStateOf(false)

    /** 冷启动后第一次回前台：强制测一轮（忽略 TTL），之后按 TTL 走。 */
    private var coldStartProbePending = false
    /** 连接看门狗：内核迟迟不 ready 时把最后一行日志显示出来，超时则判失败。 */
    private var connectWatchdog: Job? = null

    private val vpnStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                OurplayVpnService.ACTION_VPN_CONFLICT -> runOnUiThread {
                    wantVpn = false
                    render()
                    AppToast.show(this@MainActivity, R.string.status_conflict, long = true)
                }
                OurplayVpnService.ACTION_VPN_REVOKED -> runOnUiThread {
                    wantVpn = false
                    render()
                    AppToast.show(this@MainActivity, R.string.status_revoked)
                }
                OurplayVpnService.ACTION_CORE_FAILED -> runOnUiThread {
                    wantVpn = false
                    render()
                    AppToast.show(this@MainActivity, R.string.status_error, long = true)
                }
                OurplayVpnService.ACTION_VPN_STATE -> runOnUiThread {
                    val on = intent.getBooleanExtra("on", false)
                    wantVpn = on
                    // 断开后清掉上一次的数据面判定，否则下次连接会先显示上一轮的结果
                    if (!on) dataPlaneOk = null
                    if (!on) {
                        localIp = ""
                        exitIp = ""
                        serviceProbes = persistentListOf()
                        probeAfterCurrent = false
                    } else {
                        probeRetriesLeft = 6
                        // 隧道刚建立时 DNS/分流还没稳，等 2.5s 再测一轮；期间已被数据面广播
                        // 触发过首测的直接跳过，别测第二遍
                        lifecycleScope.launch {
                            delay(2500)
                            if (isOn() && !siteProbing && probeResultIncomplete()) probeConnectivity()
                        }
                    }
                    render()
                }
                OurplayVpnService.ACTION_FAIL_OPEN -> runOnUiThread {
                    wantVpn = false
                    render()
                    AppToast.show(
                        this@MainActivity,
                        "隧道长时间不通，已自动断开以恢复网络",
                        long = true,
                    )
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        selectedSource = if (prefs().getString(OurplayVpnService.PREF_SOURCE, OfficialSource.OURPLAY.id) == OfficialSource.CC.id) {
            OfficialSource.CC
        } else {
            OfficialSource.OURPLAY
        }
        selectedRegion = Regions.byCode(prefs().getString(OurplayVpnService.PREF_REGION, null), selectedSource)
        selectedNode = prefs().getString(OurplayVpnService.PREF_NODE, "").orEmpty()
        mode = ConnMode.mode(this)
        // 后台被回收后重建：先把上次的地区延迟读回来，避免宫格瞬间变回「全部地区、无延迟」
        restoreProbeCache()
        reduceMotion = prefs().getBoolean(PREF_REDUCE_MOTION, false)
        tabSlide = Appearance.tabAnim(this) == Appearance.TAB_SLIDE
        reloadCustomNodes()
        subscriptions = SubscriptionStore.load(this)
        nodeStats = NodeStatsStore.load(this)
        termsAccepted = prefs().getBoolean(PREF_TERMS_ACCEPTED, false)
        // 条款未同意前不启动任何网络活动（到期提醒、订阅自动更新都后置到同意后）
        if (termsAccepted) {
            SubscriptionExpiryNotifier.check(this, subscriptions)
            subscriptions.filter { it.due() }.forEach { updateSubscription(it.id) }
        }
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(
                    dataPlaneReceiver,
                    android.content.IntentFilter(OurplayVpnService.ACTION_DATA_PLANE),
                    android.content.Context.RECEIVER_NOT_EXPORTED,
                )
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(
                    dataPlaneReceiver,
                    android.content.IntentFilter(OurplayVpnService.ACTION_DATA_PLANE),
                )
            }
        }
        // 旋转/深色切换重建不是真冷启动：别重新置位强制探测（会绕过 10 分钟限频窗口）
        if (savedInstanceState == null) coldStartProbePending = true
        // 旋转/深色切换重建：恢复重建前所在的页
        savedInstanceState?.getString(STATE_PAGE)?.let { saved ->
            runCatching { AppTab.valueOf(saved) }.getOrNull()?.let { tab = it }
        }
        setContent {
            OurplayTheme(reduceMotion = reduceMotion) {
                AppScaffold(
                    connect = connectState,
                    settings = settingsState,
                    actions = actions,
                    portMode = mode == ConnMode.MODE_PORT,
                    vpnConnected = isOn() && mode == ConnMode.MODE_VPN,
                    tab = tab,
                    onTabSelected = { tab = it },
                    tabSlide = tabSlide,
                    customNodes = customNodes.toImmutableList(),
                    customSelected = customSelected,
                    customAuto = CustomNodeStore.autoEnabled(this),
                    customLatency = { addr -> customLatency[addr] },
                    customTestingAll = customTestingAll,
                    customTestFailed = customTestFailed.toImmutableSet(),
                    subscriptions = subscriptions.toImmutableList(),
                    updatingSubscriptions = updatingSubscriptions.toImmutableSet(),
                )
                if (!termsAccepted) {
                    FirstRunTermsDialog(
                        onAccept = {
                            prefs().edit().putBoolean(PREF_TERMS_ACCEPTED, true).apply()
                            termsAccepted = true
                            requestNotificationPermissionIfNeeded()
                            // 同意后补跑启动时被拦下的后台活动：到期提醒、到期订阅更新、全区测速
                            SubscriptionExpiryNotifier.check(this, subscriptions)
                            subscriptions.filter { it.due() }.forEach { updateSubscription(it.id) }
                            if (coldStartProbePending) {
                                coldStartProbePending = false
                                runColdStartProbe()
                            }
                        },
                        onExit = { finishAffinity() },
                    )
                }
            }
        }

        val vpnStateFilter = IntentFilter().apply {
            addAction(OurplayVpnService.ACTION_VPN_STATE)
            addAction(OurplayVpnService.ACTION_VPN_CONFLICT)
            addAction(OurplayVpnService.ACTION_VPN_REVOKED)
            addAction(OurplayVpnService.ACTION_CORE_FAILED)
            addAction(OurplayVpnService.ACTION_FAIL_OPEN)
        }
        // RECEIVER_NOT_EXPORTED 是 API 33 才有的常量：低版本用两参重载，
        // 否则在 Android 12 上行为未定义（minSdk 31 起必须显式分支）。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(vpnStateReceiver, vpnStateFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(vpnStateReceiver, vpnStateFilter)
        }

        lifecycleScope.launch { OurplayRuntime.runningFlow.collect { render() } }
        lifecycleScope.launch {
            OurplayRuntime.coreFlow.collect { core ->
                if (core.ready) restartLatencyPolling() else latencyJob?.cancel()
                render()
            }
        }
        lifecycleScope.launch { OurplayRuntime.healthyFlow.collect { render() } }
        lifecycleScope.launch {
            OurplayRuntime.pinFallback.collect { addr ->
                if (selectedNode.isNotEmpty()) {
                    selectedNode = ""
                    render()
                }
                AppToast.show(
                    this@MainActivity,
                    getString(R.string.node_fallback, addr),
                    long = true,
                )
            }
        }
        applySystemBars()
        startTicker()
        if (termsAccepted) requestNotificationPermissionIfNeeded()
        if (OurplayRuntime.running || OurplayVpnService.isRunning || MihomoEngine.isRunning) {
            wantVpn = true
        }
        render()
    }

    /**
     * 冷启动探测：先快刷「上次勾选的地区」（约 1 秒，用户最关心它），再补扫其余
     * 还没有延迟的地区——否则其它地区要等 TTL 过期或手动刷新才出延迟。
     */
    private fun runColdStartProbe() {
        // 自定义节点选中时官方区域探测无意义，跳过（cache 保留，手动刷新仍可用）
        if (CustomNodeStore.anyActive(this)) return
        lifecycleScope.launch {
            delay(300)
            probeRegionNow(selectedRegion)?.join()
            probeRegions(missingOnly = true)
        }
    }

    override fun onResume() {
        super.onResume()
        // 分屏配对退出、主任务全屏回到前台后，系统偶发把状态栏留在隐藏状态：回前台重申一次
        applySystemBars()
        if (PairingActivity.splitUsed) {
            PairingActivity.splitUsed = false
            com.callacat.ourplay.ui.theme.restoreStatusBarAfterSplit(this)
        }
        if (OurplayRuntime.running || OurplayVpnService.isRunning || MihomoEngine.isRunning) {
            wantVpn = true
        }
        mode = ConnMode.mode(this)
        selectedNode = prefs().getString(OurplayVpnService.PREF_NODE, "").orEmpty()
        render()
        // force-stop 会清掉挂起的闹钟：回前台补挂。只在「已连接」时挂，避免用户主动断开后
        // 下次回前台又被闹钟偷偷把内核拉起来。
        if (mode == ConnMode.MODE_PORT && isOn()) OurplayPortKeepalive.arm(this)
        // 后台停留过：回前台立刻触发一次数据面体检，别干等看门狗的 15s 轮询
        if (OurplayVpnService.isRunning) OurplayVpnService.requestHealthCheck()
        if (coldStartProbePending && termsAccepted) {
            coldStartProbePending = false
            runColdStartProbe()
        } else if (termsAccepted && !CustomNodeStore.anyActive(this)) {
            // 自定义节点选中时官方地区探测无意义（节点延迟走 customLatency、地区网格不显示），
            // 跳过可以避免「连接自定义节点时触发两次测延迟」的感知。
            probeRegions()
        }
        // 条款未同意（首启弹窗期间）：不探测、不发网络请求，页面在弹窗后面保持静止
        // 连接中回到前台但 IP / 站点结果仍为空（Activity 重建、或上次探测撞在建连窗口里）：补测一轮。
        // 只限 VPN 模式：端口模式监听端口可被用户改，而 localProxy() 固定走 1080。
        if (mode == ConnMode.MODE_VPN && isOn() && probeResultIncomplete() && !siteProbing) {
            probeRetriesLeft = 6
            probeConnectivity()
        }
    }

    /** 离开分屏/自由窗口回到全屏时补一次系统栏可见性（分屏退出后状态栏偶发消失）。 */
    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean) {
        super.onMultiWindowModeChanged(isInMultiWindowMode)
        if (!isInMultiWindowMode) applySystemBars()
    }

    /** MainActivity 是 singleTask：磁贴等外部入口命中已有实例时这里更新 Intent 并刷新界面。 */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        render()
    }

    override fun onPause() {
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_PAGE, tab.name)
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(dataPlaneReceiver) }
        super.onDestroy()
        latencyJob?.cancel()
        probeJob?.cancel()
        try { unregisterReceiver(vpnStateReceiver) } catch (_: Throwable) {}
    }

    /** 状态栏/导航栏配色：抽到 ui/theme/SystemBars.kt，方便其它页面共用。 */
    private fun applySystemBars() =
        com.callacat.ourplay.ui.theme.applySystemBars(this, darkHeader = Appearance.isNewYear(this))

    private fun prefs() = getSharedPreferences("ourplay", MODE_PRIVATE)

    // ---------------------------------------------------------------- 状态 → Compose

    /** 连接页内联节点列表：当前地区的可用节点，按延迟升序，带选中标记与抖动。 */
    private fun buildInlineNodes(): List<NodeItemUi> {
        // NodeChips 以 addr 作 LazyGrid key，后端目录偶发重复 addr 会崩，先去重。
        val list = regionNodeList[selectedRegion.code].orEmpty()
            .sortedBy { it.latencyMs }
            .distinctBy { it.addr }
            .take(6)
        return list.map { n ->
            NodeItemUi(
                isp = n.isp.ifBlank { "节点" },
                addr = n.addr,
                latency = n.latencyMs,
                selected = n.addr == selectedNode,
            )
        }
    }

    /** 连接页内联选节点：空串=恢复自动选择；否则固定该节点。 */
    private fun pickInlineNode(addr: String) {
        // 官方节点与自定义节点二选一：手选官方节点即撤销自定义选择。
        // 服务端路由以 CustomNodeStore.selected() 为准，不清空会一直走 mihomo 连自定义节点，
        // 用户选的官方节点被静默忽略，表现为反复重连也连不上官方。
        CustomNodeStore.select(this, null)
        selectedNode = addr
        prefs().edit().putString(OurplayVpnService.PREF_NODE, addr).apply()
        render()
        if (isOn()) {
            AppToast.show(this, "已切换节点，重连后生效")
        }
    }

    /** 把运行时状态折算成一份 UI 状态（连接页 + 设置页）。所有判断都留在这一个函数里。 */
    private fun render() {
        val palette = currentPalette(this)
        val core = OurplayRuntime.coreFlow.value
        val running = OurplayRuntime.running
        val healthy = OurplayRuntime.healthy
        val ready = running && core.ready
        // 连接 = 内核在听（ready）且看门狗端到端探测确认数据面通（healthy）；
        // 内核活着但数据面死了不再显示「已连接」（CMP-513）。
        // 内核 ready 就是「已连接」（按钮可断开）；数据面好坏单独用 visible 状态表达，
        // 否则节点一死 healthy 永远 false，UI 会一直停在「连接中/重连中」。
        // 自定义节点走 mihomo（进程内），此时旧内核没起，状态以引擎为准。
        // 引擎在跑就说明用户请求过连接（服务只会在连接时起），不必依赖进程内 wantVpn。
        val mihomoOn = MihomoEngine.isRunning
        val connected = ready || mihomoOn
        val sinceReady = if (core.ready && core.since > 0L) {
            System.currentTimeMillis() - core.since
        } else {
            Long.MAX_VALUE
        }
        // 数据面异常：ready 超过 settle 时间仍不 healthy，或 diag 明确说 tunnelPlain=false
        val dataPlaneBad = connected && (
            if (mihomoOn) {
                dataPlaneOk == false
            } else {
                (!healthy && sinceReady > CONNECT_SETTLE_MS) || dataPlaneOk == false
            }
            )
        val reconnecting = dataPlaneBad
        val connecting = (wantVpn || preflightingCustom) && !connected && !reconnecting

        val dotColor = when {
            reconnecting -> palette.stateError
            connected -> palette.stateConnected
            connecting -> palette.stateConnecting
            else -> palette.stateIdle
        }
        val statusTextColor = when {
            reconnecting -> palette.stateError
            connected -> palette.stateConnected
            else -> palette.textSecondary
        }
        val statusRes = when {
            connected -> if (mode == ConnMode.MODE_PORT) {
                R.string.status_connected_port
            } else {
                R.string.status_connected
            }
            reconnecting -> R.string.state_connected_no_data
            connecting -> R.string.status_connecting
            else -> R.string.status_idle
        }
        val buttonMode = when {
            connected || reconnecting -> ButtonMode.Connected
            connecting -> ButtonMode.Connecting
            else -> ButtonMode.Idle
        }
        val buttonLabelRes = when (buttonMode) {
            ButtonMode.Connected -> R.string.btn_disconnect
            ButtonMode.Connecting -> R.string.btn_connecting
            else -> R.string.btn_connect
        }
        if (!wantVpn) connectState = connectState.copy(diagnostic = null)

        val customSel = CustomNodeStore.selected(this)
        val autoSel = CustomNodeStore.autoEnabled(this)
        val session = when {
            connected -> {
                if (mode == ConnMode.MODE_PORT) {
                    getString(R.string.session_port_listening, ConnMode.port(this))
                } else if (customSel != null) {
                    // 自定义节点没有「地区」，会话行用协议代替，避免误显示官方地区
                    getString(R.string.session_connected, customSel.protoLabel)
                } else if (autoSel) {
                    getString(R.string.session_connected, "自动选优")
                } else {
                    val region = if (core.region.isNotBlank()) {
                        Regions.byCode(core.region, selectedSource).name
                    } else {
                        selectedRegion.name
                    }
                    getString(R.string.session_connected, region)
                }
            }
            reconnecting -> getString(R.string.status_reconnecting)
            // 连接中/空闲不再出提示小字：状态药丸已经说明了，属于冗余文案
            else -> ""
        }

        // 主界面节点行：自动模式显示探出的最优节点
        val bestAddr = regionBestNode[selectedRegion.code].orEmpty()
        val nodeTitle: String = when {
            selectedNode.isNotBlank() -> selectedNode
            bestAddr.isNotBlank() -> bestAddr
            else -> "自动选择"
        }

        // 已连接但数据面探测不通：文案必须降级，不能骗用户「已连接」
        val plain = dataPlaneOk
        val effectiveStatusRes = if (connected && plain == false) R.string.state_connected_no_data else statusRes
        val effectiveDot = if (connected && plain == false) {
            palette.stateError
        } else {
            dotColor
        }
        connectState = connectState.copy(
            dataPlaneOk = plain,
            statusText = getString(effectiveStatusRes),
            statusDotColor = effectiveDot,
            statusTextColor = statusTextColor,
            buttonMode = buttonMode,
            buttonLabel = getString(buttonLabelRes),
            sessionText = session,
            refreshing = probingRegions.isNotEmpty(),
            inlineNodes = buildInlineNodes().toImmutableList(),
            pinnedNodeAddr = selectedNode,
            inlineProbing = selectedRegion.code in probingRegions,
            nodeLatency = run {
                if (customSel != null) {
                    customLatency[customSel.addr]
                } else if (MihomoEngine.isRunning) {
                    // 自动选优：节点由 mihomo 的 url-test 组决定，延迟取看门狗缓存的探针值
                    MihomoEngine.lastDelayMs()
                } else {
                    val live = liveSamples[OurplayRuntime.coreFlow.value.node]
                    live?.lastOrNull() ?: nodeStats[OurplayRuntime.coreFlow.value.node]?.samples?.lastOrNull()
                }
            },
            nodeJitter = run {
                if (customSel != null || MihomoEngine.isRunning) null else {
                    val live = liveSamples[OurplayRuntime.coreFlow.value.node]
                    if (!live.isNullOrEmpty()) {
                        if (live.size < 2) null else {
                            val mean = live.average()
                            kotlin.math.sqrt(live.sumOf { (it - mean) * (it - mean) } / live.size).toLong()
                        }
                    } else {
                        nodeStats[OurplayRuntime.coreFlow.value.node]?.jitter
                    }
                }
            },
            nodeText = customSel?.let { "自定义 · ${it.name}" }
                ?: (if (autoSel) "自定义 · 自动选优" else "${selectedRegion.name} · $nodeTitle"),
            customActive = customSel != null || autoSel,
            customNodeName = customSel?.name ?: if (autoSel) "自动选优" else "",
            customNodeProtocol = customSel?.protoLabel.orEmpty(),
            customNodeInsecure = customSel?.insecure == true,
            // 当前节点所属订阅的用量（官方节点 / 订阅不回配额时为 null，行不显示）
            quota = run {
                val node = customSel ?: return@run null
                subscriptions.firstOrNull { CustomNodeStore.belongsTo(node, it) }
                    ?.let { SubscriptionQuotaUi.from(it, System.currentTimeMillis()) }
            },
            regions = buildRegionItems(selectedReady = core.ready && healthy).toImmutableList(),
            source = selectedSource,
            portInfo = if (mode == ConnMode.MODE_PORT && connected) buildPortInfo() else null,
            portAuth = if (mode == ConnMode.MODE_PORT && connected) ConnMode.auth(this) else null,
            localIp = localIp,
            exitIp = exitIp,
            serviceProbes = serviceProbes.toImmutableList(),
            siteProbing = siteProbing,
        )

        settingsState = settingsState.copy(
            reduceMotion = reduceMotion,
            seasonalTheme = Appearance.seasonalTheme(this),
            pureBlackNight = Appearance.pureBlackNight(this),
            tabAnimText = if (tabSlide) "滑动" else "淡入淡出",
            routeText = RouteConfig.mode(this).label,
            permissions = buildPermissions().toImmutableList(),
            perAppText = PerAppConfig.detail(this),
            appearanceText = if (Appearance.mode(this) != Appearance.MODE_NEW_YEAR &&
                Appearance.isNewYear(this)
            ) {
                // 节日窗口内自动换成了新年配色，让「外观」这行说清楚，否则用户会以为档位没生效
                getString(Appearance.labelRes(Appearance.mode(this))) + "（节日）"
            } else {
                getString(Appearance.labelRes(Appearance.mode(this)))
            },
            modeText = if (mode == ConnMode.MODE_PORT) {
                getString(R.string.mode_port_label, ConnMode.port(this))
            } else {
                getString(R.string.mode_vpn_label)
            },
            portMode = mode == ConnMode.MODE_PORT,
            nodeText = if (selectedNode.isBlank()) {
                "自动选择（按实测延迟挑最优）"
            } else {
                selectedNode
            },
        )
    }

    /**
     * 地区宫格：延迟来自全区自动测速（每区取可用节点最低值）。
     * 已连接且健康时，选中地区改用隧道端到端 RTT（更真实）；其余地区用探测值。
     */
    private fun buildRegionItems(selectedReady: Boolean): List<RegionUi> {
        val palette = currentPalette(this)
        return Regions.all(selectedSource).map { region ->
            val selected = region.code == selectedRegion.code
            val probing = region.code in probingRegions
            val probed = regionLatency[region.code]
            val ms: Long? = if (selected && selectedReady) {
                latencyMs?.toLong() ?: probed
            } else {
                probed
            }
            RegionUi(
                code = region.code,
                flag = region.flag,
                name = region.name,
                latencyMs = ms,
                latency = when {
                    probing && ms == null -> getString(R.string.latency_probing)
                    ms != null -> getString(R.string.latency_ms, ms.toInt())
                    else -> getString(R.string.latency_na)
                },
                latencyColor = com.callacat.ourplay.ui.theme.latencyColor(
                    ms,
                    idle = palette.textTertiary,
                    ok = palette.stateConnected,
                    slow = palette.stateConnecting,
                    fail = palette.stateError,
                ),
                selected = selected,
                probing = probing && ms == null,
            )
        }
            // 按延迟升序：未测出/失败的地区排最后（仍按 code 序），测速结果陆续进来时重排
            .sortedWith(compareBy({ it.latencyMs ?: Long.MAX_VALUE }, { it.code }))
    }

    /**
     * 全区自动测速：逐区调 `-list-nodes -json` 取真实探活延迟，结果边测边刷进宫格。
     * 每个地区一次调用（实测 ~1s），10 分钟内不重复测——服务端对高频拉目录会把节点换成
     * 占位地址（10.0.0.1），所以必须限频。
     */
    /** 把探测结果（延迟 + 最优节点 + 时间戳）写进 prefs：Activity 被回收重建后不丢。 */
    private fun saveProbeCache() {
        if (regionLatency.values.none { it != null }) return
        val lat = org.json.JSONObject()
        regionLatency.forEach { (code, ms) -> lat.put(code, ms ?: org.json.JSONObject.NULL) }
        val node = org.json.JSONObject()
        regionBestNode.forEach { (code, addr) -> node.put(code, addr) }
        prefs().edit()
            .putLong(PREF_PROBE_TS, probedAt)
            .putString(PREF_PROBE_LAT, lat.toString())
            .putString(PREF_PROBE_NODE, node.toString())
            .apply()
    }

    /** 恢复上次的探测结果；超过 TTL 就丢弃（节点延迟变化快）。 */
    private fun restoreProbeCache() {
        val ts = prefs().getLong(PREF_PROBE_TS, 0L)
        if (ts <= 0L || System.currentTimeMillis() - ts > PROBE_TTL_MS) return

        val lat = runCatching { org.json.JSONObject(prefs().getString(PREF_PROBE_LAT, "{}") ?: "{}") }
            .getOrElse { org.json.JSONObject() }
        val node = runCatching { org.json.JSONObject(prefs().getString(PREF_PROBE_NODE, "{}") ?: "{}") }
            .getOrElse { org.json.JSONObject() }
        val latMap = mutableMapOf<String, Long?>()
        lat.keys().forEach { code ->
            latMap[code] = if (lat.isNull(code)) null else lat.optLong(code)
        }
        val nodeMap = mutableMapOf<String, String>()
        node.keys().forEach { code -> nodeMap[code] = node.optString(code) }
        if (latMap.values.none { it != null }) return
        probedAt = ts
        regionLatency = latMap
        regionBestNode = nodeMap
    }

    /** 只强制刷新一个地区（冷启动用）：重新拉目录、测延迟、更新最优节点。 */
    private fun probeRegionNow(region: Region): Job? {
        if (isOn()) return null
        if (probeJob?.isActive == true) return null
        probeJob = lifecycleScope.launch {
            probingRegions = probingRegions + region.code
            render()
            val nodes = withContext(Dispatchers.IO) {
                runCatching {
                    OurplayRuntime.listNodes(this@MainActivity, region.code, timeoutSec = 20, cc = selectedSource == OfficialSource.CC)
                }.getOrNull()
            }
            val alive = nodes?.filter { it.alive && it.latencyMs > 0 }.orEmpty()
            if (nodes != null) {
                regionNodeList = regionNodeList + (region.code to alive)
                VpnBypass.addAll(alive.map { it.server })
                val best = alive.minByOrNull { it.latencyMs }
                // 注意：不覆盖用户手选的节点（selectedNode 优先，preferNode 里再兜底）
                regionBestNode = regionBestNode + (region.code to (best?.addr ?: ""))
                regionLatency = regionLatency + (region.code to best?.latencyMs)
                probedAt = System.currentTimeMillis()
                saveProbeCache()
                nodeStats = NodeStatsStore.load(this@MainActivity)
            }
            probingRegions = probingRegions - region.code
            render()
        }
        return probeJob
    }

    private fun probeRegions(force: Boolean = false, missingOnly: Boolean = false) {
        val now = System.currentTimeMillis()
        // TTL 过期 = 缓存已旧，应当重测（这里以前只放行了 TTL，但下面逐区又跳过
        // 「已有延迟」的地区，导致过期数据永远不会自动刷新）
        val ttlExpired = now - probedAt >= PROBE_TTL_MS
        // missingOnly：冷启动快刷选中区后补扫其余无延迟地区，不受 TTL 限制
        if (!force && !ttlExpired && !missingOnly) return
        val refreshExisting = force || ttlExpired
        if (probeJob?.isActive == true) return
        // 连接中/已连接一律不探测：取票接口有频率限制，连接期间反复拉目录会被拒，
        // 表现为「节点全部未测速 + 失效次数乱涨」。测速只在空闲时做。
        if (isOn()) return
        probedAt = now
        probeJob = lifecycleScope.launch {
            // 并发上限 3：每个地区都要起一次 libourplay.so 拉目录，串行 7 个区冷启动要 5~10s。
            // 选中地区放在最后单独测：listNodes 会覆盖 .ourplay/nodes.json 快照，
            // 最后测的那个快照最鲜，连接时用 -node 指定它才解析得到租约。
            val others = Regions.all(selectedSource).filter { it.code != selectedRegion.code }
                .filter { refreshExisting || regionLatency[it.code] == null }
            val last = Regions.all(selectedSource).first { it.code == selectedRegion.code }
                .takeIf { refreshExisting || regionLatency[selectedRegion.code] == null }

            suspend fun probeOne(region: Region) {
                probingRegions = probingRegions + region.code
                render()
                val nodes = withContext(Dispatchers.IO) {
                    runCatching {
                        OurplayRuntime.listNodes(this@MainActivity, region.code, timeoutSec = 20, cc = selectedSource == OfficialSource.CC)
                    }.getOrNull()
                }
                val alive = nodes?.filter { it.alive && it.latencyMs > 0 }.orEmpty()
                regionNodeList = regionNodeList + (region.code to alive)
                VpnBypass.addAll(alive.map { it.server })
                val best = alive.minByOrNull { it.latencyMs }
                regionBestNode = regionBestNode + (region.code to (best?.addr ?: ""))
                regionLatency = regionLatency + (region.code to best?.latencyMs)
                saveProbeCache()
                probingRegions = probingRegions - region.code
                render()
            }

            coroutineScope {
                val gate = Semaphore(3)
                others.map { region ->
                    async {
                        gate.withPermit { if (isActive) probeOne(region) }
                    }
                }.awaitAll()
            }
            if (isActive && last != null) probeOne(last)
            nodeStats = NodeStatsStore.load(this@MainActivity)
            val anyOk = regionLatency.values.any { it != null }
            if (!anyOk) {
                // 全失败：作废时间戳，让下次进入/下次启动立刻重试（否则 TTL 会挡 10 分钟）
                probedAt = 0L
                prefs().edit().remove(PREF_PROBE_TS).apply()
            }
            render()
        }
    }

    /**
     * 连接卡数据：站内 IP（国内直连出口）、站外 IP（代理出口）与常见站点延迟。
     *
     * 本 App 进程被排除出 TUN（直连底层网络），所以境外/代理相关的探测必须走本地
     * 代理端口回 mihomo（FlClash 同款做法），否则直连境外必超时；站内 IP 直连查。
     */
    private fun probeConnectivity(manual: Boolean = false) {
        if (siteProbing) return
        // mihomo 自动选优刚起时组里还没有测速结果：先等预热，别把一次注定超时的探测写进 UI
        if (MihomoEngine.isRunning && !MihomoEngine.warm) {
            if (probeRetriesLeft > 0) {
                probeRetriesLeft--
                android.util.Log.i("ourplay-main", "probe deferred: engine warming up (left=$probeRetriesLeft)")
                lifecycleScope.launch {
                    delay(2500)
                    if (isOn() && !siteProbing) probeConnectivity(manual)
                }
            } else {
                android.util.Log.i("ourplay-main", "probe skipped: engine never warmed up")
            }
            return
        }
        val proxy = localProxy()
        if (proxy == null) {
            if (manual) AppToast.show(this, "连接后才能测试")
            android.util.Log.i("ourplay-main", "probe skipped: no local proxy (mihomo=${MihomoEngine.isRunning})")
            return
        }
        android.util.Log.i(
            "ourplay-main",
            "probe start: proxy=$proxy mode=${RouteConfig.mode(this)} mihomo=${MihomoEngine.isRunning} " +
                "authReady=${MihomoEngine.proxyLogin() != null}",
        )
        siteProbing = true
        serviceProbes = SITE_PROBES.map { ServiceProbeUi(it.first) }
        render()
        siteProbeJob = lifecycleScope.launch {
            coroutineScope {
                val localDeferred = async(Dispatchers.IO) {
                    // 全局模式下 App 的直连请求也被 TUN 接走，没有「国内直连出口」可查
                    // （规则分流时国内 IP 段已 excludeRoute，才走直连查询）
                    if (RouteConfig.mode(this@MainActivity) == RouteMode.Global) null else fetchDomesticIp()
                }
                val exitDeferred = async(Dispatchers.IO) { fetchExitIp(proxy) }
                val probeDeferreds = SITE_PROBES.map { (name, url) ->
                    async(Dispatchers.IO) { name to probeSiteLatency(url, proxy) }
                }
                localIp = localDeferred.await().orEmpty()
                exitIp = exitDeferred.await().orEmpty()
                android.util.Log.i(
                    "ourplay-main",
                    "probe: localIp=${localIp.ifBlank { "-" }} exitIp=${exitIp.ifBlank { "-" }} " +
                        "mihomo=${MihomoEngine.isRunning} auth=${MihomoEngine.proxyLogin() != null}",
                )
                val results = probeDeferreds.awaitAll().toMap()
                serviceProbes = SITE_PROBES.map { (name, _) ->
                    ServiceProbeUi(name, results[name] ?: -1)
                }
            }
            siteProbing = false
            render()
            if (probeAfterCurrent) {
                probeAfterCurrent = false
                if (probeResultIncomplete() && isOn() && probeRetriesLeft > 0) {
                    probeRetriesLeft--
                    probeConnectivity()
                }
            } else if (probeResultIncomplete() && isOn() && probeRetriesLeft > 0) {
                // 这一轮拿不到出口 IP（常见于节点刚切完/抖动）：隔 3s 再补一次，
                // 而不是把「—」留在卡片上等下一次数据面广播
                probeRetriesLeft--
                lifecycleScope.launch {
                    delay(3000)
                    if (isOn() && !siteProbing) probeConnectivity()
                }
            }
        }
    }

    /** 当前本地代理（null = 未连接）：mihomo 混合端口（带鉴权）/ 旧内核 SOCKS5。
     * 端口用 TunnelFetch.localSocksPort：仅端口模式监听的是用户配置的端口（可改），
     * 固定 1080 会连到别人的服务或落空，表现为连接卡「测试中」全超时。 */
    private fun localProxy(): Proxy? = when {
        MihomoEngine.isRunning -> Proxy(
            Proxy.Type.HTTP,
            InetSocketAddress("127.0.0.1", MihomoEngine.MIXED_PORT),
        )
        else -> TunnelFetch.localSocksPort(this)?.let {
            Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", it))
        }
    }

    /** 国内 IP 服务返回「当前 IP：1.2.3.4 …」，取出地址。 */
    private fun fetchDomesticIp(): String? {
        val text = fetchHttpText(DOMESTIC_IP_URL)
        if (text == null) {
            android.util.Log.w("ourplay-vpn", "probe: 站内 IP 直连请求失败（$DOMESTIC_IP_URL）")
            return null
        }
        val ip = IPV4.find(text)?.value
        if (ip == null) android.util.Log.w("ourplay-vpn", "probe: 站内 IP 解析失败 ${text.take(80)}")
        return ip
    }

    private fun fetchExitIp(proxy: Proxy): String? {
        // mihomo 的混合端口要认证，HTTPS 走 CONNECT 时设不了 Proxy-Authorization：
        // 统一改走自己的 SOCKS5 通道（ProxyFetch），端口模式仍用原来的 SOCKS 代理路径。
        val text = if (MihomoEngine.isRunning) {
            ProxyFetch.httpsGet(EXIT_IP_URL)?.body?.trim()
        } else {
            fetchHttpText(EXIT_IP_URL, proxy)?.trim()
        }
        return if (text != null && IPV4.matches(text)) text else null
    }

    private fun fetchHttpText(url: String, proxy: Proxy? = null, timeoutMs: Int = 5000): String? = runCatching {
        val conn = (if (proxy != null) URL(url).openConnection(proxy) else URL(url).openConnection()) as HttpURLConnection
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.instanceFollowRedirects = false
        try {
            if (conn.responseCode in 200..399) {
                conn.inputStream.bufferedReader().use { it.readText().take(4096) }
            } else {
                null
            }
        } finally {
            conn.disconnect()
        }
    }.onFailure { android.util.Log.w("ourplay-main", "fetchHttpText $url 失败: $it") }.getOrNull()

    /** 到站点完成一次请求的总耗时（TCP+TLS+HTTP，经本地代理）；超时/失败返回 -1。 */
    private fun probeSiteLatency(url: String, proxy: Proxy, timeoutMs: Int = 5000): Int {
        if (MihomoEngine.isRunning) {
            val response = ProxyFetch.httpsGet(url, timeoutMs) ?: return -1
            return if (response.code in 200..399) response.elapsedMs.toInt() else -1
        }
        return probeSiteLatencyViaProxy(url, proxy, timeoutMs)
    }

    private fun probeSiteLatencyViaProxy(url: String, proxy: Proxy, timeoutMs: Int): Int = runCatching {
        val start = SystemClock.elapsedRealtime()
        val conn = URL(url).openConnection(proxy) as HttpURLConnection
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.instanceFollowRedirects = false
        try {
            if (conn.responseCode in 200..399) {
                (SystemClock.elapsedRealtime() - start).toInt()
            } else {
                -1
            }
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(-1)

    /** 仅端口模式：展示当前模式与实际可连地址（同机 / 同网）及认证账号。 */
    private fun buildPortInfo(): String {
        val port = ConnMode.port(this)
        val lan = lanIp()
        return buildString {
            append(getString(R.string.port_addr_local, port))
            append('\n')
            append(
                if (lan != null) {
                    getString(R.string.port_addr_lan, lan, port)
                } else {
                    getString(R.string.port_no_lan_ip)
                },
            )
        }
    }

    /** 局域网 IPv4（Wi-Fi / 以太网），用于展示同网可连地址。 */
    private fun lanIp(): String? = runCatching {
        Collections.list(NetworkInterface.getNetworkInterfaces())
            .asSequence()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { Collections.list(it.inetAddresses).asSequence() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { it.isSiteLocalAddress }
            ?.hostAddress
    }.getOrNull()



    /** 对当前节点做一次 TCP 建连计时，累积成延迟/抖动样本。 */
    private fun sampleCurrentNode(addr: String) {
        if (addr.isBlank()) return
        lifecycleScope.launch {
            val ms = withContext(Dispatchers.IO) {
                runCatching {
                    val host = addr.substringBeforeLast(':')
                    val port = addr.substringAfterLast(':').toIntOrNull() ?: return@runCatching null
                    val started = System.currentTimeMillis()
                    java.net.Socket().use { sock ->
                        sock.connect(java.net.InetSocketAddress(host, port), 2500)
                    }
                    System.currentTimeMillis() - started
                }.getOrNull()
            }
            if (ms == null) {
                // 连不上节点：累计计数，连续 3 次（≈15s）判定节点已失效。
                // 之前只会显示「已连接」但实际什么都通不了，用户还停不下来。
                nodeSampleFails++
                if (nodeSampleFails >= 3 && isOn()) {
                    OurplayVpnService.appendLog(
                        "watch: 节点 $addr 连续 $nodeSampleFails 次连不上，自动断开",
                    )
                    nodeSampleFails = 0
                    onStopClicked()
                    AppToast.show(
                        this@MainActivity,
                        "节点已失效，已自动断开；请在「节点」页换一个",
                        long = true,
                    )
                }
                return@launch
            }
            nodeSampleFails = 0
            val list = ((liveSamples[addr] ?: emptyList()) + ms).takeLast(12)
            liveSamples = liveSamples + (addr to list)
            render()
        }
    }

    // ---------------------------------------------------------------- 自定义节点

    private fun reloadCustomNodes() {
        customNodes = CustomNodeStore.load(this)
        customSelected = CustomNodeStore.selectedAddr(this)
    }

    // ---------------------------------------------------------------- 订阅（配置档）

    /** 新增一条订阅并立即拉一次。 */
    private fun addSubscription(name: String, url: String, intervalHours: Int) {
        val clean = url.trim()
        if (clean.isBlank()) {
            AppToast.show(this, "订阅链接不能为空")
            return
        }
        val profile = SubscriptionProfile(
            id = java.util.UUID.randomUUID().toString(),
            name = name.trim().ifBlank { "订阅 ${subscriptions.size + 1}" },
            url = clean,
            updateIntervalHours = intervalHours.coerceIn(1, 168),
        )
        SubscriptionStore.add(this, profile)
        subscriptions = SubscriptionStore.load(this)
        updateSubscription(profile.id)
    }

    /** 更新一条订阅（后台线程拉取，回主线程刷 UI）。 */
    private fun updateSubscription(id: String) {
        val profile = subscriptions.firstOrNull { it.id == id } ?: return
        if (id in updatingSubscriptions) return
        updatingSubscriptions = updatingSubscriptions + id
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { SubscriptionManager.update(this@MainActivity, profile) }
            updatingSubscriptions = updatingSubscriptions - id
            subscriptions = SubscriptionStore.load(this@MainActivity)
            reloadCustomNodes()
            OurplayVpnService.appendLog(
                "subscription ${DiagnosticLogs.redactUrl(profile.url)}: ${result.message}",
            )
            AppToast.show(this@MainActivity, result.message)
            // 更新后 expire 可能变了（续费/新档），立刻按新值查一次提醒
            SubscriptionExpiryNotifier.check(this@MainActivity, subscriptions)
        }
    }

    /** 更新全部订阅（只处理开了自动更新且到期的）。 */
    private fun updateAllSubscriptions() {
        val due = subscriptions.filter { it.due() }
        if (due.isEmpty()) {
            AppToast.show(this, "没有需要更新的订阅")
            return
        }
        due.forEach { updateSubscription(it.id) }
    }

    private fun deleteSubscription(id: String) {
        val profile = subscriptions.firstOrNull { it.id == id } ?: return
        SubscriptionStore.remove(this, id)
        // 这个订阅导入的节点一起清掉（归属按 subId，旧数据回退前缀），否则会变成没人认领的孤儿节点
        val rest = CustomNodeStore.load(this).filterNot { CustomNodeStore.belongsTo(it, profile) }
        CustomNodeStore.save(this, rest)
        if (CustomNodeStore.selectedAddr(this) !in rest.map { it.addr }) {
            CustomNodeStore.select(this, null)
        }
        subscriptions = SubscriptionStore.load(this)
        reloadCustomNodes()
    }

    private fun toggleSubscriptionAuto(id: String, enabled: Boolean) {
        val profile = subscriptions.firstOrNull { it.id == id } ?: return
        SubscriptionStore.update(this, profile.copy(autoUpdate = enabled))
        subscriptions = SubscriptionStore.load(this)
    }

    /** 节点页「测速」：直接 TCP 连 host:port 计时（不启动内核，几秒内出结果）。 */
    private fun testCustomNode(node: CustomNode) {
        customLatency = customLatency - node.addr
        lifecycleScope.launch {
            val ms = withContext(Dispatchers.IO) {
                runCatching {
                    val started = System.currentTimeMillis()
                    java.net.Socket().use { s ->
                        s.connect(java.net.InetSocketAddress(node.host, node.port), 3000)
                    }
                    System.currentTimeMillis() - started
                }.getOrNull()
            }
            if (ms != null) {
                customLatency = customLatency + (node.addr to ms)
                OurplayVpnService.appendLog("custom-test: ${node.addr} ok ${ms}ms")
            } else {
                OurplayVpnService.appendLog("custom-test: ${node.addr} fail")
                AppToast.show(this@MainActivity, "连不上 ${node.addr}")
            }
        }
    }

    /** 一键测速全部自定义节点（并发 4，结果写入 customLatency 供排序展示）。 */
    private fun testAllCustomNodes() {
        val list = customNodes
        if (list.isEmpty()) return
        AppToast.show(this, "正在测速 ${list.size} 个节点…")
        customTestingAll = true
        lifecycleScope.launch {
            val results = withContext(Dispatchers.IO) {
                val out = mutableMapOf<String, Long>()
                list.chunked(4).forEach { chunk ->
                    chunk.map { node ->
                        async {
                            runCatching {
                                val started = System.currentTimeMillis()
                                java.net.Socket().use { sock ->
                                    sock.connect(
                                        java.net.InetSocketAddress(node.host, node.port), 3000,
                                    )
                                }
                                node.addr to (System.currentTimeMillis() - started)
                            }.getOrNull()
                        }
                    }.awaitAll().filterNotNull().forEach { (addr, ms) -> out[addr] = ms }
                }
                out
            }
            customTestingAll = false
            val failed = list.map { it.addr }.filterNot { it in results }.toSet()
            customTestFailed = failed
            // 失败节点清掉旧延迟，避免卡片还显示上一次的成功结果
            customLatency = (customLatency - failed) + results
            OurplayVpnService.appendLog(
                "custom-test-all: " + results.entries.joinToString { "${it.key}=${it.value}ms" } +
                    if (failed.isNotEmpty()) " · 失败 ${failed.size} 个" else "",
            )
        }
    }

    // ---------------------------------------------------------------- UDP 自检

    private fun runUdpSelfTest() {
        if (!OurplayRuntime.running) {
            AppToast.show(this, "请先连接（自检走内核的 UDP 中继）")
            return
        }
        settingsState = settingsState.copy(udpTestText = "测试中…")
        render()
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                UdpSelfTest.run(TunnelFetch.localSocksPort(this@MainActivity) ?: OurplayRuntime.VPN_PORT)
            }
            val text = if (res.ok) {
                "通（${res.rttMs}ms）"
            } else if (res.detail.contains("超时") || res.detail.contains("timeout")) {
                "不通（节点不支持 UDP）"
            } else {
                "不通"
            }
            OurplayVpnService.appendLog("udp-selftest: ok=${res.ok} rtt=${res.rttMs}ms ${res.detail}")
            settingsState = settingsState.copy(udpTestText = text)
            render()
            AppToast.show(this@MainActivity, res.detail, long = true)
        }
    }

    // ---------------------------------------------------------------- DNS 泄漏自查

    private fun runDnsLeakCheck() {
        settingsState = settingsState.copy(dnsTestText = "检测中…")
        render()
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) { DnsLeakCheck.run(this@MainActivity) }
            OurplayVpnService.appendLog("dns-leak-check: ok=${res.ok} ${res.detail.replace("\n", " | ")}")
            settingsState = settingsState.copy(dnsTestText = res.summary)
            render()
            AppToast.show(this@MainActivity, res.detail, long = true)
        }
    }



    // ---------------------------------------------------------------- 重新测速
    private fun rescanBestNode() {
        if (isOn()) {
            AppToast.show(this, "连接中不测速，请先断开")
            return
        }
        probeJob?.cancel()
        probeJob = null
        probedAt = 0L
        regionLatency = emptyMap()
        regionBestNode = emptyMap()
        prefs().edit()
            .remove(PREF_PROBE_TS)
            .remove(PREF_PROBE_LAT)
            .remove(PREF_PROBE_NODE)
            .apply()
        render()
        probeRegions(force = true)
    }

    // ---------------------------------------------------------------- 权限检测

    /**
     * 权限检测：列出这个 App 真正需要的系统授权及当前状态。
     * 状态在 render() 里刷新（回前台/从系统设置返回都会重算）。
     */
    private fun buildPermissions(): List<PermissionUi> = listOf(
        PermissionUi(
            key = PERM_NOTIF,
            title = "通知权限",
            detail = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                "显示连接状态通知"
            } else {
                "无需单独授权"
            },
            granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    this,
                    android.Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED,
        ),
        PermissionUi(
            key = PERM_BATTERY,
            title = "电池优化豁免",
            detail = when {
                // MIUI 的省电策略（PowerKeeper）会重写系统白名单：授权可能被系统悄悄撤掉，
                // 共享会话里每 60s 会自动补回，这里如实说明，免得用户以为是应用在乱改。
                isIgnoringBatteryOptimizations() && miuiPowerKeeper ->
                    "后台不被冻结（MIUI 可能撤销，共享期间自动补回）"
                isIgnoringBatteryOptimizations() -> "后台不被冻结"
                // 已引导过但系统仍报未豁免：部分 ROM 把授权记在自家白名单里，API 查不到
                prefs().getBoolean(PREF_BATTERY_ASKED, false) -> "已申请过，可在列表核对"
                else -> "需在电池优化页设为无限制"
            },
            granted = isIgnoringBatteryOptimizations(),
        ),
        PermissionUi(
            key = PERM_VPN,
            title = "VPN 授权",
            detail = "接管系统流量",
            granted = runCatching { VpnService.prepare(this) == null }.getOrDefault(false),
        ),
        PermissionUi(
            key = PERM_ALARM,
            title = "精确闹钟",
            detail = if (mode == ConnMode.MODE_PORT) {
                "端口模式保活"
            } else {
                "仅端口模式需要"
            },
            granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                runCatching {
                    getSystemService(android.app.AlarmManager::class.java).canScheduleExactAlarms()
                }.getOrDefault(true),
            optional = mode != ConnMode.MODE_PORT,
        ),
        PermissionUi(
            key = PERM_POPUP,
            title = "后台弹出界面",
            detail = when (dev.shizzi.AdbSettings.backgroundPopupBlocked(this)) {
                true -> "分屏配对会被静默忽略"
                false -> "分屏配对需要"
                null -> "仅 MIUI/HyperOS 需要"
            },
            granted = dev.shizzi.AdbSettings.backgroundPopupBlocked(this) != true,
        ),
        PermissionUi(
            key = PERM_INFO,
            title = "系统权限总览",
            detail = "在系统设置查看",
            granted = true,
        ),
    )

    /** 点权限行：已授权就去系统设置（可撤销），未授权就走申请。 */
    private fun onPermissionClicked(key: String) {
        when (key) {
            PERM_NOTIF -> {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    openAppInfoSettings()
                    return
                }
                val granted = ContextCompat.checkSelfPermission(
                    this,
                    android.Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    openAppInfoSettings()
                    return
                }
                // 被「拒绝且不再询问」后 requestPermissions 不会再弹窗，
                // 这时直接跳本 App 的通知设置页，否则点了等于没反应。
                val canAsk = !prefs().getBoolean(PREF_NOTIF_ASKED, false) ||
                    shouldShowRequestPermissionRationale(android.Manifest.permission.POST_NOTIFICATIONS)
                if (canAsk) {
                    requestPermissions(
                        arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                        REQ_NOTIF,
                    )
                } else {
                    runCatching {
                        startActivity(
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
                        )
                    }.onFailure { openAppInfoSettings() }
                }
            }
            PERM_BATTERY -> {
                // 统一打开「电池优化」列表页：用户能在里面看到本 App 的真实状态并自行切换，
                // 比反复弹 ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS 更可靠（部分 ROM 上
                // 那个弹窗给的权限与 isIgnoringBatteryOptimizations() 对不上）。
                val opened = runCatching {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }.isSuccess
                if (!opened) {
                    maybeRequestBattery(force = true)
                } else {
                    // 记一笔：之后即使 API 报 false 也提示「已申请过」
                    prefs().edit().putBoolean(PREF_BATTERY_ASKED, true).apply()
                }
            }
            PERM_VPN -> {
                val intent = runCatching { VpnService.prepare(this) }.getOrNull()
                if (intent != null) {
                    startActivityForResult(intent, REQ_VPN)
                } else {
                    AppToast.show(this, "VPN 授权已开启")
                }
            }
            PERM_POPUP -> {
                // 复用共享页的分屏引导：MIUI 权限编辑器优先，失败退应用详情页
                dev.shizzi.AdbSettings.openPermEditor(this)
            }
            PERM_ALARM -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching {
                        startActivity(
                            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")),
                        )
                    }.onFailure { openAppInfoSettings() }
                } else {
                    openAppInfoSettings()
                }
            }
            else -> openAppInfoSettings()
        }
    }

    private fun openAppInfoSettings() {
        runCatching {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")),
            )
        }.onFailure { Log.w(TAG, "open app info failed: $it") }
    }

    // ---------------------------------------------------------------- 计时 / 流量

    private fun startTicker() {
        lifecycleScope.launch {
            var tickCount = 0L
            while (isActive) {
                val core = OurplayRuntime.coreFlow.value
                val duration: String
                if (core.ready && core.since > 0L) {
                    val secs = (System.currentTimeMillis() - core.since) / 1000
                    duration = String.format(
                        Locale.US, "%02d:%02d:%02d", secs / 3600, (secs % 3600) / 60, secs % 60,
                    )
                } else {
                    // 未连接不给占位符：时长行整体隐藏，避免出现「未连接却显示 00:00:00」
                    duration = ""
                }
                if (connectState.duration != duration) {
                    connectState = connectState.copy(duration = duration)
                }
                // 连接期间每 5 秒给当前节点采一个样：延迟/抖动不依赖探活缓存，避免时有时无
                if (core.ready && tickCount % 5 == 0L) {
                    sampleCurrentNode(core.node)
                }
                tickCount++
                delay(1000)
            }
        }
    }

    // ---------------------------------------------------------------- 地区 / 节点

    /** 切换官方源（OurPlay / CC）：两个源地区代码重名但节点池不同，换源重选地区、清固定节点与探测缓存。 */
    private fun onSourceClicked(src: OfficialSource) {
        if (src == selectedSource) return
        selectedSource = src
        CustomNodeStore.select(this, null)
        selectedNode = ""
        selectedRegion = Regions.all(src).first()
        prefs().edit()
            .putString(OurplayVpnService.PREF_SOURCE, src.id)
            .putString(OurplayVpnService.PREF_REGION, selectedRegion.code)
            .putString(OurplayVpnService.PREF_NODE, "")
            .remove(PREF_PROBE_TS)
            .remove(PREF_PROBE_LAT)
            .remove(PREF_PROBE_NODE)
            .apply()
        probedAt = 0L
        regionLatency = emptyMap()
        regionBestNode = emptyMap()
        regionNodeList = emptyMap()
        latencyMs = null
        reloadCustomNodes()
        render()
        if (wantVpn) {
            restartTunnel()
        } else {
            probeJob?.cancel()
            probeJob = null
            probeRegions(force = true)
        }
    }

    private fun onRegionClicked(region: Region) {
        if (selectedRegion.code == region.code) return
        // 切地区=切回官方节点路径，同样撤销自定义选择（理由同 pickInlineNode）
        CustomNodeStore.select(this, null)
        selectedRegion = region
        // 固定节点属于旧地区，切地区即回到「自动选择」
        selectedNode = ""
        prefs().edit()
            .putString(OurplayVpnService.PREF_REGION, region.code)
            .putString(OurplayVpnService.PREF_NODE, "")
            .apply()
        latencyMs = null
        render()
        if (wantVpn) {
            // 切换地区 = 重建隧道（Go 进程重启带新 -region）
            Log.i(TAG, "region switch -> restart tunnel: ${region.code}")
            restartTunnel()
        }
    }

    /** 地区/节点变化后重建隧道：停旧进程 → 500ms → 以新参数重启。 */
    private fun restartTunnel() {
        onStopClicked()
        lifecycleScope.launch {
            delay(500)
            onStartClicked()
        }
    }

    // ---------------------------------------------------------------- 连接模式

    private fun showModeDialog() {
        val modes = listOf(ConnMode.MODE_VPN, ConnMode.MODE_PORT)
        val labels = arrayOf(
            getString(R.string.mode_vpn_label),
            getString(R.string.mode_port_label, ConnMode.port(this)),
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.mode_title)
            .setSingleChoiceItems(labels, modes.indexOf(mode)) { dialog, which ->
                dialog.dismiss()
                if (modes[which] == ConnMode.MODE_VPN) switchMode(ConnMode.MODE_VPN) else promptPort()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 选「仅端口模式」时配置端口（默认 1080）；取消则不改模式。 */
    private fun promptPort() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(ConnMode.port(this@MainActivity).toString())
            setSelectAllOnFocus(true)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.port_title)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val p = input.text.toString().trim().toIntOrNull()
                if (p == null || p !in 1..65535) {
                    AppToast.show(this, R.string.port_invalid)
                    return@setPositiveButton
                }
                ConnMode.setPort(this, p)
                if (mode == ConnMode.MODE_PORT) {
                    render()
                    if (isOn()) restartTunnel()
                } else {
                    switchMode(ConnMode.MODE_PORT)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 两模式互斥：切换时先停旧模式；原本已连接则 500ms 后按新模式重启。 */
    private fun switchMode(newMode: String) {
        if (mode == newMode) {
            render()
            return
        }
        val wasOn = isOn()
        mode = newMode
        ConnMode.setMode(this, newMode)
        // 切回 VPN 模式立即停表：即便当前未连接，也不留一个 30 分钟后抢端口的闹钟。
        if (newMode == ConnMode.MODE_VPN) OurplayPortKeepalive.cancel(this)
        render()
        if (wasOn) restartTunnel()
    }

    /** 当前是否有连接在跑（VPN 的 TUN 或仅端口模式的内核进程）。 */
    /**
     * 当前是否有隧道在跑。
     *
     * 两条路径状态来源不同，必须分开看：
     * - 官方节点：Go 内核进程（OurplayRuntime）+ VpnService
     * - 自定义节点：进程内 mihomo 引擎（MihomoEngine），没有 Go 内核，coreFlow.ready 永远为 false
     * 之前只认前者，自定义节点连接时 UI 会一直「内核未就绪」并把隧道掐掉。
     */
    private fun isOn(): Boolean =
        wantVpn || OurplayRuntime.running || OurplayVpnService.isRunning || MihomoEngine.isRunning


    // ---------------------------------------------------------------- 检查更新







    // ---------------------------------------------------------------- 外观

    /** 四档切换：setDefaultNightMode 后 AppCompat 自动重建 Activity，无需重启 App；选择持久化在 Appearance。 */
    private fun showAppearanceDialog() {
        val modes = listOf(
            Appearance.MODE_SYSTEM,
            Appearance.MODE_DAY,
            Appearance.MODE_NIGHT,
            Appearance.MODE_NEW_YEAR,
        )
        val labels = modes.map { getString(Appearance.labelRes(it)) }.toTypedArray()
        val checked = modes.indexOf(Appearance.mode(this)).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.appearance_title)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                dialog.dismiss()
                val mode = modes[which]
                // 新年档与普通档之间切换不改日夜映射，AppCompat 不会自动重建，得自己重建一次
                val paletteChanged = Appearance.isNewYear(this) != Appearance.usesNewYear(this, mode)
                val nightChanged =
                    Appearance.nightModeOf(mode) != Appearance.nightModeOf(Appearance.mode(this))
                Appearance.setMode(this, mode)
                if (paletteChanged && !nightChanged) recreate()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 分流模式选择：全局/规则/直连。持久化后重连生效（分流规则仅 VPN 模式套用）。 */
    private fun showRouteDialog() {
        val modes = RouteMode.entries.toList()
        val labels = modes.map { it.label }.toTypedArray()
        val checked = modes.indexOf(RouteConfig.mode(this)).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("分流模式")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                dialog.dismiss()
                RouteConfig.setMode(this, modes[which])
                render()
                AppToast.show(this, "已切换分流模式，重连后生效")
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ---------------------------------------------------------------- 延迟测量

    private fun restartLatencyPolling() {
        latencyJob?.cancel()
        latencyJob = lifecycleScope.launch {
            var fails = 0
            while (isActive) {
                val ms = withContext(Dispatchers.IO) { measureLatency() }
                if (ms != null) {
                    fails = 0
                    latencyMs = ms
                    render()
                } else {
                    fails++
                    // 连续 2 次失败才清为「—」：单次抖动不闪，也不留下旧值装活
                    if (fails >= 2 && latencyMs != null) {
                        latencyMs = null
                        render()
                    }
                }
                delay(8000)
            }
        }
    }

    /** 经本机 SOCKS5 CONNECT 一次 gstatic:443，测端到端建连 RTT（仅端口模式走用户名密码认证）。 */
    private fun measureLatency(): Int? {
        // 端口随连接模式：端口模式 = 用户配置的端口，VPN 模式 = 内核固定端口
        val port = TunnelFetch.localSocksPort(this) ?: OurplayRuntime.VPN_PORT
        val auth = if (mode == ConnMode.MODE_PORT) ConnMode.auth(this) else ""
        val started = System.nanoTime()
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress("127.0.0.1", port), 3000)
                s.soTimeout = 8000
                val out = s.getOutputStream()
                val inp = s.getInputStream()
                val methods = if (auth.isEmpty()) {
                    byteArrayOf(0x05, 0x01, 0x00)
                } else {
                    byteArrayOf(0x05, 0x02, 0x00, 0x02)
                }
                out.write(methods)
                out.flush()
                val hello = ByteArray(2)
                readFully(inp, hello, 2) ?: return null
                if (hello[0].toInt() != 5) return null
                if (auth.isEmpty()) {
                    if (hello[1].toInt() != 0) return null
                } else {
                    if (hello[1].toInt() != 2) return null
                    val parts = auth.split(':', limit = 2)
                    val user = parts[0]
                    val pass = parts.getOrElse(1) { "" }
                    val ab = ByteArray(3 + user.length + pass.length)
                    ab[0] = 1
                    ab[1] = user.length.toByte()
                    user.toByteArray(Charsets.UTF_8).copyInto(ab, 2)
                    ab[2 + user.length] = pass.length.toByte()
                    pass.toByteArray(Charsets.UTF_8).copyInto(ab, 3 + user.length)
                    out.write(ab)
                    out.flush()
                    val asr = ByteArray(2)
                    readFully(inp, asr, 2) ?: return null
                    if (asr[0].toInt() != 1 || asr[1].toInt() != 0) return null
                }
                val host = "www.gstatic.com"
                val req = byteArrayOf(
                    0x05, 0x01, 0x00, 0x03, host.length.toByte(),
                ) + host.toByteArray(Charsets.US_ASCII) + byteArrayOf(0x01, 0xBB.toByte())
                out.write(req)
                out.flush()
                val resp = ByteArray(4)
                readFully(inp, resp, 4) ?: return null
                if (resp[1].toInt() != 0) return null
                ((System.nanoTime() - started) / 1_000_000).toInt()
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun readFully(inp: InputStream, buf: ByteArray, len: Int): Unit? {
        var got = 0
        while (got < len) {
            val r = inp.read(buf, got, len - got)
            if (r < 0) return null
            got += r
        }
        return Unit
    }

    // ---------------------------------------------------------------- 连接控制

    private var preflightingCustom = false

    private fun onStartClicked() {
        // 无网络时不要去连：官方路径内核的 SOCKS5 仍会监听但永远取不到节点（UI 会出现
        // 「已连接」假象）；自定义路径的 TCP 预检也必然失败，会被误报成「节点不可用」。
        if (mode != ConnMode.MODE_PORT && !hasInternet()) {
            AppToast.show(this, "当前无网络连接，无法连接")
            return
        }
        // 自定义/推荐节点先做连通性预检：公共免费节点寿命很短，
        // 死了还去连会得到满屏「出口代理 ERR timeout」，用户完全不知道原因。
        val custom = CustomNodeStore.selected(this)
        if (mode != ConnMode.MODE_PORT && custom != null) {
            // 连接自定义节点时官方区域探测无意义（节点延迟走 customLatency），
            // 且它会和 preflight 并发、 causing 用户看到「测延迟」 activities 重叠；
            // 取消正在进行的区域探测，把 probeJob 释放给 preflight/start 流程。
            probeJob?.cancel()
            probeJob = null
            probingRegions = emptySet()
            // 防重复点击：preflight 是 2s 网络阻塞，按钮在这期间仍可点，重复触发会两次 preflight
            if (preflightingCustom) return
            preflightingCustom = true
            render()
            preflightCustomNode(custom) { ok ->
                preflightingCustom = false
                if (ok) startAfterPreflight()
                else onCustomNodeDead(custom)
            }
            return
        }
        // 自动选优（url-test 组）：节点由 mihomo 自己挑，不需要预检，也不跑官方区域探测
        if (mode != ConnMode.MODE_PORT && CustomNodeStore.autoEnabled(this)) {
            probeJob?.cancel()
            probeJob = null
            probingRegions = emptySet()
            startAfterPreflight()
            return
        }
        startAfterPreflight()
    }

    /** 2 秒 TCP 预检：节点是否还活着。 */
    private fun preflightCustomNode(node: CustomNode, done: (Boolean) -> Unit) {
        AppToast.show(this, "检查节点可用性…")
        lifecycleScope.launch {
            val ms = withContext(Dispatchers.IO) {
                runCatching {
                    val started = System.currentTimeMillis()
                    java.net.Socket().use { s ->
                        s.connect(java.net.InetSocketAddress(node.host, node.port), 2000)
                    }
                    System.currentTimeMillis() - started
                }.getOrNull()
            }
            // 预检顺带记录节点延迟，连接页「节点延迟」即取此值
            customLatency = if (ms != null) customLatency + (node.addr to ms)
            else customLatency - node.addr
            OurplayVpnService.appendLog(
                "preflight: ${node.addr} ${if (ms != null) "ok ${ms}ms" else "unreachable"}",
            )
            done(ms != null)
        }
    }

    /** 节点不可达：明确告知，并提供一键切回官方节点。本机无网络时如实说网络问题。 */
    private fun onCustomNodeDead(node: CustomNode) {
        wantVpn = false
        render()
        // 预检失败 ≠ 节点死了：本机没网时任何 TCP 都连不上，不能把锅甩给节点
        val offline = !hasInternet()
        AlertDialog.Builder(this)
            .setTitle(if (offline) "无网络连接" else "节点不可用")
            .setMessage(
                if (offline) {
                    "当前设备没有可用的网络连接，无法连上「${node.name}」。\n请检查网络后再试。"
                } else {
                    "「${node.name}」(${node.addr}) 已经连不上了。\n" +
                        "公共免费节点寿命通常只有几分钟到几小时。"
                },
            )
            .setPositiveButton("切回官方节点") { _, _ ->
                CustomNodeStore.select(this, null)
                reloadCustomNodes()
                render()
                startAfterPreflight()
            }
            .setNeutralButton("留在本页") { _, _ -> }
            .show()
    }

    /** 预检通过后走原流程。 */
    private fun startAfterPreflight() {
        // 连接期间不跑测速：探测会起同名的 libourplay.so 进程，与 start() 的
        // `pkill -9 -f libourplay.so` 及内核自身争抢，等连上/断开再测。
        probeJob?.cancel()
        probeJob = null
        probingRegions = emptySet()
        if (mode == ConnMode.MODE_PORT) {
            wantVpn = true
            render()
            startPortMode()
            return
        }
        val intent: Intent? = VpnService.prepare(this)
        wantVpn = true
        render()
        armConnectWatchdog()
        if (intent != null) {
            startActivityForResult(intent, REQ_VPN)
        } else {
            startVpn()
        }
    }

    /** 仅端口模式：不起 VpnService TUN，只要常驻前台服务 + Go 内核监听端口。 */
    private fun startPortMode() {
        seedBypassBeforeConnect()
        OurplayVpnService.startPort(this, selectedRegion.code, preferNode())
        // 不在这里引导电池白名单：换节点/重建隧道会反复走到这里，
        // 之前就是因此每次换节点都跳系统电池优化页（用户已授权也会跳）。
    }

    private fun hasInternet(): Boolean = runCatching {
        val cm = getSystemService(android.net.ConnectivityManager::class.java) ?: return@runCatching false
        val net = cm.activeNetwork ?: return@runCatching false
        val caps = cm.getNetworkCapabilities(net) ?: return@runCatching false
        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(false)

    private fun startVpn() {
        seedBypassBeforeConnect()
        OurplayVpnService.start(this, selectedRegion.code, preferNode())
        // 同上：电池白名单只在「设置 → 权限检测」里手动点，连接流程不弹
    }

    /**
     * 起内核时用哪个节点：用户固定节点优先；否则用刚探活到的该区最优节点。
     * 传空串 = 让内核自己取（可能挑到抖动节点，实测会「探活失败 connection reset」后反复退避）。
     */
    /**
     * 起服务前把「内核要连的地址」登记进 TUN 排除表。
     * 节点 IP 来自探活（已有），接口域名解析最多阻塞 1.5s（有超时兜底，不会 ANR）。
     */
    private fun seedBypassBeforeConnect() {
        VpnBypass.add(preferNode().substringBefore(':'))
        val hosts = mutableListOf("api.ourplay.com.cn", "zs.ourplay.com.cn")
        // 自定义节点：内核经本地出口代理直连该节点，它的 IP 必须从 TUN 路由里摘出去，
        // 否则 protect() 失败时会自环（proxy conn failed: SocketTimeoutException）。
        CustomNodeStore.selected(this)?.host?.takeIf { it.isNotBlank() }?.let { hosts += it }
        // DNS 解析可能阻塞，不能在主线程 runBlocking：MIUIScout 会把主线程 park 住
        // 判定为 ANR（seedHosts 最多等 1.5s，刚好能触发）。改在后台协程里做，失败不影响连接。
        lifecycleScope.launch {
            runCatching {
                withTimeoutOrNull(1500L) {
                    withContext(Dispatchers.IO) {
                        VpnBypass.seedHosts(hosts)
                    }
                }
            }
        }
    }

    /**
     * 起内核用哪个节点：
     * - 用户在「节点选择」里固定过 → 用它（节点失效时内核会自动回退，pinFallback 会清掉选择）
     * - 否则用本次地区探活出的最优节点（避免内核随机挑到抖动节点）
     */
    private fun preferNode(): String =
        selectedNode.ifBlank { regionBestNode[selectedRegion.code].orEmpty() }

    /**
     * 电池白名单引导：**一辈子只问一次**。
     * 之前这个函数挂在每次 startVpn/startPortMode 里，只要用户没同意（或点了取消），
     * 每次点连接都会弹一次系统的「允许忽略电池优化」——这就是「重复获取系统权限」的来源。
     */
    private fun maybeRequestBattery(force: Boolean = false) {
        if (isIgnoringBatteryOptimizations()) return
        if (!force) {
            if (prefs().getBoolean(PREF_BATTERY_ASKED, false)) return
            prefs().edit().putBoolean(PREF_BATTERY_ASKED, true).apply()
        }
        runCatching {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName"),
                ),
            )
        }.onFailure { Log.w(TAG, "battery exemption request failed: $it") }
    }

    private fun onStopClicked() {
        wantVpn = false
        connectWatchdog?.cancel()
        connectWatchdog = null
        OurplayVpnService.stop(this)
        OurplayRuntime.stop()
        latencyMs = null
        render()
        Log.i(TAG, "user stopped")
        // 断开后自动重测一轮：下次连接用的「最优节点」才是新鲜的
        lifecycleScope.launch {
            delay(1500)
            probeRegions(force = true)
        }
    }

    /**
     * 连接看门狗：VPN 授权通过后内核迟迟不 ready（端口没监听）时，
     * 把内核最后一行日志显示在界面上（真机排障用）；超过 45s 直接判失败并复位按钮，
     * 避免「一直显示连接中」这种没有出口的状态。
     */
    private fun armConnectWatchdog() {
        connectWatchdog?.cancel()
        connectWatchdog = lifecycleScope.launch {
            val startedAt = System.currentTimeMillis()
            while (isActive) {
                delay(2000)
                // mihomo 路径没有旧内核的 ready 状态，以引擎运行状态为准，
                // 否则看门狗会一直显示「内核未就绪」并在超时后主动断开一个正常的连接。
                if (!wantVpn || OurplayRuntime.coreFlow.value.ready || MihomoEngine.isRunning) {
                    connectState = connectState.copy(diagnostic = null)
                    return@launch
                }
                val elapsed = System.currentTimeMillis() - startedAt
                val proc = OurplayRuntime.processState()
                val tail = OurplayRuntime.recentLogLines(this@MainActivity, 2)
                    .joinToString(" | ")
                    .ifBlank { OurplayRuntime.lastLog.ifBlank { "内核无输出" } }
                // 附上 VpnService 启动链路最后一步（tun/establish/hev 卡在哪就写在哪）
                val vpnTail = readVpnLogTail()
                val last = buildString {
                    append(proc)
                    append(" · ")
                    append(tail)
                    if (vpnTail.isNotBlank()) {
                        append(" · ")
                        append(vpnTail)
                    }
                }
                if (elapsed > CONNECT_TIMEOUT_MS) {
                    connectWatchdog = null
                    wantVpn = false
                    runCatching { OurplayVpnService.stop(this@MainActivity) }
                    runCatching { OurplayRuntime.stop() }
                    connectState = connectState.copy(diagnostic = "连接超时：$last")
                    render()
                    return@launch
                }
                connectState = connectState.copy(
                    diagnostic = "内核未就绪 ${elapsed / 1000}s：$last",
                )
            }
        }
    }

    /** VpnService 启动链路日志的最后一行（filesDir/vpn.log，由 OurplayVpnService 写入）。 */
    private fun readVpnLogTail(): String = runCatching {
        java.io.File(filesDir, "vpn.log").readLines()
            .lastOrNull { it.isNotBlank() }
            ?.substringAfter(" ", "")
            ?.take(90)
            .orEmpty()
    }.getOrDefault("")

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQ_VPN) {
            if (resultCode == RESULT_OK) {
                wantVpn = true
                startVpn()
            } else {
                wantVpn = false
                render()
                AppToast.show(this, R.string.status_auth_denied)
            }
        }
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
    }

    /** MIUI 系 ROM：省电策略由 com.miui.powerkeeper 管，会覆盖系统的 deviceidle 白名单。 */
    private val miuiPowerKeeper: Boolean
        get() = Build.MANUFACTURER.equals("Xiaomi", true) || Build.MANUFACTURER.equals("Redmi", true)

    private fun isIgnoringBatteryOptimizations(): Boolean = runCatching {
        getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
    }.getOrDefault(true)

    /** Android 13+ 未授权时前台服务通知不会展示（实测 importance=NONE），首次进入申请。 */
    /**
     * 通知权限：同一安装期内**只申请一次**。
     * 原来放在 onCreate 里，每次启动 App / 每次 Activity 重建（切外观也会重建）都重新申请，
     * 用户拒绝后会被反复打扰。
     */
    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            android.Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) return
        if (prefs().getBoolean(PREF_NOTIF_ASKED, false)) return
        prefs().edit().putBoolean(PREF_NOTIF_ASKED, true).apply()
        requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
    }

    companion object {
        private const val TAG = "ourplay-main"

        /** 连接卡探测：国内 IP 走规则直连，境外 IP 走代理出口。 */
        private const val DOMESTIC_IP_URL = "https://myip.ipip.net"
        private const val EXIT_IP_URL = "https://api.ipify.org"
        private val IPV4 = Regex("(\\d{1,3}(?:\\.\\d{1,3}){3})")
        /** 站点连通性（FlClash 服务状态卡同款）：204 端点体积极小，只测连通与往返。 */
        private val SITE_PROBES = listOf(
            "Google" to "https://www.google.com/generate_204",
            "GitHub" to "https://github.com",
            "YouTube" to "https://www.youtube.com/generate_204",
            "Cloudflare" to "https://www.cloudflare.com/cdn-cgi/trace",
        )

        /** 刚 ready 后的「首次建链」窗口，期间未探测成功仍按连接中处理，不显示重连中。 */
        private const val CONNECT_SETTLE_MS = 15_000L
        private const val REQ_VPN = 1001
        private const val REQ_NOTIF = 1003
        /** 权限页的行 key。 */
        private const val PERM_NOTIF = "notif"
        private const val PERM_BATTERY = "battery"
        private const val PERM_VPN = "vpn"
        private const val PERM_ALARM = "alarm"
        private const val PERM_POPUP = "popup"
        private const val PERM_INFO = "info"
        /** 地区探测结果缓存（延迟/最优节点/时间戳），Activity 重建后恢复。 */
        private const val PREF_REDUCE_MOTION = "reduce_motion"
        private const val PREF_PROBE_TS = "probe_ts"
        /** 首次安装的免责声明接受标记：写入后不再弹。 */
        private const val PREF_TERMS_ACCEPTED = "terms_accepted"
        private const val PREF_PROBE_LAT = "probe_lat"
        private const val PREF_PROBE_NODE = "probe_node"
        /** 电池白名单 / 通知权限「已问过一次」的标记（避免重复弹系统对话框）。 */
        private const val PREF_BATTERY_ASKED = "battery_asked"
        private const val PREF_NOTIF_ASKED = "notif_asked"
        /** 重建前所在页（onSaveInstanceState 写入，旋转/深色切换后恢复）。 */
        private const val STATE_PAGE = "page"
        /** 全区测速结果的最短复用时间（服务端对高频拉目录有风控）。 */
        private const val PROBE_TTL_MS = 10 * 60 * 1000L
        /** 单次连接最长等待（内核 ready 超时即判失败，避免永远「连接中」）。 */
        private const val CONNECT_TIMEOUT_MS = 60_000L
    }
}