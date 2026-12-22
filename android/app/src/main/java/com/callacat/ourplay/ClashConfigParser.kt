package com.callacat.ourplay

import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor

/**
 * Clash / Mihomo 订阅 YAML 解析。
 *
 * 为什么单独写：机场订阅大多是 Clash 格式的 YAML（`proxies:` 一段），
 * 老的 [SubscriptionParser] 只会从 YAML 里挖 Shadowsocks，vless/vmess/trojan 全被丢掉，
 * 微型 FlClash 客户端需要把整份订阅的节点都认出来。
 *
 * 解析用 SnakeYAML 的 SafeConstructor：只认标量/列表/映射，不反序列化任意类，
 * 避免被投毒的订阅塞进任意对象。
 */
object ClashConfigParser {

    /** proxy-providers 段里的一条远程节点组。 */
    data class Provider(val name: String, val url: String, val intervalHours: Int)

    data class Result(
        val nodes: List<CustomNode>,
        val skipped: Int,
        /** 跳过节点按协议分组统计（如 hysteria2=3），用于给出准确提示。 */
        val skippedProtocols: Map<String, Int> = emptyMap(),
        val providers: List<Provider> = emptyList(),
    )

    /**
     * 我们建模过字段的协议。
     *
     * 其余协议（hysteria2/tuic/ssr/wireguard/anytls/socks/http…）不再丢弃：
     * 走 mihomo 时按原始 YAML 原样下发，mihomo 支持什么就能用什么。
     */
    private val MODELED = setOf("ss", "shadowsocks", "vmess", "vless", "trojan")

    /** 解析正文；不是 YAML 或没有 proxies 段时返回空结果（不抛异常）。 */
    fun parse(text: String, tag: String): Result {
        val root = runCatching { loadYaml(text) }.getOrNull()
            ?: return Result(emptyList(), 0)
        val map = root as? Map<*, *> ?: return Result(emptyList(), 0)

        val nodes = mutableListOf<CustomNode>()
        val skippedByProto = mutableMapOf<String, Int>()
        var skipped = 0

        val proxies = map["proxies"]
        if (proxies is List<*>) {
            proxies.forEach { entry ->
                val m = entry as? Map<*, *> ?: return@forEach
                val type = str(m, "type")?.lowercase().orEmpty()
                val name = cleanName(str(m, "name") ?: str(m, "server").orEmpty())
                val rawYaml = runCatching { Yaml().dump(m) }.getOrNull()
                val built = if (type in MODELED) buildNode(type, m, name) else genericNode(type, m, name)
                if (built == null) {
                    skipped++
                    skippedByProto[type.ifBlank { "unknown" }] =
                        (skippedByProto[type.ifBlank { "unknown" }] ?: 0) + 1
                } else {
                    // raw 交给 mihomo 原样使用：协议细节（plugin-opts/alpn/obfs/reality…）不丢
                    nodes += built.copy(name = qualify(tag, built.name), raw = rawYaml)
                }
            }
        }

        val providers = parseProviders(map["proxy-providers"])
        return Result(dedupe(nodes), skipped, skippedByProto, providers)
    }

    /** proxy-providers: {name: {type: http, url: ..., interval: 3600}} */
    private fun parseProviders(raw: Any?): List<Provider> {
        val m = raw as? Map<*, *> ?: return emptyList()
        val out = mutableListOf<Provider>()
        m.forEach { (key, value) ->
            val pm = value as? Map<*, *> ?: return@forEach
            val url = str(pm, "url") ?: return@forEach
            val intervalHours = (num(pm, "interval") ?: 3600L) / 3600L
            out += Provider(key?.toString().orEmpty(), url, intervalHours.toInt().coerceAtLeast(1))
        }
        return out
    }

    /** 不建模协议的兜底构造：只保证 UI 能展示，协议细节全在 raw 里。 */
    private fun genericNode(type: String, m: Map<*, *>, name: String): CustomNode? {
        val host = str(m, "server")?.takeIf { it.isNotBlank() } ?: return null
        val port = num(m, "port")?.toInt() ?: return null
        if (port <= 0 || port > 65535) return null
        return CustomNode(
            name = name,
            host = host,
            port = port,
            password = str(m, "password") ?: str(m, "uuid") ?: str(m, "auth-str") ?: "",
            method = str(m, "cipher") ?: str(m, "method") ?: "",
            protocol = type.ifBlank { "unknown" },
        )
    }

