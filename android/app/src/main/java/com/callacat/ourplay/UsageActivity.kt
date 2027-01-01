package com.callacat.ourplay

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.callacat.ourplay.ui.screens.UsageScreen
import com.callacat.ourplay.ui.theme.OurplayTheme
import com.callacat.ourplay.ui.theme.applySystemBars

/** 流量统计页：独立 Activity（与 DiagnosticLogsActivity 同款接入方式）。 */
class UsageActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            OurplayTheme {
                UsageScreen(onBack = { finish() })
            }
        }
        // 新年档顶栏是深朱砂，状态栏图标要用浅色
        applySystemBars(this, darkHeader = Appearance.isNewYear(this))
    }
}
