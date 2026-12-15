package moe.okay.hermes_master.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import moe.okay.hermes_master.AppContainer
import moe.okay.hermes_master.BuildConfig
import moe.okay.hermes_master.R
import moe.okay.hermes_master.core.designsystem.components.HermesCompactSpinner
import moe.okay.hermes_master.core.designsystem.components.HermesLoadingMorph
import moe.okay.hermes_master.core.designsystem.components.HermesWavyProgress
import moe.okay.hermes_master.core.designsystem.icon.HermesIcons
import moe.okay.hermes_master.core.designsystem.theme.HermesTheme
import moe.okay.hermes_master.core.model.DiagnosticStep
import moe.okay.hermes_master.core.model.DiagnosticStepStatus
import moe.okay.hermes_master.core.model.GatewayNodeConfig
import moe.okay.hermes_master.hermesViewModelFactory

@Composable
fun NodeDiagnosticsRoute(
    container: AppContainer,
    nodeId: String?,
    onNavigateBack: () -> Unit,
    onSwitchToMock: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settingsViewModel: SettingsViewModel = viewModel(
        factory = hermesViewModelFactory { SettingsViewModel(container.hermesRepository) },
    )
    val uiState by settingsViewModel.uiState.collectAsStateWithLifecycle()
    val targetNode = uiState.preferences.nodes.firstOrNull { it.id == nodeId }
        ?: uiState.preferences.activeNode

    LaunchedEffect(targetNode?.id) {
        settingsViewModel.runDiagnostics(targetNode?.id)
    }

    NodeDiagnosticsScreen(
        targetNode = targetNode,
        hasStoredSecret = targetNode?.id in uiState.configuredSecretNodeIds,
        diagnostics = uiState.diagnostics,
        isRunning = uiState.isRunningDiagnostics,
        onRunProbe = { settingsViewModel.runDiagnostics(targetNode?.id) },
        onSwitchToMock = {
            settingsViewModel.setMockMode(true)
            onSwitchToMock()
        },
        onNavigateBack = onNavigateBack,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NodeDiagnosticsScreen(
    targetNode: GatewayNodeConfig?,
    hasStoredSecret: Boolean,
    diagnostics: moe.okay.hermes_master.core.model.ConnectionDiagnostics?,
    isRunning: Boolean,
    onRunProbe: () -> Unit,
    onSwitchToMock: () -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    showMockFallback: Boolean = BuildConfig.DEBUG,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = HermesIcons.ArrowBack,
                            contentDescription = stringResource(R.string.nav_back),
                        )
                    }
                },
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.diagnostics_title),
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = targetNode?.baseUrl.orEmpty(),
                            style = HermesTheme.codeTypography.telemetry,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    OutlinedButton(
                        onClick = onRunProbe,
                        enabled = !isRunning && targetNode != null,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier
                            .padding(end = 12.dp)
                            .defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.diagnostics_run),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 820.dp),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (targetNode != null) {
                    item("node_summary") {
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = targetNode.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.semantics { heading() },
                                )
                                Text(
                                    text = "${targetNode.kind.name} · ${targetNode.authMode.name} · profile=${targetNode.defaultProfile}",
                                    style = HermesTheme.codeTypography.telemetry,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = stringResource(
                                        if (hasStoredSecret) {
                                            R.string.settings_node_vault_encrypted
                                        } else {
                                            R.string.settings_node_vault_empty
                                        },
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                if (isRunning) {
                    item("running_probe") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            HermesWavyProgress(linear = true, color = MaterialTheme.colorScheme.primary)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                HermesLoadingMorph(
                                    contentDescription = stringResource(R.string.loading_morph_a11y),
                                    size = 36.dp,
                                )
                                Text(
                                    text = stringResource(R.string.diagnostics_running),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }

                diagnostics?.lastErrorSummary?.let { summary ->
                    item("error_summary") {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = summary,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(14.dp),
                            )
                        }
                    }
                }

                items(diagnostics?.steps.orEmpty(), key = { it.id }) { step ->
                    DiagnosticStepCard(step = step)
                }

                item("recovery_actions") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = onRunProbe,
                            enabled = !isRunning && targetNode != null,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.diagnostics_run),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        if (showMockFallback) {
                            OutlinedButton(
                                onClick = onSwitchToMock,
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.diagnostics_switch_mock),
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticStepCard(step: DiagnosticStep) {
    val extended = HermesTheme.extendedColors
    val (statusLabelRes, icon, containerColor, contentColor) = when (step.status) {
        DiagnosticStepStatus.PASSED -> DiagnosticVisual(
            R.string.diagnostics_step_passed,
            HermesIcons.Connected,
            extended.successContainer,
            extended.onSuccessContainer,
        )
        DiagnosticStepStatus.FAILED -> DiagnosticVisual(
            R.string.diagnostics_step_failed,
            HermesIcons.Error,
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
        )
        DiagnosticStepStatus.RUNNING -> DiagnosticVisual(
            R.string.diagnostics_step_running,
            HermesIcons.Connecting,
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
        )
        DiagnosticStepStatus.PENDING -> DiagnosticVisual(
            R.string.diagnostics_step_pending,
            HermesIcons.Schedule,
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
        DiagnosticStepStatus.SKIPPED -> DiagnosticVisual(
            R.string.diagnostics_step_skipped,
            HermesIcons.Offline,
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = containerColor,
                contentColor = contentColor,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (step.status == DiagnosticStepStatus.RUNNING) {
                        HermesCompactSpinner(
                            size = 14.dp,
                            color = contentColor,
                            strokeWidth = 1.8.dp,
                        )
                    } else {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    Text(
                        text = stringResource(statusLabelRes),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(text = step.title, style = MaterialTheme.typography.titleSmall)
                if (step.detail.isNotBlank()) {
                    Text(
                        text = step.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                step.latencyMs?.let { ms ->
                    Text(
                        text = stringResource(R.string.diagnostics_latency_ms, ms),
                        style = HermesTheme.codeTypography.telemetry,
                    )
                }
                step.httpOrCloseCode?.let { code ->
                    Text(
                        text = stringResource(R.string.diagnostics_code_label, code),
                        style = HermesTheme.codeTypography.telemetry,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private data class DiagnosticVisual(
    val labelRes: Int,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val containerColor: androidx.compose.ui.graphics.Color,
    val contentColor: androidx.compose.ui.graphics.Color,
)
