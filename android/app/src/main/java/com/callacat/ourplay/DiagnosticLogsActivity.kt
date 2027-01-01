package com.callacat.ourplay

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.callacat.ourplay.ui.screens.DiagnosticLogsScreen
import com.callacat.ourplay.ui.theme.OurplayTheme
import com.callacat.ourplay.ui.theme.applySystemBars

/** 诊断日志页：独立 Activity（与 PerAppProxyActivity 同款接入方式）。 */
class DiagnosticLogsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            OurplayTheme {
                DiagnosticLogsScreen(onBack = { finish() })
            }
        }
        // 新年档顶栏是深朱砂，状态栏图标要用浅色
        applySystemBars(this, darkHeader = Appearance.isNewYear(this))
    }
}
