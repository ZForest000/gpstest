package com.example.gpstest.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.gpstest.R
import com.example.gpstest.domain.model.GnssSatellite
import com.example.gpstest.domain.model.MultipathIndicator

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SatelliteCard(
    satellite: GnssSatellite,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val marker = satellite.constellation.color
    GpsCard(
        modifier = modifier,
        density = GpsCardDensity.COMPACT,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(24.dp).background(marker.copy(alpha = 0.15f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(11.dp).background(marker, CircleShape))
            }
            Column(modifier = Modifier.weight(1.6f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "${satellite.getDisplayName()}-${satellite.svid}",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.alignByBaseline(),
                    )
                    satellite.carrierFrequencyHz?.takeIf { it > 0f }?.let { frequency ->
                        GpsCardMeta(
                            stringResource(R.string.satellite_frequency, frequency / 1_000_000.0),
                            modifier = Modifier.alignByBaseline(),
                        )
                    }
                }
                GpsCardMeta(
                    stringResource(
                        R.string.azimuth_elevation_format,
                        satellite.elevationDegrees.toInt(),
                        satellite.azimuthDegrees.toInt(),
                    ),
                )
                if (satellite.multipathIndicator == MultipathIndicator.DETECTED) {
                    GpsCardMeta(stringResource(R.string.multipath_detected), color = scheme.error)
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(R.string.signal_strength_format, satellite.cn0DbHz.toInt()),
                    style = MaterialTheme.typography.titleSmall,
                )
                LinearProgressIndicator(
                    progress = { (satellite.cn0DbHz / 50f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(5.dp),
                    color = getSignalColor(satellite.cn0DbHz),
                    trackColor = scheme.surfaceVariant,
                    drawStopIndicator = {},
                )
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
