package com.callacat.ourplay

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Xray-core 外部内核（jniLibs/libxray.so = Xray v25.10.15 官方二进制）。
 *
 * 自定义 vless/vmess 节点（ws/grpc、flow=xtls-rprx-vision、reality、allowInsecure、uTLS 指纹）
 * 交给 Xray：它在本地开 SOCKS5 入口（127.0.0.1:1081），我们的 Go 内核用 -upstream-socks
 * 把自定义节点的目标转发给它（路由/分流仍由 Go 内核决定）。
 */
object XrayRunner {
    private const val TAG = "ourplay-xray"
    const val PORT = 1081

    @Volatile
    private var process: Process? = null

    /**
     * 本次 Xray 入口的随机账号。
     *
     * 入口固定在 127.0.0.1:1081 且默认无认证时，同设备任意 App 都能把它当开放代理用
     * （流量走用户的机场出口）。每次启动生成一组随机账号，只告知内核。
     */
    data class Endpoint(val address: String, val auth: String)

    /** ss / trojan / vless / vmess 都交给 Xray（协议细节由它实现，减少自研代码的分歧）。 */
    fun supports(node: CustomNode): Boolean =
        node.protocol == "ss" || node.protocol == "trojan" ||
            node.protocol == "vless" || node.protocol == "vmess"

    private fun binary(ctx: Context): File =
        File(ctx.applicationInfo.nativeLibraryDir, "libxray.so")

    @Synchronized
    fun start(ctx: Context, node: CustomNode): Endpoint? {
        stop()
        appContext = ctx.applicationContext
        val bin = binary(ctx)
        if (!bin.exists() || !bin.canExecute()) {
            Log.e(TAG, "xray binary missing: ${bin.absolutePath}")
            return null
        }
        val user = randomToken(8)
        val pass = randomToken(16)
        val cfg = buildConfig(node, authUser = user, authPass = pass) ?: return null
        val cfgFile = File(ctx.filesDir, "xray-config.json")
        cfgFile.writeText(cfg)
        val pb = ProcessBuilder(bin.absolutePath, "run", "-c", cfgFile.absolutePath).apply {
            directory(ctx.filesDir)
            redirectErrorStream(true)
            environment()["HOME"] = ctx.filesDir.absolutePath
        }
        val p = runCatching { pb.start() }
            .onFailure { Log.e(TAG, "xray start failed: $it") }
            .getOrNull() ?: return null
        process = p
        // 等 socks 入口真正监听（最多 2s），否则内核第一波连接会吃 ECONNREFUSED
        val deadline = System.currentTimeMillis() + 2000
        while (System.currentTimeMillis() < deadline) {
            val ok = runCatching {
                java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", PORT), 200) }
            }.isSuccess
            if (ok) break
            if (!p.isAlive) {
                Log.e(TAG, "xray exited early")
                break
            }
            Thread.sleep(50)
        }
        val logFile = File(ctx.filesDir, "xray.log")
        Thread({
            runCatching {
                p.inputStream.bufferedReader().use { r ->
                    logFile.outputStream().bufferedWriter().use { w ->
                        r.forEachLine { line ->
                            w.write(line)
                            w.newLine()
                            w.flush()
                        }
                    }
                }
            }
        }, "ourplay-xray-log").apply { isDaemon = true }.start()
        Log.i(TAG, "xray started: ${node.protocol} ${node.addr} net=${node.net} security=${node.security}")
        // 配置已交给 Xray（启动时读一次），文件里是明文凭据，用后即删
        runCatching { cfgFile.delete() }
        return Endpoint("127.0.0.1:$PORT", "$user:$pass")
    }

    /** 随机口令（十六进制）。 */
    private fun randomToken(bytes: Int): String {
        val buf = ByteArray(bytes)
        java.security.SecureRandom().nextBytes(buf)
        return buf.joinToString("") { "%02x".format(it) }
    }

    @Synchronized
    fun stop() {
        val p = process
        process = null
        if (p != null) {
            runCatching { p.destroy() }
            val exited = runCatching { p.waitFor(1, java.util.concurrent.TimeUnit.SECONDS) }.getOrDefault(false)
            if (!exited) runCatching { p.destroyForcibly() }
        }
        // 配置里是明文凭据，进程停了就不再需要
        runCatching { File(appContext?.filesDir, "xray-config.json")?.delete() }
    }

