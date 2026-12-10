package dev.placeholder.running.summary

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.placeholder.running.core.analysis.ChartPoint

/**
 * A small line chart over distance, drawn with Canvas (no chart library needed).
 * [invert]: smaller values on top (for pace, where lower is faster).
 * Labels show the range; [formatY] formats values, [description] is read by screen readers.
 * [minSpan]: the y axis covers at least this range, so small wobbles stay small (cadence).
 */
@Composable
fun LineChart(
    points: List<ChartPoint>,
    color: Color,
    formatY: (Double) -> String,
    description: String,
    modifier: Modifier = Modifier,
    invert: Boolean = false,
    fill: Boolean = false,
    minSpan: Double = 0.0,
) {
    if (points.size < 2) return
    val values = points.map { it.value }
    // Clip extreme values (GPS spikes) to the 2nd-98th percentile so the chart stays readable.
    val sorted = values.sorted()
    val dataLo = sorted[((sorted.size - 1) * 0.02).toInt()]
    val dataHi = sorted[((sorted.size - 1) * 0.98).toInt()]
    val span = maxOf(dataHi - dataLo, minSpan, 1e-6).let { if (it <= 1e-6) 1.0 else it }
    val mid = (dataLo + dataHi) / 2
    val lo = if (dataHi - dataLo >= span) dataLo else mid - span / 2
    val hi = if (dataHi - dataLo >= span) dataHi else mid + span / 2
    val maxX = points.last().distanceMeters.coerceAtLeast(1.0)
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    Column(modifier.semantics { contentDescription = description }) {
        Row(Modifier.fillMaxWidth()) {
            Text(formatY(if (invert) lo else hi), style = MaterialTheme.typography.labelSmall, color = labelColor)
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(120.dp)
                .clip(RoundedCornerShape(8.dp)),
        ) {
            Canvas(Modifier.matchParentSize().testTag("chart")) {
                val w = size.width
                val h = size.height
                fun x(d: Double) = (d / maxX * w).toFloat()
                fun y(v: Double): Float {
                    val f = ((v.coerceIn(lo, hi) - lo) / (hi - lo)).toFloat()
                    return if (invert) f * h else h - f * h
                }
                for (k in 1..3) drawLine(gridColor, Offset(0f, h * k / 4), Offset(w, h * k / 4), strokeWidth = 1f)
                val path = Path().apply {
                    moveTo(x(points[0].distanceMeters), y(points[0].value))
                    for (p in points.drop(1)) lineTo(x(p.distanceMeters), y(p.value))
                }
                if (fill) {
                    val area = Path().apply {
                        addPath(path)
                        lineTo(x(points.last().distanceMeters), h)
                        lineTo(x(points.first().distanceMeters), h)
                        close()
                    }
                    drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.35f), color.copy(alpha = 0.05f))))
                }
                drawPath(path, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Text(formatY(if (invert) hi else lo), style = MaterialTheme.typography.labelSmall, color = labelColor, modifier = Modifier.weight(1f))
            Text("%.1f km".format(maxX / 1000), style = MaterialTheme.typography.labelSmall, color = labelColor)
        }
    }
}

/** Gradient bar explaining the route colours: slow on the left, fast on the right. */
@Composable
fun PaceLegend(slowLabel: String, fastLabel: String, modifier: Modifier = Modifier) {
    Column(modifier.testTag("pace_legend")) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(5.dp)),
        ) {
            Canvas(Modifier.matchParentSize()) { drawRect(Brush.horizontalGradient(PaceColors.stops)) }
        }
        Row(Modifier.fillMaxWidth()) {
            Text(slowLabel, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
            Text(fastLabel, style = MaterialTheme.typography.labelSmall)
        }
    }
}
