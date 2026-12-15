package com.callacat.ourplay

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.callacat.ourplay.ui.screens.DiagnosticLogsScreen
import com.callacat.ourplay.ui.theme.OurplayTheme
import com.callacat.ourplay.ui.theme.applySystemBars
import com.callacat.ourplay.ui.theme.loadUiStyle

/** 诊断日志页：独立 Activity（与 PerAppProxyActivity 同款接入方式）。 */
class DiagnosticLogsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            OurplayTheme(style = loadUiStyle(this)) {
                DiagnosticLogsScreen(onBack = { finish() })
            }
        }
        applySystemBars(this, loadUiStyle(this))
    }
}
