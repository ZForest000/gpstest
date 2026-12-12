package com.example.gpstest.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class GpsCardDensity {
    STANDARD,
    COMPACT,
}

enum class GpsCardTone {
    DEFAULT,
    ERROR,
}

@Composable
fun GpsCard(
    modifier: Modifier = Modifier,
    density: GpsCardDensity = GpsCardDensity.STANDARD,
    tone: GpsCardTone = GpsCardTone.DEFAULT,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val contentPadding =
        when (density) {
            GpsCardDensity.STANDARD -> 16.dp
            GpsCardDensity.COMPACT -> 12.dp
        }
    val shape =
        when (density) {
            GpsCardDensity.STANDARD -> MaterialTheme.shapes.large
            GpsCardDensity.COMPACT -> MaterialTheme.shapes.medium
        }
    val scheme = MaterialTheme.colorScheme
    val border =
        if (tone == GpsCardTone.DEFAULT) {
            BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.6f))
        } else {
            null
        }
    val colors =
        when (tone) {
            GpsCardTone.DEFAULT ->
                CardDefaults.cardColors(
                    containerColor = scheme.surfaceContainerLowest,
                    contentColor = scheme.onSurface,
                )
            GpsCardTone.ERROR ->
                CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                )
        }
    val elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    val cardModifier = modifier.fillMaxWidth()

    if (onClick == null) {
        Card(
            modifier = cardModifier,
            shape = shape,
            colors = colors,
            border = border,
            elevation = elevation,
        ) {
            GpsCardContent(contentPadding, content)
        }
    } else {
        Card(
            onClick = onClick,
            modifier = cardModifier,
            shape = shape,
            colors = colors,
            border = border,
            elevation = elevation,
        ) {
            GpsCardContent(contentPadding, content)
        }
    }
}

@Composable
fun GpsCardTitle(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    icon: ImageVector? = null,
) {
    if (icon == null) {
        Text(text = text, style = MaterialTheme.typography.titleMedium, color = color, modifier = modifier)
    } else {
        Row(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Text(text = text, style = MaterialTheme.typography.titleMedium, color = color)
        }
    }
}

@Composable
fun GpsCardBody(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
) {
    Text(
        text = text,
        style = style,
        color = color,
        modifier = modifier,
    )
}

@Composable
fun GpsCardMeta(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = color,
        modifier = modifier,
    )
}

@Composable
private fun GpsCardContent(
    contentPadding: Dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = Modifier.padding(contentPadding), content = content)
}
