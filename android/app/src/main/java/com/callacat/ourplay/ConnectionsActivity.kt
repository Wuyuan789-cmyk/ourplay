package com.callacat.ourplay

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.callacat.ourplay.ui.screens.ConnectionsScreen
import com.callacat.ourplay.ui.theme.OurplayTheme
import com.callacat.ourplay.ui.theme.applySystemBars

/** 实时连接页：独立 Activity（与 DiagnosticLogsActivity 同款接入方式）。 */
class ConnectionsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            OurplayTheme {
                ConnectionsScreen(onBack = { finish() })
            }
        }
        applySystemBars(this)
    }
}
