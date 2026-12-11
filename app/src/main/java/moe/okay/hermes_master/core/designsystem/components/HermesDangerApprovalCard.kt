package moe.okay.hermes_master.core.designsystem.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.TextButton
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HermesDangerApprovalCard(
    riskBadge: String,
    title: String,
    rationale: String,
    commandPreview: String,
    onDecision: (HermesApprovalDecision) -> Unit,
    modifier: Modifier = Modifier,
) {
    val extended = HermesTheme.extendedColors
    var armedAlwaysAllow by rememberSaveable { mutableStateOf(false) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = extended.dangerApprovalContainer,
        contentColor = extended.onDangerApprovalContainer,
        border = BorderStroke(1.dp, extended.dangerApproval.copy(alpha = 0.4f)),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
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

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = extended.dangerApproval,
                        contentColor = extended.onDangerApproval,
                    ) {
                        Text(
                            text = riskBadge,
                            style = MaterialTheme.typography.labelSmall,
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

            AnimatedVisibility(
                visible = armedAlwaysAllow,
                enter = fadeIn(HermesMotion.fastEffectsSpec()),
                exit = fadeOut(HermesMotion.fastEffectsSpec()),
            ) {
                Text(
                    text = stringResource(R.string.approval_always_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = extended.dangerApproval,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = {
                        armedAlwaysAllow = false
                        onDecision(HermesApprovalDecision.Deny)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = extended.dangerApproval,
                        contentColor = extended.onDangerApproval,
                    ),
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.approval_deny))
                }

                FilledTonalButton(
                    onClick = {
                        armedAlwaysAllow = false
                        onDecision(HermesApprovalDecision.Once)
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.approval_once))
                }

                OutlinedButton(
                    onClick = {
                        armedAlwaysAllow = false
                        onDecision(HermesApprovalDecision.Session)
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.approval_session))
                }

                TextButton(
                    onClick = {
                        if (armedAlwaysAllow) {
                            armedAlwaysAllow = false
                            onDecision(HermesApprovalDecision.Always)
                        } else {
                            armedAlwaysAllow = true
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(
                        text = stringResource(
                            if (armedAlwaysAllow) {
                                R.string.approval_always_confirm
                            } else {
                                R.string.approval_always
                            },
                        ),
                        color = extended.onDangerApprovalContainer,
                    )
                }
            }
        }
    }
}
