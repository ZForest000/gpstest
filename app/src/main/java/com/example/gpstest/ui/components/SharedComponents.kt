package com.example.gpstest.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LocationOff
import androidx.compose.material.icons.outlined.SatelliteAlt
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.gpstest.PermissionState
import com.example.gpstest.R
import com.example.gpstest.ui.theme.SkyMint
import com.example.gpstest.ui.theme.SkyNight
import com.example.gpstest.ui.theme.SkyOcean

@Composable
fun PermissionRequiredContent(
    permissionState: PermissionState,
    onRequestPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settingsRequired = permissionState.opensSettings
    val accent = MaterialTheme.colorScheme.primary
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier =
                Modifier.size(188.dp).drawBehind {
                    val radius = size.minDimension / 2f
                    drawCircle(accent.copy(alpha = 0.05f))
                    drawCircle(accent.copy(alpha = 0.16f), radius, style = Stroke(1.dp.toPx()))
                    drawCircle(accent.copy(alpha = 0.28f), radius * 0.75f, style = Stroke(1.dp.toPx()))
                    drawCircle(accent, 5.dp.toPx(), center + Offset(0.6f, -0.8f) * radius)
                    drawCircle(accent, 4.dp.toPx(), center + Offset(-0.6f, 0.45f) * radius)
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.SatelliteAlt,
                contentDescription = null,
                modifier =
                    Modifier
                        .size(96.dp)
                        .background(Brush.linearGradient(listOf(SkyNight, SkyOcean)), CircleShape)
                        .padding(22.dp),
                tint = SkyMint,
            )
        }
        Spacer(modifier = Modifier.height(32.dp))
        Text(
            text =
                stringResource(
                    if (permissionState == PermissionState.APPROXIMATE_ONLY) {
                        R.string.permission_precise_required
                    } else {
                        R.string.permission_required
                    },
                ),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text =
                when (permissionState) {
                    PermissionState.APPROXIMATE_ONLY ->
                        stringResource(R.string.permission_approximate_only_message)
                    PermissionState.PERMANENTLY_DENIED ->
                        stringResource(R.string.permission_permanently_denied_message)
                    else ->
                        stringResource(R.string.permission_rationale)
                },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 320.dp),
        )
        Spacer(modifier = Modifier.height(28.dp))
        Button(
            onClick = if (settingsRequired) onOpenAppSettings else onRequestPermission,
            modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth().heightIn(min = 52.dp),
        ) {
            Text(stringResource(if (settingsRequired) R.string.permission_go_settings else R.string.grant))
        }
    }
}

@Composable
fun ErrorContent(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            Icons.Outlined.LocationOff,
            contentDescription = null,
            modifier = Modifier.size(72.dp).background(MaterialTheme.colorScheme.errorContainer, CircleShape).padding(18.dp),
            tint = MaterialTheme.colorScheme.onErrorContainer,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.error_occurred),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.error,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Button(onClick = onRetry) {
            Text(stringResource(R.string.retry))
        }
    }
}
