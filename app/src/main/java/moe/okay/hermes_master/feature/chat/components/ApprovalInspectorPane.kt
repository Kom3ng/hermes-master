package moe.okay.hermes_master.feature.chat.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import moe.okay.hermes_master.BuildConfig
import moe.okay.hermes_master.R
import moe.okay.hermes_master.core.designsystem.components.HermesApprovalDecision
import moe.okay.hermes_master.core.designsystem.components.HermesDangerApprovalCard
import moe.okay.hermes_master.core.designsystem.components.HermesStatusBadge
import moe.okay.hermes_master.core.designsystem.icon.HermesIcons
import moe.okay.hermes_master.core.designsystem.theme.HermesTheme
import moe.okay.hermes_master.core.model.ApprovalMode
import moe.okay.hermes_master.core.model.ApprovalStatus
import moe.okay.hermes_master.core.model.ConnectionState
import moe.okay.hermes_master.core.model.GatewayNodeConfig
import moe.okay.hermes_master.core.model.PendingApproval
import moe.okay.hermes_master.core.model.TokenUsage
import moe.okay.hermes_master.feature.chat.toAllowedDecisions
import moe.okay.hermes_master.feature.chat.toBadgeDetail
import moe.okay.hermes_master.feature.chat.toBadgeStatus

@Composable
fun ApprovalInspectorPane(
    connectionState: ConnectionState,
    nodes: List<GatewayNodeConfig>,
    activeNode: GatewayNodeConfig?,
    useMockMode: Boolean,
    pendingApprovals: List<PendingApproval>,
    tokenTotals: TokenUsage,
    onSelectNode: (String) -> Unit,
    onToggleMockMode: (Boolean) -> Unit,
    onApprovalDecision: (String, HermesApprovalDecision) -> Unit,
    onOpenDiagnostics: () -> Unit,
    modifier: Modifier = Modifier,
    approvalMode: ApprovalMode = ApprovalMode.MANUAL,
    sessionYolo: Boolean = false,
    isUpdatingApprovalPolicy: Boolean = false,
    onToggleSessionYolo: (Boolean) -> Unit = {},
    onSelectApprovalMode: (ApprovalMode) -> Unit = {},
    submittingApprovalKeys: Set<String> = emptySet(),
    showMockToggle: Boolean = BuildConfig.DEBUG,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item("inspector_header") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.chat_telemetry_title),
                    style = MaterialTheme.typography.titleMedium,
                )
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        HermesStatusBadge(
                            status = connectionState.toBadgeStatus(),
                            detailText = connectionState.toBadgeDetail(),
                        )
                        Text(
                            text = activeNode?.name ?: "—",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = stringResource(
                                R.string.chat_usage_format,
                                tokenTotals.inputTokens,
                                tokenTotals.outputTokens,
                                tokenTotals.reasoningTokens,
                            ),
                            style = HermesTheme.codeTypography.telemetry,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = onOpenDiagnostics,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Icon(imageVector = HermesIcons.Diagnostics, contentDescription = null)
                            Text(
                                text = stringResource(R.string.error_diagnose_action),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 8.dp),
                            )
                        }
                    }
                }
            }
        }

        item("approval_policy") {
            ApprovalPolicyPanel(
                approvalMode = approvalMode,
                sessionYolo = sessionYolo,
                isConnected = connectionState is ConnectionState.Ready,
                isUpdating = isUpdatingApprovalPolicy,
                onToggleSessionYolo = onToggleSessionYolo,
                onSelectApprovalMode = onSelectApprovalMode,
            )
        }

        item("approvals_header") {
            Text(
                text = stringResource(R.string.chat_pending_approvals_title, pendingApprovals.size),
                style = MaterialTheme.typography.titleMedium,
            )
        }

        if (pendingApprovals.isEmpty()) {
            item("approvals_empty") {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.chat_no_pending_approvals),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        } else {
            items(pendingApprovals, key = { it.key }) { approval ->
                val baseRiskBadge = "${approval.risk.uppercase()} · ${approval.toolName}"
                val riskBadge = if (approval.smartDenied) {
                    "${stringResource(R.string.approval_smart_denied_prefix)} · $baseRiskBadge"
                } else {
                    baseRiskBadge
                }
                HermesDangerApprovalCard(
                    riskBadge = riskBadge,
                    title = stringResource(R.string.approval_title),
                    rationale = approval.description.ifBlank {
                        stringResource(R.string.approval_rationale)
                    },
                    commandPreview = approval.command.ifBlank { approval.filePath.orEmpty() },
                    onDecision = { choice -> onApprovalDecision(approval.key, choice) },
                    allowedChoices = approval.toAllowedDecisions(),
                    isSubmitting = approval.key in submittingApprovalKeys ||
                        approval.status == ApprovalStatus.SUBMITTED,
                )
            }
        }

        item("node_switcher") {
            NodeSwitcherSection(
                nodes = nodes,
                activeNodeId = activeNode?.id,
                useMockMode = useMockMode,
                onSelectNode = onSelectNode,
                onToggleMockMode = onToggleMockMode,
                showMockToggle = showMockToggle,
            )
        }
    }
}

@Composable
fun NodeSwitcherSection(
    nodes: List<GatewayNodeConfig>,
    activeNodeId: String?,
    useMockMode: Boolean,
    onSelectNode: (String) -> Unit,
    onToggleMockMode: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    showMockToggle: Boolean = BuildConfig.DEBUG,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(R.string.chat_node_switcher_title),
            style = MaterialTheme.typography.titleMedium,
        )

        if (showMockToggle) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.chat_mock_toggle),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = useMockMode,
                        onCheckedChange = onToggleMockMode,
                    )
                }
            }
        }

        nodes.forEach { node ->
            val selected = node.id == activeNodeId
            Surface(
                onClick = { onSelectNode(node.id) },
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = if (selected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
                border = if (selected) {
                    BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                } else {
                    null
                },
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(imageVector = HermesIcons.Node, contentDescription = null)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = node.name,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${node.kind.name} · ${node.baseUrl}",
                            style = HermesTheme.codeTypography.telemetry,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
