package dev.placeholder.running.history

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dev.placeholder.running.core.analysis.RoutePolyline
import kotlin.math.cos
import kotlin.math.max

/**
 * A route's shape normalised to a unit square (x right, y down, aspect kept, centred), one float
 * array per segment as x0,y0,x1,y1,... Computed once per run off the main thread, so list rows
 * only scale and draw while scrolling.
 */
class ThumbnailShape(val segments: List<FloatArray>) {
    companion object {
        fun of(polyline: String?): ThumbnailShape? {
            val segs = RoutePolyline.decode(polyline).filter { it.size >= 2 }
            val all = segs.flatten()
            if (all.size < 2) return null
            val lat0 = Math.toRadians(all.sumOf { it.latitude } / all.size)
            val k = cos(lat0)
            val minX = all.minOf { it.longitude * k }
            val maxX = all.maxOf { it.longitude * k }
            val minY = all.minOf { it.latitude }
            val maxY = all.maxOf { it.latitude }
            val span = max(max(maxX - minX, maxY - minY), 1e-9)
            val offX = (1 - (maxX - minX) / span) / 2
            val offY = (1 - (maxY - minY) / span) / 2
            return ThumbnailShape(
                segs.map { seg ->
                    FloatArray(seg.size * 2).also { a ->
                        seg.forEachIndexed { i, p ->
                            a[2 * i] = (offX + (p.longitude * k - minX) / span).toFloat()
                            a[2 * i + 1] = (1 - offY - (p.latitude - minY) / span).toFloat()
                        }
                    }
                },
            )
        }
    }
}

@Composable
fun RouteThumbnail(shape: ThumbnailShape?, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary
    Canvas(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        shape ?: return@Canvas
        val pad = 6.dp.toPx()
        val side = minOf(size.width, size.height) - 2 * pad
        val ox = (size.width - side) / 2
        val oy = (size.height - side) / 2
        val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        for (a in shape.segments) {
            val path = Path().apply {
                moveTo(ox + a[0] * side, oy + a[1] * side)
                var i = 2
                while (i < a.size) {
                    lineTo(ox + a[i] * side, oy + a[i + 1] * side)
                    i += 2
                }
            }
            drawPath(path, color, style = stroke)
        }
    }
}
