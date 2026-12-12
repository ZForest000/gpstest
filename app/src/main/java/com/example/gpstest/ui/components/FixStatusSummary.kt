package com.example.gpstest.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.example.gpstest.R
import com.example.gpstest.domain.model.DopInfo
import com.example.gpstest.domain.model.GnssSatellite
import com.example.gpstest.domain.model.LocationInfo
import com.example.gpstest.ui.screens.skychart.SkyPreview
import com.example.gpstest.ui.theme.SkyAmber
import com.example.gpstest.ui.theme.SkyMint
import com.example.gpstest.ui.theme.SkyMist
import com.example.gpstest.ui.theme.SkyNight
import com.example.gpstest.ui.theme.SkyOcean
import com.example.gpstest.viewmodel.TtffState

data class FixStatusSummaryState(
    val hasFix: Boolean,
    val ttffSeconds: Double?,
    val pdop: Double?,
)

fun buildFixStatusSummaryState(
    location: LocationInfo?,
    dopInfo: DopInfo?,
    ttffState: TtffState,
): FixStatusSummaryState =
    FixStatusSummaryState(
        hasFix = location != null,
        ttffSeconds = (ttffState as? TtffState.Completed)?.ttffMs?.div(1000.0),
        pdop = dopInfo?.pdop,
    )

@Composable
fun FixStatusSummary(
    location: LocationInfo?,
    dopInfo: DopInfo?,
    ttffState: TtffState,
    satellites: List<GnssSatellite>,
    onOpenSky: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = buildFixStatusSummaryState(location, dopInfo, ttffState)
    val statusColor = if (state.hasFix) SkyMint else SkyAmber
    val pending = stringResource(R.string.overview_no_value)
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(Brush.linearGradient(listOf(SkyNight, SkyOcean)), MaterialTheme.shapes.extraLarge)
                .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1.15f)) {
                Row(
                    modifier =
                        Modifier
                            .background(statusColor.copy(alpha = 0.13f), CircleShape)
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(7.dp).background(statusColor, CircleShape))
                    Text(
                        text = stringResource(if (state.hasFix) R.string.location_locked else R.string.location_searching),
                        style = MaterialTheme.typography.labelLarge,
                        color = statusColor,
                    )
                }
                Text(
                    text = stringResource(R.string.overview_accuracy),
                    modifier = Modifier.padding(top = 18.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = SkyMist,
                )
                Text(
                    text = location?.let { stringResource(R.string.value_accuracy_format, it.accuracy) } ?: pending,
                    style = MaterialTheme.typography.displaySmall,
                    color = Color.White,
                )
            }
            Column(
                modifier =
                    Modifier
                        .weight(1f)
                        .clip(MaterialTheme.shapes.medium)
                        .clickable(role = Role.Button, onClick = onOpenSky),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                SkyPreview(satellites, modifier = Modifier.widthIn(max = 128.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(stringResource(R.string.nav_sky_chart), style = MaterialTheme.typography.labelMedium, color = SkyMint)
                    Icon(Icons.Default.OpenInFull, contentDescription = null, tint = SkyMint, modifier = Modifier.size(13.dp))
                }
            }
        }
        HorizontalDivider(color = SkyMist.copy(alpha = 0.24f))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SummaryMetric(
                label = stringResource(R.string.overview_ttff),
                value = state.ttffSeconds?.let { stringResource(R.string.overview_ttff_value, it) } ?: pending,
                modifier = Modifier.weight(1f),
            )
            SummaryMetric(
                label = stringResource(R.string.overview_pdop),
                value = state.pdop?.let { stringResource(R.string.overview_pdop_value, it) } ?: pending,
                modifier = Modifier.weight(1f),
            )
            SummaryMetric(
                label = stringResource(R.string.location_altitude),
                value = location?.let { stringResource(R.string.value_altitude_format, it.altitude) } ?: pending,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SummaryMetric(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = SkyMist,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
        )
    }
}
