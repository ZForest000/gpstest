package com.example.gpstest.ui.screens.skychart

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.gpstest.R
import com.example.gpstest.domain.model.Constellation
import com.example.gpstest.ui.components.ConstellationFilter
import com.example.gpstest.ui.components.GpsCard
import com.example.gpstest.ui.components.GpsCardMeta
import com.example.gpstest.ui.components.GpsCardTitle

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SkyChartLegend(
    visibleConstellations: Set<Constellation>,
    onConstellationToggle: (Constellation) -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally),
    ) {
        FixLegend(stringResource(R.string.sky_legend_used_in_fix), filled = true)
        FixLegend(stringResource(R.string.sky_legend_visible), filled = false)
    }
    GpsCard(modifier = modifier) {
        GpsCardTitle(stringResource(R.string.sky_chart_filters), icon = Icons.Outlined.Tune)
        BoxWithConstraints(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            val columns = if (maxWidth >= 180.dp + 96.dp * LocalDensity.current.fontScale) 4 else 2
            FlowRow(
                maxItemsInEachRow = columns,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Constellation.entries.forEach { constellation ->
                    ConstellationFilter(
                        constellation = constellation,
                        selected = constellation in visibleConstellations,
                        onClick = { onConstellationToggle(constellation) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        GpsCardMeta(stringResource(R.string.sky_chart_hint))
    }
}

@Composable
private fun FixLegend(
    label: String,
    filled: Boolean,
) {
    val color = MaterialTheme.colorScheme.primary
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val marker = if (filled) Modifier.background(color, CircleShape) else Modifier.border(1.5.dp, color, CircleShape)
        Box(Modifier.size(10.dp).then(marker))
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
