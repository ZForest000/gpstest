package com.example.gpstest.ui.screens.overview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.gpstest.PermissionState
import com.example.gpstest.R
import com.example.gpstest.domain.model.onePerSatellite
import com.example.gpstest.ui.components.ConstellationHealthSummaryCard
import com.example.gpstest.ui.components.FixStatusSummary
import com.example.gpstest.ui.components.SignalBarChart
import com.example.gpstest.ui.components.StatBar
import com.example.gpstest.ui.screens.satellite.SatelliteScreenScaffold
import com.example.gpstest.ui.screens.satellite.SatelliteStateContent
import com.example.gpstest.viewmodel.SatelliteViewModel

@Composable
fun SatelliteOverviewScreen(
    viewModel: SatelliteViewModel,
    permissionState: PermissionState,
    onRequestPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenDrawer: () -> Unit,
    onOpenSky: () -> Unit,
    onOpenList: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsState()
    val ttffState by viewModel.ttffState.collectAsState()

    SatelliteScreenScaffold(
        title = stringResource(R.string.overview_title),
        onOpenDrawer = onOpenDrawer,
        modifier = modifier,
        actions = {
            IconButton(onClick = onOpenHistory) {
                Icon(Icons.Outlined.History, contentDescription = stringResource(R.string.nav_history))
            }
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Outlined.Settings, contentDescription = stringResource(R.string.settings_title))
            }
        },
    ) { paddingValues ->
        SatelliteStateContent(
            uiState = uiState,
            permissionState = permissionState,
            onRequestPermission = onRequestPermission,
            onOpenAppSettings = onOpenAppSettings,
            onRetry = viewModel::startListening,
            modifier = Modifier.padding(paddingValues),
        ) { state ->
            val signals = state.usedInFix + state.visibleOnly + state.searching
            val allSatellites = signals.onePerSatellite()
            val usedSatellites = allSatellites.filter { it.usedInFix }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, top = 6.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                item {
                    FixStatusSummary(
                        location = state.location,
                        dopInfo = state.dopInfo,
                        ttffState = ttffState,
                        satellites = allSatellites,
                        onOpenSky = onOpenSky,
                        modifier = Modifier.widthIn(max = 640.dp),
                    )
                }
                item {
                    StatBar(
                        usedInFixCount = usedSatellites.size,
                        visibleCount = allSatellites.count { it.usedInFix || it.cn0DbHz > 0f },
                        totalCount = state.totalCount,
                        satellites = allSatellites,
                        onOpenList = onOpenList,
                        modifier = Modifier.widthIn(max = 640.dp),
                    )
                }
                item {
                    SignalBarChart(satellites = signals, modifier = Modifier.widthIn(max = 640.dp))
                }
                if (allSatellites.isNotEmpty()) {
                    item {
                        ConstellationHealthSummaryCard(
                            usedInFix = usedSatellites,
                            allSatellites = allSatellites,
                            modifier = Modifier.widthIn(max = 640.dp),
                        )
                    }
                }
            }
        }
    }
}
