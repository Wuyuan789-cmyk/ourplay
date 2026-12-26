package dev.shizzi.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Collections
import kotlin.coroutines.resume

@Suppress("DEPRECATION")
class AdbDiscovery(context: Context, private val type: String, private val onPort: (Int) -> Unit) : Closeable {
    private val manager = context.getSystemService(NsdManager::class.java)
    private val callbacks = Handler(Looper.getMainLooper())
    private val pending = java.util.ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var selected: String? = null
    @Volatile private var active = false
    private val listener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) {
            if (!active) runCatching { manager.stopServiceDiscovery(this) }
        }
        override fun onDiscoveryStopped(serviceType: String) = Unit
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        override fun onServiceLost(info: NsdServiceInfo) {
            callbacks.post { if (active && selected == info.serviceName) { selected = null; onPort(0) } }
        }
        override fun onServiceFound(info: NsdServiceInfo) {
            callbacks.post {
                if (active && pending.none { it.serviceName == info.serviceName } && pending.size < 32) {
                    pending.add(info)
                    resolveNext()
                }
            }
        }
    }

    private var resolveToken = 0

    private fun resolveNext() {
        if (!active || resolving || pending.isEmpty()) return
        resolving = true
        val info = pending.remove()
        val token = ++resolveToken
        val timeout = Runnable {
            if (active && resolving && resolveToken == token) { resolving = false; resolveNext() }
        }
        callbacks.postDelayed(timeout, 3000L)
        runCatching {
            manager.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    callbacks.post {
                        if (resolveToken != token) return@post
                        callbacks.removeCallbacks(timeout)
                        resolving = false; resolveNext()
                    }
                }
                override fun onServiceResolved(info: NsdServiceInfo) {
                    val local = isLocalAddress(info.host)
                    val port = info.port
                    val serviceName = info.serviceName
                    callbacks.post {
                        if (resolveToken != token) return@post
                        callbacks.removeCallbacks(timeout)
                        resolving = false
                        if (active && local && port in 1..65535) { selected = serviceName; onPort(port) }
                        resolveNext()
                    }
                }
            })
        }.onFailure {
            callbacks.removeCallbacks(timeout)
            resolving = false
            resolveNext()
        }
    }

    fun start() {
        if (active) return
        active = true
        callbacks.post {
            if (active) runCatching { manager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }
                .onFailure { active = false }
        }
    }

    override fun close() {
        if (!active) return
        active = false
        callbacks.post {
            pending.clear()
            runCatching { manager.stopServiceDiscovery(listener) }
        }
    }

    companion object {
        const val CONNECT = "_adb-tls-connect._tcp."
        const val PAIRING = "_adb-tls-pairing._tcp."

        private fun isLocalAddress(address: InetAddress?): Boolean {
            if (address == null) return false
            if (address.isLoopbackAddress) return true
            return runCatching {
                Collections.list(NetworkInterface.getNetworkInterfaces()).any { network ->
                    Collections.list(network.inetAddresses).any { it.address.contentEquals(address.address) }
                }
            }.getOrDefault(false)
        }

        suspend fun awaitPort(context: Context, type: String, timeoutMillis: Long, excludedPorts: Set<Int> = emptySet()): Int {
            val found = withTimeoutOrNull(timeoutMillis) {
                suspendCancellableCoroutine<Int> { continuation ->
                    lateinit var discovery: AdbDiscovery
                    discovery = AdbDiscovery(context, type) { port ->
                        if (port in 1..65535 && port !in excludedPorts && continuation.isActive) {
                            discovery.close()
                            continuation.resume(port)
                        }
                    }
                    continuation.invokeOnCancellation { discovery.close() }
                    try {
                        discovery.start()
                    } catch (failure: Throwable) {
                        discovery.close()
                        if (continuation.isActive) continuation.cancel(failure)
                    }
                }
            }
            return found ?: error("未发现无线调试端口；请开启无线调试")
        }
    }
}
