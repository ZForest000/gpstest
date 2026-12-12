package com.example.gpstest.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.gpstest.R
import com.example.gpstest.domain.model.Constellation
import com.example.gpstest.domain.model.GnssSatellite
import kotlin.math.roundToInt

private data class ConstellationHealthStat(
    val name: String,
    val color: Color,
    val availableCount: Int,
    val totalCount: Int,
) {
    val ratio: Float
        get() = if (totalCount == 0) 0f else availableCount.toFloat() / totalCount
}

@Composable
fun ConstellationHealthSummaryCard(
    usedInFix: List<GnssSatellite>,
    allSatellites: List<GnssSatellite>,
    modifier: Modifier = Modifier,
) {
    if (allSatellites.isEmpty()) return

    val stats =
        buildConstellationHealthStats(
            usedInFix = usedInFix,
            allSatellites = allSatellites,
        )
    if (stats.isEmpty()) return

    GpsCard(modifier = modifier) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GpsCardTitle(text = stringResource(R.string.constellation_health_summary), icon = Icons.Outlined.Hub)

            stats.forEach { stat ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text =
                                stringResource(
                                    R.string.constellation_health_ratio,
                                    stat.name,
                                    stat.availableCount,
                                    stat.totalCount,
                                ),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text =
                                stringResource(
                                    R.string.constellation_health_percent,
                                    (stat.ratio * 100).roundToInt(),
                                ),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    LinearProgressIndicator(
                        progress = { stat.ratio.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(6.dp),
                        color = stat.color,
                        trackColor = stat.color.copy(alpha = 0.14f),
                        drawStopIndicator = {},
                    )
                }
            }
            if (usedInFix.isNotEmpty()) {
                HorizontalDivider()
                SignalBreakdown(stringResource(R.string.sky_legend_used_in_fix), usedInFix)
            }
        }
    }
}

private fun buildConstellationHealthStats(
    usedInFix: List<GnssSatellite>,
    allSatellites: List<GnssSatellite>,
): List<ConstellationHealthStat> {
    val totalByConstellation =
        allSatellites
            .groupBy { it.constellation }
            .mapValues { it.value.size }
    val availableByConstellation =
        usedInFix
            .groupBy { it.constellation }
            .mapValues { it.value.size }

    val order =
        listOf(
            Constellation.GPS,
            Constellation.BEIDOU,
            Constellation.GLONASS,
            Constellation.GALILEO,
            Constellation.QZSS,
            Constellation.SBAS,
            Constellation.IRNSS,
            Constellation.UNKNOWN,
        )

    return order.mapNotNull { constellation ->
        val total = totalByConstellation[constellation] ?: 0
        if (total == 0) return@mapNotNull null

        ConstellationHealthStat(
            name = constellation.shortName,
            color = constellation.color,
            availableCount = availableByConstellation[constellation] ?: 0,
            totalCount = total,
        )
    }
}
