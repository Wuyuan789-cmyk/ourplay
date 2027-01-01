package com.callacat.ourplay

import android.util.Log
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL

/**
 * 自动选优的带宽复选。
 *
 * url-test 只测「连得上」的耗时，看不到「扛不扛得住」——17:53 那次共享就是被一个
 * 271ms、实际吞吐只有几 KB/s 的节点拖死的。这里在启动后按延迟取前几个候选，
 * 各自经混合端口实测下载吞吐，把最能跑的那个固定进组。
 *
 * 固定在 url-test 组里是安全的：mihomo 的 fast() 只在选中节点 alive 时优先它，
 * 节点一旦被测死会自动回退到延迟最低的活节点。
 */
object AutoNodePicker {

    private const val TAG = "ourplay-mihomo"
    private const val GROUP = "PROXY"
    private const val DOWNLOAD_URL = "https://speed.cloudflare.com/__down?bytes=262144"
    private const val TARGET_BYTES = 262_144
    private const val CANDIDATES = 3

    /**
     * 等首轮健康检查出结果（最多 [waitMs]），再按延迟取前 [CANDIDATES] 个做吞吐实测。
     * 返回最终固定的节点名；任何一步拿不到就返回 null（保持 url-test 原本的选择）。
     */
    fun awaitAndPick(waitMs: Long = 30_000, quorum: Int = 3): String? {
        val deadline = System.currentTimeMillis() + waitMs
        while (System.currentTimeMillis() < deadline) {
            if (!MihomoEngine.isRunning) return null
            val members = MihomoApi.groupMembers(GROUP) ?: return null
            val tested = members.count { MihomoApi.proxyDelay(it) != null }
            if (tested >= quorum) break
            runCatching { Thread.sleep(1000) }.onFailure { return null }
        }
        return pickBest()
    }

    private fun pickBest(): String? {
        val members = MihomoApi.groupMembers(GROUP) ?: return null
        val ranked = members
            .mapNotNull { name -> MihomoApi.proxyDelay(name)?.let { name to it } }
            .sortedBy { it.second }
        if (ranked.isEmpty()) return null

        val candidates = ranked.take(CANDIDATES)
        var bestName: String? = null
        var bestSpeed = 0L
        for ((name, delay) in candidates) {
            if (!MihomoApi.select(GROUP, name)) continue
            val speed = measureBytesPerSec()
            Log.i(TAG, "带宽复选: $name 延迟 ${delay}ms，256KB 实测 ${speed / 1024} KB/s")
            if (speed > bestSpeed) {
                bestSpeed = speed
                bestName = name
            }
        }

        // 全部测不出来时回到延迟最低的那个，别把组留在最后一个候选上
        val chosen = bestName ?: candidates.first().first
        MihomoApi.select(GROUP, chosen)
        Log.i(TAG, "带宽复选选定 $chosen（${bestSpeed / 1024} KB/s）")
        return chosen
    }

    /** 经混合端口下载 256KB 的实测吞吐（bytes/s）；失败返回 0。 */
    private fun measureBytesPerSec(): Long {
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", MihomoEngine.MIXED_PORT))
        val conn = runCatching { URL(DOWNLOAD_URL).openConnection(proxy) as HttpURLConnection }
            .getOrNull() ?: return 0
        conn.connectTimeout = 6000
        conn.readTimeout = 6000
        MihomoEngine.proxyAuthHeader?.let { conn.setRequestProperty("Proxy-Authorization", it) }
        return try {
            if (conn.responseCode !in 200..299) return 0
            val start = System.nanoTime()
            var total = 0L
            conn.inputStream.use { input ->
                val buffer = ByteArray(16 * 1024)
                while (total < TARGET_BYTES) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                }
            }
            if (total <= 0) return 0
            val elapsedMs = ((System.nanoTime() - start) / 1_000_000).coerceAtLeast(1)
            total * 1000 / elapsedMs
        } catch (e: Throwable) {
            Log.d(TAG, "带宽复选: 下载失败 $e")
            0
        } finally {
            runCatching { conn.disconnect() }
        }
    }
}
