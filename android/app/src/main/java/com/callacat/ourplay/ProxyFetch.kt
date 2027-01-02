package com.callacat.ourplay

import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * 经 mihomo 混合端口出网的 HTTPS 客户端（自己走 SOCKS5，带用户名密码认证）。
 *
 * 为什么不用 `HttpURLConnection` + HTTP 代理：混合端口现在要认证，HTTPS 请求在 Java 里走的是
 * CONNECT 隧道，自己设的 `Proxy-Authorization` 不会带进 CONNECT，Android 的实现也不会可靠地
 * 回调 `java.net.Authenticator`，结果是 `Failed to authenticate with proxy`。
 * SOCKS5 的认证握手在 RFC 1929 里定义得很死，自己发两帧就完事，不依赖任何实现细节。
 */
object ProxyFetch {

    /** 一次 HTTPS 请求的结果。[elapsedMs] 含建连 + TLS + 响应头，用来当站点延迟。 */
    data class Response(val code: Int, val body: String, val elapsedMs: Long)

    /** 经混合端口取一个 HTTPS URL（只读前 [maxBodyBytes] 字节正文）。失败返回 null。 */
    fun httpsGet(url: String, timeoutMs: Int = 5000, maxBodyBytes: Int = 4096): Response? {
        val target = parse(url) ?: return null
        return runCatching {
            withTunnel(target, timeoutMs) { tls, elapsedMs ->
                val request = buildString {
                    append("GET ${target.path} HTTP/1.1\r\n")
                    append("Host: ${target.host}\r\n")
                    append("User-Agent: ourplay\r\n")
                    append("Accept: */*\r\n")
                    append("Connection: close\r\n\r\n")
                }
                tls.outputStream.write(request.toByteArray())
                tls.outputStream.flush()
                val raw = readUpTo(tls.inputStream, maxBodyBytes + 4096)
                val text = String(raw, Charsets.ISO_8859_1)
                val code = text.lineSequence().firstOrNull()
                    ?.substringAfter(' ')?.substringBefore(' ')?.toIntOrNull() ?: 0
                val body = text.substringAfter("\r\n\r\n", "")
                Response(code, body, elapsedMs)
            }
        }.onFailure { android.util.Log.w(TAG, "httpsGet $url 失败: $it") }.getOrNull()
    }

