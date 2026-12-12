package com.example.gpstest.ui.screens.skychart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import com.example.gpstest.R
import com.example.gpstest.domain.model.GnssSatellite
import com.example.gpstest.ui.components.color
import kotlin.math.cos
import kotlin.math.sin

private data class SatellitePlot(
    val satellite: GnssSatellite,
    val x: Float,
    val y: Float,
    val visualRadius: Float,
    val animAlpha: Float,
)

/**
 * 天空图极坐标画布。中心 = 天顶（仰角 90°），边缘 = 地平线（仰角 0°）。
 * 卫星点半径与 CN0 成正比（信号越强，点越大）。
 * 方位角 0° = 正北（坐标变换见 [skyOffset]）。
 */
@Composable
fun SkyChartView(
    satellites: List<AnimatedSatellite>,
    transformState: SkyChartTransformState,
    headingDegrees: Float,
    onSatelliteClick: (GnssSatellite) -> Unit,
    modifier: Modifier = Modifier,
    filteredOut: Boolean = false,
) {
    // 缓存整张天空图的编号与刻度，避免每次旋转和缩放都重新排版。
    val textMeasurer = rememberTextMeasurer(cacheSize = 96)
    val density = LocalDensity.current
    val scheme = MaterialTheme.colorScheme
    val bgColor = scheme.surfaceContainerLowest
    val gridColor = scheme.primary.copy(alpha = 0.42f)
    val labelColor = scheme.onSurfaceVariant

    BoxWithConstraints(modifier = modifier) {
        val sizePx = with(density) { minOf(maxWidth, maxHeight).toPx() }
        val center = Offset(sizePx / 2f, sizePx / 2f)
        val maxRadius = sizePx / 2f - with(density) { 24.dp.toPx() }
        val touchRadius = with(density) { 20.dp.toPx() }

        val plots =
            satellites.map { anim ->
                val point = center + skyOffset(anim.azimuthDegrees, anim.elevationDegrees, maxRadius)
                val visualRadius =
                    with(density) {
                        (5f + (anim.satellite.cn0DbHz.coerceIn(0f, 50f) / 50f) * 5f).dp.toPx()
                    }
                SatellitePlot(anim.satellite, point.x, point.y, visualRadius, anim.alpha)
            }

        // Stable keys for pointerInput; latest values read via rememberUpdatedState
        // so az/el/alpha animation does not cancel gestures mid-flight.
        val latestPlots = rememberUpdatedState(plots)
        val latestTransformState = rememberUpdatedState(transformState)
        val latestHeadingDegrees = rememberUpdatedState(headingDegrees)
        val latestOnSatelliteClick = rememberUpdatedState(onSatelliteClick)
        val context = LocalContext.current
        val chartDescription =
            context.getString(
                R.string.sky_chart_content_description,
                plots.size,
            )
        val waitingText = context.getString(if (filteredOut) R.string.satellite_filter_empty else R.string.sky_chart_waiting_direction)

        Canvas(
            modifier =
                Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .semantics {
                        contentDescription = chartDescription
                    }.pointerInput(
                        transformState.northUp,
                        center,
                        maxRadius,
                    ) {
                        // headingDegrees/scale/offset read via rememberUpdatedState so
                        // ~60Hz heading updates and live pan/zoom do not restart gestures.
                        detectTransformGestures { centroid, pan, zoom, _ ->
                            val ts = latestTransformState.value
                            val heading = latestHeadingDegrees.value
                            if (zoom != 1f) {
                                ts.applyZoom(
                                    centroid = centroid,
                                    zoomChange = zoom,
                                    center = center,
                                    maxRadius = maxRadius,
                                )
                            }
                            if (pan != Offset.Zero) {
                                val adjustedPan =
                                    if (ts.northUp) {
                                        rotateOffset(pan, heading)
                                    } else {
                                        pan
                                    }
                                ts.applyPan(adjustedPan, maxRadius)
                            }
                        }
                    }.pointerInput(
                        transformState.northUp,
                        center,
                        maxRadius,
                    ) {
                        detectTapGestures(
                            onDoubleTap = {
                                latestTransformState.value.resetScaleAndOffset()
                            },
                            onTap = { screenOffset ->
                                val ts = latestTransformState.value
                                val heading = latestHeadingDegrees.value
                                val chartPoint =
                                    screenToChart(
                                        point = screenOffset,
                                        center = center,
                                        scale = ts.scale,
                                        offset = ts.offset,
                                        headingDeg = if (ts.northUp) heading else 0f,
                                        northUp = ts.northUp,
                                    )
                                val hit =
                                    latestPlots.value
                                        .filter { it.animAlpha > 0.5f }
                                        .minByOrNull { plot ->
                                            val dx = chartPoint.x - plot.x
                                            val dy = chartPoint.y - plot.y
                                            dx * dx + dy * dy
                                        }
                                if (hit != null) {
                                    val dx = chartPoint.x - hit.x
                                    val dy = chartPoint.y - hit.y
                                    if (dx * dx + dy * dy <= touchRadius * touchRadius) {
                                        latestOnSatelliteClick.value(hit.satellite)
                                    }
                                }
                            },
                        )
                    },
        ) {
            val scale = transformState.scale
            val pan = transformState.offset
            val northUp = transformState.northUp
            val heading = if (northUp) headingDegrees else 0f

            withTransform({
                // Order: translate(center) → rotate(-heading) → translate(offset) → scale
                translate(left = center.x, top = center.y)
                if (northUp) {
                    rotate(degrees = -heading, pivot = Offset.Zero)
                }
                translate(left = pan.x, top = pan.y)
                scale(scaleX = scale, scaleY = scale, pivot = Offset.Zero)
                // Shift so absolute center-based coords still work under the stack
                translate(left = -center.x, top = -center.y)
            }) {
                // 背景
                drawCircle(color = bgColor, radius = maxRadius, center = center)

                drawSkyGrid(maxRadius, gridColor)
                val occupied = plots.mapTo(ArrayList()) { Rect(Offset(it.x, it.y), it.visualRadius + 1.dp.toPx()) }

                // 仰角标签 (30°, 60°)
                for (el in listOf(30f, 60f)) {
                    val r = (1f - el / 90f) * maxRadius
                    val labelResult =
                        textMeasurer.measure(
                            text = AnnotatedString("${el.toInt()}°"),
                            style = TextStyle(fontSize = 10.sp),
                        )
                    val origin = Offset(center.x + 4f, center.y - r - labelResult.size.height.toFloat())
                    occupied.add(Rect(origin, labelResult.size.toSize()))
                    drawText(
                        textLayoutResult = labelResult,
                        color = labelColor,
                        topLeft = origin,
                    )
                }

                // 方位标签 (N, S, E, W)
                val directions = listOf("N" to -90f, "E" to 0f, "S" to 90f, "W" to 180f)
                for ((label, angleDeg) in directions) {
                    val angleRad = Math.toRadians(angleDeg.toDouble())
                    val labelR = maxRadius + with(density) { 12.dp.toPx() }
                    val lx = center.x + labelR * cos(angleRad).toFloat()
                    val ly = center.y + labelR * sin(angleRad).toFloat()
                    val labelResult =
                        textMeasurer.measure(
                            text = AnnotatedString(label),
                            style = TextStyle(fontSize = 12.sp),
                        )
                    val origin = Offset(lx - labelResult.size.width / 2f, ly - labelResult.size.height / 2f)
                    occupied.add(Rect(origin, labelResult.size.toSize()))
                    drawText(
                        textLayoutResult = labelResult,
                        color = labelColor,
                        topLeft = origin,
                    )
                }

                // 绘制卫星点
                for (plot in plots) {
                    if (plot.animAlpha <= 0.01f) continue

                    val sat = plot.satellite
                    val color = sat.constellation.color
                    val alpha = (if (sat.usedInFix) 1f else 0.15f) * plot.animAlpha
                    val borderWidth = if (sat.usedInFix) with(density) { 2.dp.toPx() } else with(density) { 1.dp.toPx() }

                    drawCircle(
                        color = color.copy(alpha = alpha),
                        radius = plot.visualRadius,
                        center = Offset(plot.x, plot.y),
                    )
                    drawCircle(
                        color = color.copy(alpha = (if (sat.usedInFix) 1f else 0.7f) * plot.animAlpha),
                        radius = plot.visualRadius,
                        center = Offset(plot.x, plot.y),
                        style = Stroke(width = borderWidth),
                    )

                    val svidLabel =
                        textMeasurer.measure(
                            text = AnnotatedString(sat.svid.toString()),
                            style = TextStyle(fontSize = 10.sp),
                        )
                    val bounds =
                        skyLabelBounds(
                            point = Offset(plot.x, plot.y),
                            distance = plot.visualRadius + 2.dp.toPx(),
                            label = svidLabel.size.toSize(),
                            canvas = size,
                            occupied = occupied,
                        )
                    occupied.add(bounds.inflate(1.dp.toPx()))
                    drawText(
                        textLayoutResult = svidLabel,
                        color = scheme.onSurface.copy(alpha = plot.animAlpha),
                        topLeft = bounds.topLeft,
                    )
                }
            }

            // 空状态提示 — outside transform so stays readable when zoomed
            if (plots.isEmpty()) {
                val textResult =
                    textMeasurer.measure(
                        text = AnnotatedString(waitingText),
                        style = TextStyle(fontSize = 14.sp),
                        constraints = Constraints(maxWidth = (size.width - 24.dp.toPx()).toInt().coerceAtLeast(1)),
                    )
                val labelWidth = textResult.size.width + 24.dp.toPx()
                val labelHeight = textResult.size.height + 12.dp.toPx()
                drawRoundRect(
                    color = scheme.surfaceContainer,
                    topLeft = Offset(center.x - labelWidth / 2f, center.y - labelHeight / 2f),
                    size = Size(labelWidth, labelHeight),
                    cornerRadius = CornerRadius(labelHeight / 2f),
                )
                drawText(
                    textLayoutResult = textResult,
                    color = labelColor,
                    topLeft =
                        Offset(
                            center.x - textResult.size.width / 2f,
                            center.y - textResult.size.height / 2f,
                        ),
                )
            }
        }
    }
}
