package com.callacat.ourplay

import org.yaml.snakeyaml.Yaml

import java.util.Base64

/**
 * 订阅内容解析（纯 JVM，无 Android 依赖 → 可被单元测试覆盖）。
 *
 * 支持三种常见形态：
 * 1) base64 编码的链接列表（一元机场最常见）
 * 2) 明文链接列表（每行 ss://…）
 * 3) Clash YAML 的 proxies 段（块式 或 行内 {…}）
 *
 * 只产出 Shadowsocks 节点（本内核只实现 SS），其它协议计入 skipped。
 */
object SubscriptionParser {

    data class Parsed(
        val nodes: List<CustomNode>,
        val skipped: Int,
        /** 跳过节点按协议分组统计（如 vmess=3, trojan=1），用于生成准确提示。 */
        val skippedProtocols: Map<String, Int> = emptyMap(),
    )

    /** 解析订阅正文；返回 null 表示无法识别格式。 */
    fun parse(body: String, tag: String): Parsed? {
        val text = body.trim()
        if (text.isEmpty()) return null
        return when {
            // YAML 统一交给 ClashConfigParser：它保留每种协议的原始配置，
            // 不像下面的逐行解析只认 ss
            Regex("""(?m)^\s*(proxies|proxy-providers)\s*:""").containsMatchIn(text) -> {
                val r = ClashConfigParser.parse(text, tag)
                Parsed(r.nodes, r.skipped, r.skippedProtocols)
            }
            text.contains("://") -> parseUriList(text, tag)
            else -> decodeBase64(text)
                ?.takeIf { it.contains("://") }
                ?.let { parseUriList(it, tag) }
        }
    }

    /**
     * 推荐源用的宽松解析：任何格式都尽量挖出 ss/trojan/vless/vmess 节点（这些源常混着各种协议）。
     */
    fun parseLenient(body: String): List<CustomNode> {
        val text = body.trim()
        if (text.isEmpty()) return emptyList()
        val candidates = mutableListOf<String>()
        candidates += text
        decodeBase64(text)?.let { candidates += it }
        val out = mutableListOf<CustomNode>()
        candidates.forEach { c ->
            // 明文列表
            c.lineSequence().map { it.trim() }.filter {
                it.startsWith("ss://") || it.startsWith("trojan://") ||
                    it.startsWith("vless://") || it.startsWith("vmess://")
            }.forEach { line ->
                val n = when {
                    line.startsWith("trojan://") -> parseTrojanUri(line)
                    line.startsWith("vless://") -> parseVlessUri(line)
                    line.startsWith("vmess://") -> parseVmessUri(line)
                    else -> parseSsUri(line)
                }
                n?.let { out += it }
            }
            // Clash YAML
            if (Regex("""(?m)^\s*proxies\s*:""").containsMatchIn(c)) {
                parseClash(c, "").nodes.let { out += it }
            }
        }
        return out
    }

    /** trojan://password@host:port?sni=…&allowInsecure=1#name */
    fun parseTrojanUri(uri: String): CustomNode? = runCatching {
        var body = uri.removePrefix("trojan://").trim()
        val name = body.substringAfter('#', "").let { decodePercent(it).ifBlank { "trojan 节点" } }
        body = body.substringBefore('#')
        val query = body.substringAfter('?', "")
        body = body.substringBefore('?')
        val at = body.lastIndexOf('@')
        if (at <= 0) return null
        val pass = java.net.URLDecoder.decode(body.substring(0, at), "UTF-8")
        val hostPort = body.substring(at + 1)
        val host = hostPort.substringBeforeLast(':')
        val port = hostPort.substringAfterLast(':').toIntOrNull() ?: return null
        if (host.isBlank() || port <= 0 || pass.isBlank()) return null
        var sni = ""
        var insecure = false
        query.split('&').forEach { kv ->
            val k = kv.substringBefore('=').lowercase()
            val v = kv.substringAfter('=', "")
            when (k) {
                "sni", "peer", "host" -> if (v.isNotBlank()) sni = java.net.URLDecoder.decode(v, "UTF-8")
                "allowinsecure", "insecure", "skip-cert-verify" ->
                    insecure = v == "1" || v.equals("true", true)
            }
        }
        val map = LinkedHashMap<String, Any?>()
        map["type"] = "trojan"
        map["server"] = host
        map["port"] = port
        map["password"] = pass
        if (sni.isNotBlank()) map["sni"] = sni
        if (insecure) map["skip-cert-verify"] = true
        val raw = runCatching { Yaml().dump(map) }.getOrDefault("")
        CustomNode(
            name = cleanName(name), host = host, port = port, password = pass,
            protocol = "trojan", sni = sni, insecure = insecure, raw = raw,
        )
    }.getOrNull()

