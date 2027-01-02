package com.callacat.ourplay

import android.util.Log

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
        val picked = pickBest()
        // 拿不到候选（节点全挂/API 不通）时不能再让 UI 等下去：放行，让探测自己失败重试
        if (picked == null) MihomoEngine.markWarm()
        return picked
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
        // 选完节点才算预热完成：此前的 UI 探测会打到 proxies[0]（可能是死节点）
        MihomoEngine.markWarm()
        return chosen
    }

    /** 经混合端口下载 256KB 的实测吞吐（bytes/s）；失败返回 0。 */
    private fun measureBytesPerSec(): Long =
        ProxyFetch.downloadBytesPerSec(DOWNLOAD_URL, TARGET_BYTES)
}
