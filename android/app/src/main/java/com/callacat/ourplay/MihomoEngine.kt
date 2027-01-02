package com.callacat.ourplay

import android.content.Context
import android.net.VpnService
import android.util.Log
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import java.io.File

/**
 * 自定义节点的内核：mihomo（gomobile 编进 App，进程内运行）。
 *
 * 与 FlClash / ClashMetaForAndroid 同一套接法：
 *   - VpnService 建好 TUN 后把 fd 交给 mihomo 的 sing_tun，由它直接读写；
 *   - 每个出站 socket 通过 [Protector] 回到 App 调 VpnService.protect(fd)，
 *     否则内核自己的连接会被本 App 的 TUN 捕获，形成自环直到超时。
 *
 * 自定义节点不再经过 Go 内核 / HEV：协议解析、分流、DNS 都由 mihomo 负责。
 */
object MihomoEngine {

    private const val TAG = "ourplay-mihomo"
    private const val CONFIG = "mihomo.yaml"

    private var running = false

    /** TUN 层被劫持的 DNS 地址，必须与 VpnService.Builder.addDnsServer 一致。 */
    private const val HIJACK_DNS = "198.18.0.2"

    /**
     * mihomo 自己的上游解析器。
     *
     * 绝不能写 [HIJACK_DNS]：那个地址已经被 TUN 劫持回 mihomo 自己，
     * 拿它当上游就是自己问自己，所有域名解析失败（表现为「已连接但上不了网」）。
     */
    // 用 tcp://：这台机器上内核自建的 UDP socket 会被自己的 TUN 吞掉（老内核也因此改用 TCP DNS）
    private val RESOLVERS = listOf("tcp://223.5.5.5", "tcp://119.29.29.29")

    /** 解析器裸地址（去掉协议前缀），VpnService 要用它们做路由排除。 */
    val resolverAddresses: List<String>
        get() = RESOLVERS.map { it.substringAfterLast("//").substringBefore(":") }

    /** TUN 地址：必须与 OurplayVpnService 里 addAddress 的地址一致。 */
    private const val TUN_ADDRESS = "198.18.0.1/30"

    /** 本地混合代理端口（HTTP+SOCKS）：App 自身在 TUN 外，连接卡探测走这里回到 mihomo。 */
    const val MIXED_PORT = 7890

    /** external-controller 端口（REST API，只绑 127.0.0.1）。 */
    const val API_PORT = 9091

    /** 本次连接的 API 密钥（随机生成，Bearer 鉴权；不持久化）。 */
    @Volatile
    var apiSecret: String = ""
        private set

    /**
     * 本机混合端口的 HTTP/SOCKS 认证凭据（user:pass，每次启动随机；不持久化）。
     *
     * 不设的话 127.0.0.1:7890 是个免鉴权代理，本机任何 App 都能借用户的节点出网。
     */
    @Volatile
    private var proxyCredentials: String = ""

    /** App 内探测经混合端口出网时带的 Proxy-Authorization 头（明文 HTTP 请求够用）。 */
    val proxyAuthHeader: String?
        get() = proxyCredentials.takeIf { it.isNotEmpty() }?.let {
            "Basic " + android.util.Base64.encodeToString(it.toByteArray(), android.util.Base64.NO_WRAP)
        }

    /** 混合端口的用户名/密码（供 [ProxyFetch] 走 SOCKS5 认证）；未连接返回 null。 */
    fun proxyLogin(): Pair<String, String>? {
        val credentials = proxyCredentials
        if (credentials.isEmpty()) return null
        return credentials.substringBefore(':') to credentials.substringAfter(':', "")
    }

    val isRunning: Boolean get() = running

    private var currentNodeName: String = ""

    /**
     * 让 mihomo 自己去测当前节点的延迟。
     *
     * 为什么不用 App 自己建 socket 探测：本进程为了内核出网必须排除出 TUN，
     * 于是 App 的 socket 走的是底层网络，根本测不到隧道（底层那条路本来就不通境外）。
     */

    /** 内核累计上/下行字节（up, down）；取不到返回 null。 */
    fun trafficPair(): Pair<Long, Long>? {
        val raw = runCatching { MihomoNative.traffic() }.getOrNull() ?: return null
        val parts = raw.split(",")
        if (parts.size != 2) return null
        val up = parts[0].toLongOrNull() ?: return null
        val down = parts[1].toLongOrNull() ?: return null
        return up to down
    }