    /** vless://uuid@host:port?encryption=none&security=tls&sni=…&type=tcp&allowInsecure=1#name */
    fun parseVlessUri(uri: String): CustomNode? = runCatching {
        var body = uri.removePrefix("vless://").trim()
        val name = body.substringAfter('#', "").let { decodePercent(it).ifBlank { "vless 节点" } }
        body = body.substringBefore('#')
        val query = body.substringAfter('?', "")
        body = body.substringBefore('?')
        val at = body.lastIndexOf('@')
        if (at <= 0) return null
        val uuid = decodePercent(body.substring(0, at))
        val hostPort = body.substring(at + 1)
        val host = if (hostPort.startsWith("[")) {
            hostPort.substringAfter('[').substringBefore(']')
        } else {
            hostPort.substringBeforeLast(':')
        }
        val port = hostPort.substringAfterLast(':').toIntOrNull() ?: return null
        if (host.isBlank() || port <= 0 || uuid.isBlank()) return null
        var sni = ""
        var insecure = false
        var net = "tcp"
        var path = ""
        var hostHdr = ""
        var security = "tls"
        var flow = ""
        var serviceName = ""
        var fp = ""
        var pbk = ""
        var sid = ""
        var alpn = ""
        query.split('&').forEach { kv ->
            val k = kv.substringBefore('=').lowercase()
            val v = decodePercent(kv.substringAfter('=', ""))
            when (k) {
                "sni", "peer" -> if (v.isNotBlank()) sni = v
                "allowinsecure", "insecure" -> insecure = v == "1" || v.equals("true", true)
                "type", "net" -> if (v.isNotBlank()) net = v.lowercase()
                "host" -> hostHdr = v
                "path" -> path = v
                "security" -> if (v.isNotBlank()) security = v.lowercase()
                "flow" -> flow = v.lowercase()
                "servicename" -> serviceName = v
                "fp" -> fp = v.lowercase()
                "pbk" -> pbk = v
                "sid" -> sid = v
                "alpn" -> alpn = v
            }
        }
        // 传输安全字段（tls / reality / none）原样写进节点 YAML，由 mihomo 处理
        if (security != "tls" && security != "reality" && security != "none") return null
        if (sni.isBlank() && hostHdr.isNotBlank()) sni = hostHdr
        val raw = buildVlessYaml(host, port, uuid, flow, security, sni, insecure, fp, pbk, sid, alpn, net, path, hostHdr, serviceName)
        CustomNode(
            name = cleanName(name), host = host, port = port, password = uuid,
            protocol = "vless", sni = sni, insecure = insecure,
            net = net, path = path, hostHdr = hostHdr, tls = security != "none",
            security = security, flow = flow, serviceName = serviceName, fp = fp, pbk = pbk, sid = sid,
            raw = raw,
        )
    }.getOrNull()

    /** 由 vless 字段生成完整的 Clash YAML（含 reality-opts 嵌套），存进 raw 原样下发。 */
    private fun buildVlessYaml(
        host: String, port: Int, uuid: String, flow: String, security: String,
        sni: String, insecure: Boolean, fp: String, pbk: String, sid: String, alpn: String,
        net: String, path: String, hostHdr: String, serviceName: String,
    ): String {
        val map = LinkedHashMap<String, Any?>()
        map["type"] = "vless"
        map["server"] = host
        map["port"] = port
        map["uuid"] = uuid
        if (flow.isNotBlank()) map["flow"] = flow
        if (security == "tls" || security == "reality") {
            map["tls"] = true
            if (sni.isNotBlank()) map["servername"] = sni
            if (insecure) map["skip-cert-verify"] = true
            if (fp.isNotBlank()) map["client-fingerprint"] = fp
            if (security == "reality") {
                val realityOpts = LinkedHashMap<String, Any?>()
                realityOpts["public-key"] = pbk
                if (sid.isNotBlank()) realityOpts["short-id"] = sid
                map["reality-opts"] = realityOpts
            }
            if (alpn.isNotBlank()) map["alpn"] = alpn
        }
        if (net.isNotBlank() && net != "tcp") {
            map["network"] = net
            if (net == "ws") {
                val wsOpts = LinkedHashMap<String, Any?>()
                wsOpts["path"] = path.ifBlank { "/" }
                if (hostHdr.isNotBlank()) wsOpts["headers"] = mapOf("Host" to hostHdr)
                map["ws-opts"] = wsOpts
            } else if (net == "grpc") {
                if (serviceName.isNotBlank()) map["grpc-opts"] = mapOf("grpc-service-name" to serviceName)
            }
        }
        return runCatching { Yaml().dump(map) }.getOrDefault("")
    }

