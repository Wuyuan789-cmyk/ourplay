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

    /** 传给内核 -custom-node 的值：统一用 URI，内核按协议分派。 */
    val coreArg: String
        get() = when (protocol) {
            "trojan" -> buildString {
                append("trojan://")
                append(java.net.URLEncoder.encode(password, "UTF-8"))
                append("@")
                append(host)
                append(":")
                append(port)
                val q = mutableListOf<String>()
                if (sni.isNotBlank()) q += "sni=${java.net.URLEncoder.encode(sni, "UTF-8")}"
                if (insecure) q += "allowInsecure=1"
                if (q.isNotEmpty()) append("?" + q.joinToString("&"))
            }
            "vless" -> buildString {
                append("vless://")
                append(java.net.URLEncoder.encode(password, "UTF-8"))
                append("@")
                append(host)
                append(":")
                append(port)
                val q = mutableListOf("encryption=none", "security=${security.ifBlank { "tls" }}")
                if (sni.isNotBlank()) q += "sni=${java.net.URLEncoder.encode(sni, "UTF-8")}"
                if (insecure) q += "allowInsecure=1"
                if (net.isNotBlank() && net != "tcp") q += "type=$net"
                if (hostHdr.isNotBlank()) q += "host=${java.net.URLEncoder.encode(hostHdr, "UTF-8")}"
                if (path.isNotBlank()) q += "path=${java.net.URLEncoder.encode(path, "UTF-8")}"
                if (flow.isNotBlank()) q += "flow=${java.net.URLEncoder.encode(flow, "UTF-8")}"
                if (serviceName.isNotBlank()) q += "serviceName=${java.net.URLEncoder.encode(serviceName, "UTF-8")}"
                if (fp.isNotBlank()) q += "fp=${java.net.URLEncoder.encode(fp, "UTF-8")}"
                if (pbk.isNotBlank()) q += "pbk=${java.net.URLEncoder.encode(pbk, "UTF-8")}"
                if (sid.isNotBlank()) q += "sid=${java.net.URLEncoder.encode(sid, "UTF-8")}"
                append("?" + q.joinToString("&"))
                if (name.isNotBlank()) append("#" + java.net.URLEncoder.encode(name, "UTF-8"))
            }
            "vmess" -> {
                val json = org.json.JSONObject()
                    .put("v", "2")
                    .put("ps", name)
                    .put("add", host)
                    .put("port", port)
                    .put("id", password)
                    .put("aid", aid)
                    .put("scy", scy.ifBlank { "auto" })
                    .put("net", net.ifBlank { "tcp" })
                    .put("type", "none")
                    .put("host", hostHdr)
                    .put("path", path)
                    .put("tls", if (tls) "tls" else "")
                    .put("sni", sni)
                    .put("fp", fp)
                val b64 = android.util.Base64.encodeToString(
                    json.toString().toByteArray(),
                    android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING,
                )
                "vmess://$b64"
            }
            else -> {
                val userInfo = android.util.Base64.encodeToString(
                    "$method:$password".toByteArray(),
                    android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
                        or android.util.Base64.URL_SAFE,
                )
                "ss://$userInfo@$host:$port"
            }
        }
}

object CustomNodeStore {

    private const val PREF_LIST = "custom_nodes"
    private const val PREF_SELECTED = "custom_selected"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("ourplay", Context.MODE_PRIVATE)

    fun load(ctx: Context): List<CustomNode> {
        val raw = prefs(ctx).getString(PREF_LIST, "[]") ?: "[]"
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
                    .put("raw", n.raw ?: ""),
            )
        }
        prefs(ctx).edit().putString(PREF_LIST, arr.toString()).apply()
    }

    fun add(ctx: Context, node: CustomNode) = save(ctx, load(ctx) + node)

    fun remove(ctx: Context, node: CustomNode) {
        save(ctx, load(ctx).filterNot { it.host == node.host && it.port == node.port })
        if (selectedAddr(ctx) == node.addr) select(ctx, null)
    }

    fun toggleFavorite(ctx: Context, node: CustomNode) {
        save(
            ctx,
            load(ctx).map {
                if (it.host == node.host && it.port == node.port) it.copy(favorite = !it.favorite) else it
            },
        )
    }

    /** 当前选中的自定义节点地址（null = 用官方节点）。 */
    fun selectedAddr(ctx: Context): String? =
        prefs(ctx).getString(PREF_SELECTED, null)?.takeIf { it.isNotBlank() }

    fun selected(ctx: Context): CustomNode? {
        val addr = selectedAddr(ctx) ?: return null
        return load(ctx).firstOrNull { it.addr == addr }
    }

    fun select(ctx: Context, node: CustomNode?) {
        prefs(ctx).edit().putString(PREF_SELECTED, node?.addr ?: "").apply()
    }

    /** 解析 ss:// 链接（实现见 SubscriptionParser，纯 JVM 可单测）。 */
    fun parseSsUri(uri: String): CustomNode? = SubscriptionParser.parseSsUri(uri)
}
