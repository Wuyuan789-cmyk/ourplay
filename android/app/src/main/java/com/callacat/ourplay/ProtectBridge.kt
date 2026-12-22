package com.callacat.ourplay

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.VpnService
import android.util.Log
import java.io.FileDescriptor
import java.io.FileInputStream
import java.lang.reflect.Modifier

/**
 * 内核出站 socket 的保护通道。
 *
 * 内核（独立进程，同 UID）连到抽象命名空间 Unix socket，用 SCM_RIGHTS 把准备 connect 的
 * fd 发过来；这里调 VpnService.protect(fd) 打上「绕过 VPN」标记后回一个字节，
 * 内核才继续 connect。
 *
 * 为什么不能只靠 addDisallowedApplication：多数 ROM 上它并不阻止本 App 的 socket
 * 进入 TUN，内核拨号会回环到自己的隧道，所有连接挂到超时。
 */
internal class ProtectBridge(private val vpn: VpnService, private val name: String) {
    private var server: LocalServerSocket? = null
    private var thread: Thread? = null

    fun start(): Boolean = runCatching {
        server = LocalServerSocket(name)
        thread = Thread({ loop() }, "ourplay-protect").apply {
            isDaemon = true
            start()
        }
        Log.i(TAG, "保护通道已监听: @$name")
        true
    }.getOrElse {
        Log.w(TAG, "保护通道启动失败: $it")
        false
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
        thread = null
    }

    private fun loop() {
        val s = server ?: return
        while (true) {
            val client = runCatching { s.accept() }.getOrNull() ?: return
            runCatching { serve(client) }
            runCatching { client.close() }
        }
    }

    /** 一条消息带一个 fd；protect 完回 ACK，内核再 connect。 */
    private fun serve(client: LocalSocket) {
        val inp = client.inputStream
        val out = client.outputStream
        val buf = ByteArray(8)
        while (true) {
            val n = runCatching { inp.read(buf) }.getOrElse { -1 }
            if (n < 0) return
            val fds = client.ancillaryFileDescriptors ?: continue
            if (fds.isEmpty()) continue
            for (fd in fds) {
                val raw = fdInt(fd)
                if (raw >= 0) {
                    val ok = runCatching { vpn.protect(raw) }.getOrDefault(false)
                    if (protectLogged < 3) {
                        protectLogged++
                        Log.i(TAG, "protect fd=$raw ok=$ok")
                    }
                    if (!ok) Log.w(TAG, "protect($raw) 返回 false")
                } else {
                    Log.w(TAG, "取 fd 失败")
                }
                // fd 是 SCM_RIGHTS 复制过来的本进程副本，用完全部关掉，避免泄漏
                runCatching { FileInputStream(fd).close() }
            }
            runCatching {
                out.write(1)
                out.flush()
            }
        }
    }

    /** FileDescriptor 里的 int fd。 */
    private fun fdInt(fd: FileDescriptor): Int {
        val fields = FileDescriptor::class.java.declaredFields.filter {
            !Modifier.isStatic(it.modifiers) && it.type == Int::class.javaPrimitiveType
        }
        if (!fdLogged) {
            fdLogged = true
            val dump = fields.joinToString(",") { f ->
                val v = runCatching { f.isAccessible = true; f.getInt(fd) }.getOrDefault(-999)
                "${f.name}=$v"
            }
            Log.i(TAG, "FileDescriptor 字段: $dump")
        }
        // Android 上就是名为 fd 的字段；取不到再退回第一个非负值
        for (f in fields) {
            if (f.name != "fd") continue
            val v = runCatching { f.isAccessible = true; f.getInt(fd) }.getOrDefault(-1)
            if (v >= 0) return v
        }
        for (f in fields) {
            val v = runCatching { f.isAccessible = true; f.getInt(fd) }.getOrDefault(-1)
            if (v >= 0) return v
        }
        return -1
    }

    private var fdLogged = false
    private var protectLogged = 0

    private companion object {
        const val TAG = "ourplay-protect"
    }
}