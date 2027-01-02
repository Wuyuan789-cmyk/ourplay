package com.callacat.ourplay.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.callacat.ourplay.AppToast
import com.callacat.ourplay.ui.components.PageHeader
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.components.SectionCard

/** 许可证原文（assets/licenses 下随包分发），此处只放路径。 */
private const val ASSET_APACHE = "licenses/gvisor.dev_gvisor-LICENSE.txt"
private const val ASSET_MIT = "licenses/VPN-share-MIT-LICENSE.txt"
private const val ASSET_GPL3 = "licenses/SPAKE2-GPL-3.0.txt"
private const val ASSET_LGPL3 = "licenses/SPAKE2-LGPL-3.0.txt"
private const val ASSET_BSD3 = "licenses/go-runtime-LICENSE.txt"
private const val ASSET_OFL = "licenses/JetBrainsMono-OFL.txt"

private data class OssEntry(
    val name: String,
    val note: String,
    val license: String,
    val url: String? = null,
)

private data class OssSection(val title: String, val entries: List<OssEntry>)

/**
 * 条目内容整理自仓库 NOTICE.md、android/adb/NOTICE.md、androidcore/go.mod
 * 与各源文件头部的 SPDX 声明；不在此处新增未经核实的出处。
 */
private val OSS_SECTIONS = listOf(
    OssSection(
        title = "二次打包声明",
        entries = listOf(
            OssEntry(
                name = "callacat",
                note = "本应用基于 https://github.com/callacat/ 的开源项目（ccspeed 等）二次打包与修改，" +
                    "属非官方版本，与原作者无隶属关系；修改部分由本应用自行负责",
                license = "见上游",
                url = "https://github.com/callacat/",
            ),
            OssEntry(
                name = "ccspeed",
                note = "CC 官方源（XOR 隧道 / 内置公共节点）与分应用配置的来源项目",
                license = "见上游",
                url = "https://github.com/callacat/ccspeed",
            ),
        ),
    ),
    OssSection(
        title = "应用内核",
        entries = listOf(
            OssEntry(
                name = "mihomo 1.19.35",
                note = "自定义节点与订阅的代理内核（github.com/metacubex/mihomo）",
                license = "GPL-3.0",
            ),
            OssEntry(
                name = "hev-socks5-tunnel 2.20.0",
                note = "把 TUN 流量转发到本地 SOCKS5 的轻量隧道",
                license = "GPL-3.0",
            ),
        ),
    ),
    OssSection(
        title = "热点共享",
        entries = listOf(
            OssEntry(
                name = "VPN-share",
                note = "热点共享功能的来源项目，Copyright (c) 2026 yufenghub",
                license = "MIT",
                url = "https://github.com/yufenghub/VPN-share",
            ),
            OssEntry(
                name = "Shizzi v0.4.0-rc.3",
                note = "VPN-share 的上游项目，保留原作者版权与声明",
                license = "见上游",
                url = "https://github.com/carlelieser/shizzi/tree/v0.4.0-rc.3",
            ),
            OssEntry(
                name = "LibADB Android 3.1.1",
                note = "无线 ADB 自连接与配对（本项目选用 Apache-2.0）",
                license = "Apache-2.0",
                url = "https://github.com/MuntashirAkon/libadb-android",
            ),
            OssEntry(
                name = "SPAKE2 Java/Android 2.2.1",
                note = "配对密钥交换的 Java 与 JNI 包装",
                license = "LGPL-3.0",
                url = "https://github.com/MuntashirAkon/spake2-java",
            ),
            OssEntry(
                name = "SPAKE2-C",
                note = "配对密钥交换的原生实现，源文件另含 ISC / MIT 声明",
                license = "LGPL-3.0",
                url = "https://github.com/MuntashirAkon/spake2-c",
            ),
            OssEntry(
                name = "HiddenApiBypass",
                note = "解除隐藏 API 调用限制（LSPosed contributors）",
                license = "Apache-2.0",
            ),
        ),
    ),
    OssSection(
        title = "数据面",
        entries = listOf(
            OssEntry("Go runtime", "热点共享数据面（datapath AAR）内置的 Go 运行时", "BSD-3-Clause"),
            OssEntry("gomobile", "把 Go 数据面编译为 Android AAR", "BSD-3-Clause"),
            OssEntry("gVisor", "用户态网络栈（netstack）", "Apache-2.0"),
            OssEntry("google/btree", "数据面使用的 B 树实现", "Apache-2.0"),
            OssEntry("golang.org/x/*", "Go 官方扩展库（net / sys / sync / exp 等）", "BSD-3-Clause"),
        ),
    ),
    OssSection(
        title = "界面与基础库",
        entries = listOf(
            OssEntry("AndroidX", "基础框架、生命周期与 Activity 支持", "Apache-2.0"),
            OssEntry("Jetpack Compose", "声明式 UI 工具包（ui / foundation / material3）", "Apache-2.0"),
            OssEntry("Material Components", "Material 3 组件与主题", "Apache-2.0"),
            OssEntry("Kotlin / kotlinx.coroutines", "语言运行时与协程", "Apache-2.0"),
            OssEntry("SnakeYAML 2.2", "订阅与 Clash 配置的 YAML 解析", "Apache-2.0"),
            OssEntry("material-color-utilities", "Material You 配色计算", "Apache-2.0"),
            OssEntry("Material Icons", "界面图标的官方矢量路径（Material Icons round）", "Apache-2.0"),
        ),
    ),
    OssSection(
        title = "设计参考（不含其代码）",
        entries = listOf(
            OssEntry(
                name = "FlClash",
                note = "界面规范与交互设计参考（延迟配色阈值、流量卡与列表版式、自动选优思路等）；" +
                    "仅参考，未包含其源码",
                license = "GPL-3.0",
                url = "https://github.com/chen08209/FlClash",
            ),
            OssEntry(
                name = "prism_ui",
                note = "FlClash 的 UI 设计库：字号刻度、间距、形状与动效规范参考；仅参考，未包含其源码",
                license = "GPL-3.0",
                url = "https://github.com/chen08209/prism_ui",
            ),
            OssEntry(
                name = "Shizuku",
                note = "分屏配对与 ADB 配对流程的设计参考（PR #2726）；仅参考，未包含其代码或依赖",
                license = "Apache-2.0",
                url = "https://github.com/RikkaApps/Shizuku",
            ),
        ),
    ),
)

