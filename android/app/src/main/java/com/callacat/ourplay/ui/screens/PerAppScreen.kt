package com.callacat.ourplay.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.callacat.ourplay.PerAppConfig
import com.callacat.ourplay.ui.AppItemUi
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.theme.AnimatedValueText
import com.callacat.ourplay.ui.theme.AppReduceMotion
import com.callacat.ourplay.ui.theme.Motion

/**
 * 分应用代理页（Material 3）：Scaffold + TopAppBar + SegmentedButton + ListItem。
 * 层级按模式区分——全量只保留模式选择与一句说明；仅选中才显示搜索 + 分组 + 应用清单。
 * 选择/模式的持久化与「改选后重启 VPN」仍由 PerAppProxyActivity 负责。
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun PerAppScreen(
    apps: List<AppItemUi>,
    mode: String,
    loading: Boolean,
    summary: String,
    onBack: () -> Unit,
    onModeChange: (String) -> Unit,
    onToggle: (pkg: String, checked: Boolean) -> Unit,
    onSetAll: (List<String>, Boolean) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }
    /** 0=全部 1=第三方 2=系统。 */
    var group by remember { mutableStateOf(0) }
    val whitelist = mode == PerAppConfig.MODE_WHITELIST

    Scaffold(
        containerColor = scheme.background,
        topBar = {
            TopAppBar(
                title = { Text("分应用代理", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = scheme.background),
            )
        },
    ) { inner ->
        Column(
            modifier = Modifier
                .padding(inner)
                .fillMaxSize()
                .padding(horizontal = D.screenH),
        ) {
            SingleChoiceSegmentedButtonRow(
                Modifier
                    .fillMaxWidth()
                    .padding(top = D.gap),
            ) {
                SegmentedButton(
                    selected = !whitelist,
                    onClick = { onModeChange(PerAppConfig.MODE_FULL) },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                ) { Text("全量模式", maxLines = 1) }
                SegmentedButton(
                    selected = whitelist,
                    onClick = { onModeChange(PerAppConfig.MODE_WHITELIST) },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                ) { Text("仅选中", maxLines = 1) }
            }

            val reduce = AppReduceMotion
            val modeTransition = if (reduce) {
                fadeIn(tween(90)) togetherWith fadeOut(tween(60))
            } else {
                fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) togetherWith
                    fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT))
            }
            AnimatedContent(
                targetState = whitelist,
                transitionSpec = { modeTransition },
                label = "perapp-mode",
                modifier = Modifier.fillMaxSize(),
            ) { white ->
            if (!white) {
                Text(
                    text = "所有应用都会走 VPN，无需配置应用清单。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = D.gap),
                )
            } else {
                val filtered = remember(apps, query, group) {
                    val q = query.trim().lowercase()
                    apps.filter { app ->
                        val hitQuery = q.isEmpty() ||
                            app.label.lowercase().contains(q) || app.pkg.lowercase().contains(q)
                        val hitGroup = when (group) {
                            1 -> !app.system
                            2 -> app.system
                            else -> true
                        }
                        hitQuery && hitGroup
                    }
                }

                // 选择状态 + 批量操作
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = D.gap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AnimatedValueText(
                        text = if (loading) "正在加载应用列表…" else summary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = { onSetAll(filtered.map { it.pkg }, true) },
                        enabled = !loading,
                    ) { Text("全选") }
                    TextButton(
                        onClick = { onSetAll(filtered.map { it.pkg }, false) },
                        enabled = !loading,
                    ) { Text("清空") }
                }

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("搜索应用（名称或包名）") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.extraLarge,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = D.gap),
                )

                SingleChoiceSegmentedButtonRow(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = D.gap),
                ) {
                    listOf("全部", "第三方", "系统").forEachIndexed { idx, label ->
                        SegmentedButton(
                            selected = group == idx,
                            onClick = { group = idx },
                            shape = SegmentedButtonDefaults.itemShape(index = idx, count = 3),
                        ) { Text(label, maxLines = 1) }
                    }
                }

                if (loading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }

                if (filtered.isEmpty() && !loading) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = "没有匹配的应用",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(vertical = 4.dp),
                    ) {
                        val sections: List<Pair<String?, List<AppItemUi>>> = if (group == 0) {
                            listOf(
                                "第三方应用" to filtered.filterNot { it.system },
                                "系统应用" to filtered.filter { it.system },
                            ).filter { (_, list) -> list.isNotEmpty() }
                        } else {
                            listOf(null to filtered)
                        }
                        sections.forEachIndexed { idx, (title, list) ->
                            if (title != null) {
                                item(key = "hdr-$idx") {
                                    AnimatedValueText(
                                        text = "$title (${list.size})",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = scheme.primary,
                                        modifier = Modifier.padding(
                                            top = if (idx == 0) 4.dp else D.gap,
                                            bottom = 4.dp,
                                        ),
                                    )
                                }
                            }
                            items(list, key = { it.pkg }) { app ->
                                AppItemRow(
                                    app = app,
                                    onToggle = { onToggle(app.pkg, it) },
                                    modifier = Modifier.animateItemPlacement(),
                                )
                            }
                        }
                    }
                }
            }
            }
        }
    }
}

/** 一条应用：ListItem + 尾部 Checkbox，整行可点（role=Checkbox 语义由 Checkbox 提供）。 */
@Composable
private fun AppItemRow(app: AppItemUi, onToggle: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    ListItem(
        headlineContent = {
            Text(
                text = app.label,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = {
            Text(
                text = app.pkg,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingContent = {
            if (app.icon != null) {
                Image(
                    bitmap = app.icon,
                    contentDescription = null,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(MaterialTheme.shapes.small),
                )
            } else {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                )
            }
        },
        trailingContent = {
            Checkbox(checked = app.selected, onCheckedChange = null)
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier.clickable { onToggle(!app.selected) },
    )
}
