package com.callacat.ourplay

import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi

/**
 * 下拉通知栏的快捷磁贴：一键连/断。
 *
 * 注意：磁贴不能弹 VPN 授权框。若尚未授权，只能拉起主界面让用户点一下。
 */
@RequiresApi(Build.VERSION_CODES.N)
class QuickTile : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        if (OurplayVpnService.isRunning) {
            OurplayVpnService.stop(this)
            refreshTile()
            return
        }
        // 已授权（prepare 返回 null）才可能直接在磁贴里启动
        val consent = VpnService.prepare(this)
        if (consent == null) {
            val i = Intent(this, OurplayVpnService::class.java).setAction(OurplayVpnService.ACTION_START)
            runCatching { startForegroundService(i) }
            refreshTile()
        } else {
            // 需要用户授权：展开 App
            val open = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startActivityAndCollapse(
                    android.app.PendingIntent.getActivity(
                        this, 0, open,
                        android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
            } else {
                @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
                startActivityAndCollapse(open)
            }
        }
    }

    private fun refreshTile() {
        val tile: Tile = qsTile ?: return
        val on = OurplayVpnService.isRunning
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "havePlay"
        tile.subtitle = if (on) "已连接" else "未连接"
        tile.updateTile()
    }
}