    /** 内核累计上/下行字节之和；取不到返回 -1。 */
    fun trafficBytes(): Long {
        val p = trafficPair() ?: return -1
        return p.first + p.second
    }

    /**
     * 最近一次成功的探针延迟（毫秒），-1 表示还没有结果。
     * 看门狗每 15s 调一次 [probeRaw]，这里顺手缓存，UI 直接读、不阻塞主线程。
     */
    @Volatile
    var lastProbeMillis: Int = -1
        private set

    /** 原始延迟值：>0 毫秒，-1 找不到代理，-2 拨号失败。 */
    fun probeRaw(): Int {
        val result = runCatching { MihomoNative.probe(currentNodeName) }.getOrDefault(-1)
        if (result > 0) {
            lastProbeMillis = result
            warm = true
        }
        return result
    }

    /** 当前节点/组的最近延迟（毫秒）；没测过返回 null。 */
    fun lastDelayMs(): Long? = lastProbeMillis.takeIf { it > 0 }?.toLong()


    /** 看门狗最近一次端到端探测结果，供 UI 显示「数据面异常」。 */
    @Volatile
    var healthy: Boolean = false

    /**
     * 引擎是否「预热完成」：首轮健康检查/带宽复选出结果之前，url-test 组里没有任何延迟数据，
     * mihomo 会拿 proxies[0] 去拨（可能是个死节点）——这时发 UI 探测必然全超时。
     * 启动时置 false，首个探针成功或带宽复选结束后置 true。
     */
    @Volatile
    var warm: Boolean = false
        private set

    fun markWarm() {
        warm = true
    }

    /**
     * 生成配置、注册 protect 回调并接管 TUN。
     *
     * @param tunFd establish() 后 detachFd() 拿到的描述符，所有权交给 mihomo
     */
    fun start(ctx: Context, vpn: VpnService, node: CustomNode, tunFd: Int): Boolean {
        currentNodeName = node.name
        apiSecret = java.util.UUID.randomUUID().toString().replace("-", "")
        proxyCredentials = "ourplay:" + java.util.UUID.randomUUID().toString().replace("-", "").take(16)
        warm = false
        lastProbeMillis = -1
        val configPath = try {
            writeConfig(ctx, node)
        } catch (e: Throwable) {
            Log.e(TAG, "生成配置失败: $e", e)
            return false
        }
        MihomoNative.setVpn(vpn)
        val err = runCatching { MihomoNative.start(configPath, tunFd, "gvisor", TUN_ADDRESS, HIJACK_DNS) }
            .getOrElse { it.message ?: it.javaClass.simpleName }
        if (err != null) {
            Log.e(TAG, "mihomo 启动失败: $err")
            runCatching { MihomoNative.setVpn(null) }
            deleteConfig(ctx)
            return false
        }
        running = true
        healthy = false
        // 手选节点没有 url-test 组的首轮竞态，起来就算预热完成
        warm = true
        Log.i(TAG, "mihomo ${MihomoNative.version()} 已接管 TUN (fd=$tunFd, node=${node.name})")
        return true
    }

    /** 自动选优启动：与 [start] 同流程，配置用 [buildAutoConfig]（url-test 组）。 */
    fun startAuto(ctx: Context, vpn: VpnService, nodes: List<CustomNode>, tunFd: Int): Boolean {
        if (nodes.isEmpty()) return false
        currentNodeName = "PROXY"
        apiSecret = java.util.UUID.randomUUID().toString().replace("-", "")
        proxyCredentials = "ourplay:" + java.util.UUID.randomUUID().toString().replace("-", "").take(16)
        warm = false
        lastProbeMillis = -1
        val configPath = try {
            val f = File(ctx.filesDir, ".ourplay/$CONFIG")
            f.parentFile?.mkdirs()
            f.writeText(buildAutoConfig(ctx, nodes))
            runCatching { f.setReadable(false, false); f.setReadable(true, true) }
            f.absolutePath
        } catch (e: Throwable) {
            Log.e(TAG, "生成配置失败: $e", e)
            return false
        }
        MihomoNative.setVpn(vpn)
        val err = runCatching { MihomoNative.start(configPath, tunFd, "gvisor", TUN_ADDRESS, HIJACK_DNS) }
            .getOrElse { it.message ?: it.javaClass.simpleName }
        if (err != null) {
            Log.e(TAG, "mihomo 启动失败: $err")
            runCatching { MihomoNative.setVpn(null) }
            deleteConfig(ctx)
            return false
        }
        running = true
        healthy = false
        Log.i(TAG, "mihomo ${MihomoNative.version()} 已接管 TUN (fd=$tunFd, auto nodes=${nodes.size})")
        return true
    }

