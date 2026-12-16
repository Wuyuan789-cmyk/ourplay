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

    fun supports(node: CustomNode): Boolean =
        node.protocol == "vless" || node.protocol == "vmess"

    private fun binary(ctx: Context): File =
        File(ctx.applicationInfo.nativeLibraryDir, "libxray.so")

    @Synchronized
    fun start(ctx: Context, node: CustomNode): String? {
        stop()
        val bin = binary(ctx)
        if (!bin.exists() || !bin.canExecute()) {
            Log.e(TAG, "xray binary missing: ${bin.absolutePath}")
            return null
        }
        val cfg = buildConfig(node) ?: return null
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
        return "127.0.0.1:$PORT"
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
    }

    /** 域名在 App 侧解析（App 被 disallow 出 VPN，DNS 直连）；纯 IP 原样返回。 */
    private fun resolveHost(host: String): String {
        if (host.isEmpty()) return host
        val isIP = host.contains(':') || host.all { it.isDigit() || it == '.' }
        if (isIP) return host
        return runCatching { java.net.InetAddress.getByName(host).hostAddress ?: host }.getOrDefault(host)
    }

    fun buildConfig(node: CustomNode): String? {
        val network = node.net.ifBlank { "tcp" }.lowercase()
        val security = node.security.ifBlank {
            if (node.tls || node.protocol == "vless") "tls" else "none"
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

        val user = JSONObject().put("id", node.password)
        val outbound = JSONObject()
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
            .put("address", resolveHost(node.host))
            .put("port", node.port)
            .put("users", JSONArray().put(user))
        outbound.put("settings", JSONObject().put("vnext", JSONArray().put(vnext)))
        outbound.put("streamSettings", stream)

        val cfg = JSONObject()
        cfg.put("log", JSONObject().put("loglevel", "warning"))
        cfg.put(
            "inbounds",
            JSONArray().put(
                JSONObject()
                    .put("listen", "127.0.0.1")
                    .put("port", PORT)
                    .put("protocol", "socks")
                    .put("settings", JSONObject().put("udp", false).put("auth", "noauth")),
            ),
        )
        cfg.put("outbounds", JSONArray().put(outbound))
        return cfg.toString()
    }
}
