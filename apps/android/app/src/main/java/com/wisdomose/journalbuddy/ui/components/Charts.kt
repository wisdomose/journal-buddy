package com.wisdomose.journalbuddy.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wisdomose.journalbuddy.ui.theme.JbColors

/**
 * Equity curve (Dashboard, Analytics): the running total, a black line over a light area, from 0 at the
 * start, and in grey what following every rule would have made. One value per closed trade.
 */
@Composable
fun EquityCurve(total: List<Float>, rulesFollowed: List<Float>, modifier: Modifier = Modifier, height: Dp = 96.dp) {
    Canvas(modifier.fillMaxWidth().height(height)) {
        val series = listOf(0f) + total
        val ruled = listOf(0f) + rulesFollowed
        val lo = (series + ruled).min()
        val hi = (series + ruled).max()
        val span = (hi - lo).takeIf { it > 0f } ?: 1f
        fun x(i: Int) = if (series.size == 1) 0f else size.width * i / (series.size - 1)
        fun y(v: Float) = size.height - 2f - (v - lo) / span * (size.height - 4f)
        val line = Path().apply { series.forEachIndexed { i, v -> if (i == 0) moveTo(x(i), y(v)) else lineTo(x(i), y(v)) } }
        val area = Path().apply { addPath(line); lineTo(x(series.lastIndex), size.height); lineTo(0f, size.height); close() }
        drawPath(area, Color(0x0A000000))
        val grey = Path().apply { ruled.forEachIndexed { i, v -> if (i == 0) moveTo(x(i), y(v)) else lineTo(x(i), y(v)) } }
        drawPath(grey, JbColors.lineGrey, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(line, JbColors.black, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        if (series.size == 1) drawCircle(JbColors.black, 2.dp.toPx(), Offset(0f, y(series[0])))
    }
}

/** The value range a [LineChart] spans: every point of every line, and 0 (where each line starts). */
fun lineChartBounds(lines: List<List<Float>>): Pair<Float, Float> {
    val all = lines.flatten() + 0f
    val lo = all.min()
    val hi = all.max()
    return if (hi > lo) lo to hi else (lo - 1f) to (hi + 1f)
}

/**
 * Several running totals on one scale (Compare: equity in R by trade number). Each line starts at 0 before
 * its first trade and point i is after trade i, so items with different numbers of trades line up by trade
 * number. A zero line in the border colour over three light grid lines, as `Mobile — Compare` draws it.
 */
@Composable
fun LineChart(lines: List<List<Float>>, colors: List<Color>, modifier: Modifier = Modifier, height: Dp = 130.dp) {
    Canvas(modifier.fillMaxWidth().height(height)) {
        val points = (lines.maxOfOrNull { it.size } ?: 0) + 1
        val (lo, hi) = lineChartBounds(lines)
        val span = hi - lo
        val top = 2f
        val usable = size.height - 4f
        fun x(i: Int) = if (points == 1) 0f else size.width * i / (points - 1)
        fun y(v: Float) = top + (hi - v) / span * usable
        for (k in 0..3) {
            val gy = top + usable * k / 3f
            drawLine(JbColors.tint, Offset(0f, gy), Offset(size.width, gy), 1.dp.toPx())
        }
        drawLine(JbColors.border, Offset(0f, y(0f)), Offset(size.width, y(0f)), 1.dp.toPx())
        lines.forEachIndexed { n, line ->
            if (line.isEmpty()) return@forEachIndexed
            val path = Path().apply {
                moveTo(x(0), y(0f))
                line.forEachIndexed { i, v -> lineTo(x(i + 1), y(v)) }
            }
            drawPath(path, colors[n % colors.size], style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