    fun stop(ctx: Context) {
        if (running) runCatching { MihomoNative.stop() }
        warm = false
        running = false
        healthy = false
        runCatching { MihomoNative.setVpn(null) }
        deleteConfig(ctx)
    }

    private fun deleteConfig(ctx: Context) {
        runCatching { File(ctx.filesDir, ".ourplay/$CONFIG").delete() }
    }

    private fun writeConfig(ctx: Context, node: CustomNode): String {
        val f = File(ctx.filesDir, ".ourplay/$CONFIG")
        f.parentFile?.mkdirs()
        f.writeText(buildConfig(ctx, node))
        // 含节点密码/uuid，权限收紧
        runCatching { f.setReadable(false, false); f.setReadable(true, true) }
        return f.absolutePath
    }

    /** 生成 Clash YAML：单个自定义节点 + 与分流模式一致的规则。 */
    internal fun buildConfig(ctx: Context, node: CustomNode): String {
        val sb = StringBuilder()
        appendConfigHeader(sb)
        sb.appendLine("proxies:")
        val proxyLines = proxyBlock(node).joinToString("\n")
        logProxyShape(node, proxyLines)
        sb.appendLine(proxyLines)
        sb.appendLine("proxy-groups:")
        sb.appendLine("  - name: PROXY")
        sb.appendLine("    type: select")
        sb.appendLine("    proxies:")
        sb.appendLine("      - ${yamlQuote(node.name.ifBlank { "node" })}")
        appendRules(sb, ctx)
        return sb.toString()
    }

    /**
     * 自动选优配置：全部自定义节点进 url-test 组，mihomo 每 300s 测一次速，
     * 自动选延迟最低的节点（tolerance 50ms 内不切换，避免抖动）。
     */
    internal fun buildAutoConfig(ctx: Context, nodes: List<CustomNode>): String {
        val sb = StringBuilder()
        appendConfigHeader(sb)
        val used = HashSet<String>()
        val proxies = nodes.map { n ->
            val base = n.name.ifBlank { n.addr }
            val unique = if (used.add(base)) base else {
                var i = 2
                while (!used.add("$base #$i")) i++
                "$base #$i"
            }
            n.copy(name = unique)
        }
        sb.appendLine("proxies:")
        sb.appendLine(proxies.joinToString("\n") { proxyBlock(it).joinToString("\n") })
        sb.appendLine("proxy-groups:")
        sb.appendLine("  - name: PROXY")
        sb.appendLine("    type: url-test")
        sb.appendLine("    url: http://cp.cloudflare.com/generate_204")
        sb.appendLine("    interval: 300")
        sb.appendLine("    tolerance: 50")
        sb.appendLine("    proxies:")
        proxies.forEach { sb.appendLine("      - ${yamlQuote(it.name)}") }
        appendRules(sb, ctx)
        return sb.toString()
    }