    /** vmess://base64(JSON) → 节点。JSON 是扁平结构，用轻量字段提取（不依赖 org.json，便于 JVM 单测）。 */
    fun parseVmessUri(uri: String): CustomNode? = runCatching {
        val body = uri.removePrefix("vmess://").trim().substringBefore('#')
        if (body.isBlank()) return null
        val json = decodeBase64(body)?.takeIf { it.trimStart().startsWith("{") } ?: return null
        val host = jsonField(json, "add").trim()
        val port = jsonField(json, "port").trim().toIntOrNull() ?: return null
        val id = jsonField(json, "id").trim()
        if (host.isBlank() || port <= 0 || id.isBlank()) return null
        val tls = jsonField(json, "tls").equals("tls", true)
        val insecure = jsonField(json, "allowInsecure").let { it == "1" || it.equals("true", true) } ||
            jsonField(json, "insecure").let { it == "1" || it.equals("true", true) }
        val net = jsonField(json, "net").ifBlank { "tcp" }.lowercase()
        val scy = jsonField(json, "scy").ifBlank { "auto" }.lowercase()
        val aid = jsonField(json, "aid").trim().toIntOrNull() ?: 0
        val hostHdr = jsonField(json, "host")
        val fp = jsonField(json, "fp").lowercase()
        val vmPath = jsonField(json, "path")
        val serviceName = if (net == "grpc") vmPath else ""
        // SNI 缺失时优先用 ws 的 Host 头（CDN 节点靠它路由），没有再退到 add
        val sni = jsonField(json, "sni").ifBlank { if (tls) hostHdr.ifBlank { host } else "" }
        val map = LinkedHashMap<String, Any?>()
        map["type"] = "vmess"
        map["server"] = host
        map["port"] = port
        map["uuid"] = id
        map["alterId"] = aid
        map["cipher"] = scy
        if (tls) {
            map["tls"] = true
            if (sni.isNotBlank()) map["servername"] = sni
            if (insecure) map["skip-cert-verify"] = true
            if (fp.isNotBlank()) map["client-fingerprint"] = fp
        }
        if (net.isNotBlank() && net != "tcp") {
            map["network"] = net
            if (net == "ws") {
                val wsOpts = LinkedHashMap<String, Any?>()
                wsOpts["path"] = vmPath.ifBlank { "/" }
                if (hostHdr.isNotBlank()) wsOpts["headers"] = mapOf("Host" to hostHdr)
                map["ws-opts"] = wsOpts
            } else if (net == "grpc") {
                if (serviceName.isNotBlank()) map["grpc-opts"] = mapOf("grpc-service-name" to serviceName)
            }
        }
        val raw = runCatching { Yaml().dump(map) }.getOrDefault("")
        CustomNode(
            name = cleanName(jsonField(json, "ps").ifBlank { host }),
            host = host, port = port, password = id, protocol = "vmess",
            sni = sni, insecure = insecure,
            net = net, path = vmPath, hostHdr = hostHdr,
            aid = aid, scy = scy, tls = tls, serviceName = serviceName, fp = fp,
            raw = raw,
        )
    }.getOrNull()

    /** 从扁平 JSON 里取字段：值可以是字符串或数字/布尔；不存在返回空串。 */
    private fun jsonField(json: String, key: String): String {
        val m = Regex("\\\"" + Regex.escape(key) + "\\\"\\s*:\\s*(?:\\\"((?:[^\\\"\\\\]|\\\\.)*)\\\"|([^,}\\s]+))")
            .find(json) ?: return ""
        val str = m.groupValues[1]
        return if (str.isNotEmpty()) str.replace("\\\"", "\"") else m.groupValues[2].trim()
    }

