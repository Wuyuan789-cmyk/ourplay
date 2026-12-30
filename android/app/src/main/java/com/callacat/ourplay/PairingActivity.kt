package com.callacat.ourplay

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import com.callacat.ourplay.ui.screens.PairingScreen
import com.callacat.ourplay.ui.theme.OurplayTheme
import com.callacat.ourplay.ui.theme.applySystemBars
import dev.shizzi.AdbPairingService
import dev.shizzi.AdbSettings

/**
 * 分屏配对专用 Activity（独立 taskAffinity，不进最近任务）：主界面任务不参与分屏。
 * 进入后自动用 LAUNCH_ADJACENT 把系统无线调试页拉到相邻窗口，本页留下半屏输配对码；
 * 配对成功后切回主界面并 finishAndRemoveTask 清掉本任务（Shizuku PR #2726 同款收尾）。
 */
class PairingActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applySystemBars(this)
        AdbPairingService.start(this)
        setContent {
            OurplayTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    // Shizuku 式「成功即 startActivity(main)+finishAndRemoveTask」在本 ROM 实测会把
                    // 主任务拉进分屏槽位（半屏卡死，用户退出设置后仍 multi-window 1280x1374）。
                    // 正确顺序：配对成功后留在本页，用户退出设置页时系统把主任务全屏带回前台，
                    // 本页 onPause 清理（finishAndRemoveTask）再清掉分屏根——已两轮验证干净。
                    // 因此返回键必须拦住：焦点在本页时按返回若先退本窗格，主任务会被拉进槽位。
                    androidx.activity.compose.PredictiveBackHandler { progress ->
                        progress.collect { }
                        if (isInMultiWindowMode) {
                            android.widget.Toast.makeText(
                                this@PairingActivity,
                                "配对完成后在设置页按返回退出，应用会自动回来",
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                        } else {
                            finish()
                        }
                    }
                    PairingScreen()
                }
            }
        }
        // 全屏进入（非分屏）时自动把系统无线调试页拉到相邻窗口
        if (savedInstanceState == null && !isInMultiWindowMode) {
            window.decorView.post {
                if (!isFinishing && !isDestroyed) AdbSettings.open(this, adjacent = true)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        closeStaleSplit()
    }

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean) {
        super.onMultiWindowModeChanged(isInMultiWindowMode)
        if (isInMultiWindowMode) splitUsed = true
    }

    /**
     * 分屏对端（系统无线调试页）被返回键退出后，MIUI/HyperOS 偶尔不把本窗口收回全屏：
     * 桌面/上个应用被拉到前台，本 Activity 停在 PAUSED、窗口留在上半屏（multi-window 半屏高）。
     * 此时把自己的配对任务从分屏里移除（不重启、不抢前台），避免半屏残影。
     *
     * 只在「暂停但仍可见（STARTED，非 RESUMED）+ 半屏 multi-window + 无焦点」时动手：
     * 正常分屏时本 Activity 保持 RESUMED；按 Home 或切到别的全屏页面会继续 onStop（CREATED）。
     */
    private fun closeStaleSplit() {
        if (isFinishing || !isInMultiWindowMode) return
        val wm = getSystemService(WindowManager::class.java)
        val cur = wm.currentWindowMetrics.bounds
        val full = wm.maximumWindowMetrics.bounds
        if (full.height() <= 0 || cur.height() * 100 >= full.height() * 80) return
        window.decorView.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            if (lifecycle.currentState != Lifecycle.State.STARTED) return@postDelayed
            if (!isInMultiWindowMode || hasWindowFocus()) return@postDelayed
            AdbPairingService.cancel(this)
            finishAndRemoveTask()
        }, 700)
    }

    override fun onDestroy() {
        AdbPairingService.cancel(this)
        super.onDestroy()
    }

    companion object {
        /** 本 Activity 进过分屏：主界面回来时系统可能把状态栏留在隐藏态，需要补一次恢复。 */
        @Volatile
        var splitUsed = false
    }
}