    /** 公共配置头：端口、REST API、日志、DNS、sniffer。 */
    private fun appendConfigHeader(sb: StringBuilder) {
        sb.appendLine("mode: rule")
        // 混合端口只绑 127.0.0.1（allow-lan 默认 false），供 App 内探测（出口 IP/站点延迟）回到 mihomo 的路由
        sb.appendLine("mixed-port: $MIXED_PORT")
        // 本机代理端口要鉴权：没有它，本机任何 App 都能白嫖用户的节点出网
        sb.appendLine("authentication:")
        sb.appendLine("  - ${yamlQuote(proxyCredentials)}")
        // REST API（实时连接 / 内存等）：只绑回环，随机 secret 鉴权
        sb.appendLine("external-controller: 127.0.0.1:$API_PORT")
        sb.appendLine("secret: ${yamlQuote(apiSecret)}")
        // info 级会为每条连接打一行，高频流量几秒就冲掉 logcat 环形缓冲，
        // 真出问题时反而看不到关键日志，只留 warning 以上。
        sb.appendLine("log-level: warning")
        sb.appendLine("ipv6: false")
        // TUN 的 DNS 由 sing_tun 劫持（DNSHijack），这里只配置 mihomo 自己的解析器
        sb.appendLine("dns:")
        sb.appendLine("  enable: true")
        sb.appendLine("  ipv6: false")
        // redir-host：直接返回真实 IP。这台 ROM 上内核的 DIRECT 拨号出不去（protect 无效），
        // 用 fake-ip 会把国内域名也骗进隧道再让它直连，导致全部超时。
        // 返回真实 IP 后，路由由 VpnService 的「国内段排除」决定：国内从 App 直接走，
        // 境外才进 TUN，规则分流也只处理境外，DIRECT 基本用不到。
        sb.appendLine("  enhanced-mode: redir-host")
        sb.appendLine("  default-nameserver:")
        sb.appendLine("    - 223.5.5.5")
        sb.appendLine("  nameserver:")
        RESOLVERS.forEach { sb.appendLine("    - $it") }
        // 节点服务器域名（订阅里多是域名）单独走一个解析器，避免被 fake-ip 逻辑绕住
        sb.appendLine("  proxy-server-nameserver:")
        RESOLVERS.forEach { sb.appendLine("    - $it") }
        // 真实 IP 模式下 mihomo 只能看到 IP，域名规则靠 sniff 恢复
        sb.appendLine("sniffer:")
        sb.appendLine("  enable: true")
        sb.appendLine("  sniff:")
        sb.appendLine("    TLS:")
        sb.appendLine("      ports: [443, 8443]")
        sb.appendLine("    HTTP:")
        sb.appendLine("      ports: [80, 8080-8880]")
        sb.appendLine("      override-destination: true")
    }

    /** 规则：与分流模式一致（Direct 对自定义节点一律按 Rule 处理）。 */
    private fun appendRules(sb: StringBuilder, ctx: Context) {
        sb.appendLine("rules:")
        // 全局直连模式下 rules 全是 DIRECT，而内核的 DIRECT 拨号在本机会被自己的 TUN 捕获，
        // 整条链路等于不可用；自定义节点一律按「国内直连（由路由排除实现）+ 其余走节点」处理。
        val mode = if (RouteConfig.mode(ctx) == RouteMode.Direct) RouteMode.Rule else RouteConfig.mode(ctx)
        when (mode) {
            RouteMode.Direct -> sb.appendLine("  - MATCH,DIRECT")
            RouteMode.Rule -> {
                RouteConfig.cnCidrs(ctx).forEach { sb.appendLine("  - IP-CIDR,$it,DIRECT") }
                sb.appendLine("  - MATCH,PROXY")
            }
            RouteMode.Global -> sb.appendLine("  - MATCH,PROXY")
        }
    }

