package com.example.gpstest.ui.screens.skychart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SatelliteAlt
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.example.gpstest.domain.model.GnssSatellite
import com.example.gpstest.ui.theme.SkyMint
import com.example.gpstest.ui.theme.SkyMist

internal fun DrawScope.drawSkyGrid(
    radius: Float,
    color: Color,
) {
    val thin = 0.75.dp.toPx()
    val grid = color.copy(alpha = color.alpha * 0.55f)
    drawCircle(color, radius, style = Stroke(1.dp.toPx()))
    drawCircle(grid, radius * 2f / 3f, style = Stroke(thin))
    drawCircle(grid, radius / 3f, style = Stroke(thin))
    for (degrees in 0 until 360 step 5) {
        val direction = skyOffset(degrees.toFloat(), 0f, radius)
        val major = degrees % 30 == 0
        if (degrees % 90 == 0) drawLine(grid, center, center + direction, thin)
        drawLine(
            color = if (major) color else grid,
            start = center + direction * (if (major) 0.93f else 0.97f),
            end = center + direction,
            strokeWidth = if (major) 1.5.dp.toPx() else thin,
        )
    }
}

@Composable
internal fun SkyPreview(
    satellites: List<GnssSatellite>,
    modifier: Modifier = Modifier,
) {
    val positions = skyMarkers(satellites).values
    Box(modifier = modifier.aspectRatio(1f), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = size.minDimension / 2f - 7.dp.toPx()
            drawCircle(
                brush = Brush.radialGradient(listOf(SkyMint.copy(alpha = 0.14f), Color.Transparent)),
                radius = radius,
            )
            drawSkyGrid(radius, SkyMist.copy(alpha = 0.54f))
            val north =
                Path().apply {
                    moveTo(center.x, 0f)
                    lineTo(center.x - 4.dp.toPx(), 8.dp.toPx())
                    lineTo(center.x + 4.dp.toPx(), 8.dp.toPx())
                    close()
                }
            drawPath(north, SkyMint)
            for (satellite in positions) {
                val point = center + skyOffset(satellite.azimuthDegrees, satellite.elevationDegrees, radius)
                if (satellite.usedInFix) {
                    drawCircle(SkyMint.copy(alpha = 0.22f), 6.dp.toPx(), point)
                    drawCircle(SkyMint, 3.dp.toPx(), point)
                } else {
                    drawCircle(SkyMist, 2.5.dp.toPx(), point, style = Stroke(1.25.dp.toPx()))
                }
            }
        }
        if (positions.isEmpty()) {
            Icon(Icons.Outlined.SatelliteAlt, contentDescription = null, modifier = Modifier.size(28.dp), tint = SkyMint)
        }
    }
}
