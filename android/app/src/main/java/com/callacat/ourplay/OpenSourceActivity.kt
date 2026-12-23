package com.callacat.ourplay

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.callacat.ourplay.ui.screens.OpenSourceScreen
import com.callacat.ourplay.ui.theme.OurplayTheme
import com.callacat.ourplay.ui.theme.applySystemBars
import com.callacat.ourplay.ui.theme.loadUiStyle

/** 开源许可页：独立 Activity（与 DiagnosticLogsActivity 同款接入方式）。 */
class OpenSourceActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            OurplayTheme(style = loadUiStyle(this)) {
                OpenSourceScreen(onBack = { finish() })
            }
        }
        applySystemBars(this, loadUiStyle(this))
    }
}