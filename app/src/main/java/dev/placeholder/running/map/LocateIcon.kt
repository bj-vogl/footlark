package dev.placeholder.running.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** "Centre on me" crosshair, drawn in code (original, no icon library needed). */
@Composable
fun LocateIcon(modifier: Modifier = Modifier) {
    val color = LocalContentColor.current
    Canvas(modifier.size(24.dp)) {
        val c = center
        val stroke = 2.dp.toPx()
        val ring = size.minDimension * 0.30f
        drawCircle(color, radius = ring, center = c, style = Stroke(stroke))
        drawCircle(color, radius = size.minDimension * 0.12f, center = c)
        val inner = ring
        val outer = size.minDimension * 0.46f
        drawLine(color, Offset(c.x, c.y - outer), Offset(c.x, c.y - inner), stroke)
        drawLine(color, Offset(c.x, c.y + inner), Offset(c.x, c.y + outer), stroke)
        drawLine(color, Offset(c.x - outer, c.y), Offset(c.x - inner, c.y), stroke)
        drawLine(color, Offset(c.x + inner, c.y), Offset(c.x + outer, c.y), stroke)
    }
}
