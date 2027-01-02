package com.callacat.ourplay

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * mihomo REST API 客户端（external-controller 127.0.0.1:[MihomoEngine.API_PORT]）。
 *
 * 只对自定义节点（mihomo）路径有效：官方 Go 内核没有这套接口，调用方需先看
 * [MihomoEngine.isRunning]（或拿到 null 就当作不可用）。
 */
object MihomoApi {

    /** 一条活动连接（/connections 的 connections[] 摘要）。 */
    data class ConnectionUi(
        /** mihomo 的连接 uuid；用于跨轮次合并（上一轮还在、这一轮消失 = 已结束）。 */
        val id: String,
        val host: String,
        val network: String,
        val rule: String,
        val chains: String,
        val download: Long,
        val upload: Long,
    )

    /** 当前活动连接列表；mihomo 未运行或请求失败返回 null。 */
    fun connections(): List<ConnectionUi>? {
        if (!MihomoEngine.isRunning) return null
        val body = get("/connections") ?: return null
        return runCatching {
            val arr = JSONObject(body).optJSONArray("connections") ?: return@runCatching emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val meta = o.optJSONObject("metadata") ?: JSONObject()
                    val host = meta.optString("host").ifBlank {
                        val ip = meta.optString("destinationIP")
                        val port = meta.optString("destinationPort")
                        if (ip.isBlank()) "" else "$ip:$port"
                    }.ifBlank { "（未知目标）" }
                    val chainsArr = o.optJSONArray("chains")
                    val chains = if (chainsArr == null) "" else {
                        (0 until chainsArr.length()).joinToString(" → ") { chainsArr.optString(it) }
                    }
                    add(
                        ConnectionUi(
                            id = o.optString("id"),
                            host = host,
                            network = meta.optString("network").uppercase(),
                            rule = o.optString("rule"),
                            chains = chains,
                            download = o.optLong("download"),
                            upload = o.optLong("upload"),
                        ),
                    )
                }
            }
        }.getOrNull()
    }

    /** 内核内存占用（字节）；取不到返回 null。 */
    fun memoryInuse(): Long? {
        if (!MihomoEngine.isRunning) return null
        val body = get("/memory") ?: return null
        return runCatching { JSONObject(body).optLong("inuse", -1).takeIf { it > 0 } }.getOrNull()
    }

    /** 代理组的成员名（/proxies/{group} 的 all）；取不到返回 null。 */
    fun groupMembers(group: String): List<String>? {
        if (!MihomoEngine.isRunning) return null
        val body = get("/proxies/${pathEncode(group)}") ?: return null
        return runCatching {
            val arr = JSONObject(body).optJSONArray("all") ?: return@runCatching null
            (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
        }.getOrNull()
    }

    /** 某个节点最近一次测速延迟（毫秒，>0）；没测过或失败返回 null。 */
    fun proxyDelay(name: String): Long? {
        if (!MihomoEngine.isRunning) return null
        val body = get("/proxies/${pathEncode(name)}") ?: return null
        return runCatching {
            val history = JSONObject(body).optJSONArray("history") ?: return@runCatching null
            if (history.length() == 0) return@runCatching null
            val last = history.optJSONObject(history.length() - 1) ?: return@runCatching null
            last.optLong("delay", 0).takeIf { it > 0 }
        }.getOrNull()
    }

    /**
     * 选中组内某个节点。url-test 组也认这个选择，但只在它 alive 时优先 ——
     * 节点被测死后内核会自动回退到延迟最低的活节点，不会锁死。
     */
    fun select(group: String, name: String): Boolean {
        if (!MihomoEngine.isRunning) return false
        return put(
            "/proxies/${pathEncode(group)}",
            JSONObject().put("name", name).toString(),
        )
    }

    /** URLEncoder 把空格编成 '+'，放到路径里会被当成字面加号，这里换回 %20。 */
    private fun pathEncode(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun put(path: String, body: String): Boolean = runCatching {
        val conn = URL("http://127.0.0.1:${MihomoEngine.API_PORT}$path").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 2000
            conn.readTimeout = 2000
            conn.requestMethod = "PUT"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            if (MihomoEngine.apiSecret.isNotEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer ${MihomoEngine.apiSecret}")
            }
            conn.outputStream.use { it.write(body.toByteArray()) }
            conn.responseCode in 200..299
        } finally {
            conn.disconnect()
        }
    }.onFailure { android.util.Log.w("MihomoApi", "PUT $path failed: $it") }.getOrDefault(false)

    private fun get(path: String): String? = runCatching {
        val conn = URL("http://127.0.0.1:${MihomoEngine.API_PORT}$path").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 1500
            conn.readTimeout = 1500
            conn.requestMethod = "GET"
            if (MihomoEngine.apiSecret.isNotEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer ${MihomoEngine.apiSecret}")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                android.util.Log.w("MihomoApi", "GET $path -> HTTP $code")
                return@runCatching null
            }
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.onFailure { android.util.Log.w("MihomoApi", "GET $path failed: $it") }.getOrNull()
}
