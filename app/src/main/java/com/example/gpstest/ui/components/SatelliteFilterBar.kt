package com.example.gpstest.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.gpstest.R
import com.example.gpstest.domain.model.Constellation
import com.example.gpstest.domain.model.SatelliteSortMode

@Composable
fun ConstellationFilter(
    constellation: Constellation,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        color = if (selected) scheme.secondaryContainer else scheme.surfaceContainerLowest,
        contentColor = if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
        border = if (selected) null else BorderStroke(1.dp, scheme.outlineVariant),
        shape = MaterialTheme.shapes.small,
    ) {
        Row(
            modifier = Modifier.heightIn(min = 32.dp).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(9.dp).background(constellation.color, CircleShape))
            Text(constellation.shortName, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
fun SatelliteFilterBar(
    selectedConstellations: Set<Constellation>,
    sortMode: SatelliteSortMode,
    svidQuery: String,
    frozen: Boolean,
    onConstellationToggle: (Constellation) -> Unit,
    onClearConstellations: () -> Unit,
    onSortModeChange: (SatelliteSortMode) -> Unit,
    onSvidQueryChange: (String) -> Unit,
    onFrozenChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val allSelected = selectedConstellations.isEmpty()

    GpsCard(modifier = modifier, density = GpsCardDensity.COMPACT) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GpsCardTitle(
                text = stringResource(R.string.satellite_filter_title),
                icon = Icons.Outlined.Tune,
            )
            FilledTonalIconButton(onClick = { onFrozenChange(!frozen) }) {
                Icon(
                    imageVector =
                        if (frozen) {
                            Icons.Default.PlayArrow
                        } else {
                            Icons.Default.Pause
                        },
                    contentDescription =
                        stringResource(
                            if (frozen) {
                                R.string.satellite_resume
                            } else {
                                R.string.satellite_freeze
                            },
                        ),
                )
            }
        }

        if (frozen) {
            Text(
                text = stringResource(R.string.satellite_frozen_banner),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }

        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item {
                FilterChip(
                    selected = allSelected,
                    onClick = onClearConstellations,
                    label = { Text(stringResource(R.string.constellation_all)) },
                )
            }
            items(Constellation.entries) { constellation ->
                ConstellationFilter(
                    constellation = constellation,
                    selected = constellation in selectedConstellations,
                    onClick = { onConstellationToggle(constellation) },
                )
            }
        }

        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                FilterChip(
                    selected = sortMode == SatelliteSortMode.CN0_DESC,
                    onClick = { onSortModeChange(SatelliteSortMode.CN0_DESC) },
                    label = { Text(stringResource(R.string.satellite_sort_cn0)) },
                )
            }
            item {
                FilterChip(
                    selected = sortMode == SatelliteSortMode.ELEVATION_DESC,
                    onClick = { onSortModeChange(SatelliteSortMode.ELEVATION_DESC) },
                    label = { Text(stringResource(R.string.satellite_sort_elevation)) },
                )
            }
            item {
                FilterChip(
                    selected = sortMode == SatelliteSortMode.SVID_ASC,
                    onClick = { onSortModeChange(SatelliteSortMode.SVID_ASC) },
                    label = { Text(stringResource(R.string.satellite_sort_svid)) },
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        OutlinedTextField(
            value = svidQuery,
            onValueChange = onSvidQueryChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.satellite_search_svid)) },
            shape = MaterialTheme.shapes.medium,
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            trailingIcon = {
                if (svidQuery.isNotEmpty()) {
                    IconButton(onClick = { onSvidQueryChange("") }) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.satellite_clear_search))
                    }
                }
            },
            singleLine = true,
        )
    }
}
