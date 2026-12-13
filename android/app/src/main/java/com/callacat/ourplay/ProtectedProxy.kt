package com.callacat.ourplay

import android.net.VpnService
import android.util.Log
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * 受保护出口代理（方案 A 的核心机制）。
 *
 * Android 上 VPN 应用自身的流量（含同 UID 的 Go 内核子进程）无法通过
 * addDisallowedApplication / 反向白名单排除；主流客户端的做法是 `VpnService.protect(fd)`
 * 逐个 socket 放行。内核是独立进程拿不到 protect，因此：
 *
 *   内核 → TCP 拨到本机 127.0.0.1:<port>（loopback 永远不进 VPN）
 *        → 本类对真正的上游 socket 调 protect() 后 connect，再双向转发
 *
 * 行协议：客户端发 `CONNECT <host>:<port>\n`，代理回 `OK\n` 或 `ERR\n`。
 * 内核侧对应实现见 dialproxy.go（OURPLAY_UPSTREAM_PROXY）。
 */
class ProtectedProxy(private val vpn: VpnService) {
    private companion object {
        const val TAG = "ourplay-proxy"
    }

    private var server: ServerSocket? = null

    @Volatile
    private var running = false

    /** 监听端口；0 表示未启动。 */
    @Volatile
    var port: Int = 0
        private set

    @Synchronized
    fun start(): Int {
        stop()
        val s = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        server = s
        port = s.localPort
        running = true
        Thread({ acceptLoop() }, "ourplay-proxy").apply { isDaemon = true }.start()
        return port
    }

    @Synchronized
    fun stop() {
        running = false
        runCatching { server?.close() }
        server = null
        port = 0
    }

    private fun acceptLoop() {
        while (running) {
            val client = runCatching { server?.accept() }.getOrNull() ?: break
            Thread({ handle(client) }, "ourplay-proxy-conn").apply { isDaemon = true }.start()
        }
    }

    private fun handle(client: Socket) {
        var up: Socket? = null
        try {
            client.tcpNoDelay = true
            val header = readLine(client.getInputStream()) ?: return
            val target = header.removePrefix("CONNECT ").trim()
            val host = target.substringBeforeLast(':')
            val tport = target.substringAfterLast(':').toIntOrNull() ?: run {
                client.getOutputStream().write("ERR\n".toByteArray())
                return
            }
            up = Socket()
            // 关键一步：protect 之后这个 socket 不再经过本 App 的 TUN
            if (!vpn.protect(up)) {
                Log.w(TAG, "protect() 返回 false，上游可能仍走隧道")
            }
            up.tcpNoDelay = true
            // 超时必须明显小于内核等待时间（dialproxy.go: 8s），否则内核先判「无响应」，
            // 表现为大量「本地出口代理无响应: i/o timeout」
            up.connect(InetSocketAddress(host, tport), 3500)
            client.getOutputStream().write("OK\n".toByteArray())
            client.getOutputStream().flush()
            val upstream = up
            Thread({ pipe(upstream, client) }, "ourplay-proxy-down").apply { isDaemon = true }.start()
            pipe(client, upstream)
        } catch (e: Throwable) {
            Log.d(TAG, "proxy conn failed: $e")
            // 回 ERR + 原因分类，内核日志里能直接看出是超时/拒绝/DNS 失败
            val reason = when {
                e is java.net.SocketTimeoutException -> "timeout"
                e is java.net.ConnectException -> "refused"
                e is java.net.UnknownHostException -> "dns"
                e is java.net.NoRouteToHostException -> "noroute"
                else -> e.javaClass.simpleName.lowercase()
            }
            runCatching { client.getOutputStream().write("ERR $reason\n".toByteArray()) }
        } finally {
            runCatching { up?.close() }
            runCatching { client.close() }
        }
    }

    private fun pipe(from: Socket, to: Socket) {
        try {
            val buf = ByteArray(16 * 1024)
            val inp = from.getInputStream()
            val out = to.getOutputStream()
            while (true) {
                val n = inp.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                out.flush()
            }
        } catch (_: Throwable) {
            // 任一端关闭即结束
        } finally {
            runCatching { to.shutdownOutput() }
            runCatching { from.close() }
        }
    }

    /** 逐字节读到 '\n'：不能用 BufferedReader（会吞掉后续数据）。 */
    private fun readLine(inp: InputStream): String? {
        val sb = StringBuilder()
        while (sb.length < 256) {
            val b = inp.read()
            if (b < 0) return null
            if (b == '\n'.code) return sb.toString()
            sb.append(b.toChar())
        }
        return null
    }
}
