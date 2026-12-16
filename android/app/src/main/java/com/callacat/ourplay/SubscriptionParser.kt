package com.callacat.ourplay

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
            Regex("""(?m)^\s*proxies\s*:""").containsMatchIn(text) -> parseClash(text, tag)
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
        CustomNode(
            name = cleanName(name), host = host, port = port, password = pass,
            protocol = "trojan", sni = sni, insecure = insecure,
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
            }
        }
        // 传输安全交给 Xray 内核处理（tls / reality / none）
        if (security != "tls" && security != "reality" && security != "none") return null
        if (sni.isBlank() && hostHdr.isNotBlank()) sni = hostHdr
        CustomNode(
            name = cleanName(name), host = host, port = port, password = uuid,
            protocol = "vless", sni = sni, insecure = insecure,
            net = net, path = path, hostHdr = hostHdr, tls = security != "none",
            security = security, flow = flow, serviceName = serviceName, fp = fp, pbk = pbk, sid = sid,
        )
    }.getOrNull()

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
        CustomNode(
            name = cleanName(jsonField(json, "ps").ifBlank { host }),
            host = host, port = port, password = id, protocol = "vmess",
            sni = sni, insecure = insecure,
            net = net, path = vmPath, hostHdr = hostHdr,
            aid = aid, scy = scy, tls = tls, serviceName = serviceName, fp = fp,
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
            CustomNode(name = name, host = host, port = port, password = pass, method = method.ifBlank { "aes-256-gcm" })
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
        return list.filter { seen.add(it.addr) }
    }
}