    /**
     * 经混合端口下载到 [targetBytes] 或超时，返回实测吞吐（bytes/s）。失败返回 0。
     * 只读流不存正文 —— 这里要的是速度，不是内容。
     */
    fun downloadBytesPerSec(url: String, targetBytes: Int, timeoutMs: Int = 6000): Long {
        val target = parse(url) ?: return 0
        return runCatching {
            withTunnel(target, timeoutMs) { tls, _ ->
                val request = buildString {
                    append("GET ${target.path} HTTP/1.1\r\n")
                    append("Host: ${target.host}\r\n")
                    append("User-Agent: ourplay\r\n")
                    append("Accept: */*\r\n")
                    append("Connection: close\r\n\r\n")
                }
                val started = System.nanoTime()
                tls.outputStream.write(request.toByteArray())
                tls.outputStream.flush()
                val input = tls.inputStream
                // 先跳过响应头
                skipHeaders(input)
                var total = 0L
                val buffer = ByteArray(16 * 1024)
                while (total < targetBytes) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                }
                val elapsedMs = ((System.nanoTime() - started) / 1_000_000).coerceAtLeast(1L)
                if (total <= 0) 0L else total * 1000 / elapsedMs
            }
        }.onFailure { android.util.Log.w(TAG, "download $url 失败: $it") }.getOrDefault(0L)
    }

    // ---------------------------------------------------------------- 内部实现

    private data class Target(val host: String, val port: Int, val path: String)

    private fun parse(url: String): Target? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", true)) return null
        val host = uri.host ?: return null
        val port = if (uri.port > 0) uri.port else 443
        val path = (uri.rawPath?.takeIf { it.isNotBlank() } ?: "/") +
            (uri.rawQuery?.let { "?$it" } ?: "")
        return Target(host, port, path)
    }

    /** 建 SOCKS5 隧道 → TLS → 交给 [block]。 */
    private fun <T> withTunnel(
        target: Target,
        timeoutMs: Int,
        block: (SSLSocket, Long) -> T,
    ): T {
        val credentials = MihomoEngine.proxyLogin() ?: throw IOException("mihomo 未运行或没有端口凭据")
        val started = System.nanoTime()
        Socket().use { raw ->
            raw.connect(InetSocketAddress("127.0.0.1", MihomoEngine.MIXED_PORT), timeoutMs)
            raw.soTimeout = timeoutMs
            val out = raw.getOutputStream()
            val input = raw.getInputStream()

            // 只提供「用户名密码」一种方法：混合端口开了 authentication，服务端就会选它
            out.write(byteArrayOf(5, 1, 2))
            out.flush()
            val greeting = readN(input, 2)
            if (greeting[0].toInt() != 5 || greeting[1].toInt() != 2) {
                throw IOException("SOCKS5 未选择用户名密码认证")
            }
            val user = credentials.first.toByteArray(Charsets.UTF_8)
            val pass = credentials.second.toByteArray(Charsets.UTF_8)
            val auth = ByteArray(3 + user.size + pass.size)
            auth[0] = 1
            auth[1] = user.size.toByte()
            user.copyInto(auth, 2)
            auth[2 + user.size] = pass.size.toByte()
            pass.copyInto(auth, 3 + user.size)
            out.write(auth)
            out.flush()
            val authReply = readN(input, 2)
            if (authReply[0].toInt() != 1 || authReply[1].toInt() != 0) {
                throw IOException("SOCKS5 认证失败")
            }

            val hostBytes = target.host.toByteArray(Charsets.US_ASCII)
            val connect = ByteArray(5 + hostBytes.size + 2)
            connect[0] = 5
            connect[1] = 1
            connect[2] = 0
            connect[3] = 3
            connect[4] = hostBytes.size.toByte()
            hostBytes.copyInto(connect, 5)
            connect[5 + hostBytes.size] = (target.port shr 8).toByte()
            connect[6 + hostBytes.size] = (target.port and 0xFF).toByte()
            out.write(connect)
            out.flush()
            val reply = readN(input, 4)
            if (reply[1].toInt() != 0) throw IOException("SOCKS5 CONNECT 被拒（${reply[1]}）")
            val addrLen = when (reply[3].toInt() and 0xFF) {
                1 -> 4
                4 -> 16
                3 -> readN(input, 1)[0].toInt() and 0xFF
                else -> throw IOException("SOCKS5 返回了未知地址类型")
            }
            readN(input, addrLen + 2)

            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val tls = factory.createSocket(raw, target.host, target.port, true) as SSLSocket
            tls.soTimeout = timeoutMs
            tls.startHandshake()
            val elapsedMs = ((System.nanoTime() - started) / 1_000_000).coerceAtLeast(1L)
            return block(tls, elapsedMs)
        }
    }

    private fun readN(input: InputStream, count: Int): ByteArray {
        val buffer = ByteArray(count)
        var got = 0
        while (got < count) {
            val read = input.read(buffer, got, count - got)
            if (read < 0) throw IOException("SOCKS5 连接被对端关闭")
            got += read
        }
        return buffer
    }

    private fun readUpTo(input: InputStream, limit: Int): ByteArray {
        val buffer = ByteArray(limit)
        var total = 0
        while (total < limit) {
            val read = input.read(buffer, total, limit - total)
            if (read <= 0) break
            total += read
        }
        return buffer.copyOf(total)
    }

    /** 读到 \r\n\r\n 为止（响应头结束），正文从下一字节开始。 */
    private fun skipHeaders(input: InputStream) {
        var state = 0
        while (true) {
            val b = input.read()
            if (b < 0) throw IOException("响应头被截断")
            state = when {
                b == '\r'.code && (state == 0 || state == 2) -> state + 1
                b == '\n'.code && (state == 1 || state == 3) -> state + 1
                b == '\r'.code -> 1
                else -> 0
            }
            if (state == 4) return
        }
    }

    private const val TAG = "ourplay-mihomo"
}
