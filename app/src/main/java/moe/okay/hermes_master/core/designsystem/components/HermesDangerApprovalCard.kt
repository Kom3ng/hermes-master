package moe.okay.hermes_master.core.designsystem.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import moe.okay.hermes_master.R
import moe.okay.hermes_master.core.designsystem.icon.HermesIcons
import moe.okay.hermes_master.core.designsystem.theme.HermesMotion
import moe.okay.hermes_master.core.designsystem.theme.HermesPolygonShapes
import moe.okay.hermes_master.core.designsystem.theme.HermesTheme

enum class HermesApprovalDecision {
    Deny,
    Once,
    Session,
    Always,
}

@Composable
fun HermesDangerApprovalCard(
    riskBadge: String,
    title: String,
    rationale: String,
    commandPreview: String,
    onDecision: (HermesApprovalDecision) -> Unit,
    modifier: Modifier = Modifier,
    allowedChoices: Set<HermesApprovalDecision> = setOf(
        HermesApprovalDecision.Deny,
        HermesApprovalDecision.Once,
        HermesApprovalDecision.Session,
        HermesApprovalDecision.Always,
    ),
    isSubmitting: Boolean = false,
) {
    val extended = HermesTheme.extendedColors
    var armedAlwaysAllow by rememberSaveable { mutableStateOf(false) }
    val buttonPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
    val showDeny = HermesApprovalDecision.Deny in allowedChoices
    val showOnce = HermesApprovalDecision.Once in allowedChoices
    val showSession = HermesApprovalDecision.Session in allowedChoices
    val showAlways = HermesApprovalDecision.Always in allowedChoices

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = extended.dangerApprovalContainer,
        contentColor = extended.onDangerApprovalContainer,
        border = BorderStroke(1.dp, extended.dangerApproval.copy(alpha = 0.4f)),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = HermesPolygonShapes.approvalOctagon,
                    color = extended.dangerApproval,
                    contentColor = extended.onDangerApproval,
                    modifier = Modifier.size(44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = HermesIcons.DangerShield,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = extended.dangerApproval,
                        contentColor = extended.onDangerApproval,
                    ) {
                        Text(
                            text = riskBadge,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() },
                    )
                }
            }

            Text(
                text = rationale,
                style = MaterialTheme.typography.bodyMedium,
            )

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.small,
                color = extended.codeSurface,
                contentColor = extended.onCodeSurface,
                border = BorderStroke(1.dp, extended.codeBorder),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.approval_command_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = extended.onCodeSurface.copy(alpha = 0.78f),
                    )
                    Text(
                        text = commandPreview,
                        style = HermesTheme.codeTypography.codeBlock,
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                    )
                }
            }

            if (isSubmitting) {
                HermesWavyProgress(
                    linear = true,
                    color = extended.dangerApproval,
                    trackColor = extended.dangerApproval.copy(alpha = 0.2f),
                )
            }

            if (showDeny || showOnce) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showDeny) {
                        Button(
                            onClick = {
                                armedAlwaysAllow = false
                                onDecision(HermesApprovalDecision.Deny)
                            },
                            enabled = !isSubmitting,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = extended.dangerApproval,
                                contentColor = extended.onDangerApproval,
                            ),
                            contentPadding = buttonPadding,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.approval_deny),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (showOnce) {
                        FilledTonalButton(
                            onClick = {
                                armedAlwaysAllow = false
                                onDecision(HermesApprovalDecision.Once)
                            },
                            enabled = !isSubmitting,
                            contentPadding = buttonPadding,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.approval_once),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            val showScopeRow = !armedAlwaysAllow && (showSession || showAlways)
            if (showScopeRow) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showSession) {
                        OutlinedButton(
                            onClick = {
                                armedAlwaysAllow = false
                                onDecision(HermesApprovalDecision.Session)
                            },
                            enabled = !isSubmitting,
                            contentPadding = buttonPadding,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.approval_session),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (showAlways && !armedAlwaysAllow) {
                        OutlinedButton(
                            onClick = { armedAlwaysAllow = true },
                            enabled = !isSubmitting,
                            contentPadding = buttonPadding,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.approval_always),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = showAlways && armedAlwaysAllow,
                enter = fadeIn(HermesMotion.fastEffectsSpec()),
                exit = fadeOut(HermesMotion.fastEffectsSpec()),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.approval_always_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = extended.dangerApproval,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = { armedAlwaysAllow = false },
                            enabled = !isSubmitting,
                            contentPadding = buttonPadding,
                            modifier = Modifier.defaultMinSize(minWidth = 80.dp, minHeight = 48.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.common_cancel),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Button(
                            onClick = {
                                armedAlwaysAllow = false
                                onDecision(HermesApprovalDecision.Always)
                            },
                            enabled = !isSubmitting,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = extended.dangerApproval,
                                contentColor = extended.onDangerApproval,
                            ),
                            contentPadding = buttonPadding,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.approval_always_confirm),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