    /** ss:// 链接 → 节点。支持 SIP002（userinfo@host:port）与旧的 base64(method:pass@host:port)。 */
    fun parseSsUri(uri: String): CustomNode? {
        val body = uri.removePrefix("ss://").trim()
        if (body.isEmpty()) return null
        val name = body.substringAfter('#', "").let { decodePercent(it).ifBlank { "自定义节点" } }
            .let { cleanName(it) }
        val main = body.substringBefore('#')
        return runCatching {
            val decoded = if (main.contains('@')) {
                val (userInfo, hostPort) = main.split('@', limit = 2)
                val ui = decodeBase64(userInfo.trim().removeSuffix("/"))?.trim() ?: return null
                "$ui@$hostPort"
            } else {
                decodeBase64(main)?.trim() ?: return null
            }
            val (cred, hostPort) = decoded.split('@', limit = 2)
            val method = cred.substringBefore(':')
            val pass = cred.substringAfter(':', "")
            val host = hostPort.substringBeforeLast(':')
            val port = hostPort.substringAfterLast(':').toIntOrNull() ?: return null
            if (host.isBlank() || port <= 0 || pass.isBlank()) return null
            val map = LinkedHashMap<String, Any?>()
            map["type"] = "ss"
            map["server"] = host
            map["port"] = port
            map["cipher"] = method.ifBlank { "aes-256-gcm" }
            map["password"] = pass
            val raw = runCatching { Yaml().dump(map) }.getOrDefault("")
            CustomNode(name = name, host = host, port = port, password = pass, method = method.ifBlank { "aes-256-gcm" }, raw = raw)
        }.getOrNull()
    }

    private fun parseUriList(text: String, tag: String): Parsed {
        var skipped = 0
        val skippedProtocols = mutableMapOf<String, Int>()
        val out = mutableListOf<CustomNode>()
        text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.forEach { line ->
            when {
                line.startsWith("ss://") -> {
                    val n = parseSsUri(line)
                    if (n == null) {
                        skipped++
                        skippedProtocols["ss"] = (skippedProtocols["ss"] ?: 0) + 1
                    } else out += n.copy(name = qualify(tag, n.name))
                }
                line.startsWith("trojan://") -> {
                    val n = parseTrojanUri(line)
                    if (n == null) {
                        skipped++
                        skippedProtocols["trojan"] = (skippedProtocols["trojan"] ?: 0) + 1
                    } else out += n.copy(name = qualify(tag, n.name))
                }
                line.startsWith("vless://") -> {
                    val n = parseVlessUri(line)
                    if (n == null) {
                        skipped++
                        skippedProtocols["vless"] = (skippedProtocols["vless"] ?: 0) + 1
                    } else out += n.copy(name = qualify(tag, n.name))
                }
                line.startsWith("vmess://") -> {
                    val n = parseVmessUri(line)
                    if (n == null) {
                        skipped++
                        skippedProtocols["vmess"] = (skippedProtocols["vmess"] ?: 0) + 1
                    } else out += n.copy(name = qualify(tag, n.name))
                }
                line.startsWith("hysteria2://") || line.startsWith("hy2://") -> {
                    val n = parseHysteria2Uri(line)
                    if (n == null) {
                        skipped++
                        skippedProtocols["hysteria2"] = (skippedProtocols["hysteria2"] ?: 0) + 1
                    } else out += n.copy(name = qualify(tag, n.name))
                }
                line.startsWith("tuic://") -> {
                    val n = parseTuicUri(line)
                    if (n == null) {
                        skipped++
                        skippedProtocols["tuic"] = (skippedProtocols["tuic"] ?: 0) + 1
                    } else out += n.copy(name = qualify(tag, n.name))
                }
                line.startsWith("hysteria://") -> {
                    val n = parseHysteriaUri(line)
                    if (n == null) {
                        skipped++
                        skippedProtocols["hysteria"] = (skippedProtocols["hysteria"] ?: 0) + 1
                    } else out += n.copy(name = qualify(tag, n.name))
                }
                line.startsWith("anytls://") -> {
                    val n = parseAnytlsUri(line)
                    if (n == null) {
                        skipped++
                        skippedProtocols["anytls"] = (skippedProtocols["anytls"] ?: 0) + 1
                    } else out += n.copy(name = qualify(tag, n.name))
                }
                line.startsWith("ssr://") -> {
                    val n = parseSsrUri(line)
                    if (n == null) {
                        skipped++
                        skippedProtocols["ssr"] = (skippedProtocols["ssr"] ?: 0) + 1
                    } else out += n.copy(name = qualify(tag, n.name))
                }
                line.contains("://") -> {
                    skipped++
                    val proto = line.substringBefore("://").lowercase()
                    skippedProtocols[proto] = (skippedProtocols[proto] ?: 0) + 1
                }
            }
        }
        return Parsed(dedupe(out), skipped, skippedProtocols)
    }

