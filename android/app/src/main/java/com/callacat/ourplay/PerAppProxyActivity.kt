package com.callacat.ourplay

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.asImageBitmap
import com.callacat.ourplay.ui.AppItemUi
import com.callacat.ourplay.ui.screens.PerAppScreen
import com.callacat.ourplay.ui.theme.OurplayTheme
import com.callacat.ourplay.ui.theme.applySystemBars
import com.callacat.ourplay.ui.theme.loadUiStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 分应用代理页：Compose 版（原实现是 ListView + 系统 CheckBox，与其余页面的穆夏风格不搭）。
 *
 * 行为：
 * - 模式二选一（全量 / 仅选中），选中集持久化在 [PerAppConfig]；
 *   页面层级随模式变化：全量只展示模式卡与说明，仅选中才显示搜索与应用清单；
 * - 名称/包名搜索；
 * - 改选后 400ms 合并重启一次 VPN 让新路由立即生效；
 * - 应用列表 + 图标在后台线程加载（queryIntentActivities + loadLabel 在慢盘上可超 5s，会 ANR）。
 */
class PerAppProxyActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private val restartTask = Runnable { restartVpnIfRunning() }
    private var pendingRestart = false

    private var apps by mutableStateOf<List<AppItemUi>>(emptyList())
    private var mode by mutableStateOf(PerAppConfig.MODE_FULL)
    private var loading by mutableStateOf(true)
    private var summary by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        mode = PerAppConfig.mode(this)
        summary = PerAppConfig.summary(this)

        setContent {
            OurplayTheme(style = loadUiStyle(this)) {
                PerAppScreen(
                    apps = apps,
                    mode = mode,
                    loading = loading,
                    summary = summary,
                    onBack = { finish() },
                    onModeChange = ::onModeChanged,
                    onToggle = ::onToggle,
                    onSetAll = { pkgs, checked -> pkgs.forEach { onToggle(it, checked) } },
                )
            }
        }
        com.callacat.ourplay.ui.theme.applySystemBars(this, loadUiStyle(this))
        loadApps()
    }

    private fun loadApps() {
        loading = true
        val cached = cachedEntries
        if (cached != null) {
            apps = cached
            loading = false
            return
        }
        lifecycleScope.launch {
            val entries = withContext(Dispatchers.IO) {
                loadLaunchableApps().also { cachedEntries = it }
            }
            apps = entries
            loading = false
            summary = PerAppConfig.summary(this@PerAppProxyActivity)
        }
    }

    private fun onModeChanged(newMode: String) {
        if (mode == newMode) return
        mode = newMode
        PerAppConfig.setMode(this, newMode)
        summary = PerAppConfig.summary(this)
        scheduleRestart()
    }

    private fun onToggle(pkg: String, checked: Boolean) {
        val current = PerAppConfig.selected(this).toMutableSet()
        if (checked) current.add(pkg) else current.remove(pkg)
        PerAppConfig.setSelected(this, current)
        // 勾选态就是 state 的一部分，重建列表（图标已缓存，代价很小）
        apps = apps.map { if (it.pkg == pkg) it.copy(selected = checked) else it }
        summary = PerAppConfig.summary(this)
        scheduleRestart()
    }

    override fun onDestroy() {
        // 只取消待触发的「合并重启」；已排队的 VPN 重建要放行，否则关页后 VPN 停在停止态
        handler.removeCallbacks(restartTask)
        super.onDestroy()
    }

    /** 只列可启动应用：ACTION_MAIN + CATEGORY_LAUNCHER，按包名去重、按名称排序；顺便解出图标。 */
    private fun loadLaunchableApps(): List<AppItemUi> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching { packageManager.queryIntentActivities(intent, 0) }
            .getOrDefault(emptyList())
        val selected = PerAppConfig.selected(this)
        val seen = HashSet<String>()
        return resolved.mapNotNull { ri ->
            val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
            if (pkg == packageName || !seen.add(pkg)) return@mapNotNull null
            val label = runCatching { ri.loadLabel(packageManager).toString() }.getOrDefault(pkg)
            val icon = runCatching {
                ri.loadIcon(packageManager).toBitmap(96, 96).asImageBitmap()
            }.getOrNull()
            AppItemUi(
                pkg = pkg,
                label = label,
                selected = pkg in selected,
                icon = icon,
                system = runCatching {
                    (packageManager.getApplicationInfo(pkg, 0).flags and
                        android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
                }.getOrDefault(false),
            )
        }.sortedBy { it.label.lowercase() }
    }

    private fun scheduleRestart() {
        pendingRestart = true
        handler.removeCallbacks(restartTask)
        handler.postDelayed(restartTask, 400)
    }

    /** 改选择时 VPN 正在跑 → 先 teardown 再重建，让新路由立即生效。 */
    private fun restartVpnIfRunning() {
        if (!pendingRestart) return
        pendingRestart = false
        if (!OurplayVpnService.isRunning) return
        val prefs = getSharedPreferences("ourplay", MODE_PRIVATE)
        val region = prefs.getString(OurplayVpnService.PREF_REGION, null) ?: "hk"
        val node = prefs.getString(OurplayVpnService.PREF_NODE, "").orEmpty()
        OurplayVpnService.stop(this)
        OurplayRuntime.stop()
        // stopService → onDestroy 是异步的，留出 tun 释放的时间再重建
        handler.postDelayed({ OurplayVpnService.start(this, region, node) }, 600)
        Toast.makeText(this, "已重启 VPN 生效", Toast.LENGTH_SHORT).show()
    }

    companion object {
        /** 进程内缓存：来回切页不重复扫描/解码图标（冷启动仍需重扫）。 */
        private var cachedEntries: List<AppItemUi>? = null
    }
}