    private fun buildNode(type: String, m: Map<*, *>, name: String): CustomNode? {
        val host = str(m, "server")?.takeIf { it.isNotBlank() } ?: return null
        val port = num(m, "port")?.toInt() ?: return null
        if (port <= 0 || port > 65535) return null

        // 传输层：网络类型 + ws/grpc 参数 + TLS/REALITY
        val net = str(m, "network")?.lowercase()?.takeIf { it.isNotBlank() } ?: "tcp"
        val ws = m["ws-opts"] as? Map<*, *>
        val path = str(ws, "path").orEmpty()
        val hostHdr = str(ws?.get("headers") as? Map<*, *>, "Host").orEmpty()
        val grpc = m["grpc-opts"] as? Map<*, *>
        val serviceName = str(grpc, "grpc-service-name").orEmpty()

        val sni = str(m, "servername") ?: str(m, "sni") ?: ""
        val skipCert = bool(m, "skip-cert-verify") || bool(m, "allowInsecure")
        // TLS 一律以配置里的 tls 字段为准，不按协议强制；vless 的 reality 由 security 单独表达
        val tlsOn = bool(m, "tls")
        val reality = m["reality-opts"] as? Map<*, *>

        return when (type) {
            "ss", "shadowsocks" -> CustomNode(
                name = name,
                host = host,
                port = port,
                password = str(m, "password").orEmpty(),
                method = str(m, "cipher")?.takeIf { it.isNotBlank() } ?: "aes-256-gcm",
                protocol = "ss",
            ).takeIf { it.password.isNotBlank() }

            "vmess" -> CustomNode(
                name = name,
                host = host,
                port = port,
                password = str(m, "uuid").orEmpty(),
                protocol = "vmess",
                sni = sni,
                insecure = skipCert,
                net = net,
                path = path,
                hostHdr = hostHdr,
                aid = num(m, "alterId")?.toInt() ?: num(m, "alterid")?.toInt() ?: 0,
                scy = str(m, "cipher")?.takeIf { it.isNotBlank() } ?: "auto",
                tls = tlsOn,
                security = if (tlsOn) "tls" else "",
                serviceName = serviceName,
            ).takeIf { it.password.isNotBlank() }

            "vless" -> CustomNode(
                name = name,
                host = host,
                port = port,
                password = str(m, "uuid").orEmpty(),
                protocol = "vless",
                sni = sni,
                insecure = skipCert,
                net = net,
                path = path,
                hostHdr = hostHdr,
                aid = num(m, "alterId")?.toInt() ?: 0,
                scy = "auto",
                tls = tlsOn,
                security = if (reality != null) "reality" else if (tlsOn) "tls" else "none",
                flow = str(m, "flow").orEmpty(),
                serviceName = serviceName,
                fp = str(m, "client-fingerprint").orEmpty(),
                pbk = str(reality, "public-key").orEmpty(),
                sid = str(reality, "short-id").orEmpty(),
            ).takeIf { it.password.isNotBlank() }

            "trojan" -> CustomNode(
                name = name,
                host = host,
                port = port,
                password = str(m, "password").orEmpty(),
                protocol = "trojan",
                sni = sni.ifBlank { host },
                insecure = skipCert,
                net = net,
                path = path,
                hostHdr = hostHdr,
                tls = tlsOn,
                security = "tls",
                serviceName = serviceName,
            ).takeIf { it.password.isNotBlank() }

            else -> null
        }
    }

    private fun loadYaml(text: String): Any? {
        val options = LoaderOptions().apply {
            isAllowDuplicateKeys = false
            codePointLimit = 4 * 1024 * 1024
        }
        val yaml = Yaml(SafeConstructor(options))
        return yaml.load<Any?>(text)
    }

    private fun str(m: Map<*, *>?, key: String): String? {
        val v = m?.get(key) ?: return null
        // 只 trim 空白：SnakeYAML 已剥掉 YAML 引号，再剥会破坏本身含引号的密码
        return v.toString().trim().takeIf { it.isNotEmpty() }
    }

    private fun num(m: Map<*, *>?, key: String): Long? = when (val v = m?.get(key)) {
        is Number -> v.toLong()
        is String -> v.trim().toLongOrNull()
        else -> null
    }

    private fun bool(m: Map<*, *>?, key: String): Boolean = when (val v = m?.get(key)) {
        is Boolean -> v
        is String -> v.equals("true", true) || v == "1"
        is Number -> v.toInt() != 0
        else -> false
    }

    /** 清洗节点名：与链接解析保持同一套规则（去推广前缀、压空白、截断）。 */
    private fun cleanName(raw: String): String {
        var n = raw.trim()
        if (n.contains('|')) n = n.substringAfterLast('|').trim()
        n = n.substringAfterLast('@').takeIf { raw.startsWith("@") && it.isNotBlank() } ?: n
        n = n.replace(Regex("""\s+"""), " ").trim()
        if (n.isBlank()) n = "节点"
        return if (n.length > 18) n.substring(0, 18) + "…" else n
    }

    private fun qualify(tag: String, name: String): String =
        if (tag.isBlank()) name else "$tag·$name"

    private fun dedupe(list: List<CustomNode>): List<CustomNode> {
        val seen = HashSet<String>()
        return list.filter { seen.add(it.addr) }
    }
}
