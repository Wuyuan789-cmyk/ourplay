package com.callacat.ourplay.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.callacat.ourplay.ui.theme.AppTheme

/** 迷你折线：节点/地区延迟的最近采样，越平越稳。 */
@Composable
fun Sparkline(
    values: List<Long>,
    modifier: Modifier = Modifier,
    color: androidx.compose.ui.graphics.Color? = null,
) {
    val palette = AppTheme
    val lineColor = color ?: palette.stateConnected
    if (values.size < 2) return
    Canvas(modifier) {
        val min = values.min().toFloat()
        val max = values.max().toFloat()
        val span = (max - min).coerceAtLeast(1f)
        val stepX = size.width / (values.size - 1)
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = stepX * i
            val y = size.height - (v - min) / span * size.height
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path = path,
            color = lineColor.copy(alpha = 0.85f),
            style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round),
        )
        val lastY = size.height - (values.last() - min) / span * size.height
        drawCircle(lineColor, radius = 1.8.dp.toPx(), center = Offset(size.width, lastY))
    }
}
