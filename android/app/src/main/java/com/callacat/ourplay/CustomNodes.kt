package com.callacat.ourplay

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 自定义节点（标准 Shadowsocks，无 preamble）。
 *
 * 为什么重要：官方 zs 节点实测不接受 UDP，而自建/第三方 SS 服务端默认支持 UDP。
 * 选了自定义节点后，内核以 `-custom-node host:port:password` 启动，
 * 直连该节点并跳过登录/目录/取票，UDP 中继即可正常工作。
 */
data class CustomNode(
    val name: String,
    val host: String,
    val port: Int,
    val password: String,
    val method: String = "aes-256-gcm",
    /** 收藏的节点排在前面。 */
    val favorite: Boolean = false,
    /** 协议：ss / trojan（vmess 尚未支持）。 */
    val protocol: String = "ss",
    /** trojan 的 SNI（空=用 host）。 */
    val sni: String = "",
    /** trojan 是否跳过证书校验（公共节点常见自签）。 */
    val insecure: Boolean = false,
    /** VLESS / VMess 传输与参数（仅自定义节点）。 */
    val net: String = "tcp",
    val path: String = "",
    val hostHdr: String = "",
    val aid: Int = 0,
    val scy: String = "auto",
    val tls: Boolean = false,
    /** VLESS 传输安全：tls / reality / none（空 = 按 tls 布尔）。 */
    val security: String = "",
    /** 所属订阅 id（空 = 手动添加或旧数据；旧数据靠「订阅名·」前缀兑底识别）。 */
    val subId: String = "",
    /** VLESS flow（如 xtls-rprx-vision）。 */
    val flow: String = "",
    /** gRPC serviceName。 */
    val serviceName: String = "",
    /** uTLS 指纹（chrome / firefox ...）。 */
    val fp: String = "",
    /** REALITY publicKey / shortId。 */
    val pbk: String = "",
    val sid: String = "",
    /**
     * 订阅里这条 proxy 的原始 YAML（含我们没建模的字段：plugin-opts、alpn、obfs…）。
     * 走 mihomo 时原样下发，所以 mihomo 支持的协议都能量；
     * 由 URI 手动添加的节点为 null，按上面的字段生成。
     */
    val raw: String? = null,
) {
    val addr: String get() = "$host:$port"
    /** 显示用协议名。 */
    val protoLabel: String get() = protocol.uppercase()
}

object CustomNodeStore {

    private const val PREF_LIST = "custom_nodes"
    private const val PREF_SELECTED = "custom_selected"
    private const val PREF_AUTO = "custom_auto"

    /**
     * 节点是否属于订阅：subId 优先（导入时写入，重命名订阅后仍准确）；
     * 旧数据没有 subId，回退「订阅名·」前缀兑底。
     */
    fun belongsTo(node: CustomNode, sub: SubscriptionProfile): Boolean =
        if (node.subId.isNotBlank()) node.subId == sub.id
        else sub.name.isNotBlank() && node.name.startsWith("${sub.name}·")

    fun load(ctx: Context): List<CustomNode> {
        val raw = SecurePrefs.get(ctx, PREF_LIST) ?: "[]"
        val arr = runCatching { JSONArray(raw) }.getOrElse { return emptyList() }
        return (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val o = arr.getJSONObject(i)
                CustomNode(
                    name = o.optString("name").ifBlank { o.optString("host") },
                    host = o.optString("host"),
                    port = o.optInt("port"),
                    password = o.optString("password"),
                    method = o.optString("method", "aes-256-gcm"),
                    favorite = o.optBoolean("favorite"),
                    protocol = o.optString("protocol", "ss"),
                    sni = o.optString("sni"),
                    insecure = o.optBoolean("insecure"),
                    net = o.optString("net", "tcp"),
                    path = o.optString("path"),
                    hostHdr = o.optString("hostHdr"),
                    aid = o.optInt("aid"),
                    scy = o.optString("scy", "auto"),
                    tls = o.optBoolean("tls"),
                    security = o.optString("security"),
                    flow = o.optString("flow"),
                    serviceName = o.optString("serviceName"),
                    fp = o.optString("fp"),
                    pbk = o.optString("pbk"),
                    sid = o.optString("sid"),
                    subId = o.optString("subId"),
                    raw = o.optString("raw").ifBlank { null },
                )
                // 有 raw 的节点不要求填 password：协议细节由 mihomo 从 raw 里取
            }.getOrNull()?.takeIf {
                it.host.isNotBlank() && it.port > 0 && (it.password.isNotBlank() || it.raw != null)
            }
        }.sortedByDescending { it.favorite }
    }

    fun save(ctx: Context, list: List<CustomNode>) {
        val arr = JSONArray()
        list.forEach { n ->
            arr.put(
                JSONObject()
                    .put("name", n.name)
                    .put("host", n.host)
                    .put("port", n.port)
                    .put("password", n.password)
                    .put("method", n.method)
                    .put("favorite", n.favorite)
                    .put("protocol", n.protocol)
                    .put("sni", n.sni)
                    .put("insecure", n.insecure)
                    .put("net", n.net)
                    .put("path", n.path)
                    .put("hostHdr", n.hostHdr)
                    .put("aid", n.aid)
                    .put("scy", n.scy)
                    .put("tls", n.tls)
                    .put("security", n.security)
                    .put("flow", n.flow)
                    .put("serviceName", n.serviceName)
                    .put("fp", n.fp)
                    .put("pbk", n.pbk)
                    .put("sid", n.sid)
                    .put("subId", n.subId)
                    .put("raw", n.raw ?: ""),
            )
        }
        SecurePrefs.put(ctx, PREF_LIST, arr.toString())
    }

    fun remove(ctx: Context, node: CustomNode) {
        save(ctx, load(ctx).filterNot { it.host == node.host && it.port == node.port })
        if (selectedAddr(ctx) == node.addr) select(ctx, null)
    }

    /** 当前选中的自定义节点地址（null = 用官方节点）。 */
    fun selectedAddr(ctx: Context): String? =
        SecurePrefs.get(ctx, PREF_SELECTED)?.takeIf { it.isNotBlank() }

    fun selected(ctx: Context): CustomNode? {
        val addr = selectedAddr(ctx) ?: return null
        return load(ctx).firstOrNull { it.addr == addr }
    }

    fun select(ctx: Context, node: CustomNode?) {
        // 手选节点（或切回官方节点）即退出自动选优
        SecurePrefs.remove(ctx, PREF_AUTO)
        val addr = node?.addr
        if (addr.isNullOrBlank()) SecurePrefs.remove(ctx, PREF_SELECTED)
        else SecurePrefs.put(ctx, PREF_SELECTED, addr)
    }

    /** 自动选优：全部自定义节点进 mihomo 的 url-test 组，由内核自己选最快节点。 */
    fun autoEnabled(ctx: Context): Boolean = SecurePrefs.get(ctx, PREF_AUTO) == "1"

    /** 自定义路径是否生效（手选节点或自动选优）。 */
    fun anyActive(ctx: Context): Boolean = selected(ctx) != null || autoEnabled(ctx)

    fun setAutoEnabled(ctx: Context, enabled: Boolean) {
        if (enabled) {
            // 自动与手选互斥
            SecurePrefs.remove(ctx, PREF_SELECTED)
            SecurePrefs.put(ctx, PREF_AUTO, "1")
        } else {
            SecurePrefs.remove(ctx, PREF_AUTO)
        }
    }

    /** 解析 ss:// 链接（实现见 SubscriptionParser，纯 JVM 可单测）。 */
    fun parseSsUri(uri: String): CustomNode? = SubscriptionParser.parseSsUri(uri)
}
