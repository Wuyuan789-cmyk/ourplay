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
