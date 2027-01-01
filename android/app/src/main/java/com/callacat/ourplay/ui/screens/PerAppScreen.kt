package com.callacat.ourplay.ui.screens

import kotlinx.collections.immutable.ImmutableList
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.callacat.ourplay.PerAppConfig
import com.callacat.ourplay.ui.AppItemUi
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.components.EmptyState
import com.callacat.ourplay.ui.components.GroupLabel
import com.callacat.ourplay.ui.components.PageHeader
import com.callacat.ourplay.ui.theme.Motion
import com.callacat.ourplay.ui.components.ShimmerBlock

/**
 * 分应用代理页。
 *
 * 整页是一个 LazyColumn：代理范围卡 → 搜索条 → 分组 chips → 应用行（按段首尾圆角的
 * 分组卡片）。头部随列表滚动一起滚走，不再像以前那样把「应用清单」卡的头固定在
 * 屏幕上半、列表只占下半。全选/清空放顶栏 actions，摘要放顶栏副标题。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PerAppScreen(
    apps: ImmutableList<AppItemUi>,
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
    var group by remember { mutableIntStateOf(0) }
    // 搜索条默认收起（顶栏搜索图标切换）：头部只留模式切换和分组，列表更早露出
    var searching by remember { mutableStateOf(false) }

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

    Scaffold(
        containerColor = scheme.background,
        topBar = {
            PageHeader(
                title = "分应用代理",
                subtitle = if (loading) "正在加载应用列表…" else summary,
                onBack = onBack,
                actions = {
                    if (whitelist) {
                        IconButton(onClick = {
                            searching = !searching
                            if (!searching) query = ""
                        }) {
                            Icon(Icons.Filled.Search, contentDescription = "搜索")
                        }
                        TextButton(
                            onClick = { onSetAll(filtered.map { it.pkg }, true) },
                            enabled = !loading,
                            contentPadding = PaddingValues(horizontal = D.s8),
                        ) { Text("全选") }
                        TextButton(
                            onClick = { onSetAll(filtered.map { it.pkg }, false) },
                            enabled = !loading,
                            contentPadding = PaddingValues(horizontal = D.s8),
                        ) { Text("清空") }
                    }
                },
            )
        },
    ) { inner ->
        LazyColumn(
            modifier = Modifier
                .padding(inner)
                .fillMaxSize(),
            contentPadding = PaddingValues(horizontal = D.screenH, vertical = D.gap),
        ) {
            item(key = "mode") {
                // 模式切换：裸分段控件（摘要已在顶栏副标题，不再重复说明）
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
            }

            if (!whitelist) return@LazyColumn

            if (searching) {
                item(key = "search") {
                    CompactSearchField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = D.gap),
                    )
                }
            }
            item(key = "chips") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = D.s8),
                    horizontalArrangement = Arrangement.spacedBy(D.s8),
                ) {
                    listOf("全部", "第三方", "系统").forEachIndexed { idx, label ->
                        FilterChip(
                            selected = group == idx,
                            onClick = { group = idx },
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
            }
            if (loading) {
                items(6, key = { "skel-$it" }) { AppRowSkeleton() }
            } else if (filtered.isEmpty()) {
                item(key = "empty") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        EmptyState(
                            iconRes = com.callacat.ourplay.R.drawable.ic_apps,
                            title = "没有匹配的应用",
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            } else {
                val sections: List<Pair<String?, List<AppItemUi>>> = if (group == 0) {
                    listOf(
                        "第三方应用" to filtered.filterNot { it.system },
                        "系统应用" to filtered.filter { it.system },
                    ).filter { (_, list) -> list.isNotEmpty() }
                } else {
                    listOf(null to filtered)
                }
                sections.forEachIndexed { sIdx, (title, list) ->
                    if (title != null) {
                        item(key = "hdr-$sIdx") {
                            GroupLabel(
                                text = "$title · ${list.size}",
                                modifier = Modifier.padding(
                                    top = if (sIdx == 0) D.gap else D.s16,
                                    bottom = D.s8,
                                ),
                            )
                        }
                    } else {
                        item(key = "gap-$sIdx") { Spacer(Modifier.height(D.gap)) }
                    }
                    itemsIndexed(list, key = { _, it -> it.pkg }) { i, app ->
                        val medium = MaterialTheme.shapes.medium
                        val shape: Shape = when {
                            list.size == 1 -> medium
                            i == 0 -> RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
                            i == list.lastIndex -> RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)
                            else -> RectangleShape
                        }
                        AppItemRow(
                            app = app,
                            shape = shape,
                            showDivider = i != list.lastIndex,
                            onToggle = { onToggle(app.pkg, it) },
                            // 搜索过滤 / 分组切换时让行位移动画化（Compose 1.7 的 LazyItemScope 扩展），
                            // 曲线走全局 Motion 令牌，和页面其它过渡同一个节奏
                            modifier = Modifier.animateItem(
                                fadeInSpec = tween(Motion.MICRO, easing = Motion.EASE),
                                placementSpec = spring(dampingRatio = 0.85f, stiffness = 380f),
                                fadeOutSpec = tween(Motion.MICRO, easing = Motion.EASE_EXIT),
                            ),
                        )
                    }
                }
            }
        }
    }
}

/** 紧凑搜索条（44dp 高，替代 56dp 的 OutlinedTextField）：FlClash 式圆角搜索框。 */
@Composable
private fun CompactSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface),
        cursorBrush = SolidColor(scheme.primary),
        modifier = modifier,
        decorationBox = { innerTextField ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(shape)
                    .background(scheme.surfaceContainerLow)
                    .border(1.dp, scheme.outlineVariant, shape)
                    .padding(horizontal = D.s12),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.Search,
                    contentDescription = null,
                    tint = scheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(D.s8))
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) {
                        Text(
                            text = "搜索应用（名称或包名）",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    innerTextField()
                }
            }
        },
    )
}

/** 一条应用：图标 + 名称/包名 + Checkbox；按分组首尾形状裁圆角、选中铺底色。 */
@Composable
private fun AppItemRow(
    app: AppItemUi,
    shape: Shape,
    showDivider: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val bg = if (app.selected) {
        scheme.secondaryContainer.copy(alpha = 0.55f)
    } else {
        scheme.surfaceContainerLow
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg)
            .clickable { onToggle(!app.selected) },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = D.s16, vertical = D.s8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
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
            Spacer(Modifier.width(D.s12))
            Column(Modifier.weight(1f)) {
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = app.pkg,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Checkbox(checked = app.selected, onCheckedChange = null)
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 68.dp),
                color = scheme.outlineVariant,
            )
        }
    }
}

/** 加载中的骨架行：40dp 图标位 + 两行文字位（shimmer 高光扫过）。 */
@Composable
private fun AppRowSkeleton() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = D.s16, vertical = D.s8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ShimmerBlock(Modifier.size(40.dp))
        Spacer(Modifier.width(D.s12))
        Column(Modifier.weight(1f)) {
            ShimmerBlock(
                modifier = Modifier
                    .fillMaxWidth(0.55f)
                    .height(16.dp),
            )
            Spacer(Modifier.height(D.s8))
            ShimmerBlock(
                modifier = Modifier
                    .fillMaxWidth(0.35f)
                    .height(12.dp),
            )
        }
    }
}