    private fun parseClash(text: String, tag: String): Parsed {
        val out = mutableListOf<CustomNode>()
        var skipped = 0
        var inProxies = false
        var cur: MutableMap<String, String>? = null

        fun flush() {
            val m = cur ?: return
            cur = null
            val type = m["type"]?.lowercase().orEmpty()
            if (type != "ss" && type != "shadowsocks") {
                skipped++
                return
            }
            val host = m["server"]?.trim('\'', '"') ?: return
            val port = m["port"]?.trim('\'', '"')?.toIntOrNull() ?: return
            val pass = m["password"]?.trim('\'', '"') ?: return
            val cipher = m["cipher"]?.trim('\'', '"') ?: "aes-256-gcm"
            val name = cleanName(m["name"]?.trim('\'', '"') ?: host)
            out += CustomNode(qualify(tag, name), host, port, pass, cipher)
        }

        text.lineSequence().forEach { raw ->
            val line = raw.trimEnd()
            if (Regex("""^\s*proxies\s*:""").containsMatchIn(line)) { inProxies = true; return@forEach }
            if (!inProxies) return@forEach
            val t = line.trim()
            val indent = line.length - line.trimStart().length
            // 只有「零缩进且非列表项」才是顶层键（proxies 段结束）
            if (indent == 0 && t.isNotEmpty() && !t.startsWith("-") && t.contains(':')) {
                flush(); inProxies = false; return@forEach
            }
            if (t.startsWith("- ")) {
                flush()
                cur = mutableMapOf()
                val rest = t.removePrefix("- ").trim()
                if (rest.startsWith("{") && rest.endsWith("}")) {
                    rest.trim('{', '}').split(',').forEach { kv ->
                        val i = kv.indexOf(':')
                        if (i > 0) {
                            cur?.put(kv.substring(0, i).trim().trim('"'), kv.substring(i + 1).trim().trim('"'))
                        }
                    }
                    flush()
                } else {
                    // 块式写法的首行常常直接带键值：`- name: "香港-A"`
                    val i = rest.indexOf(':')
                    if (i > 0) {
                        val k = rest.substring(0, i).trim()
                        if (k in setOf("name", "type", "server", "port", "cipher", "password")) {
                            cur?.put(k, rest.substring(i + 1).trim())
                        }
                    }
                }
                return@forEach
            }
            val i = t.indexOf(':')
            if (i > 0 && cur != null) {
                val k = t.substring(0, i).trim()
                if (k in setOf("name", "type", "server", "port", "cipher", "password", "uuid")) {
                    cur?.put(k, t.substring(i + 1).trim())
                }
            }
        }
        flush()
        return Parsed(dedupe(out), skipped)
    }

    /**
     * hysteria2://auth@host:port?sni=&insecure=1&obfs=salamander&obfs-password=#name
     *
     * 这些协议只保留 mihomo 需要的字段，原始参数以 YAML 形式存进 CustomNode.raw，
     * 由 MihomoEngine 原样下发（我们不再自己实现协议）。
     */
    private fun parseHysteria2Uri(line: String): CustomNode? {
        val body = line.substringAfter("://")
        val name = cleanName(decodePercent(body.substringAfter('#', "").ifBlank { "hysteria2" }))
        val core = body.substringBefore('#').substringBefore('?').removeSuffix("/")
        val q = queryOf(body.substringBefore('#'))
        val at = core.lastIndexOf('@')
        if (at <= 0) return null
        val auth = decodePercent(core.substring(0, at))
        val hostPort = core.substring(at + 1)
        val host = hostPort.substringBeforeLast(':')
        val port = hostPort.substringAfterLast(':').toIntOrNull() ?: return null
        if (host.isBlank() || port <= 0) return null
        val raw = yamlOf(
            "type" to "hysteria2",
            "server" to host,
            "port" to port,
            "password" to auth,
            "sni" to (q["sni"] ?: q["peer"]).orEmpty().ifBlank { null },
            "skip-cert-verify" to if (q["insecure"] == "1" || q["allowInsecure"] == "1") true else null,
            "obfs" to q["obfs"].orEmpty().ifBlank { null },
            "obfs-password" to q["obfs-password"].orEmpty().ifBlank { null },
        )
        return CustomNode(name = name, host = host, port = port, password = auth, protocol = "hysteria2", raw = raw)
    }

