package dev.shizzi

import androidx.compose.runtime.Immutable
import dev.shizzi.adb.AdbAccess
import dev.shizzi.adb.ShellRpc
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.*
import org.json.JSONObject

enum class UiStatus { READY, LOADING, CONNECTED, PAUSED, ERROR }

/** 一台接入热点的客户端：datapath 统计的流量 + ARP 表里的 MAC。 */
@Immutable
data class ClientInfo(
    val ip: String,
    val mac: String,
    val up: Long,
    val down: Long,
    val idleMs: Long,
    val speedUp: Long = 0,
    val speedDown: Long = 0,
    /** mDNS 听到的设备名（如 Johns-iPhone）；Android 客户端不播 mDNS 时为空。 */
    val hostname: String = "",
)

/**
 * 共享会话的 UI 状态（每秒由轮询刷新）。
 *
 * `@Immutable` + [ImmutableList] 是给 Compose 的稳定性承诺：Kotlin 1.9 没有 strong skipping，
 * 参数里带 `List` 会被判成不稳定，父级一重组这个状态的所有消费者就跟着重组。
 */
@Immutable
data class SessionUiState(
    val status: UiStatus = UiStatus.READY,
    val isBusy: Boolean = false,
    val detail: String = "",
    val interfaceName: String = "",
    val lastError: String = "",
    val isVpnBound: Boolean = false,
    val isVpnBypassed: Boolean = false,

    val clientCount: Int = 0,
    val clients: ImmutableList<ClientInfo> = persistentListOf(),

    val traffic: Traffic = Traffic(),
    val speed: Traffic = Traffic(),
    val isStopping: Boolean = false,
)

/** 解析 status JSON 里的 clients 数组。 */
fun parseClients(json: String?): ImmutableList<ClientInfo> {
    if (json.isNullOrBlank()) return persistentListOf()
    val entries = runCatching { org.json.JSONArray(json) }.getOrNull() ?: return persistentListOf()
    val result = mutableListOf<ClientInfo>()
    for (i in 0 until entries.length()) {
        val entry = entries.optJSONObject(i) ?: continue
        val ip = entry.optString("ip")
        if (ip.isBlank()) continue
        result += ClientInfo(
            ip = ip,
            mac = entry.optString("mac").takeIf { it != "null" }.orEmpty(),
            hostname = entry.optString("hostname").takeIf { it != "null" }.orEmpty(),
            up = entry.optLong("up"),
            down = entry.optLong("down"),
            idleMs = entry.optLong("idleMs"),
        )
    }
    return result.toImmutableList()
}

fun SessionUiState.applyOutcome(outcome: Result<String>): SessionUiState {
    val failure = outcome.exceptionOrNull()
    if (failure != null) {
        return copy(
            isBusy = false,
            isStopping = false,
            status = UiStatus.ERROR,
            lastError = "${failure.javaClass.simpleName}: ${failure.message}",

            interfaceName = "",
            isVpnBound = false,
            isVpnBypassed = false,
            clientCount = 0,
            clients = persistentListOf(),
            traffic = Traffic(),
            speed = Traffic(),
        )
    }

    val parsed = runCatching { JSONObject(outcome.getOrDefault("{}")) }.getOrNull()
    val sessionState = parsed?.optString("state").orEmpty()
    val sessionDetail = parsed?.optString("detail").orEmpty()
    val nextStatus = statusFor(sessionState)

    return copy(
        isBusy = false,
        isStopping = false,
        status = nextStatus,
        detail = sessionDetail,
        interfaceName = parsed?.optString("interface").orEmpty().takeIf { it != "null" }.orEmpty(),
        lastError = if (sessionState == "ERROR") sessionDetail else "",

        isVpnBound = parsed?.optBoolean("isVpnBound") == true,
        isVpnBypassed = parsed?.optBoolean("isVpnBypassed") == true,
        clientCount = parsed?.optInt("clientCount") ?: 0,
        clients = if (nextStatus == UiStatus.CONNECTED) parseClients(parsed?.optString("clients")) else persistentListOf(),
        traffic = Traffic(
            up = parsed?.optLong("bytesUp") ?: 0,
            down = parsed?.optLong("bytesDown") ?: 0,
        ),
        speed = if (nextStatus == UiStatus.CONNECTED) speed else Traffic(),
    )
}

private fun statusFor(sessionState: String): UiStatus = when (sessionState) {
    "ACTIVE" -> UiStatus.CONNECTED
    "PAUSED" -> UiStatus.PAUSED
    "ERROR" -> UiStatus.ERROR
    "STARTING" -> UiStatus.LOADING
    else -> UiStatus.READY
}

class TetherClient {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    var onSessionLost: (() -> Unit)? = null

    private suspend fun call(op: String, args: JSONObject = JSONObject()): String = withContext(Dispatchers.IO) {
        AdbAccess.ensureService()
        try { ShellRpc.callCancellable(op, args).getString("result") }
        catch (cancelled: CancellationException) {
            throw cancelled
        }
        catch (failure: Exception) {
            if (!AdbAccess.probe()) onSessionLost?.invoke()
            throw failure
        }
    }
    suspend fun start(logging: Boolean = true) = call("start", JSONObject().put("logging", logging))
    suspend fun stop() = call("stop")
    suspend fun releaseOrphanedDownstream(): String? = runCatching { call("stop") }.exceptionOrNull()?.message
    suspend fun status() = call("status")
    // Keep the shell helper available when the UI or foreground service restarts.
    fun unbind() { scope.coroutineContext.cancelChildren() }
    fun unbindAndStopDaemon() = unbind()
}
