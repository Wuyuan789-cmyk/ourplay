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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.callacat.ourplay.DiagnosticLogs
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.theme.AppReduceMotion
import com.callacat.ourplay.ui.theme.AppTheme
import com.callacat.ourplay.ui.theme.Motion
import com.callacat.ourplay.ui.theme.swapTransition
import kotlinx.coroutines.delay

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
    var refresh by remember { mutableStateOf(0) }
    var tab by rememberSaveable { mutableStateOf(0) }
    var confirmClear by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    val sections = remember(refresh) { DiagnosticLogs.sections(ctx) }
    val scheme = MaterialTheme.colorScheme
    val reduce = AppReduceMotion
    val safeTab = tab.coerceIn(0, (sections.size - 1).coerceAtLeast(0))
    val currentBody = sections.getOrNull(safeTab)?.second.orEmpty()

    LaunchedEffect(refresh) {
        if (refresh > 0) {
            refreshing = true
            delay(500)
            refreshing = false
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
            TopAppBar(
                title = {
                    Column {
                        Text("诊断日志", style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = if (refreshing) "正在刷新…" else "排障用 · 可复制/分享",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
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
                            ClipData.newPlainText("OurPlay 诊断日志", currentBody),
                        )
                        copied = true
                    }) {
                        Icon(
                            painter = painterResource(com.callacat.ourplay.R.drawable.ic_copy),
                            contentDescription = "复制当前页",
                        )
                    }
                    IconButton(onClick = { DiagnosticLogs.share(ctx, DiagnosticLogs.buildReport(ctx)) }) {
                        Icon(Icons.Filled.Share, contentDescription = "分享")
                    }
                    IconButton(onClick = { confirmClear = true }) {
                        Icon(Icons.Filled.Delete, contentDescription = "清除日志")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = scheme.background),
            )
        },
    ) { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            ScrollableTabRow(
                selectedTabIndex = safeTab,
                edgePadding = D.screenH,
                containerColor = scheme.background,
                divider = {},
            ) {
                sections.forEachIndexed { i, (title, _) ->
                    Tab(
                        selected = safeTab == i,
                        onClick = { tab = i },
                        text = { Text(title, maxLines = 1) },
                    )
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
                modifier = Modifier.padding(bottom = 32.dp),
            ) {
                Text(
                    text = "已复制到剪贴板",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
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
        border = BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = D.cardPad, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(8.dp))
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
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(D.cardPad),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "暂无内容",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                        Text(
                            text = "日志产生后会显示在这里",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            } else {
                val errorColor = scheme.error
                val warnColor = AppTheme.stateConnecting
                val okColor = AppTheme.stateConnected
                val normalColor = scheme.onSurface
                val highlighted = remember(body, errorColor, warnColor, okColor, normalColor) {
                    highlightLog(body, errorColor, warnColor, okColor, normalColor)
                }
                SelectionContainer {
                    Text(
                        text = highlighted,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = D.cardPad, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

/** 按行着色：失败/异常 → 错误色，超时/重试 → 警示色，成功/正常 → 成功色，其余默认色。 */
private fun highlightLog(
    body: String,
    errorColor: Color,
    warnColor: Color,
    okColor: Color,
    normalColor: Color,
): AnnotatedString = buildAnnotatedString {
    body.lineSequence().forEach { line ->
        val color = when {
            line.contains("失败") || line.contains("异常") || line.contains("Exception") ||
                line.contains("error", true) || line.contains("panic", true) ||
                line.contains("refused", true) || line.contains("fatal", true) -> errorColor
            line.contains("超时") || line.contains("timeout", true) || line.contains("warn", true) ||
                line.contains("重试") || line.contains("retry", true) -> warnColor
            line.contains("正常") || line.contains("成功") || line.contains(" ok") ||
                line.contains(" ready") || line.contains("started") -> okColor
            else -> normalColor
        }
        withStyle(SpanStyle(color = color)) {
            append(line)
            append("\n")
        }
    }
}