    /** tuic://uuid:pass@host:port?congestion_control=&alpn=h3&sni=&udp_relay_mode= */
    private fun parseTuicUri(line: String): CustomNode? {
        val body = line.substringAfter("://")
        val name = cleanName(decodePercent(body.substringAfter('#', "").ifBlank { "tuic" }))
        val core = body.substringBefore('#').substringBefore('?').removeSuffix("/")
        val q = queryOf(body.substringBefore('#'))
        val at = core.lastIndexOf('@')
        if (at <= 0) return null
        val cred = core.substring(0, at)
        val uuid = decodePercent(cred.substringBefore(':'))
        val pass = decodePercent(cred.substringAfter(':', ""))
        val hostPort = core.substring(at + 1)
        val host = hostPort.substringBeforeLast(':')
        val port = hostPort.substringAfterLast(':').toIntOrNull() ?: return null
        if (host.isBlank() || port <= 0) return null
        val raw = yamlOf(
            "type" to "tuic",
            "server" to host,
            "port" to port,
            "uuid" to uuid,
            "password" to pass,
            "sni" to q["sni"].orEmpty().ifBlank { null },
            "alpn" to (q["alpn"].orEmpty().ifBlank { "h3" }),
            "skip-cert-verify" to if (q["allow_insecure"] == "1" || q["insecure"] == "1") true else null,
            "congestion-controller" to q["congestion_control"].orEmpty().ifBlank { null },
            "udp-relay-mode" to q["udp_relay_mode"].orEmpty().ifBlank { null },
        )
        return CustomNode(name = name, host = host, port = port, password = pass, protocol = "tuic", raw = raw)
    }

    /**
     * hysteria://host:port/?auth=&peer=&upmbps=&downmbps=&alpn=h3&insecure=1&obfs=salamander&obfs-param=&protocol=#name
     *
     * hysteria v1 官方客户端 URI。up/down 是 mihomo 的必填字段（Speed() 解析失败节点会加载失败），
     * URI 没带 upmbps/downmbps 时按官方客户端默认 100 Mbps。
     */
    private fun parseHysteriaUri(line: String): CustomNode? {
        val body = line.substringAfter("://")
        val name = cleanName(decodePercent(body.substringAfter('#', "").ifBlank { "hysteria" }))
        val core = body.substringBefore('#').substringBefore('?').removeSuffix("/")
        val q = queryOf(body.substringBefore('#'))
        val host = core.substringBeforeLast(':')
        val port = core.substringAfterLast(':').toIntOrNull() ?: return null
        if (host.isBlank() || port <= 0) return null
        val auth = q["auth"].orEmpty()
        val alpn = q["alpn"].orEmpty().split(',').map { it.trim() }.filter { it.isNotBlank() }
        val raw = yamlOf(
            "type" to "hysteria",
            "server" to host,
            "port" to port,
            "auth-str" to auth.ifBlank { null },
            "up" to (q["upmbps"].orEmpty().ifBlank { "100" } + " Mbps"),
            "down" to (q["downmbps"].orEmpty().ifBlank { "100" } + " Mbps"),
            "sni" to (q["peer"] ?: q["sni"]).orEmpty().ifBlank { null },
            "alpn" to alpn.takeIf { it.isNotEmpty() },
            "skip-cert-verify" to if (q["insecure"] == "1" || q["allowInsecure"] == "1") true else null,
            // mihomo 的 obfs 字段是 XPlus 混淆的密码（对应 URI 的 obfs-param），不是 obfs 类型名
            "obfs" to q["obfs-param"].orEmpty().ifBlank { null },
            "protocol" to q["protocol"].orEmpty().ifBlank { null },
        )
        return CustomNode(name = name, host = host, port = port, password = auth, protocol = "hysteria", raw = raw)
    }

