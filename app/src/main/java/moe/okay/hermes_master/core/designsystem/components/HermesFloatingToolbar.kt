package moe.okay.hermes_master.core.designsystem.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.FloatingToolbarScrollBehavior
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import moe.okay.hermes_master.R
import moe.okay.hermes_master.core.designsystem.icon.HermesIcons
import moe.okay.hermes_master.core.designsystem.theme.HermesMotion
import moe.okay.hermes_master.core.designsystem.theme.HermesPolygonShapes
import moe.okay.hermes_master.core.designsystem.theme.rememberHermesMorphShape

@Composable
fun HermesComposerFloatingToolbar(
    expanded: Boolean,
    modifier: Modifier = Modifier,
    scrollBehavior: FloatingToolbarScrollBehavior? = null,
    leadingContent: (@Composable RowScope.() -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    HorizontalFloatingToolbar(
        expanded = expanded,
        modifier = modifier,
        colors = FloatingToolbarDefaults.standardFloatingToolbarColors(),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        scrollBehavior = scrollBehavior,
        shape = MaterialTheme.shapes.large,
        leadingContent = leadingContent,
        trailingContent = trailingContent,
        content = content,
    )
}

@Composable
fun HermesMorphSendStopButton(
    isStreaming: Boolean,
    enabled: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val morphProgress by animateFloatAsState(
        targetValue = if (isStreaming) 1f else 0f,
        animationSpec = HermesMotion.spatialSpec(),
        label = "SendStopMorphProgress",
    )

    val shape = rememberHermesMorphShape(
        start = HermesPolygonShapes.sendPill,
        end = HermesPolygonShapes.stopRoundedSquare,
        progress = { morphProgress },
    )

    val containerColor = if (isStreaming) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.primary
    }
    val contentColor = if (isStreaming) {
        MaterialTheme.colorScheme.onError
    } else {
        MaterialTheme.colorScheme.onPrimary
    }
    val actionDescription = stringResource(
        if (isStreaming) R.string.action_stop else R.string.action_send,
    )

    FilledIconButton(
        onClick = { if (isStreaming) onStop() else onSend() },
        enabled = enabled || isStreaming,
        shape = shape,
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = containerColor,
            contentColor = contentColor,
        ),
        modifier = modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
    ) {
        Icon(
            imageVector = if (isStreaming) HermesIcons.Stop else HermesIcons.Send,
            contentDescription = actionDescription,
        )
    }
}
