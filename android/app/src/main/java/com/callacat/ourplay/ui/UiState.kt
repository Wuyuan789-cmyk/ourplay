package com.callacat.ourplay.ui

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

import androidx.compose.ui.graphics.Color
import com.callacat.ourplay.OfficialSource
import com.callacat.ourplay.SubscriptionExpiryNotifier

/** 地区宫格的展示数据（延迟文本与颜色已算好，屏幕层不做业务判断）。 */
@Immutable
data class RegionUi(
    val code: String,
    val flag: String,
    val name: String,
    /** 已算好的延迟文本：「42 ms」/「测速中…」/「—」。 */
    val latency: String,
    val latencyColor: Color,
    val selected: Boolean,
    /** 数值延迟（null = 未测出/不可用），用于按延迟排序。 */
    val latencyMs: Long? = null,
    /** 该区正在自动测速（宫格显示测速中）。 */
    val probing: Boolean = false,
)

/** 大圆按钮三态。 */
enum class ButtonMode { Idle, Connecting, Connected }

/** 站点连通性测试的一条（Google / GitHub…）；latencyMs: null=未测, -1=超时。 */
@Immutable
data class ServiceProbeUi(
    val name: String,
    val latencyMs: Int? = null,
)

/** 当前节点所属订阅的用量摘要（连接页「当前节点」卡里的一行）。 */
@Immutable
data class SubscriptionQuotaUi(
    val name: String,
    /** 已用百分比（订阅未返回 total 时为 null = 未知）。 */
    val usedPercent: Int? = null,
    /** 剩余天数（未返回 expire 时为 null）。 */
    val remainingDays: Long? = null,
    val expired: Boolean = false,
    /** 已到期 / 剩余不足 3 天 / 已用 ≥ 80%：标警示色。 */
    val warn: Boolean = false,
) {
    /** 一行摘要「剩 12 天 · 已用 60%」；两边都无数据返回 null（不显示这一行）。 */
    fun summary(): String? {
        val parts = mutableListOf<String>()
        if (expired) parts += "已到期"
        else remainingDays?.let { parts += "剩 $it 天" }
        usedPercent?.let { parts += "已用 $it%" }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    companion object {
        /** 无配额又无到期时间 → null。纯函数，便于单测。 */
        fun from(profile: com.callacat.ourplay.SubscriptionProfile, nowMs: Long): SubscriptionQuotaUi? {
            if (profile.total <= 0L && profile.expireAt <= 0L) return null
            val remaining = SubscriptionExpiryNotifier.remainingDays(profile.expireAt, nowMs)
            val expired = profile.expireAt > 0L && remaining == 0L
            val usedPercent = if (profile.total > 0L) {
                (profile.used * 100L / profile.total).toInt().coerceIn(0, 100)
            } else null
            return SubscriptionQuotaUi(
                name = profile.name,
                usedPercent = usedPercent,
                remainingDays = remaining,
                expired = expired,
                warn = expired ||
                    (remaining != null && remaining <= SubscriptionExpiryNotifier.WARN_DAYS) ||
                    (usedPercent != null && usedPercent >= 80),
            )
        }
    }
}

/** 连接页状态。 */
@Immutable
data class ConnectUiState(
    val statusText: String,
    val statusDotColor: Color,
    val statusTextColor: Color,
    val buttonMode: ButtonMode = ButtonMode.Idle,
    val buttonLabel: String,
    /** true = 仅端口模式已连（显示可连地址与认证账号）。 */
    val portInfo: String? = null,
    /** 端口模式的 SOCKS5 认证口令（默认打码，点「显示」才明文）。 */
    val portAuth: String? = null,
    val regions: ImmutableList<RegionUi> = persistentListOf(),
    /** 当前官方源（地区宫格上方的 OurPlay / CC 切换）。 */
    val source: OfficialSource = OfficialSource.OURPLAY,
    /** 会话行；空闲时为空串（不再显示「选择地区后点击连接」这类冗余提示）。 */
    val sessionText: String,
    /** 主界面节点行：自动测速选出的最优节点 / 用户固定的节点。 */
    val nodeText: String = "",
    /** 用户固定的节点地址（空 = 自动选择），节点卡用它标选中态。 */
    val pinnedNodeAddr: String = "",
    /** true = 当前选中/连接的是自定义节点：无「地区」概念，地区卡换成「当前节点」卡。 */
    val customActive: Boolean = false,
    /** 自定义节点名（当前节点卡主文案）。 */
    val customNodeName: String = "",
    /** 自定义节点协议标签（VLESS / SS / …，当前节点卡徽标与会话行）。 */
    val customNodeProtocol: String = "",
    /** 自定义节点关闭了 TLS 证书校验（allowInsecure）：当前节点卡徽标要显式标出来。 */
    val customNodeInsecure: Boolean = false,
    /** 下拉刷新/自动测速进行中（驱动下拉指示器转圈）。 */
    val refreshing: Boolean = false,
    /** 当前使用节点的最近一次实测延迟（连接后显示在地区旁边）。 */
    val nodeLatency: Long? = null,
    /** 当前使用节点的延迟抖动（标准差 ms）。 */
    val nodeJitter: Long? = null,
    /** 数据面探测结果（true 通 / false 不通 / null 未知）——用于区分「内核 ready」与「真的能上网」。 */
    val dataPlaneOk: Boolean? = null,
    /** 连接页内联节点列表（当前地区的可用节点）。 */
    val inlineNodes: ImmutableList<NodeItemUi> = persistentListOf(),
    /** 该地区是否正在测速（决定内联列表显示「测速中」还是「暂无」）。 */
    val inlineProbing: Boolean = false,
    val duration: String = "00:00:00",
    /** 连接失败/未就绪时的诊断行（内核最后一行日志），正常状态为 null。 */
    val diagnostic: String? = null,
    /** 站内 IP：国内直连出口（规则模式走实际线路，真实地区可见）。 */
    val localIp: String = "",
    /** 站外 IP：经代理的出口（节点所在地）。 */
    val exitIp: String = "",
    /** 站点连通性测试（Google / GitHub / YouTube / Cloudflare）。 */
    val serviceProbes: ImmutableList<ServiceProbeUi> = persistentListOf(),
    /** 连通性测试进行中。 */
    val siteProbing: Boolean = false,
    /** 当前节点所属订阅的用量摘要（官方节点无订阅 = null）。 */
    val quota: SubscriptionQuotaUi? = null,
)

/** 设置页「权限」分组的一条：名称 / 用途 / 当前是否已授权。 */
@Immutable
data class PermissionUi(
    val key: String,
    val title: String,
    /** 用途说明（很短，跟在状态后面一行显示）。 */
    val detail: String,
    val granted: Boolean,
    /** 仅特定模式需要（如精确闹钟只在端口模式用）：未开启不计入「N 项未开启」、不用警示色。 */
    val optional: Boolean = false,
)

/** 设置页状态。 */
@Immutable
data class SettingsUiState(
    val perAppText: String,
    val appearanceText: String,
    val modeText: String,
    /** 是否仅端口模式：分流规则只对 VPN 模式生效，端口模式不套用。 */
    val portMode: Boolean = false,
    /** 当前节点：自动选择 / 用户固定的 ip:port。 */
    val nodeText: String = "自动选择",
    /** 减少动效（无障碍/省电）：关闭呼吸、旋转等持续动画。 */
    val reduceMotion: Boolean = false,
    /** 切页动画文案（滑动 / 淡入淡出）。 */
    val tabAnimText: String = "淡入淡出",
    /** 节日主题开关：元旦/春节期间自动启用新年配色。 */
    val seasonalTheme: Boolean = true,
    /** 深色是否用 AMOLED 纯黑底（默认关：新年深色是暖黑）。 */
    val pureBlackNight: Boolean = false,
    /** UDP 自检结果文案（空 = 还没测过）。 */
    val udpTestText: String = "未测试",
    /** DNS 泄漏自查结果文案。 */
    val dnsTestText: String = "未检测",
    /** 当前分流模式名（全局代理 / 规则分流 / 全部直连）。 */
    val routeText: String = "全局代理",
    /** 权限检测：每项带上当前授权状态，进入设置页/回前台时刷新。 */
    val permissions: ImmutableList<PermissionUi> = persistentListOf(),
)

/** 节点列表的一行（自动项 / 具体节点）。 */
@Immutable
data class NodeItemUi(
    val isp: String,
    val addr: String,
    /** null = 自动行或没有延迟数据。 */
    val latency: Long?,
    val selected: Boolean,
)

/** 分应用代理页的一条应用（图标在后台解码好再传进来）。 */
@Immutable
data class AppItemUi(
    val pkg: String,
    val label: String,
    val selected: Boolean,
    val icon: androidx.compose.ui.graphics.ImageBitmap?,
    /** 系统应用（用于分组）。 */
    val system: Boolean = false,
)

/** 主界面动作集合：Compose 只负责喊，逻辑仍在 MainActivity。 */
class AppActions(
    val onConnectClick: () -> Unit,
    val onRegionSelect: (String) -> Unit,
    /** 切换官方源（OurPlay / CC）；换源会重置地区与探测缓存。 */
    val onSourceSelect: (OfficialSource) -> Unit,
    val onPerAppClick: () -> Unit,
    val onAppearanceClick: () -> Unit,
    val onModeClick: () -> Unit,
    /** 切换「减少动效」。 */
    val onReduceMotionToggle: () -> Unit,
    /** 切换底栏切页动画（滑动 ↔ 淡入淡出）。 */
    val onTabAnimToggle: () -> Unit,
    /** 切换「节日主题」：元旦/春节期间自动启用新年配色。 */
    val onSeasonalThemeToggle: () -> Unit,
    /** 切换深色纯黑底（AMOLED 省电）。 */
    val onPureBlackNightToggle: () -> Unit,
    /** 运行 UDP 端到端自检。 */
    val onUdpTest: () -> Unit,
    /** 运行 DNS 泄漏自查。 */
    val onDnsTest: () -> Unit,
    /** 打开分流模式选择弹窗。 */
    val onRouteClick: () -> Unit,
    /** 节点页动作：选中 / 删除 / 全部测速。 */
    val onCustomSelect: (com.callacat.ourplay.CustomNode?) -> Unit,
    /** 节点页：开启「自动选优」（url-test 组，内核选最快节点）。 */
    val onAutoSelect: () -> Unit,
    val onCustomDelete: (com.callacat.ourplay.CustomNode) -> Unit,
    val onCustomTestAll: () -> Unit,
    /** 订阅（配置档）：新增 / 更新 / 全部更新 / 删除 / 开关自动更新。 */
    val onSubscriptionAdd: (name: String, url: String, intervalHours: Int) -> Unit,
    val onSubscriptionUpdate: (id: String) -> Unit,
    val onSubscriptionUpdateAll: () -> Unit,
    val onSubscriptionDelete: (id: String) -> Unit,
    val onSubscriptionToggleAuto: (id: String, enabled: Boolean) -> Unit,
    /** 主界面：重新测速并自动选最优节点。 */
    val onNodeRescan: () -> Unit,
    /** 主界面：内联选择节点（空串=自动）。 */
    val onInlineNodePick: (String) -> Unit,
    /** 点权限行：按 key 去申请/跳系统设置。 */
    val onPermissionClick: (String) -> Unit,
    /** 连接卡：重新测站内/站外 IP 与站点延迟。 */
    val onSiteProbe: () -> Unit,
)
