package dev.shizzi

import android.content.Context
import android.os.Build
import android.util.Log

class TetherService(private val context: Context) {

    private val shellContext: Context by lazy { asShellContext(context) }
    @Volatile
    private var activeSession: TetherSession? = null
    private val session: TetherSession by lazy { TetherSession(shellContext).also { activeSession = it } }
    private val compatibility: CompatibilityCheck by lazy { CompatibilityCheck(shellContext) }

    init {
        liveInstance = this
    }

    fun requestStop() {
        activeSession?.requestStop()
    }

    fun getContractVersion(): Int = CONTRACT_VERSION

    fun start(logging: Boolean): String {
        SessionLog.setEnabled(logging)
        return runCatching { session.start(VpnMode.ALWAYS) }
            .getOrElse { failure -> sessionError("start", failure) }
    }

    fun stop(): String =
        runCatching { session.stop() }
            .getOrElse { failure -> sessionError("stop", failure) }

    fun getStatus(): String =
        runCatching { session.status() }
            .getOrElse { failure -> sessionError("getStatus", failure) }

    /**
     * 系统在 Wi-Fi 网络变化（STA 重连/换频段）时会自动关闭无线调试
     * （AdbDebuggingManager: "Detected wifi network change. Disabling adbwifi."）。
     * 共享会话进行中 shell 进程还活着（RPC 走 loopback，不依赖 ADB），把开关写回 1，
     * 系统 AdbSettingsObserver 会重新拉起 adbd wifi；app 侧观察者随后自动重连。
     */
    fun enableWirelessDebugging(): String =
        runCatching {
            val resolver = shellContext.contentResolver
            val already = android.provider.Settings.Global.getInt(resolver, "adb_wifi_enabled", 0) == 1
            val ok = already || android.provider.Settings.Global.putInt(resolver, "adb_wifi_enabled", 1)
            org.json.JSONObject().put("enabled", ok).toString()
        }.getOrElse { failure -> errorReport("enableWirelessDebugging", failure) }

    fun checkCompatibility(): String =
        runCatching { compatibility.run().toJson() }
            .getOrElse { failure -> errorReport("checkCompatibility", failure) }

    private fun sessionError(operation: String, failure: Throwable): String {
        Log.e(TAG, "$operation failed", failure)
        return org.json.JSONObject().apply {
            put("state", SessionState.ERROR.name)
            put("detail", "$operation: ${failure.javaClass.simpleName}: ${failure.message}")
        }.toString()
    }

    private fun errorReport(operation: String, failure: Throwable): String {
        Log.e(TAG, "$operation failed", failure)
        return org.json.JSONObject().apply {
            put("verdict", "ERROR")
            put("operation", operation)
            put("error", "${failure.javaClass.name}: ${failure.message}")
            put("stackTrace", failure.stackTraceToString().take(STACK_TRACE_CHARS))
        }.toString(2)
    }

    companion object {

        val CONTRACT_VERSION = com.callacat.ourplay.BuildConfig.SERVICE_BUILD_ID

        @Suppress("unused")
        @JvmStatic
        private var liveInstance: TetherService? = null

        private const val TAG = "TetherService"
        private const val STACK_TRACE_CHARS = 4000

        private const val SHELL_PACKAGE = "com.android.shell"

        private fun asShellContext(context: Context): Context {
            val rebased = runCatching { context.createPackageContext(SHELL_PACKAGE, 0) }
                .getOrElse { failure ->
                    throw IllegalStateException(
                        "asShellContext: could not rebase context (package=" +
                            "${context.packageName}) onto $SHELL_PACKAGE",
                        failure,
                    )
                }
            forceOpPackageName(rebased)
            return rebased
        }

        private fun forceOpPackageName(context: Context) {
            runCatching {
                when {
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                        rebaseAttributionSource(context)

                    else -> rebaseOpPackageName(context)
                }
            }.getOrElse { failure ->
                throw IllegalStateException(
                    "forceOpPackageName: could not attribute context to $SHELL_PACKAGE",
                    failure,
                )
            }
        }

        private fun rebaseAttributionSource(context: Context) {
            val field = context.javaClass.getDeclaredField("mAttributionSource")
            field.isAccessible = true

            val current = field.get(context) ?: error("mAttributionSource was null")
            val rebased = current.javaClass
                .getMethod("withPackageName", String::class.java)
                .invoke(current, SHELL_PACKAGE)

            field.set(context, rebased)
        }

        private fun rebaseOpPackageName(context: Context) {
            val field = context.javaClass.getDeclaredField("mOpPackageName")
            field.isAccessible = true
            field.set(context, SHELL_PACKAGE)
        }
    }
}
