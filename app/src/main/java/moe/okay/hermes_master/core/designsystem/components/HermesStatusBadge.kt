package moe.okay.hermes_master.core.designsystem.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import moe.okay.hermes_master.R
import moe.okay.hermes_master.core.designsystem.icon.HermesIcons
import moe.okay.hermes_master.core.designsystem.theme.HermesTheme

enum class HermesConnectionStatus {
    Connected,
    Connecting,
    Reconnecting,
    Offline,
    AuthError,
    Mock,
}

private data class StatusVisualSpec(
    val label: String,
    val icon: ImageVector,
    val containerColor: Color,
    val contentColor: Color,
    val foregroundColor: Color,
)

@Composable
private fun statusVisualSpec(status: HermesConnectionStatus): StatusVisualSpec {
    val extended = HermesTheme.extendedColors
    return when (status) {
        HermesConnectionStatus.Connected -> StatusVisualSpec(
            label = stringResource(R.string.status_connected),
            icon = HermesIcons.Connected,
            containerColor = extended.successContainer,
            contentColor = extended.onSuccessContainer,
            foregroundColor = extended.success,
        )
        HermesConnectionStatus.Connecting -> StatusVisualSpec(
            label = stringResource(R.string.status_connecting),
            icon = HermesIcons.Connecting,
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            foregroundColor = MaterialTheme.colorScheme.secondary,
        )
        HermesConnectionStatus.Reconnecting -> StatusVisualSpec(
            label = stringResource(R.string.status_reconnecting),
            icon = HermesIcons.Reconnecting,
            containerColor = extended.reconnectingContainer,
            contentColor = extended.onReconnectingContainer,
            foregroundColor = extended.warning,
        )
        HermesConnectionStatus.Offline -> StatusVisualSpec(
            label = stringResource(R.string.status_offline),
            icon = HermesIcons.Offline,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            foregroundColor = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HermesConnectionStatus.AuthError -> StatusVisualSpec(
            label = stringResource(R.string.status_auth_error),
            icon = HermesIcons.AuthError,
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
            foregroundColor = MaterialTheme.colorScheme.error,
        )
        HermesConnectionStatus.Mock -> StatusVisualSpec(
            label = stringResource(R.string.status_mock),
            icon = HermesIcons.Mock,
            containerColor = extended.thinkingContainer,
            contentColor = extended.onThinkingContainer,
            foregroundColor = extended.thinkingAccent,
        )
    }
}

@Composable
fun HermesStatusBadge(
    status: HermesConnectionStatus,
    modifier: Modifier = Modifier,
    detailText: String? = null,
) {
    val spec = statusVisualSpec(status)
    val mergedLabel = if (detailText.isNullOrBlank()) {
        spec.label
    } else {
        stringResource(R.string.status_badge_a11y, spec.label, detailText)
    }

    Surface(
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = mergedLabel
        },
        shape = MaterialTheme.shapes.small,
        color = spec.containerColor,
        contentColor = spec.contentColor,
    ) {
        Row(
            modifier = Modifier
                .defaultMinSize(minHeight = 32.dp)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (!HermesTheme.reducedMotion &&
                (status == HermesConnectionStatus.Connecting || status == HermesConnectionStatus.Reconnecting)
            ) {
                HermesCompactSpinner(
                    size = 14.dp,
                    color = spec.contentColor,
                    strokeWidth = 1.8.dp,
                )
            } else {
                Icon(
                    imageVector = spec.icon,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = spec.label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            if (!detailText.isNullOrBlank()) {
                Text(
                    text = detailText,
                    style = HermesTheme.codeTypography.telemetry,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun HermesInlineStatusIndicator(
    status: HermesConnectionStatus,
    modifier: Modifier = Modifier,
    detailText: String? = null,
) {
    val spec = statusVisualSpec(status)
    val mergedLabel = if (detailText.isNullOrBlank()) {
        spec.label
    } else {
        stringResource(R.string.status_badge_a11y, spec.label, detailText)
    }

    Row(
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = mergedLabel
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (!HermesTheme.reducedMotion &&
            (status == HermesConnectionStatus.Connecting || status == HermesConnectionStatus.Reconnecting)
        ) {
            HermesCompactSpinner(
                size = 11.dp,
                color = spec.foregroundColor,
                strokeWidth = 1.6.dp,
            )
        } else {
            Icon(
                imageVector = spec.icon,
                contentDescription = null,
                tint = spec.foregroundColor,
                modifier = Modifier.size(13.dp),
            )
        }
        Text(
            text = spec.label,
            style = MaterialTheme.typography.labelSmall,
            color = spec.foregroundColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        if (!detailText.isNullOrBlank()) {
            Text(
                text = detailText,
                style = HermesTheme.codeTypography.telemetry,
                color = spec.foregroundColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
