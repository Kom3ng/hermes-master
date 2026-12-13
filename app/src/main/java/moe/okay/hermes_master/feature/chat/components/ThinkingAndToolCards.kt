package moe.okay.hermes_master.feature.chat.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale
import moe.okay.hermes_master.R
import moe.okay.hermes_master.core.designsystem.components.HermesWavyProgress
import moe.okay.hermes_master.core.designsystem.icon.HermesIcons
import moe.okay.hermes_master.core.designsystem.icon.HermesToolCategory
import moe.okay.hermes_master.core.designsystem.icon.HermesToolIcons
import moe.okay.hermes_master.core.designsystem.text.AnsiTextParser
import moe.okay.hermes_master.core.designsystem.theme.HermesMotion
import moe.okay.hermes_master.core.designsystem.theme.HermesTheme
import moe.okay.hermes_master.core.model.ToolCallStatus
import moe.okay.hermes_master.core.model.ToolCallStep

@Composable
fun ThinkingSectionCard(
    reasoningText: String,
    isStreaming: Boolean,
    modifier: Modifier = Modifier,
) {
    if (reasoningText.isBlank()) return
    val extended = HermesTheme.extendedColors
    var expanded by rememberSaveable { mutableStateOf(false) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = extended.thinkingContainer,
        contentColor = extended.onThinkingContainer,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .clickable { expanded = !expanded }
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = HermesIcons.Thinking,
                    contentDescription = null,
                    tint = extended.thinkingAccent,
                    modifier = Modifier.size(18.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(
                            if (isStreaming) R.string.chat_thinking_streaming else R.string.chat_thinking_title,
                        ),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (!expanded) {
                        Text(
                            text = reasoningText.trim().lineSequence().firstOrNull().orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = extended.onThinkingContainer.copy(alpha = 0.8f),
                        )
                    }
                }
                if (isStreaming) {
                    HermesWavyProgress(
                        linear = false,
                        color = extended.thinkingAccent,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Icon(
                    imageVector = if (expanded) HermesIcons.ExpandLess else HermesIcons.ExpandMore,
                    contentDescription = null,
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn(HermesMotion.fastEffectsSpec()) + expandVertically(HermesMotion.spatialSpec()),
                exit = fadeOut(HermesMotion.fastEffectsSpec()) + shrinkVertically(HermesMotion.spatialSpec()),
            ) {
                Text(
                    text = reasoningText,
                    style = MaterialTheme.typography.bodySmall,
                    color = extended.onThinkingContainer,
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                )
            }
        }
    }
}

@Composable
fun ToolCallStepCard(
    step: ToolCallStep,
    modifier: Modifier = Modifier,
) {
    val extended = HermesTheme.extendedColors
    val colorScheme = MaterialTheme.colorScheme
    var expanded by rememberSaveable(step.toolId) {
        mutableStateOf(step.status == ToolCallStatus.FAILED || !step.inlineDiff.isNullOrBlank())
    }
    val toolVisual = remember(step.name) { HermesToolIcons.resolve(step.name) }
    val (iconBadgeContainer, iconBadgeContent) = when {
        step.status == ToolCallStatus.FAILED -> colorScheme.errorContainer to colorScheme.onErrorContainer
        toolVisual.category == HermesToolCategory.TERMINAL ||
            toolVisual.category == HermesToolCategory.CODE -> colorScheme.primaryContainer to colorScheme.onPrimaryContainer
        toolVisual.category == HermesToolCategory.FILE -> colorScheme.secondaryContainer to colorScheme.onSecondaryContainer
        toolVisual.category == HermesToolCategory.WEB ||
            toolVisual.category == HermesToolCategory.BROWSER -> colorScheme.tertiaryContainer to colorScheme.onTertiaryContainer
        toolVisual.category == HermesToolCategory.MEDIA -> extended.thinkingContainer to extended.onThinkingContainer
        toolVisual.category == HermesToolCategory.INTEGRATION -> extended.successContainer to extended.onSuccessContainer
        else -> colorScheme.surfaceContainerHighest to colorScheme.onSurfaceVariant
    }

    val statusText = when (step.status) {
        ToolCallStatus.GENERATING -> stringResource(R.string.chat_tool_status_generating)
        ToolCallStatus.RUNNING -> stringResource(R.string.chat_tool_status_running)
        ToolCallStatus.COMPLETED -> stringResource(R.string.chat_tool_status_completed)
        ToolCallStatus.FAILED -> stringResource(R.string.chat_tool_status_failed)
    }

    val statusContainer = when (step.status) {
        ToolCallStatus.COMPLETED -> extended.successContainer
        ToolCallStatus.FAILED -> MaterialTheme.colorScheme.errorContainer
        ToolCallStatus.RUNNING,
        ToolCallStatus.GENERATING,
        -> MaterialTheme.colorScheme.secondaryContainer
    }
    val statusContent = when (step.status) {
        ToolCallStatus.COMPLETED -> extended.onSuccessContainer
        ToolCallStatus.FAILED -> MaterialTheme.colorScheme.onErrorContainer
        ToolCallStatus.RUNNING,
        ToolCallStatus.GENERATING,
        -> MaterialTheme.colorScheme.onSecondaryContainer
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = extended.toolCallContainer,
        contentColor = extended.onToolCallContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .clickable { expanded = !expanded }
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = iconBadgeContainer,
                    contentColor = iconBadgeContent,
                    modifier = Modifier.size(32.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = toolVisual.icon,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = step.name,
                        style = HermesTheme.codeTypography.inlineCode,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitle = remember(step.context, step.progressMessage, step.resultSummary) {
                        val raw = step.context?.takeIf { it.isNotBlank() }
                            ?: step.progressMessage?.takeIf { it.isNotBlank() }
                            ?: step.resultSummary?.takeIf { it.isNotBlank() }
                        raw?.let(AnsiTextParser::stripAnsi)?.trim()?.takeIf { it.isNotBlank() }
                    }
                    if (subtitle != null) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = extended.onToolCallContainer.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (step.durationSeconds != null) {
                    Text(
                        text = String.format(Locale.US, "%.2fs", step.durationSeconds),
                        style = HermesTheme.codeTypography.telemetry,
                        color = extended.onToolCallContainer.copy(alpha = 0.75f),
                        maxLines = 1,
                        softWrap = false,
                    )
                }

                Surface(
                    shape = MaterialTheme.shapes.extraSmall,
                    color = statusContainer,
                    contentColor = statusContent,
                ) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }

                Icon(
                    imageVector = if (expanded) HermesIcons.ExpandLess else HermesIcons.ExpandMore,
                    contentDescription = null,
                )
            }

            if (step.status == ToolCallStatus.RUNNING || step.status == ToolCallStatus.GENERATING) {
                val fraction = step.progressPercent?.let { (it.coerceIn(0, 100)) / 100f }
                HermesWavyProgress(
                    progress = fraction?.let { { it } },
                    linear = true,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn(HermesMotion.fastEffectsSpec()) + expandVertically(HermesMotion.spatialSpec()),
                exit = fadeOut(HermesMotion.fastEffectsSpec()) + shrinkVertically(HermesMotion.spatialSpec()),
            ) {
                Column(
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (step.riskRedacted) {
                        Surface(
                            shape = MaterialTheme.shapes.extraSmall,
                            color = extended.warningContainer,
                            contentColor = extended.onWarningContainer,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = HermesIcons.Security,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = stringResource(R.string.chat_tool_redacted),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }

                    val argsDisplay = step.argsPreview.ifBlank { step.context.orEmpty() }
                    if (argsDisplay.isNotBlank()) {
                        Text(
                            text = stringResource(R.string.chat_tool_args_label),
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = extended.codeSurface,
                            contentColor = extended.onCodeSurface,
                        ) {
                            SelectionContainer {
                                Text(
                                    text = argsDisplay,
                                    style = HermesTheme.codeTypography.codeBlock,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(10.dp),
                                )
                            }
                        }
                    }

                    val outputDisplay = step.outputText?.takeIf { it.isNotBlank() }
                        ?: step.resultSummary?.takeIf { it.isNotBlank() }
                    if (outputDisplay != null) {
                        val renderedOutput = remember(outputDisplay, extended.onCodeSurface, extended.codeSurface) {
                            AnsiTextParser.toAnnotatedString(
                                input = outputDisplay,
                                defaultForeground = extended.onCodeSurface,
                                defaultBackground = extended.codeSurface,
                            )
                        }
                        Text(
                            text = stringResource(R.string.chat_tool_output_label),
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = extended.codeSurface,
                            contentColor = extended.onCodeSurface,
                        ) {
                            SelectionContainer {
                                Text(
                                    text = renderedOutput,
                                    style = HermesTheme.codeTypography.codeBlock,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 280.dp)
                                        .verticalScroll(rememberScrollState())
                                        .horizontalScroll(rememberScrollState())
                                        .padding(10.dp),
                                )
                            }
                        }
                    }

                    val diffText = step.inlineDiff
                    if (!diffText.isNullOrBlank()) {
                        val renderedDiff = remember(diffText, extended.onCodeSurface, extended.codeSurface) {
                            AnsiTextParser.formatUnifiedDiff(
                                diff = diffText,
                                defaultForeground = extended.onCodeSurface,
                                defaultBackground = extended.codeSurface,
                            )
                        }
                        Text(
                            text = stringResource(R.string.chat_tool_diff_label),
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = extended.codeSurface,
                            contentColor = extended.onCodeSurface,
                        ) {
                            SelectionContainer {
                                Text(
                                    text = renderedDiff,
                                    style = HermesTheme.codeTypography.codeBlock,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(10.dp),
                                )
                            }
                        }
                    }

                    if (argsDisplay.isBlank() && outputDisplay == null && step.inlineDiff.isNullOrBlank()) {
                        Text(
                            text = stringResource(R.string.chat_tool_no_details),
                            style = MaterialTheme.typography.bodySmall,
                            color = extended.onToolCallContainer.copy(alpha = 0.7f),
                        )
                    }
                }
            }
        }
    }
}
