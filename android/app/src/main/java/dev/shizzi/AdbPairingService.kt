package dev.shizzi

import com.callacat.ourplay.R

import android.app.*
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import android.os.Build
import dev.shizzi.adb.AdbAccess
import dev.shizzi.adb.AdbDiscovery
import dev.shizzi.adb.ShellProtocol
import dev.shizzi.adb.PairingSession
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PairingUiState(
    val active: Boolean = false,
    val port: Int = 0,
    val revision: Long = 0,
    val busy: Boolean = false,
    val finished: Boolean = false,
    val status: String = "无线调试 → 使用配对码配对设备",
)

class AdbPairingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var browser: AdbDiscovery? = null
    private var connectBrowser: AdbDiscovery? = null
    @Volatile
    private var discoveredConnectPort: Int = 0
    private var endpoint = PairingSession(java.security.SecureRandom().nextLong())
    private val savedEndpoint get() = getSharedPreferences("adb_pairing_notification", MODE_PRIVATE)
    private var pairing = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == CANCEL) {
            // 直接收尾：先 startForeground 再 stopSelf 会在部分 ROM 上把通知留在通知栏
            stopSelf()
            return START_NOT_STICKY
        }
        val code = intent?.getStringExtra(CODE)
        if (browser == null) {
            // Shizuku keeps the discovered port in its reply PendingIntent so a service
            // recreation does not lose it. Also validate our persisted revision and age.
            if (intent?.action == REPLY) {
                val revision = intent.getLongExtra(REVISION, Long.MIN_VALUE)
                val port = intent.getIntExtra(PORT, 0)
                val age = System.currentTimeMillis() - savedEndpoint.getLong("time", 0)
                if (port in 1..65535 && revision == savedEndpoint.getLong("revision", Long.MIN_VALUE)
                    && port == savedEndpoint.getInt("port", 0) && age in 0L..300000L) {
                    endpoint = PairingSession(revision - 1).also { it.discovered(port) }
                }
            }
            ui.value = PairingUiState(
                active = true,
                port = endpoint.port,
                revision = endpoint.revision,
                busy = code != null,
                status = if (code != null) "正在配对…" else ui.value.status,
            )
            // Pre-generate RSA identity and discover ADB connect port while the user types the code.
            AdbAccess.prewarmIdentity()
            startForeground(ID, notification(ui.value.status))
            startPairingDiscovery()
            connectBrowser = AdbDiscovery(this, AdbDiscovery.CONNECT) { discovered ->
                if (discovered in 1..65535) discoveredConnectPort = discovered
            }.also { it.start() }
            scope.launch {
                delay(300000)
                while (pairing) delay(1000)
                if (!ui.value.finished) stopSelf()
            }
        } else {
            if (code != null && !pairing && !ui.value.finished) {
                ui.value = ui.value.copy(busy = true, status = "正在配对…")
            }
            startForeground(ID, notification(ui.value.status))
        }
        if (code != null) submitCode(code, intent?.getIntExtra(PORT, 0) ?: 0, intent?.getLongExtra(REVISION, Long.MIN_VALUE) ?: Long.MIN_VALUE)
        return START_NOT_STICKY
    }

    private fun startPairingDiscovery() {
        browser?.close()
        browser = AdbDiscovery(this, AdbDiscovery.PAIRING) { onPairingPort(it) }.also { it.start() }
    }

    private fun onPairingPort(discovered: Int) {
        val previous = endpoint.port
        if (discovered == previous) return
        endpoint.discovered(discovered)
        savedEndpoint.edit().putInt("port", endpoint.port).putLong("revision", endpoint.revision)
            .putLong("time", System.currentTimeMillis()).apply()
        update(ui.value.copy(port = discovered, revision = endpoint.revision, status = if (pairing) ui.value.status
            else if (discovered == 0 && previous != 0) "配对窗口已关闭；请点「重新分屏」再输新码"
            else if (discovered == 0) "无线调试 →「使用配对码配对设备」"
            else "已发现配对窗口：输入 6 位配对码"),
            alert = discovered != 0 && !pairing)
    }

    // 系统每次打开配对窗口都换端口，而 Nsd 对同名服务（newInCache: false）不再回调 onServiceFound，
    // 旧端口会一直 ECONNREFUSED：配对失败后重新注册发现监听，重新解析当前端口。
    private fun scheduleRediscover() {
        browser?.close()
        browser = null
        scope.launch {
            delay(500)
            if (browser == null && ui.value.active) startPairingDiscovery()
        }
    }

    private fun submitCode(code: String, manualPort: Int, revision: Long) {
        if (pairing || ui.value.finished) return
        val checked = runCatching { ShellProtocol.pairingCode(code) }.getOrNull()
        if (checked == null) { update(ui.value.copy(busy = false, status = "请输入 6 位配对码")); return }
        val selected = endpoint.endpoint(revision, manualPort)
        if (selected == null) {
            update(ui.value.copy(busy = false, status = if (revision != endpoint.revision) "配对码已失效；请输入系统窗口的新码"
                else "未发现配对窗口；请点「重新分屏」"))
            return
        }
        pairing = true
        update(ui.value.copy(busy = true, status = "正在配对…"))
        scope.launch {
            var accepted = false
            val preferredConnect = discoveredConnectPort.takeIf { it in 1..65535 }
            val result = runCatching {
                AdbAccess.pair(selected, checked, preferredConnectPort = preferredConnect) {
                    accepted = true
                    scope.launch {
                        if (!ui.value.finished) {
                            update(ui.value.copy(busy = true, status = "配对成功，正在启动服务…"))
                        }
                    }
                }
            }
            result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            pairing = false
            if (result.isSuccess || accepted) {
                update(ui.value.copy(busy = false, finished = true,
                    status = if (AdbAccess.state.value.connected) "已配对并连接" else "已配对；请开启无线调试后连接"))
                delay(800)
                stopSelf()
            } else {
                update(ui.value.copy(busy = false, status = AdbAccess.state.value.error.ifBlank { "配对失败；请重新输入当前码" }))
                scheduleRediscover()
            }
        }
    }

    private fun update(value: PairingUiState, alert: Boolean = false) {
        ui.value = value
        getSystemService(NotificationManager::class.java).notify(ID, notification(value.status, alert))
    }

    private fun notification(status: String, alert: Boolean = false): Notification {
        prepareNotifications(this)
        val ready = ui.value.port > 0 && !ui.value.busy && !ui.value.finished
        val cancel = PendingIntent.getService(this, 42, Intent(this, AdbPairingService::class.java).setAction(CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        // 分屏不可用（ROM 拦截/用户没开后台弹出界面）时的备选输入通道：通知栏 RemoteInput 直接回码。
        // PendingIntent 必须可变（系统要往里填 RemoteInput 结果），并把 revision/port 烤进去：
        // 服务被杀后凭通知回复时，onStartCommand 靠这两个 extras 从 savedEndpoint 恢复配对端口。
        val reply: Notification.Action? = if (ready) {
            val intent = Intent(this, AdbPairingService::class.java)
                .setAction(REPLY)
                .putExtra(REVISION, ui.value.revision)
                .putExtra(PORT, ui.value.port)
            val pi = PendingIntent.getService(this, 43, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            Notification.Action.Builder(null, "输入配对码", pi)
                .addRemoteInput(RemoteInput.Builder(CODE).setLabel("6 位配对码").build())
                .setAllowGeneratedReplies(false)
                .build()
        } else {
            null
        }
        val builder = Notification.Builder(this, SEARCH_CHANNEL)
            .setSmallIcon(com.callacat.ourplay.Appearance.statIconRes(this))
            .setContentTitle(when { ui.value.finished -> "已配对"; ui.value.busy -> "配对中"; ready -> "等待输入配对码"; else -> "等待配对窗口" })
            .setContentText(status)
            .setStyle(Notification.BigTextStyle().bigText(
                if (ready) status + "\n在本应用里输入 6 位配对码" else status))
            .setOngoing(true).setShowWhen(false).setOnlyAlertOnce(!alert).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setLocalOnly(true).setAllowSystemGeneratedContextualActions(false)
        if (Build.VERSION.SDK_INT >= 31) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        reply?.let { builder.addAction(it) }
        return builder.addAction(Notification.Action.Builder(null, "取消", cancel).build()).build()
    }

    override fun onDestroy() {
        browser?.close()
        connectBrowser?.close()
        savedEndpoint.edit().clear().apply()
        scope.cancel()
        ui.value = ui.value.copy(active = false, busy = false, port = 0)
        // 服务结束时必须显式撤掉前台通知：部分 ROM（MIUI/ColorOS）在 stopSelf 后仍把通知留在通知栏
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        runCatching { getSystemService(NotificationManager::class.java).cancel(ID) }
        super.onDestroy()
    }

    companion object {
        private const val SEARCH_CHANNEL = "adb-pairing-search"
        private const val ID = 41
        private const val CODE = "pairing_code"
        private const val PORT = "pairing_port"
        private const val REVISION = "pairing_revision"
        private const val REPLY = "app.vpnshare.PAIR_REPLY"
        private const val CANCEL = "app.vpnshare.PAIR_CANCEL"
        private val ui = MutableStateFlow(PairingUiState())
        val state = ui.asStateFlow()
        fun start(context: Context) { context.startForegroundService(Intent(context, AdbPairingService::class.java)) }

        /** 停掉配对服务并清掉通知栏里的配对通知（重新配对/放弃配对时调用）。 */
        fun cancel(context: Context) {
            runCatching { context.startService(Intent(context, AdbPairingService::class.java).setAction(CANCEL)) }
            runCatching { context.stopService(Intent(context, AdbPairingService::class.java)) }
            runCatching {
                context.getSystemService(NotificationManager::class.java).cancel(ID)
            }
            ui.value = PairingUiState()
        }
        fun submit(context: Context, code: String, port: Int = 0) {
            context.startService(Intent(context, AdbPairingService::class.java).setAction(REPLY).putExtra(CODE, code).putExtra(PORT, port).putExtra(REVISION, ui.value.revision))
        }
        fun prepareNotifications(context: Context) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(SEARCH_CHANNEL, "配对状态", NotificationManager.IMPORTANCE_LOW)
                    .apply { setShowBadge(false) },
            )
        }
    }
}
