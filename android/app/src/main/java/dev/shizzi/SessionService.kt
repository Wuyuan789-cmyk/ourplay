package dev.shizzi

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import dev.shizzi.adb.AdbAccess
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

class SessionService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val controller = TetherClient()
    private val notification by lazy { SessionNotification(this) }
    private val statusPoller = SessionStatusPoller(scope, controller)

    private val internalState get() = sessionState

    private var isStopping = false
    private var startJob: Job? = null
    private var recoveryJob: Job? = null
    private var generation = 0
    private val sessionLock = Mutex()

    override fun onCreate() {
        super.onCreate()
        controller.onSessionLost = { scope.launch { handleSessionLost() } }
        liveService = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        commandSeq.incrementAndGet()
        val stopping = intent?.action == ACTION_STOP
        val current = internalState.value
        val initialState = when {
            current.isStopping || current.isBusy ||
                current.status == UiStatus.CONNECTED || current.status == UiStatus.PAUSED -> current
            else -> SessionUiState(status = UiStatus.LOADING, isBusy = true, isStopping = stopping)
        }
        startForeground(
            NOTIFICATION_ID,
            notification.build(
                initialState,
                stopping || initialState.isStopping,
            ),
        )
        if (current.isStopping) return START_NOT_STICKY
        isStopping = stopping

        when {
            isStopping -> stopSession()
            else -> startSession()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startSession() {
        if (internalState.value.isBusy) return
        recoveryJob?.cancel()
        recoveryJob = null
        val attempt = ++generation
        internalState.update {
            it.copy(isBusy = true, isStopping = false, status = UiStatus.LOADING, lastError = "", detail = "")
        }

        startJob = scope.launch {
            val outcome = sessionLock.withLock {
                if (attempt != generation) return@launch
                runCatching { controller.start(logging = true) }
            }
            if (attempt != generation) return@launch

            outcome.exceptionOrNull()?.let { failure ->
                SessionLog.error(
                    "start failed in the app process: " +
                        "${failure.javaClass.name}: ${failure.message}",
                )
            }

            internalState.update { current -> current.applyOutcome(outcome).copy(speed = Traffic()) }
            publishState()
            if (internalState.value.status == UiStatus.CONNECTED) followStatus()
            else finishForegroundSession()
        }
    }

    private fun followStatus() {
        val attempt = generation
        var lastInterface = internalState.value.interfaceName
        var lastTraffic = internalState.value.traffic
        var lastSampleMs = android.os.SystemClock.elapsedRealtime()
        var lastClients: Map<String, ClientInfo> = emptyMap()
        statusPoller.follow(
            // 暂停（VPN 掉线）期间继续轮询：等状态回到 CONNECTED 自动恢复
            isConnected = {
                attempt == generation &&
                    (internalState.value.status == UiStatus.CONNECTED ||
                        internalState.value.status == UiStatus.PAUSED)
            },
            onStatus = onStatus@ { outcome ->
                if (attempt != generation) return@onStatus
                val nowMs = android.os.SystemClock.elapsedRealtime()
                internalState.update { current ->
                    val updated = current.applyOutcome(outcome)
                    val speed = if (updated.status == UiStatus.CONNECTED && updated.interfaceName == lastInterface) {
                        Traffic.rate(lastTraffic, updated.traffic, nowMs - lastSampleMs)
                    } else {
                        Traffic()
                    }
                    // 每台设备的速率：与上一次采样按 IP 差分；IP 消失视为刚断开
                    val elapsed = nowMs - lastSampleMs
                    val prev = lastClients
                    val clientSpeeds = updated.clients.associate { it.ip to it }
                    val clients = updated.clients.map { client ->
                        val before = prev[client.ip]
                        if (before == null || elapsed <= 0) client
                        else client.copy(
                            speedUp = ((client.up - before.up).coerceAtLeast(0) * 1000 / elapsed),
                            speedDown = ((client.down - before.down).coerceAtLeast(0) * 1000 / elapsed),
                        )
                    }
                    lastInterface = updated.interfaceName
                    lastTraffic = updated.traffic
                    lastSampleMs = nowMs
                    lastClients = clientSpeeds
                    updated.copy(speed = speed, clients = clients.toImmutableList())
                }
                if (internalState.value.status == UiStatus.READY || internalState.value.status == UiStatus.ERROR) {
                    statusPoller.stop()
                    finishForegroundSession()
                } else publishState()
            },
        )
    }

    private fun finishForegroundSession() {
        if (internalState.value.status == UiStatus.ERROR) {
            publishState()
            stopForeground(STOP_FOREGROUND_DETACH)
        } else stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun stopSession() {
        val stopped = ++generation
        recoveryJob?.cancel()
        recoveryJob = null

        val abandoned = startJob
        startJob = null

        statusPoller.stop()

        internalState.update {
            it.copy(isBusy = true, isStopping = true, status = UiStatus.LOADING, lastError = "")
        }

        publishState()

        scope.launch {
            abandoned?.cancelAndJoin()

            val outcome = sessionLock.withLock {
                val result = runCatching { controller.stop() }
                    .onFailure { SessionLog.error("teardown failed: ${it.message}") }

                controller.unbindAndStopDaemon()
                result
            }

            if (stopped != generation) return@launch
            isStopping = false
            internalState.update { current -> current.applyOutcome(outcome) }

            finishForegroundSession()
        }
    }

    /**
     * shell 进程 / 无线 ADB 链路意外断开：先尝试自动恢复（重新拉起 ADB shell 服务后再次
     * start 共享，对应 V4War 的 ShizukuWatchdog + tryRestoreSessionOnReboundService），
     * 恢复成功无缝回到 CONNECTED；连续失败才走原来的「收尾并报错」。
     */
    private fun handleSessionLost() {
        if (isStopping) return
        if (recoveryJob?.isActive == true) return
        generation++
        startJob?.cancel()
        startJob = null
        statusPoller.stop()
        isStopping = false
        SessionLog.error("shell process died; attempting automatic recovery")

        internalState.update {
            it.copy(
                isBusy = true,
                isStopping = false,
                status = UiStatus.LOADING,
                lastError = "",
                detail = "连接中断，正在自动恢复…",
            )
        }
        publishState()

        recoveryJob?.cancel()
        recoveryJob = scope.launch {
            val attempt = generation
            var recovered = false
            for (round in 1..RECOVERY_ROUNDS) {
                if (attempt != generation) return@launch
                delay(if (round == 1) 600L else 2000L)
                if (attempt != generation) return@launch
                val outcome = runCatching {
                    AdbAccess.ensureService()
                    // 与 startSession/stopSession 共用 sessionLock：恢复与用户点停止并发时
                    // 不会同时有 start/stop 在 shell 侧执行。
                    sessionLock.withLock {
                        if (attempt != generation) return@launch
                        controller.start(logging = true)
                    }
                }
                if (attempt != generation) return@launch
                internalState.update { current -> current.applyOutcome(outcome).copy(speed = Traffic()) }
                if (internalState.value.status == UiStatus.CONNECTED) {
                    recovered = true
                    break
                }
                SessionLog.warn(
                    "session recovery round $round failed: " +
                        (outcome.exceptionOrNull()?.message ?: internalState.value.lastError),
                )
            }
            if (recovered) {
                publishState()
                followStatus()
                SessionLog.info("session recovered automatically")
                return@launch
            }

            SessionLog.error("session recovery failed; dropping the hotspot")
            internalState.update {
                it.copy(
                    isBusy = false,
                    isStopping = false,
                    status = UiStatus.ERROR,
                    interfaceName = "",
                    isVpnBound = false,
                    isVpnBypassed = false,
                    clientCount = 0,
                    traffic = Traffic(),
                    lastError = "Session ended unexpectedly — dropping the hotspot…",
                )
            }
            publishState()
            val problem = runCatching { controller.releaseOrphanedDownstream() }
                .getOrElse { failure -> "teardown failed: ${failure.message}" }

            when (problem) {
                null -> SessionLog.info("orphan recovery: hotspot dropped")
                else -> SessionLog.error("orphan recovery failed: $problem")
            }

            internalState.update { current ->
                current.copy(isBusy = false, isStopping = false, lastError = notification.describeLoss(problem))
            }
            finishForegroundSession()
        }
    }

    private var lastPublishAt = 0L
    private var lastPublishedStatus: UiStatus? = null

    /**
     * 通知刷新限流：状态迁移立即发；稳定 CONNECTED 期间 1s 轮询不再每秒 notify
     * （含 JSON 解析、速率差分、NotificationManager binder 调用），最低间隔 1.5s。
     */
    private fun publishState() {
        val state = internalState.value
        val now = android.os.SystemClock.elapsedRealtime()
        if (state.status == UiStatus.CONNECTED &&
            state.status == lastPublishedStatus &&
            now - lastPublishAt < 1_500L
        ) {
            return
        }
        lastPublishAt = now
        lastPublishedStatus = state.status
        notificationManager().notify(
            NOTIFICATION_ID,
            notification.build(state, isStopping),
        )
    }

    private fun notificationManager(): NotificationManager =
        getSystemService(NotificationManager::class.java)

    override fun onDestroy() {
        controller.onSessionLost = null
        controller.unbind()
        scope.cancel()
        liveService = null
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 1
        private const val RECOVERY_ROUNDS = 3
        const val ACTION_STOP = "dev.shizzi.STOP_SESSION"

        private val commandSeq = AtomicLong(0)

        private val sessionState = MutableStateFlow(SessionUiState())

        val liveState: StateFlow<SessionUiState> = sessionState.asStateFlow()

        private var liveService: SessionService? = null

        val isRunning: Boolean get() = liveService != null

        fun start(context: Context) {
            // 无线共享只走自定义节点路径（手选节点或「自动选优」url-test 组）：
            // 官方节点的隧道是 App 内部专用，共享给热点客户端既拿不到稳定的自定义出口，
            // 也会把官方凭据带出去。
            if (!com.callacat.ourplay.CustomNodeStore.anyActive(context)) {
                sessionState.update {
                    it.copy(
                        status = UiStatus.ERROR,
                        isBusy = false,
                        lastError = "共享仅支持自定义节点，请在节点页选一个自定义节点或开启自动选优",
                    )
                }
                return
            }
            context.startForegroundService(Intent(context, SessionService::class.java))
        }

        fun stop(context: Context) {
            context.startForegroundService(
                Intent(context, SessionService::class.java).setAction(ACTION_STOP),
            )
        }
    }
}
