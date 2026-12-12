package com.example.gpstest.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.gpstest.R
import com.example.gpstest.domain.model.GnssSatellite
import com.example.gpstest.domain.model.SignalStrength
import com.example.gpstest.ui.theme.SignalMedium
import com.example.gpstest.ui.theme.SignalStrong
import com.example.gpstest.ui.theme.SignalWeak

@Composable
fun SignalBarChart(
    satellites: List<GnssSatellite>,
    modifier: Modifier = Modifier,
) {
    val received = satellites.filter { it.cn0DbHz > 0f }
    val bars = received.sortedByDescending { it.cn0DbHz }.take(24)
    val grid = MaterialTheme.colorScheme.outlineVariant
    GpsCard(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GpsCardTitle(stringResource(R.string.signal_bar_chart_title), Modifier.weight(1f), icon = Icons.Outlined.BarChart)
            GpsCardMeta(stringResource(R.string.signal_bar_chart_unit))
        }
        if (bars.isEmpty()) {
            GpsCardMeta(stringResource(R.string.sky_chart_waiting), Modifier.padding(top = 16.dp))
            return@GpsCard
        }
        val description =
            bars.joinToString { "${it.getDisplayName()}-${it.svid} ${it.cn0DbHz.toInt()}" }
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.height(116.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                GpsCardMeta("50")
                GpsCardMeta("25")
                GpsCardMeta("0")
            }
            Canvas(
                modifier = Modifier.weight(1f).height(100.dp).semantics { contentDescription = description },
            ) {
                for (step in 0..4) {
                    val level = size.height * step / 4f
                    drawLine(grid, Offset(0f, level), Offset(size.width, level), 0.5.dp.toPx())
                }
                val slot = size.width / bars.size
                val width = minOf(slot * 0.69f, 22.dp.toPx())
                bars.forEachIndexed { index, satellite ->
                    val height = size.height * satellite.cn0DbHz.coerceIn(0f, 50f) / 50f
                    drawRoundRect(
                        color = getSignalColor(satellite.cn0DbHz),
                        topLeft = Offset((index + 0.5f) * slot - width / 2f, size.height - height),
                        size = Size(width, height),
                        cornerRadius = CornerRadius(minOf(width / 2f, 4.dp.toPx())),
                    )
                }
            }
        }
        val countLabel = if (received.size > bars.size) R.string.signal_bar_chart_top else R.string.signal_bar_chart_count
        SignalBreakdown(stringResource(countLabel, bars.size), bars)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SignalBreakdown(
    title: String,
    satellites: List<GnssSatellite>,
) {
    val counts = satellites.groupingBy { it.signalStrength }.eachCount()
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        GpsCardMeta(title, Modifier.weight(1f))
        SignalCount(stringResource(R.string.signal_strength_strong_short), counts[SignalStrength.STRONG] ?: 0, SignalStrong)
        SignalCount(stringResource(R.string.signal_strength_medium_short), counts[SignalStrength.MEDIUM] ?: 0, SignalMedium)
        SignalCount(stringResource(R.string.signal_strength_weak_short), counts[SignalStrength.WEAK] ?: 0, SignalWeak)
    }
}

@Composable
private fun SignalCount(
    label: String,
    count: Int,
    color: Color,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        GpsCardMeta("$label $count")
    }
}