private val LICENSE_TEXTS = listOf(
    "Apache License 2.0" to ASSET_APACHE,
    "MIT License" to ASSET_MIT,
    "GNU General Public License v3.0" to ASSET_GPL3,
    "GNU Lesser General Public License v3.0" to ASSET_LGPL3,
    "BSD 3-Clause License" to ASSET_BSD3,
    "SIL Open Font License 1.1（JetBrains Mono 数字字体）" to ASSET_OFL,
)

/** 开源许可页：分组列出第三方组件，底部可查看随包分发的许可证原文。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenSourceScreen(onBack: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var openedLicense by remember { mutableStateOf<Pair<String, String>?>(null) }

    Scaffold(
        containerColor = scheme.background,
        topBar = {
            PageHeader(
                title = "开源许可",
                subtitle = "第三方组件与许可证",
                onBack = onBack,
            )
        },
    ) { inner ->
        LazyColumn(
            modifier = Modifier
                .padding(inner)
                .fillMaxSize(),
            contentPadding = PaddingValues(
                start = D.screenH,
                end = D.screenH,
                top = D.gap,
                bottom = D.s32,
            ),
            verticalArrangement = Arrangement.spacedBy(D.gap),
        ) {
            item {
                SectionCard(title = "说明", icon = com.callacat.ourplay.R.drawable.ic_info) {
                    Text(
                        text = "本应用在下列开源项目的基础上构建，并基于 https://github.com/callacat/ 的" +
                            "开源项目二次打包修改（详见下方声明）。感谢所有作者与贡献者；每个条目的许可证原文" +
                            "可在页面底部查看，带链接的条目会跳转到系统浏览器；界面规范另有设计参考（未包含其代码），一并列出。",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
            items(OSS_SECTIONS, key = { it.title }) { section ->
                SectionCard(title = section.title) {
                    section.entries.forEachIndexed { index, entry ->
                        if (index > 0) HorizontalDivider(color = scheme.outlineVariant)
                        OssRow(entry)
                    }
                }
            }
            item {
                SectionCard(title = "许可证全文", icon = com.callacat.ourplay.R.drawable.ic_license) {
                    LICENSE_TEXTS.forEachIndexed { index, (title, asset) ->
                        if (index > 0) HorizontalDivider(color = scheme.outlineVariant)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { openedLicense = title to asset }
                                .padding(vertical = D.s12),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "›",
                                style = MaterialTheme.typography.titleMedium,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            item {
                Text(
                    text = "整理自仓库 NOTICE.md、android/adb/NOTICE.md 与 androidcore/go.mod。",
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = D.s4),
                )
            }
        }
    }

    openedLicense?.let { (title, asset) ->
        LicenseTextDialog(title = title, asset = asset, onClose = { openedLicense = null })
    }
}

@Composable
private fun OssRow(entry: OssEntry) {
    val ctx = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = D.s8),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                entry.name,
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = entry.note,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(top = D.s4),
            )
            entry.url?.let { url ->
                Text(
                    text = url,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(top = D.s4)
                        .clickable { openInBrowser(ctx, url) },
                )
            }
        }
        Spacer(Modifier.width(D.s8))
        LicenseBadge(entry.license)
    }
}

@Composable
private fun LicenseBadge(text: String) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = D.s8, vertical = D.s4),
        )
    }
}

@Composable
private fun LicenseTextDialog(title: String, asset: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val body = remember(asset) {
        runCatching { ctx.assets.open(asset).bufferedReader().use { it.readText() } }
            .getOrDefault("许可证文本缺失：$asset")
    }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Card(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = D.screenH, vertical = D.s24),
            shape = MaterialTheme.shapes.medium,
            colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerLow),
            border = BorderStroke(1.dp, scheme.outlineVariant),
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = D.cardPad, end = D.s8, top = D.s8, bottom = D.s8),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onClose) { Text("关闭") }
                }
                HorizontalDivider(color = scheme.outlineVariant)
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(D.cardPad),
                )
            }
        }
    }
}

private fun openInBrowser(ctx: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { ctx.startActivity(intent) }
        .onFailure { AppToast.show(ctx, "没有可打开该链接的应用") }
}