    /**
     * anytls://password@host:port/?sni=&insecure=1&udp=1&fp=chrome#name
     */
    private fun parseAnytlsUri(line: String): CustomNode? {
        val body = line.substringAfter("://")
        val name = cleanName(decodePercent(body.substringAfter('#', "").ifBlank { "anytls" }))
        val core = body.substringBefore('#').substringBefore('?').removeSuffix("/")
        val q = queryOf(body.substringBefore('#'))
        val at = core.lastIndexOf('@')
        if (at <= 0) return null
        val password = decodePercent(core.substring(0, at))
        val hostPort = core.substring(at + 1)
        val host = hostPort.substringBeforeLast(':')
        val port = hostPort.substringAfterLast(':').toIntOrNull() ?: return null
        if (host.isBlank() || port <= 0) return null
        val raw = yamlOf(
            "type" to "anytls",
            "server" to host,
            "port" to port,
            "password" to password,
            "sni" to q["sni"].orEmpty().ifBlank { null },
            "skip-cert-verify" to if (q["insecure"] == "1" || q["allowInsecure"] == "1") true else null,
            "udp" to if (q["udp"] == "1") true else null,
            "client-fingerprint" to q["fp"].orEmpty().ifBlank { null },
        )
        return CustomNode(name = name, host = host, port = port, password = password, protocol = "anytls", raw = raw)
    }

    /** ssr://base64(host:port:protocol:method:obfs:base64pass/?obfsparam=&protoparam=&remarks=) */
    private fun parseSsrUri(line: String): CustomNode? {
        val decoded = decodeBase64(line.substringAfter("ssr://")) ?: return null
        val main = decoded.substringBefore("/?")
        val parts = main.split(":")
        if (parts.size < 6) return null
        val host = parts[0]
        val port = parts[1].toIntOrNull() ?: return null
        val protocol = parts[2]
        val method = parts[3]
        val obfs = parts[4]
        val pass = decodeBase64(parts[5]) ?: ""
        val q = queryOf(decoded)
        val name = cleanName(decodeBase64(q["remarks"].orEmpty())?.ifBlank { null } ?: "ssr")
        val raw = yamlOf(
            "type" to "ssr",
            "server" to host,
            "port" to port,
            "cipher" to method,
            "password" to pass,
            "protocol" to protocol,
            "protocol-param" to decodeBase64(q["protoparam"].orEmpty()).orEmpty().ifBlank { null },
            "obfs" to obfs,
            "obfs-param" to decodeBase64(q["obfsparam"].orEmpty()).orEmpty().ifBlank { null },
        )
        return CustomNode(name = name, host = host, port = port, password = pass, protocol = "ssr", raw = raw)
    }

    /** 取 ?a=b&c=d（百分号解码；值可能为空）。 */
    private fun queryOf(uri: String): Map<String, String> {
        val q = uri.substringAfter('?', "")
        if (q.isBlank()) return emptyMap()
        return q.split('&').mapNotNull { part ->
            if (part.isBlank()) return@mapNotNull null
            val k = part.substringBefore('=')
            val v = part.substringAfter('=', "")
            k to decodePercent(v)
        }.toMap()
    }

    /** 过滤空值后 dump 成 YAML，存进 CustomNode.raw 交给 mihomo。 */
    private fun yamlOf(vararg pairs: Pair<String, Any?>): String {
        val map = LinkedHashMap<String, Any?>()
        pairs.forEach { (k, v) -> if (v != null && v.toString().isNotBlank()) map[k] = v }
        return runCatching { Yaml().dump(map) }.getOrDefault("")
    }

    private fun decodeBase64(text: String): String? {
        val clean = text.trim().replace("\n", "").replace("\r", "").replace(" ", "")
        if (clean.isEmpty()) return null
        for (c in listOf(clean, clean.replace('-', '+').replace('_', '/'))) {
            runCatching {
                val padded = c + "=".repeat((4 - c.length % 4) % 4)
                return String(Base64.getDecoder().decode(padded), Charsets.UTF_8)
            }
        }
        return null
    }

    private fun decodePercent(s: String): String = runCatching {
        java.net.URLDecoder.decode(s, "UTF-8")
    }.getOrDefault(s)

    /**
     * 清洗节点名：公共订阅常把名字写成 "@lwwwv2nodes.com| ss-DE-1"，
     * 直接显示会撑爆卡片。去前缀、压空白、截断到 18 字符。
     */
    fun cleanName(raw: String): String {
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
        return list.filter { seen.add("${it.protocol}|${it.addr}|${it.password}") }
    }
}