    /** 应用上下文：用于 stop() 清理配置文件。 */
    @Volatile
    private var appContext: Context? = null

    /** 域名在 App 侧解析（App 被 disallow 出 VPN，DNS 直连）；纯 IP 原样返回。 */
    private fun resolveHost(host: String): String {
        if (host.isEmpty()) return host
        val isIP = host.contains(':') || host.all { it.isDigit() || it == '.' }
        if (isIP) return host
        return runCatching { java.net.InetAddress.getByName(host).hostAddress ?: host }.getOrDefault(host)
    }

    fun buildConfig(
        node: CustomNode,
        port: Int = PORT,
        authUser: String = "",
        authPass: String = "",
    ): String? {
        val network = node.net.ifBlank { "tcp" }.lowercase()
        val security = node.security.ifBlank {
            if (node.tls || node.protocol == "vless" || node.protocol == "trojan") "tls" else "none"
        }
        val sni = node.sni.ifBlank { node.hostHdr }.ifBlank { node.host }
        val stream = JSONObject()
        stream.put("network", network)
        when (security) {
            "tls" -> {
                stream.put("security", "tls")
                val tls = JSONObject()
                tls.put("serverName", sni)
                if (node.insecure) tls.put("allowInsecure", true)
                if (node.fp.isNotBlank()) tls.put("fingerprint", node.fp)
                stream.put("tlsSettings", tls)
            }
            "reality" -> {
                stream.put("security", "reality")
                val r = JSONObject()
                r.put("serverName", sni)
                if (node.fp.isNotBlank()) r.put("fingerprint", node.fp)
                r.put("publicKey", node.pbk)
                r.put("shortId", node.sid)
                r.put("spiderX", "")
                stream.put("realitySettings", r)
            }
            else -> stream.put("security", "none")
        }
        if (network == "ws") {
            val ws = JSONObject()
            ws.put("path", node.path.ifBlank { "/" })
            if (node.hostHdr.isNotBlank()) {
                ws.put("headers", JSONObject().put("Host", node.hostHdr))
            }
            stream.put("wsSettings", ws)
        } else if (network == "grpc") {
            val grpc = JSONObject()
            grpc.put("serviceName", node.serviceName.ifBlank { node.path })
            stream.put("grpcSettings", grpc)
        }

        val address = resolveHost(node.host)
        val outbound = JSONObject()
        when (node.protocol) {
            "trojan" -> {
                outbound.put("protocol", "trojan")
                outbound.put(
                    "settings",
                    JSONObject().put(
                        "servers",
                        JSONArray().put(
                            JSONObject()
                                .put("address", address)
                                .put("port", node.port)
                                .put("password", node.password),
                        ),
                    ),
                )
            }
            "ss" -> {
                outbound.put("protocol", "shadowsocks")
                outbound.put(
                    "settings",
                    JSONObject().put(
                        "servers",
                        JSONArray().put(
                            JSONObject()
                                .put("address", address)
                                .put("port", node.port)
                                .put("method", node.method.ifBlank { "aes-256-gcm" })
                                .put("password", node.password),
                        ),
                    ),
                )
            }
            else -> {
                val user = JSONObject().put("id", node.password)
                if (node.protocol == "vless") {
                    user.put("encryption", "none")
                    if (node.flow.isNotBlank() && network == "tcp") user.put("flow", node.flow)
                    outbound.put("protocol", "vless")
                } else {
                    user.put("alterId", node.aid)
                    if (node.scy.isNotBlank()) user.put("security", node.scy)
                    outbound.put("protocol", "vmess")
                }
                val vnext = JSONObject()
                    .put("address", address)
                    .put("port", node.port)
                    .put("users", JSONArray().put(user))
                outbound.put("settings", JSONObject().put("vnext", JSONArray().put(vnext)))
            }
        }
        outbound.put("streamSettings", stream)

        val cfg = JSONObject()
        cfg.put("log", JSONObject().put("loglevel", "warning"))
        val inboundSettings = JSONObject().put("udp", true)
        if (authUser.isNotBlank()) {
            // 随机账号：不带认证的入口会被同设备任意 App 当成开放代理白嫖用户节点
            inboundSettings.put("auth", "password")
            inboundSettings.put(
                "accounts",
                JSONArray().put(JSONObject().put("user", authUser).put("pass", authPass)),
            )
        } else {
            inboundSettings.put("auth", "noauth")
        }
        cfg.put(
            "inbounds",
            JSONArray().put(
                JSONObject()
                    .put("listen", "127.0.0.1")
                    .put("port", port)
                    .put("protocol", "socks")
                    .put("settings", inboundSettings),
            ),
        )
        cfg.put("outbounds", JSONArray().put(outbound))
        return cfg.toString()
    }

