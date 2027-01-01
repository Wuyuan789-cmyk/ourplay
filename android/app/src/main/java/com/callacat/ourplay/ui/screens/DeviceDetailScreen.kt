package com.callacat.ourplay.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import com.callacat.ourplay.R
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.components.LocalTopBarInset
import com.callacat.ourplay.ui.components.SectionCard
import dev.shizzi.ClientInfo
import dev.shizzi.Traffic

/**
 * 单台热点设备的详情页（共享页「连接的设备」行点进来）。
 *
 * 与列表行之间用 Compose 1.7 的 sharedElement 做连续变形：行卡片的位置/尺寸平滑过渡到这里的
 * 详情卡（不支持的旧系统或减少动效时只是普通淡入淡出，由 SharedTransitionLayout 兜底）。
 */
@Composable
fun DeviceDetailScreen(
    client: ClientInfo,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val title = client.hostname.ifBlank { client.ip }
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = D.screenH),
    ) {
        Spacer(Modifier.height(D.gap + LocalTopBarInset.current))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(D.gap))
        SectionCard(title = "设备详情", icon = R.drawable.ic_devices) {
            DetailLine("IP 地址", client.ip)
            DetailLine("MAC", client.mac.ifBlank { "—" })
            DetailLine("主机名", client.hostname.ifBlank { "未识别" })
            DetailLine("累计下载", Traffic.format(client.down))
            DetailLine("累计上传", Traffic.format(client.up))
            DetailLine("实时下载", Traffic.formatSpeed(client.speedDown))
            DetailLine("实时上传", Traffic.formatSpeed(client.speedUp))
            DetailLine("空闲", "${client.idleMs} ms")
        }
        Spacer(Modifier.height(D.gap))
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = D.s8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}