    /**
     * 一条 proxy 的 YAML（第一行带 `- `，其余已缩进）。
     *
     * 订阅里带来的节点优先用 [CustomNode.raw] 原样下发——我们没建模的协议字段
     * （plugin-opts、alpn、obfs、reality、packet-encoding…）都靠它，mihomo 支持什么就能用什么。
     */
    /** 打一段不含密钥的配置结构日志，用来确认协议参数是否真的写下去了。 */
    private fun logProxyShape(node: CustomNode, block: String) {
        val keys = block.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && it.contains(": ") }
            .map { it.substringBefore(":") }
            .toList()
        Log.i(
            TAG,
            "config proto=${node.protocol} keys=$keys reality=${block.contains("reality-opts")} " +
                "hasFlow=${block.contains("flow:")} raw=${node.raw?.isNotBlank() == true}",
        )
    }

    private fun proxyBlock(node: CustomNode): List<String> {
        val raw = node.raw
        if (!raw.isNullOrBlank()) {
            val emitted = runCatching {
                @Suppress("UNCHECKED_CAST")
                val map = safeLoad(raw) as? MutableMap<Any?, Any?>
                    ?: return@runCatching null
                // 名字必须与本地唯一名一致，否则 proxy-groups 引用不到
                map["name"] = node.name.ifBlank { node.addr }
                Yaml().dump(map)
            }.getOrNull()
            if (!emitted.isNullOrBlank()) {
                val lines = emitted.trimEnd().lines()
                return lines.mapIndexed { i, line ->
                    if (i == 0) "  - $line" else "    $line"
                }
            }
        }
        // 兜底：由字段生成完整 YAML（用 SnakeYAML 正确处理嵌套）
        val generated = generateProxyYaml(node)
        if (generated.isNotBlank()) {
            val lines = generated.trimEnd().lines()
            return lines.mapIndexed { i, line ->
                if (i == 0) "  - $line" else "    $line"
            }
        }
        return listOf("  - " + flowProxy(node))
    }

    /** 安全加载：只认标量/列表/映射，不反序列化任意类（防 SnakeYAML 反序列化 RCE）。 */
    private fun safeLoad(text: String): Any? {
        val options = LoaderOptions().apply {
            isAllowDuplicateKeys = false
            codePointLimit = 4 * 1024 * 1024
        }
        return Yaml(SafeConstructor(options)).load<Any?>(text)
    }

    /** 由节点字段生成完整的 Clash YAML（含 reality-opts 等嵌套结构）。 */
    private fun generateProxyYaml(node: CustomNode): String {
        val map = LinkedHashMap<String, Any?>()
        map["name"] = node.name.ifBlank { node.addr }
        map["server"] = node.host
        map["port"] = node.port
        map["udp"] = true
        when (node.protocol) {
            "vless" -> {
                map["type"] = "vless"
                map["uuid"] = node.password
                if (node.flow.isNotBlank()) map["flow"] = node.flow
                val secure = node.security.ifBlank { if (node.tls) "tls" else "none" }
                if (secure == "tls" || secure == "reality") {
                    map["tls"] = true
                    if (node.sni.isNotBlank()) map["servername"] = node.sni
                    if (node.insecure) map["skip-cert-verify"] = true
                    if (node.fp.isNotBlank()) map["client-fingerprint"] = node.fp
                    if (secure == "reality") {
                        val realityOpts = LinkedHashMap<String, Any?>()
                        realityOpts["public-key"] = node.pbk
                        if (node.sid.isNotBlank()) realityOpts["short-id"] = node.sid
                        map["reality-opts"] = realityOpts
                    }
                }
                addTransportToMap(map, node)
            }
            "trojan" -> {
                map["type"] = "trojan"
                map["password"] = node.password
                if (node.sni.isNotBlank()) map["sni"] = node.sni
                if (node.insecure) map["skip-cert-verify"] = true
            }
            "vmess" -> {
                map["type"] = "vmess"
                map["uuid"] = node.password
                map["alterId"] = node.aid
                map["cipher"] = node.scy.ifBlank { "auto" }
                if (node.tls) {
                    map["tls"] = true
                    if (node.sni.isNotBlank()) map["servername"] = node.sni
                    if (node.insecure) map["skip-cert-verify"] = true
                }
                addTransportToMap(map, node)
            }
            "ss" -> {
                map["type"] = "ss"
                map["cipher"] = node.method
                map["password"] = node.password
            }
            else -> {
                map["type"] = node.protocol
                map["password"] = node.password
            }
        }
        return runCatching { Yaml().dump(map) }.getOrDefault("")
    }

    /** 向 map 添加 ws/grpc 传输参数。 */
    private fun addTransportToMap(map: LinkedHashMap<String, Any?>, node: CustomNode) {
        when (node.net) {
            "ws" -> {
                map["network"] = "ws"
                val wsOpts = LinkedHashMap<String, Any?>()
                wsOpts["path"] = node.path.ifBlank { "/" }
                if (node.hostHdr.isNotBlank()) wsOpts["headers"] = mapOf("Host" to node.hostHdr)
                map["ws-opts"] = wsOpts
            }
            "grpc" -> {
                map["network"] = "grpc"
                map["grpc-opts"] = mapOf("grpc-service-name" to node.serviceName)
            }
            else -> if (node.net.isNotBlank() && node.net != "tcp") map["network"] = node.net
        }
    }

    /** 由节点字段拼 flow 风格的 proxy 定义（仅手动添加的 URI 节点会走到这里）。 */
    private fun flowProxy(node: CustomNode): String {
        val name = yamlQuote(node.name.ifBlank { node.addr })
        val common = mutableListOf(
            "name: $name",
            "server: ${yamlQuote(node.host)}",
            "port: ${node.port}",
            "udp: true",
        )
        val body = when (node.protocol) {
            "trojan" -> mutableListOf(
                "type: trojan",
                "password: ${yamlQuote(node.password)}",
            ).apply {
                if (node.sni.isNotBlank()) add("sni: ${yamlQuote(node.sni)}")
                if (node.insecure) add("skip-cert-verify: true")
                transport(this, node)
            }
            "vless" -> mutableListOf(
                "type: vless",
                "uuid: ${yamlQuote(node.password)}",
                "flow: ${yamlQuote(node.flow)}".takeIf { node.flow.isNotBlank() },
            ).filterNotNull().toMutableList().apply {
                val secure = node.security.ifBlank { if (node.tls) "tls" else "none" }
                if (secure == "tls" || secure == "reality") add("tls: true")
                if (node.sni.isNotBlank()) add("servername: ${yamlQuote(node.sni)}")
                if (node.insecure) add("skip-cert-verify: true")
                if (node.fp.isNotBlank()) add("client-fingerprint: ${yamlQuote(node.fp)}")
                if (secure == "reality") {
                    add("reality-opts:")
                    add("  public-key: ${yamlQuote(node.pbk)}")
                    if (node.sid.isNotBlank()) add("  short-id: ${yamlQuote(node.sid)}")
                }
                transport(this, node)
            }
            "vmess" -> mutableListOf(
                "type: vmess",
                "uuid: ${yamlQuote(node.password)}",
                "alterId: ${node.aid}",
                "cipher: ${yamlQuote(node.scy.ifBlank { "auto" })}",
            ).apply {
                if (node.tls) add("tls: true")
                if (node.sni.isNotBlank()) add("servername: ${yamlQuote(node.sni)}")
                if (node.insecure) add("skip-cert-verify: true")
                transport(this, node)
            }
            // 未知协议（没有 raw 时）按协议名下发，让 mihomo 自己校验，避免被当成 ss 蒙混
            "ss" -> mutableListOf(
                "type: ss",
                "cipher: ${yamlQuote(node.method)}",
                "password: ${yamlQuote(node.password)}",
            )
            else -> mutableListOf(
                "type: ${yamlQuote(node.protocol)}",
                "password: ${yamlQuote(node.password)}",
            )
        }
        // ss 之外的协议都带 transport 片段（可能是多行），需要按行缩进拼成 flow 块
        val all = common + body
        val sb = StringBuilder("{")
        all.forEachIndexed { i, line ->
            if (i > 0) sb.append(", ")
            sb.append(line.trim())
        }
        sb.append("}")
        return sb.toString()
    }

    /** ws / grpc 传输参数。 */
    private fun transport(out: MutableList<String>, node: CustomNode) {
        when (node.net) {
            "ws" -> {
                out.add("network: ws")
                out.add("ws-opts: {path: ${yamlQuote(node.path.ifBlank { "/" })}" +
                    (if (node.hostHdr.isNotBlank()) ", headers: {Host: ${yamlQuote(node.hostHdr)}}" else "") + "}")
            }
            "grpc" -> {
                out.add("network: grpc")
                out.add("grpc-opts: {grpc-service-name: ${yamlQuote(node.serviceName)}}")
            }
            else -> if (node.net.isNotBlank() && node.net != "tcp") out.add("network: ${yamlQuote(node.net)}")
        }
    }

    /** YAML 双引号标量：反斜杠/引号/控制字符都要转义，订阅里的任意字符串都能安全落进 flow 映射。 */
    private fun yamlQuote(s: String): String {
        val sb = StringBuilder(s.length + 2).append('"')
        for (ch in s) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch < ' ') sb.append("\\x%02x".format(ch.code)) else sb.append(ch)
            }
        }
        return sb.append('"').toString()
    }
}