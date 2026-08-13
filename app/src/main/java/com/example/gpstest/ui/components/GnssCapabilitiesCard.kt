package com.example.gpstest.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.gpstest.R
import com.example.gpstest.domain.model.CapabilityKey
import com.example.gpstest.domain.model.CapabilityProbeRow
import com.example.gpstest.domain.model.CapabilityState
import com.example.gpstest.domain.model.GnssCapabilitiesInfo
import com.example.gpstest.domain.model.ProbeDiagnostic
import com.example.gpstest.domain.model.ProbeOutcome
import com.example.gpstest.domain.model.toCapabilityState
import kotlin.math.ceil

@Composable
fun GnssCapabilitiesCard(
    capabilities: GnssCapabilitiesInfo?,
    probes: List<CapabilityProbeRow> = emptyList(),
    modifier: Modifier = Modifier,
) {
    val probeByKey = probes.associateBy { it.key }

    GpsCard(modifier = modifier) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GpsCardTitle(text = stringResource(R.string.gnss_capabilities_title))

            capabilities?.let {
                CapabilityRow(
                    label = stringResource(R.string.cap_hardware_model),
                    value = it.hardwareModelName ?: stringResource(R.string.value_not_available),
                )
                CapabilityRow(
                    label = stringResource(R.string.cap_hardware_year),
                    value = it.yearOfHardware ?: stringResource(R.string.value_not_available),
                )
            }

            ProbeOrStateRow(
                label = stringResource(R.string.cap_measurements),
                declaredCode = capabilities?.hasMeasurements,
                probe = probeByKey[CapabilityKey.MEASUREMENTS],
            )
            ProbeOrStateRow(
                label = stringResource(R.string.cap_navigation_messages),
                declaredCode = capabilities?.hasNavigationMessages,
                probe = probeByKey[CapabilityKey.NAVIGATION_MESSAGES],
            )
            ProbeOrStateRow(
                label = stringResource(R.string.cap_antenna_info),
                declaredCode = capabilities?.hasAntennaInfo,
                probe = probeByKey[CapabilityKey.ANTENNA_INFO],
            )

            capabilities?.hasAccumulatedDeltaRange?.let {
                CapabilityStateRow(
                    label = stringResource(R.string.cap_accumulated_delta_range),
                    state = it.toCapabilityState(),
                )
            }
            capabilities?.hasMeasurementCorrections?.let {
                CapabilityStateRow(
                    label = stringResource(R.string.cap_measurement_corrections),
                    state = it.toCapabilityState(),
                )
            }
            capabilities?.hasMeasurementCorrelationVectors?.let {
                CapabilityStateRow(
                    label = stringResource(R.string.cap_measurement_correlation_vectors),
                    state = it.toCapabilityState(),
                )
            }
        }
    }
}

@Composable
private fun ProbeOrStateRow(
    label: String,
    declaredCode: Int?,
    probe: CapabilityProbeRow?,
) {
    if (probe != null) {
        CapabilityProbeBlock(label = label, probe = probe)
        return
    }
    declaredCode?.let {
        CapabilityStateRow(label = label, state = it.toCapabilityState())
    }
}

@Composable
private fun CapabilityProbeBlock(
    label: String,
    probe: CapabilityProbeRow,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
        CapabilityRow(
            label = stringResource(R.string.cap_declared),
            value = capabilityStateLabel(probe.declared),
        )
        CapabilityRow(
            label = stringResource(R.string.cap_observed_label),
            value = probeOutcomeLabel(probe),
        )
        Text(
            text = stringResource(probeDiagnosticRes(probe.diagnostic)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun capabilityStateLabel(state: CapabilityState): String =
    stringResource(
        when (state) {
            CapabilityState.SUPPORTED -> R.string.cap_supported
            CapabilityState.UNSUPPORTED -> R.string.cap_unsupported
            CapabilityState.UNKNOWN -> R.string.cap_unknown
        },
    )

@Composable
private fun probeOutcomeLabel(probe: CapabilityProbeRow): String =
    when (probe.observed) {
        ProbeOutcome.OBSERVED -> stringResource(R.string.cap_probe_observed)
        ProbeOutcome.NOT_OBSERVED -> stringResource(R.string.cap_probe_not_observed)
        ProbeOutcome.OBSERVING -> {
            val seconds = ceil((probe.remainingMs ?: 0L) / 1000.0).toInt().coerceAtLeast(0)
            stringResource(R.string.cap_probe_observing_seconds, seconds)
        }
        ProbeOutcome.NOT_APPLICABLE -> stringResource(R.string.cap_probe_not_applicable)
        ProbeOutcome.UNKNOWN -> stringResource(R.string.cap_probe_unknown)
    }

private fun probeDiagnosticRes(diagnostic: ProbeDiagnostic): Int =
    when (diagnostic) {
        ProbeDiagnostic.DECLARED_SUPPORTED_OBSERVED -> R.string.cap_diag_supported_observed
        ProbeDiagnostic.DECLARED_SUPPORTED_OBSERVING -> R.string.cap_diag_supported_observing
        ProbeDiagnostic.DECLARED_SUPPORTED_NOT_OBSERVED -> R.string.cap_diag_supported_not_observed
        ProbeDiagnostic.DECLARED_UNSUPPORTED -> R.string.cap_diag_unsupported
        ProbeDiagnostic.DECLARED_UNKNOWN_OBSERVED -> R.string.cap_diag_unknown_observed
        ProbeDiagnostic.DECLARED_UNKNOWN_OBSERVING -> R.string.cap_diag_unknown_observing
        ProbeDiagnostic.DECLARED_UNKNOWN_NOT_OBSERVED -> R.string.cap_diag_unknown_not_observed
        ProbeDiagnostic.NOT_LISTENING -> R.string.cap_diag_not_listening
    }

@Composable
private fun CapabilityStateRow(
    label: String,
    state: CapabilityState,
) {
    CapabilityRow(label = label, value = capabilityStateLabel(state))
}

@Composable
private fun CapabilityRow(
    label: String,
    value: String,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "$label:",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
    }
}
