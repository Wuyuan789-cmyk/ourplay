package com.callacat.ourplay.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.callacat.ourplay.R
import com.callacat.ourplay.ui.components.D
import com.callacat.ourplay.ui.components.SectionCard
import com.callacat.ourplay.ui.theme.AppReduceMotion
import com.callacat.ourplay.ui.theme.AppTheme
import com.callacat.ourplay.ui.theme.Motion
import com.callacat.ourplay.ui.theme.swapTransition
import dev.shizzi.AdbPairingService
import dev.shizzi.AdbSettings

/**
 * 分屏配对页（独立 PairingActivity）：上半屏是系统无线调试页，
 * 本页在下半屏输 6 位配对码。输入框和确认按钮放最上面——分屏时本页只剩半屏高。
 *
 * 过渡：分屏本身的窗口动画由系统控制（应用改不了），页内这条链自己做——
 * 入场淡入上移 → 输入 / 配对中 → 配对成功（缩放+淡入，成功图标 spring 弹出）。
 */
@Composable
fun PairingScreen() {
    val ctx = LocalContext.current
    val pairing by AdbPairingService.state.collectAsState()
    val reduce = AppReduceMotion
    var code by remember { mutableStateOf("") }
    var submittedCode by remember { mutableStateOf<String?>(null) }
    var submittedRevision by remember { mutableLongStateOf(-1L) }

    // 配对码满 6 位自动提交一次：失败后 busy 翻回 false 不能再自动重提（否则 30ms 一次连打），
    // 只有改码或端口变了（revision 递增，说明重新发现了当前配对端口）才允许再次自动提交
    LaunchedEffect(code, pairing.active, pairing.busy, pairing.revision) {
        if (code.length < 6) { submittedCode = null; return@LaunchedEffect }
        if (!pairing.active || pairing.busy) return@LaunchedEffect
        if (submittedCode == code && submittedRevision == pairing.revision) return@LaunchedEffect
        submittedCode = code
        submittedRevision = pairing.revision
        AdbPairingService.submit(ctx, code)
    }

    // 入场：分屏刚起来时内容不硬闪（减少动效时直接到位）
    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { appeared = true }
    val enterAlpha by animateFloatAsState(
        targetValue = if (appeared || reduce) 1f else 0f,
        animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
        label = "pair-enter-alpha",
    )
    val enterShift by animateFloatAsState(
        targetValue = if (appeared || reduce) 0f else 18f,
        animationSpec = tween(Motion.ENTER, easing = Motion.EASE),
        label = "pair-enter-shift",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            // 分屏下半屏贴屏幕底：不给 systemBars 留白会把「打开无线调试设置」压进手势条里
            .systemBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = D.screenH),
    ) {
        Spacer(Modifier.height(D.gap))
        Box(
            Modifier.graphicsLayer {
                alpha = enterAlpha
                translationY = enterShift.dp.toPx()
            },
        ) {
            SectionCard(title = "无线调试配对", icon = R.drawable.ic_vpn_key) {
                val contentTransition = if (reduce) {
                    fadeIn(tween(90)) togetherWith fadeOut(tween(60))
                } else {
                    (fadeIn(tween(Motion.ENTER, easing = Motion.EASE)) +
                        scaleIn(tween(Motion.ENTER, easing = Motion.EASE), initialScale = 0.94f)) togetherWith
                        (fadeOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT)) +
                            scaleOut(tween(Motion.EXIT, easing = Motion.EASE_EXIT), targetScale = 0.97f))
                }
                AnimatedContent(
                    targetState = pairing.finished,
                    transitionSpec = { contentTransition },
                    label = "pair-content",
                ) { finished ->
                    // AnimatedContent 的内容槽是 Box：不套 Column 的话输入框/按钮/提示会叠在一起
                    Column(Modifier.fillMaxWidth()) {
                        if (finished) {
                            PairingSuccess(pairing.status, reduce)
                        } else {
                            PairingInput(
                                code = code,
                                onCodeChange = { code = it },
                                pairingBusy = pairing.busy,
                                pairingActive = pairing.active,
                                status = pairing.status,
                                onSubmit = { AdbPairingService.submit(ctx, code) },
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(D.gap))
    }
}

@Composable
private fun PairingInput(
    code: String,
    onCodeChange: (String) -> Unit,
    pairingBusy: Boolean,
    pairingActive: Boolean,
    status: String,
    onSubmit: () -> Unit,
) {
    val ctx = LocalContext.current
    OutlinedTextField(
        value = code,
        onValueChange = { onCodeChange(it.filter(Char::isDigit).take(6)) },
        label = { Text("6 位配对码") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth(),
    )
    ActionButton("确认配对", enabled = code.length == 6 && !pairingBusy, onClick = onSubmit)
    AnimatedVisibility(
        visible = pairingBusy,
        enter = fadeIn(tween(Motion.MICRO)) + expandVertically(tween(Motion.ENTER, easing = Motion.EASE)),
        exit = fadeOut(tween(Motion.MICRO)) + shrinkVertically(tween(Motion.EXIT, easing = Motion.EASE_EXIT)),
    ) {
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = D.s4))
    }
    AnimatedStatus(status)
    val blocked = remember { AdbSettings.backgroundPopupBlocked(ctx) }
    if (blocked == true) {
        Hint("系统会静默忽略分屏请求：先允许「后台弹出界面」权限")
        TextButton(
            onClick = { AdbSettings.openPermEditor(ctx) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("去开启后台弹出界面") }
    }
    Hint(
        if (pairingActive) "在设置页点「使用配对码配对设备」，配对码弹窗留在设置那边，在这里输码。"
        else "等待系统无线调试页给出配对端口…",
    )
}

/** 配对成功：成功图标 spring 弹出 + 文案淡入；不自动跳转（跳转会把设置页留成屏顶小条）。 */
@Composable
private fun PairingSuccess(status: String, reduce: Boolean) {
    val checkScale = remember { Animatable(if (reduce) 1f else 0.55f) }
    val checkAlpha = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!reduce) {
            checkScale.animateTo(1f, Motion.POP_SPRING)
            checkAlpha.animateTo(1f, tween(Motion.MICRO))
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            painter = painterResource(R.drawable.ic_check),
            contentDescription = null,
            tint = AppTheme.stateConnected,
            modifier = Modifier
                .size(20.dp)
                .graphicsLayer {
                    scaleX = checkScale.value
                    scaleY = checkScale.value
                    alpha = checkAlpha.value
                },
        )
        Spacer(Modifier.width(D.s8))
        Text(
            text = "配对成功",
            style = MaterialTheme.typography.titleMedium,
            color = AppTheme.stateConnected,
        )
    }
    AnimatedStatus(status)
    Hint("在设置页按返回退出，应用自动回到全屏")
}

/** 状态行：随文字切换淡入淡出，失败/成功的提示不会突变。 */
@Composable
private fun AnimatedStatus(status: String) {
    val transition = swapTransition()
    AnimatedContent(
        targetState = status,
        transitionSpec = { transition },
        label = "pair-status",
    ) { text ->
        if (text.isBlank()) Spacer(Modifier.height(D.s4)) else Hint(text)
    }
}
