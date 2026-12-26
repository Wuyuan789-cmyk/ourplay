package dev.shizzi

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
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
import kotlinx.coroutines.launch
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
            current.isStopping || current.isBusy || current.status == UiStatus.CONNECTED -> current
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
            isConnected = { attempt == generation && internalState.value.status == UiStatus.CONNECTED },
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
                    updated.copy(speed = speed, clients = clients)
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

    private fun handleSessionLost() {
        generation++
        startJob?.cancel()
        startJob = null
        statusPoller.stop()

        isStopping = false
        SessionLog.error("shell process died; recovering any downstream it left up")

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

        scope.launch {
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

    private fun publishState() {
        notificationManager().notify(
            NOTIFICATION_ID,
            notification.build(internalState.value, isStopping),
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
        const val ACTION_STOP = "dev.shizzi.STOP_SESSION"

        private val commandSeq = AtomicLong(0)

        private val sessionState = MutableStateFlow(SessionUiState())

        val liveState: StateFlow<SessionUiState> = sessionState.asStateFlow()

        private var liveService: SessionService? = null

        val isRunning: Boolean get() = liveService != null

        fun start(context: Context) {
            // 无线共享只走自定义节点：官方节点的隧道是 App 内部专用，
            // 共享给热点客户端既拿不到稳定的自定义出口，也会把官方凭据带出去。
            if (com.callacat.ourplay.CustomNodeStore.selected(context) == null) {
                sessionState.update {
                    it.copy(
                        status = UiStatus.ERROR,
                        isBusy = false,
                        lastError = "共享仅支持自定义节点，请在节点页选一个自定义节点",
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
