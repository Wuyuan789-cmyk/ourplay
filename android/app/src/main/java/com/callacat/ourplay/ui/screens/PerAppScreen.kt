package com.callacat.ourplay.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import com.callacat.ourplay.ui.components.GroupLabel
import com.callacat.ourplay.ui.components.SectionCard
import com.callacat.ourplay.ui.theme.AnimatedValueText
import com.callacat.ourplay.ui.theme.AppReduceMotion
import com.callacat.ourplay.ui.theme.Motion

/**
 * 分应用代理页。
 * 层级：页顶「代理范围」卡（全局二选一）→「应用清单」卡（工具条 + 分组 + 应用列表）。
 * 选择/模式的持久化与「改选后重启 VPN」由 PerAppProxyActivity 负责。
 */
@OptIn(ExperimentalMaterial3Api::class)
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
    val whitelist = mode == PerAppConfig.MODE_WHITELIST
    // 搜索与分组由本页持有，切回全量再切回来时保留用户的选择。
    var query by remember { mutableStateOf("") }
    var group by remember { mutableStateOf(0) }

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
            SectionCard(
                title = "代理范围",
                modifier = Modifier.padding(top = D.gap),
            ) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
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
                AnimatedValueText(
                    text = if (whitelist) {
                        "只有勾选的应用经 VPN 出网，其余应用直连。"
                    } else {
                        "所有应用都经 VPN 出网，无需配置应用清单。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = D.titleGap),
                )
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
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(top = D.gap),
            ) { white ->
                if (!white) {
                    Box(Modifier.fillMaxSize())
                } else {
                    AppListCard(
                        apps = apps,
                        loading = loading,
                        summary = summary,
                        query = query,
                        onQueryChange = { query = it },
                        group = group,
                        onGroupChange = { group = it },
                        onToggle = onToggle,
                        onSetAll = onSetAll,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

/** 「应用清单」卡：工具条（统计 + 批量 + 搜索 + 分组）固定，列表在卡内滚动。 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun AppListCard(
    apps: List<AppItemUi>,
    loading: Boolean,
    summary: String,
    query: String,
    onQueryChange: (String) -> Unit,
    group: Int,
    onGroupChange: (Int) -> Unit,
    onToggle: (String, Boolean) -> Unit,
    onSetAll: (List<String>, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val filtered = remember(apps, query, group) {
        val q = query.trim().lowercase()
        apps.filter { app ->
            val hitQuery = q.isEmpty() ||
                app.label.lowercase().contains(q) ||
                app.pkg.lowercase().contains(q)
            val hitGroup = when (group) {
                1 -> !app.system
                2 -> app.system
                else -> true
            }
            hitQuery && hitGroup
        }
    }

    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerLow),
        border = BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = D.cardPad, end = 6.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "应用清单",
                    style = MaterialTheme.typography.titleSmall,
                    color = scheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = { onSetAll(filtered.map { it.pkg }, true) },
                    enabled = !loading,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) { Text("全选") }
                TextButton(
                    onClick = { onSetAll(filtered.map { it.pkg }, false) },
                    enabled = !loading,
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) { Text("清空") }
            }
            Text(
                text = if (loading) "正在加载应用列表…" else summary,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = D.cardPad),
            )

            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = { Text("搜索应用（名称或包名）") },
                leadingIcon = {
                    Icon(
                        Icons.Filled.Search,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                },
                singleLine = true,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = D.cardPad)
                    .padding(top = 10.dp),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = D.cardPad)
                    .padding(top = D.titleGap, bottom = D.gap),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf("全部", "第三方", "系统").forEachIndexed { idx, label ->
                    FilterChip(
                        selected = group == idx,
                        onClick = { onGroupChange(idx) },
                        label = { Text(label) },
                        leadingIcon = if (group == idx) {
                            {
                                Icon(
                                    Icons.Filled.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        } else {
                            null
                        },
                    )
                }
            }

            HorizontalDivider(color = scheme.outlineVariant)
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())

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
                                GroupLabel(
                                    text = "$title · ${list.size}",
                                    modifier = Modifier.padding(
                                        start = D.cardPad,
                                        end = D.cardPad,
                                        top = if (idx == 0) 6.dp else D.gap,
                                        bottom = 2.dp,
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

/** 一条应用：ListItem + 尾部 Checkbox；选中行铺一层 secondaryContainer 以便扫读。 */
@Composable
private fun AppItemRow(app: AppItemUi, onToggle: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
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
                color = scheme.onSurfaceVariant,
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
                        .background(scheme.surfaceVariant),
                )
            }
        },
        trailingContent = {
            Checkbox(checked = app.selected, onCheckedChange = null)
        },
        colors = ListItemDefaults.colors(
            containerColor = if (app.selected) {
                scheme.secondaryContainer.copy(alpha = 0.45f)
            } else {
                Color.Transparent
            },
        ),
        modifier = modifier.clickable { onToggle(!app.selected) },
    )
}