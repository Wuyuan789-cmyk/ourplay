package com.callacat.ourplay.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.callacat.ourplay.DiagnosticLogs
import com.callacat.ourplay.ui.components.EmptyState
import com.callacat.ourplay.ui.components.PageHeader
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.theme.AppReduceMotion
import com.callacat.ourplay.ui.components.newYearCardBorder
import com.callacat.ourplay.ui.theme.AppTheme
import com.callacat.ourplay.ui.theme.Motion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.rememberCoroutineScope

/**
 * 诊断日志页：顶栏（返回 / 刷新 / 复制 / 分享 / 清除）+ Tab 分页。
 *
 * 视觉上把每段日志放进一张卡片：标题 + 行数/体积元信息 + 等宽正文；
 * 正文按级别着色（失败/异常红、超时/重试橙、成功/正常绿），便于扫读。
 * Tab 切换用淡入淡出过渡，刷新时刷新图标旋转一圈。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticLogsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var confirmClear by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    // 日志读取（4 个文件 + logcat 子进程）放 IO 线程：组合期同步读在日志变大后会让进页卡顿。
    var sections by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    LaunchedEffect(refresh) {
        refreshing = true
        sections = withContext(Dispatchers.IO) { DiagnosticLogs.sections(ctx) }
        refreshing = false
    }
    val scheme = MaterialTheme.colorScheme
    val reduce = AppReduceMotion
    val safeTab = tab.coerceIn(0, (sections.size - 1).coerceAtLeast(0))
    val currentBody = sections.getOrNull(safeTab)?.second.orEmpty()
    var exporting by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()
    fun exportBundleAsync() {
        if (exporting) return
        exporting = true
        scope.launch {
            // 打包 + logcat 采集是纯 IO；Activity 的 startActivityForResult 已换成 FileProvider
            // + ACTION_SEND chooser（内部 addFlags(NEW_TASK)），后台线程启动没有限制。
            withContext(Dispatchers.IO) { DiagnosticLogs.exportBundle(ctx) }
            exporting = false
        }
    }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1400)
            copied = false
        }
    }
    val spin by animateFloatAsState(
        targetValue = if (refreshing && !reduce) 360f else 0f,
        animationSpec = tween(500, easing = Motion.EASE),
        label = "refresh-spin",
    )

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清除日志") },
            text = { Text("将清空 ${DiagnosticLogs.FILES.joinToString(" / ")}，确定？") },
            confirmButton = {
                TextButton(onClick = {
                    DiagnosticLogs.clear(ctx)
                    confirmClear = false
                    refresh++
                }) { Text("清除") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("取消") }
            },
        )
    }

    Scaffold(
        containerColor = scheme.background,
        topBar = {
            PageHeader(
                title = "诊断日志",
                subtitle = if (refreshing) "正在刷新…" else "排障用 · 可复制/分享",
                onBack = onBack,
                actions = {
                    IconButton(onClick = { refresh++ }) {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription = "刷新",
                            modifier = Modifier.graphicsLayer { rotationZ = spin },
                        )
                    }
                    IconButton(onClick = {
                        val cm = ctx.getSystemService(ClipboardManager::class.java)
                        cm?.setPrimaryClip(
                            ClipData.newPlainText("havePlay 诊断日志", currentBody),
                        )
                        copied = true
                    }) {
                        Icon(
                            painter = painterResource(com.callacat.ourplay.R.drawable.ic_copy),
                            contentDescription = "复制当前页",
                        )
                    }
                    IconButton(onClick = { exportBundleAsync() }, enabled = !exporting) {
                        Icon(Icons.Filled.Share, contentDescription = "导出诊断包")
                    }
                    IconButton(onClick = { confirmClear = true }) {
                        Icon(Icons.Filled.Delete, contentDescription = "清除日志")
                    }
                },
            )
        },
    ) { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = D.screenH, vertical = D.s8),
            ) {
                sections.forEachIndexed { i, (title, _) ->
                    SegmentedButton(
                        selected = safeTab == i,
                        onClick = { tab = i },
                        shape = SegmentedButtonDefaults.itemShape(index = i, count = sections.size),
                    ) {
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            val tabTransition = if (reduce) {
                fadeIn(tween(90)) togetherWith fadeOut(tween(60))
            } else {
                fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) togetherWith
                    fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT))
            }
            AnimatedContent(
                targetState = safeTab,
                transitionSpec = { tabTransition },
                label = "log-tab",
                modifier = Modifier.fillMaxSize(),
            ) { index ->
                val pair = sections.getOrNull(index)
                LogSectionCard(
                    title = pair?.first.orEmpty(),
                    body = pair?.second.orEmpty(),
                )
            }
        }
    }

    if (copied) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = scheme.inverseSurface,
                    contentColor = scheme.inverseOnSurface,
                ),
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.padding(bottom = D.s32),
            ) {
                Text(
                    text = "已复制到剪贴板",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = D.s12, vertical = D.s8),
                )
            }
        }
    }
}

/** 单段日志卡片：标题 + 元信息（行数/体积）+ 等宽正文（按级别着色、可选中复制）。 */
@Composable
private fun LogSectionCard(title: String, body: String) {
    val scheme = MaterialTheme.colorScheme
    val lineCount = remember(body) { if (body.isBlank()) 0 else body.count { it == '\n' } + 1 }
    val sizeText = remember(body) {
        val bytes = body.toByteArray().size
        if (bytes < 1024) "$bytes B" else "%.1f KB".format(bytes / 1024f)
    }
    Card(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = D.screenH, vertical = D.gap),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerLow),
        border = newYearCardBorder() ?: if (AppTheme.isNight) {
            BorderStroke(1.dp, scheme.outlineVariant)
        } else {
            null
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = D.cardPad, vertical = D.s8),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = androidx.compose.ui.res.painterResource(com.callacat.ourplay.R.drawable.ic_log),
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(D.icon),
                )
                Spacer(Modifier.width(D.s8))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(D.s8))
                Spacer(Modifier.weight(1f))
                Text(
                    text = if (lineCount == 0) "空" else "$lineCount 行 · $sizeText",
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            HorizontalDivider(color = scheme.outlineVariant)
            if (body.isBlank()) {
                EmptyState(
                    iconRes = com.callacat.ourplay.R.drawable.ic_log,
                    title = "暂无内容",
                    subtitle = "日志产生后会显示在这里",
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                val errorColor = scheme.error
                val warnColor = AppTheme.stateConnecting
                val okColor = AppTheme.stateConnected
                val normalColor = scheme.onSurface
                // 按行懒加载：日志动辄几千行，整段 AnnotatedString 一次性测量/布局会明显卡滚动。
                // 逐行文本无法跨行选中，复制走顶部的「复制当前页」。
                val lines = remember(body) {
                    if (body.isEmpty()) emptyList() else body.lineSequence().toList()
                }
                val lineColors = remember(lines, errorColor, warnColor, okColor, normalColor) {
                    lines.map { logLineColor(it, errorColor, warnColor, okColor, normalColor) }
                }
                val logStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                LazyColumn(
                    // 日志是长行文本：比全局 1000dp 再收窄到 840dp 并居中，行长更适合阅读
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 840.dp)
                        .align(Alignment.CenterHorizontally)
                        .padding(horizontal = D.cardPad),
                    contentPadding = PaddingValues(vertical = D.s8),
                ) {
                    itemsIndexed(lines, key = { index, _ -> index }) { index, line ->
                        Text(
                            text = line,
                            style = logStyle,
                            color = lineColors[index],
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

/** 单行着色：失败/异常 → 错误色，超时/重试 → 警示色，成功/正常 → 成功色，其余默认色。 */
private fun logLineColor(
    line: String,
    errorColor: Color,
    warnColor: Color,
    okColor: Color,
    normalColor: Color,
): Color = when {
    line.contains("失败") || line.contains("异常") || line.contains("Exception") ||
        line.contains("error", true) || line.contains("panic", true) ||
        line.contains("refused", true) || line.contains("fatal", true) -> errorColor
    line.contains("超时") || line.contains("timeout", true) || line.contains("warn", true) ||
        line.contains("重试") || line.contains("retry", true) -> warnColor
    line.contains("正常") || line.contains("成功") || line.contains(" ok") ||
        line.contains(" ready") || line.contains("started") -> okColor
    else -> normalColor
}