    /**
     * 推荐节点可用性探测：临时起一个 Xray（独立端口）→ 经它的 SOCKS 发一个 HTTP 探测请求。
     * 返回延迟 ms；失败返回 null。只做“能不能通”，不做测速。
     */
    fun probe(ctx: Context, node: CustomNode, port: Int, timeoutMs: Int = 5000): Long? {
        val bin = binary(ctx)
        if (!bin.exists() || !bin.canExecute()) return null
        val cfg = buildConfig(node, port) ?: return null
        val cfgFile = File(ctx.filesDir, "xray-probe-$port.json")
        if (runCatching { cfgFile.writeText(cfg) }.isFailure) return null
        val p = runCatching {
            ProcessBuilder(bin.absolutePath, "run", "-c", cfgFile.absolutePath)
                .directory(ctx.filesDir)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.to(File("/dev/null")))
                .start()
        }.getOrNull() ?: return null
        try {
            val deadline = System.currentTimeMillis() + 1500
            while (System.currentTimeMillis() < deadline) {
                val ok = runCatching {
                    java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", port), 150) }
                }.isSuccess
                if (ok) break
                if (!p.isAlive) return null
                Thread.sleep(30)
            }
            return probeHTTP(port, timeoutMs)
        } finally {
            runCatching { p.destroy() }
            runCatching { cfgFile.delete() }
        }
    }

    /** 经本地 SOCKS5 发 HTTP/1.1 GET /generate_204，读到 HTTP 状态行即认为隧道可用。 */
    private fun probeHTTP(port: Int, timeoutMs: Int): Long? = runCatching {
        val t0 = System.currentTimeMillis()
        java.net.Socket().use { s ->
            s.connect(java.net.InetSocketAddress("127.0.0.1", port), 300)
            s.soTimeout = timeoutMs
            val out = s.getOutputStream()
            val inp = s.getInputStream()
            out.write(byteArrayOf(5, 1, 0))
            out.flush()
            val g = ByteArray(2)
            readFully(inp, g, 2)
            if (g[0].toInt() != 5 || g[1].toInt() != 0) return null
            val host = "www.gstatic.com"
            val req = byteArrayOf(5, 1, 0, 3, host.length.toByte()) + host.toByteArray() + byteArrayOf(0, 80)
            out.write(req)
            out.flush()
            val h = ByteArray(4)
            readFully(inp, h, 4)
            if (h[1].toInt() != 0) return null
            when (h[3].toInt()) {
                1 -> readFully(inp, ByteArray(6), 6)
                4 -> readFully(inp, ByteArray(18), 18)
                3 -> {
                    val l = ByteArray(1)
                    readFully(inp, l, 1)
                    readFully(inp, ByteArray(l[0].toInt() + 2), l[0].toInt() + 2)
                }
                else -> return null
            }
            out.write("GET /generate_204 HTTP/1.1\r\nHost: www.gstatic.com\r\nConnection: close\r\n\r\n".toByteArray())
            out.flush()
            val buf = ByteArray(16)
            val n = inp.read(buf)
            if (n <= 0) return null
            val line = String(buf, 0, n)
            if (!line.startsWith("HTTP/")) return null
            System.currentTimeMillis() - t0
        }
    }.getOrNull()

    private fun readFully(inp: java.io.InputStream, buf: ByteArray, len: Int) {
        var off = 0
        while (off < len) {
            val n = inp.read(buf, off, len - off)
            if (n < 0) throw java.io.EOFException()
            off += n
        }
    }
}
