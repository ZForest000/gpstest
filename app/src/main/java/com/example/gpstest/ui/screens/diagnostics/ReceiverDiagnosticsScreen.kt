package com.example.gpstest.ui.screens.diagnostics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.gpstest.PermissionState
import com.example.gpstest.R
import com.example.gpstest.data.local.RinexExportHelper
import com.example.gpstest.domain.model.GnssData
import com.example.gpstest.ui.components.AntennaInfoCard
import com.example.gpstest.ui.components.ClockInfoCard
import com.example.gpstest.ui.components.GnssCapabilitiesCard
import com.example.gpstest.ui.components.rememberFileShareAction
import com.example.gpstest.ui.screens.satellite.SatelliteScreenScaffold
import com.example.gpstest.ui.screens.satellite.SatelliteStateContent
import com.example.gpstest.viewmodel.SatelliteUiState
import com.example.gpstest.viewmodel.SatelliteViewModel

fun canExportRinex(
    uiState: SatelliteUiState,
    epochCount: Int,
): Boolean = uiState is SatelliteUiState.Success && epochCount > 0

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReceiverDiagnosticsScreen(
    viewModel: SatelliteViewModel,
    permissionState: PermissionState,
    onRequestPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenDrawer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsState()
    val gnssCapabilities by viewModel.gnssCapabilities.collectAsState()
    val capabilityProbes by viewModel.capabilityProbes.collectAsState()
    val antennaInfos by viewModel.antennaInfos.collectAsState()
    val context = LocalContext.current
    val rinexShareTitle = stringResource(R.string.rinex_share_chooser)
    val shareAction =
        rememberFileShareAction(
            failureMessage = stringResource(R.string.rinex_export_failed),
            noDataMessage = stringResource(R.string.rinex_export_no_supported_observations),
        )
    val epochCount by viewModel.rinexEpochCount.collectAsState()
    val timing by viewModel.epochTiming.collectAsState()
    val processed by viewModel.processedEpochCount.collectAsState()
    val canExport = canExportRinex(uiState = uiState, epochCount = epochCount)

    SatelliteScreenScaffold(
        title = stringResource(R.string.nav_receiver_diagnostics),
        onOpenDrawer = onOpenDrawer,
        modifier = modifier,
        actions = {
            IconButton(
                enabled = canExport && !shareAction.busy,
                onClick = {
                    val location = (uiState as? SatelliteUiState.Success)?.location
                    shareAction.launch {
                        RinexExportHelper.share(
                            context = context,
                            getEpochs = viewModel::getRinexEpochs,
                            location = location,
                            chooserTitle = rinexShareTitle,
                        )
                    }
                },
            ) {
                Icon(
                    imageVector = Icons.Default.Share,
                    contentDescription = stringResource(R.string.rinex_export),
                )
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
            val allSatellites = state.usedInFix + state.visibleOnly + state.searching
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item {
                    Text(stringResource(R.string.receiver_epoch_summary, processed, epochCount))
                    if (timing.arrivalFallbacks > 0 || timing.clockResets > 0) {
                        Text(stringResource(R.string.receiver_epoch_time_warning, timing.arrivalFallbacks, timing.clockResets))
                    }
                }
                item {
                    ClockInfoCard(
                        gnssData =
                            GnssData(
                                satellites = allSatellites,
                                location = state.location,
                                clock = state.clock,
                                dumpsysData = state.dumpsysData,
                            ),
                    )
                }
                if (gnssCapabilities != null || capabilityProbes.isNotEmpty()) {
                    item {
                        GnssCapabilitiesCard(
                            capabilities = gnssCapabilities,
                            probes = capabilityProbes,
                        )
                    }
                }
                if (antennaInfos.isNotEmpty()) {
                    item {
                        AntennaInfoCard(infos = antennaInfos)
                    }
                }
            }
        }
    }
}
