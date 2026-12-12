package com.example.gpstest.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.SatelliteAlt
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.gpstest.R
import com.example.gpstest.domain.model.GnssSatellite

@Composable
fun StatBar(
    usedInFixCount: Int,
    visibleCount: Int,
    totalCount: Int,
    satellites: List<GnssSatellite>,
    onOpenList: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    GpsCard(modifier = modifier, onClick = onOpenList) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GpsCardTitle(stringResource(R.string.main_satellite_info_title), Modifier.weight(1f), icon = Icons.Outlined.SatelliteAlt)
            Text(stringResource(R.string.nav_satellite_list), style = MaterialTheme.typography.labelLarge, color = scheme.primary)
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = scheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatItem(stringResource(R.string.used_in_fix), usedInFixCount, Modifier.weight(1f), highlighted = true)
            VerticalDivider(Modifier.height(32.dp))
            StatItem(stringResource(R.string.visible), visibleCount, Modifier.weight(1f))
            VerticalDivider(Modifier.height(32.dp))
            StatItem(stringResource(R.string.total), totalCount, Modifier.weight(1f))
        }
        if (satellites.isNotEmpty()) {
            HorizontalDivider(modifier = Modifier.padding(top = 14.dp, bottom = 10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                GpsCardMeta("${stringResource(R.string.ephemeris_short)}  ${satellites.count { it.hasEphemeris }}/$totalCount")
                GpsCardMeta("${stringResource(R.string.almanac_short)}  ${satellites.count { it.hasAlmanac }}/$totalCount")
            }
        }
    }
}

@Composable
private fun StatItem(
    label: String,
    count: Int,
    modifier: Modifier,
    highlighted: Boolean = false,
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.headlineSmall,
            color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        GpsCardMeta(label)
    }
}
