package com.example.gpstest.ui.screens.skychart

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.gpstest.PermissionState
import com.example.gpstest.R
import com.example.gpstest.domain.model.Constellation
import com.example.gpstest.domain.model.GnssSatellite
import com.example.gpstest.ui.components.ErrorContent
import com.example.gpstest.ui.components.PermissionRequiredContent
import com.example.gpstest.ui.components.SatelliteDetailSheet
import com.example.gpstest.viewmodel.SatelliteUiState
import com.example.gpstest.viewmodel.SatelliteViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SkyChartScreen(
    viewModel: SatelliteViewModel,
    permissionState: PermissionState,
    onRequestPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenDrawer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsState()
    var selectedSatellite by remember { mutableStateOf<GnssSatellite?>(null) }
    var visibleConstellations by remember {
        mutableStateOf(Constellation.entries.toSet())
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.sky_chart_title)) },
                navigationIcon = {
                    IconButton(onClick = onOpenDrawer) {
                        Icon(
                            imageVector = Icons.Filled.Menu,
                            contentDescription = stringResource(R.string.cd_menu),
                        )
                    }
                },
            )
        },
        modifier = modifier,
    ) { paddingValues ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
        ) {
            when (val state = uiState) {
                is SatelliteUiState.Loading -> {
                    CircularProgressIndicator(
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
                is SatelliteUiState.PermissionRequired -> {
                    PermissionRequiredContent(
                        permissionState = permissionState,
                        onRequestPermission = onRequestPermission,
                        onOpenAppSettings = onOpenAppSettings,
                    )
                }
                is SatelliteUiState.Success -> {
                    val allSatellites = state.usedInFix + state.visibleOnly + state.searching
                    val filteredSatellites = allSatellites.filter { it.constellation in visibleConstellations }
                    SkyChartContent(
                        satellites = filteredSatellites,
                        filteredOut = allSatellites.isNotEmpty() && filteredSatellites.isEmpty(),
                        visibleConstellations = visibleConstellations,
                        onConstellationToggle = { constellation ->
                            visibleConstellations =
                                if (constellation in visibleConstellations) {
                                    visibleConstellations - constellation
                                } else {
                                    visibleConstellations + constellation
                                }
                        },
                        onSatelliteClick = { selectedSatellite = it },
                    )
                }
                is SatelliteUiState.Error -> {
                    ErrorContent(
                        message = state.message,
                        onRetry = { viewModel.startListening() },
                    )
                }
            }
        }
    }

    selectedSatellite?.let { satellite ->
        val signalHistory = viewModel.getSignalHistoryForSatellite(satellite)
        ModalBottomSheet(
            onDismissRequest = { selectedSatellite = null },
            sheetState = sheetState,
        ) {
            SatelliteDetailSheet(
                satellite = satellite,
                signalHistory = signalHistory,
            )
        }
    }
}

@Composable
private fun SkyChartContent(
    satellites: List<GnssSatellite>,
    filteredOut: Boolean,
    visibleConstellations: Set<Constellation>,
    onConstellationToggle: (Constellation) -> Unit,
    onSatelliteClick: (GnssSatellite) -> Unit,
    modifier: Modifier = Modifier,
) {
    val transformState = rememberSkyChartTransformState()
    val animated = rememberAnimatedSatellites(satellites)
    val heading = rememberCompassHeading(enabled = transformState.northUp)

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(modifier = Modifier.height(8.dp))

        Box(
            modifier =
                Modifier
                    .widthIn(max = 480.dp)
                    .fillMaxWidth()
                    .aspectRatio(1f),
        ) {
            SkyChartView(
                satellites = animated,
                filteredOut = filteredOut,
                transformState = transformState,
                headingDegrees = heading,
                onSatelliteClick = onSatelliteClick,
                modifier = Modifier.fillMaxSize(),
            )

            IconButton(
                onClick = { transformState.setNorthUp(!transformState.northUp) },
                modifier = Modifier.align(Alignment.TopStart),
            ) {
                Icon(
                    imageVector =
                        if (transformState.northUp) {
                            Icons.Filled.Explore
                        } else {
                            Icons.Outlined.Explore
                        },
                    contentDescription =
                        if (transformState.northUp) {
                            stringResource(R.string.sky_chart_north_up_on)
                        } else {
                            stringResource(R.string.sky_chart_north_up_off)
                        },
                    tint =
                        if (transformState.northUp) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        SkyChartLegend(
            visibleConstellations = visibleConstellations,
            onConstellationToggle = onConstellationToggle,
            modifier = Modifier.widthIn(max = 480.dp),
        )
    }
}
