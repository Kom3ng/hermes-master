package moe.okay.hermes_master.feature.terminal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.window.core.layout.WindowSizeClass
import moe.okay.hermes_master.AppContainer
import moe.okay.hermes_master.BuildConfig
import moe.okay.hermes_master.R
import moe.okay.hermes_master.core.designsystem.components.HermesCompactSpinner
import moe.okay.hermes_master.core.designsystem.components.HermesErrorRecoveryView
import moe.okay.hermes_master.core.designsystem.components.HermesLoadingMorph
import moe.okay.hermes_master.core.designsystem.components.HermesWavyProgress
import moe.okay.hermes_master.core.designsystem.icon.HermesIcons
import moe.okay.hermes_master.core.designsystem.text.AnsiTextParser
import moe.okay.hermes_master.core.designsystem.theme.HermesTheme
import moe.okay.hermes_master.core.model.TerminalProcessEntry
import moe.okay.hermes_master.core.model.TerminalTransportMode
import moe.okay.hermes_master.hermesViewModelFactory

@Composable
fun TerminalRoute(
    container: AppContainer,
    modifier: Modifier = Modifier,
) {
    val terminalViewModel: TerminalViewModel = viewModel(
        factory = hermesViewModelFactory { TerminalViewModel(container.hermesRepository) },
    )
    val uiState by terminalViewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        terminalViewModel.ensureOpened()
    }

    TerminalScreen(
        uiState = uiState,
        onReopen = terminalViewModel::ensureOpened,
        onSubmitCommand = terminalViewModel::submitCommand,
        onCtrlC = terminalViewModel::sendCtrlC,
        onTab = terminalViewModel::sendTab,
        onEsc = terminalViewModel::sendEsc,
        onArrowUp = terminalViewModel::sendArrowUp,
        onArrowDown = terminalViewModel::sendArrowDown,
        onArrowLeft = terminalViewModel::sendArrowLeft,
        onArrowRight = terminalViewModel::sendArrowRight,
        onRecallPreviousCommand = terminalViewModel::recallPreviousCommand,
        onRecallNextCommand = terminalViewModel::recallNextCommand,
        onClearViewport = terminalViewModel::clearViewport,
        onToggleSimulatedFallback = terminalViewModel::toggleSimulatedFallback,
        onRefreshProcesses = terminalViewModel::refreshProcesses,
        onKillProcess = terminalViewModel::killProcess,
        onDismissBanner = terminalViewModel::dismissBanner,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TerminalScreen(
    uiState: TerminalUiState,
    onReopen: () -> Unit,
    onSubmitCommand: (String) -> Unit,
    onCtrlC: () -> Unit,
    onTab: () -> Unit,
    onEsc: () -> Unit,
    onArrowUp: () -> Unit,
    onArrowDown: () -> Unit,
    onArrowLeft: () -> Unit,
    onArrowRight: () -> Unit,
    onRecallPreviousCommand: () -> String?,
    onRecallNextCommand: () -> String?,
    onClearViewport: () -> Unit,
    onToggleSimulatedFallback: (Boolean) -> Unit,
    onRefreshProcesses: () -> Unit,
    onKillProcess: (String) -> Unit,
    onDismissBanner: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val adaptiveInfo = currentWindowAdaptiveInfoV2()
    val showInlineProcessPane = adaptiveInfo.windowSizeClass.isWidthAtLeastBreakpoint(
        WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND,
    )
    var showProcessesSheet by rememberSaveable { mutableStateOf(false) }

    val commandState = rememberTextFieldState()
    val terminalScrollState = rememberScrollState()

    LaunchedEffect(uiState.visibleOutput.length) {
        terminalScrollState.scrollTo(terminalScrollState.maxValue)
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.terminal_title),
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val telemetry = buildString {
                            uiState.meta?.let { meta ->
                                append(meta.shell)
                                append(" · ")
                                append(meta.cwd)
                            } ?: append(stringResource(R.string.terminal_subtitle))
                        }
                        Text(
                            text = telemetry,
                            style = HermesTheme.codeTypography.telemetry,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = onReopen,
                        enabled = !uiState.isConnecting,
                    ) {
                        if (uiState.isConnecting) {
                            HermesCompactSpinner(
                                size = 18.dp,
                                contentDescription = stringResource(R.string.terminal_reconnect),
                            )
                        } else {
                            Icon(
                                imageVector = HermesIcons.Reconnecting,
                                contentDescription = stringResource(R.string.terminal_reconnect),
                            )
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .imePadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (uiState.isConnecting || uiState.isSendingCommand) {
                    HermesWavyProgress(
                        linear = true,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                val modeRes = when (uiState.mode) {
                    TerminalTransportMode.HOST_PTY -> R.string.terminal_mode_pty
                    TerminalTransportMode.RPC_FALLBACK -> R.string.terminal_mode_rpc
                    TerminalTransportMode.MOCK_PTY -> R.string.terminal_mode_mock
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = if (uiState.mode == TerminalTransportMode.RPC_FALLBACK) {
                            HermesTheme.extendedColors.warningContainer
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer
                        },
                        contentColor = if (uiState.mode == TerminalTransportMode.RPC_FALLBACK) {
                            HermesTheme.extendedColors.onWarningContainer
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        },
                    ) {
                        Text(
                            text = stringResource(modeRes),
                            style = HermesTheme.codeTypography.telemetry,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                    if (!showInlineProcessPane) {
                        OutlinedButton(
                            onClick = { showProcessesSheet = true },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text(
                                stringResource(
                                    R.string.terminal_processes_button,
                                    uiState.processes.count { it.running },
                                ),
                            )
                        }
                    }
                    if (BuildConfig.DEBUG && uiState.isMockClient) {
                        FilterChip(
                            selected = uiState.simulatedRpcFallback,
                            onClick = { onToggleSimulatedFallback(!uiState.simulatedRpcFallback) },
                            label = { Text(stringResource(R.string.terminal_simulate_fallback)) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        )
                    }
                }

                uiState.errorBanner?.let { banner ->
                    HermesErrorRecoveryView(
                        surfaceBadge = uiState.mode.name,
                        title = banner,
                        body = stringResource(R.string.terminal_subtitle),
                        retryLabel = stringResource(R.string.terminal_reconnect),
                        onRetry = {
                            onDismissBanner()
                            onReopen()
                        },
                    )
                }

                val extendedColors = HermesTheme.extendedColors
                val renderedTerminalOutput = remember(
                    uiState.visibleOutput,
                    extendedColors.onCodeSurface,
                    extendedColors.codeSurface,
                ) {
                    AnsiTextParser.toAnnotatedString(
                        input = uiState.visibleOutput,
                        defaultForeground = extendedColors.onCodeSurface,
                        defaultBackground = extendedColors.codeSurface,
                    )
                }

                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = extendedColors.codeSurface,
                    contentColor = extendedColors.onCodeSurface,
                    border = BorderStroke(1.dp, extendedColors.codeBorder),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    if (uiState.isConnecting && uiState.visibleOutput.isBlank()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            HermesLoadingMorph(
                                contentDescription = stringResource(R.string.loading_morph_a11y),
                                size = 44.dp,
                                indicatorColor = extendedColors.onCodeSurface,
                            )
                            Text(
                                text = stringResource(R.string.terminal_connecting),
                                style = HermesTheme.codeTypography.telemetry,
                                color = extendedColors.onCodeSurface.copy(alpha = 0.85f),
                                modifier = Modifier.padding(top = 12.dp),
                            )
                        }
                    } else {
                        SelectionContainer {
                            Text(
                                text = renderedTerminalOutput,
                                style = HermesTheme.codeTypography.terminal,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(terminalScrollState)
                                    .padding(14.dp),
                            )
                        }
                    }
                }

                // Thumb-reachable control & navigation shortcut bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val keyButtonPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                    FilledTonalButton(
                        onClick = onCtrlC,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        ),
                        contentPadding = keyButtonPadding,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.terminal_key_ctrl_c),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }

                    OutlinedButton(
                        onClick = onTab,
                        contentPadding = keyButtonPadding,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.terminal_key_tab),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }

                    OutlinedButton(
                        onClick = onEsc,
                        contentPadding = keyButtonPadding,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.terminal_key_esc),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }

                    IconButton(
                        onClick = {
                            if (uiState.mode == TerminalTransportMode.RPC_FALLBACK) {
                                onRecallPreviousCommand()?.let { commandState.setTextAndPlaceCursorAtEnd(it) }
                            } else {
                                onArrowUp()
                            }
                        },
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            imageVector = HermesIcons.ArrowUp,
                            contentDescription = stringResource(R.string.terminal_key_up),
                        )
                    }

                    IconButton(
                        onClick = {
                            if (uiState.mode == TerminalTransportMode.RPC_FALLBACK) {
                                onRecallNextCommand()?.let { commandState.setTextAndPlaceCursorAtEnd(it) }
                            } else {
                                onArrowDown()
                            }
                        },
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            imageVector = HermesIcons.ArrowDown,
                            contentDescription = stringResource(R.string.terminal_key_down),
                        )
                    }

                    IconButton(
                        onClick = onArrowLeft,
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            imageVector = HermesIcons.ArrowLeft,
                            contentDescription = stringResource(R.string.terminal_key_left),
                        )
                    }

                    IconButton(
                        onClick = onArrowRight,
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            imageVector = HermesIcons.ArrowRight,
                            contentDescription = stringResource(R.string.terminal_key_right),
                        )
                    }

                    OutlinedButton(
                        onClick = onClearViewport,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Icon(
                            imageVector = HermesIcons.ClearAll,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.terminal_key_clear),
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                }

                // Command input + Run CTA
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    OutlinedTextField(
                        state = commandState,
                        textStyle = HermesTheme.codeTypography.inlineCode,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        label = { Text(stringResource(R.string.terminal_command_label)) },
                        placeholder = {
                            Text(
                                text = stringResource(R.string.terminal_command_placeholder),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Ascii,
                            imeAction = ImeAction.Send,
                        ),
                        onKeyboardAction = {
                            val cmd = commandState.text.toString()
                            commandState.clearText()
                            onSubmitCommand(cmd)
                        },
                        modifier = Modifier.weight(1f),
                    )

                    Button(
                        onClick = {
                            val cmd = commandState.text.toString()
                            commandState.clearText()
                            onSubmitCommand(cmd)
                        },
                        enabled = !uiState.isConnecting && !uiState.isSendingCommand,
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .defaultMinSize(minHeight = 56.dp),
                    ) {
                        if (uiState.isSendingCommand) {
                            HermesCompactSpinner(
                                size = 16.dp,
                                modifier = Modifier.padding(end = 6.dp),
                            )
                        }
                        Text(
                            text = stringResource(R.string.terminal_execute),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            if (showInlineProcessPane) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .width(320.dp)
                        .fillMaxHeight(),
                ) {
                    TrackedProcessesPanel(
                        processes = uiState.processes,
                        isRefreshing = uiState.isRefreshingProcesses,
                        killingProcessIds = uiState.killingProcessIds,
                        onRefresh = onRefreshProcesses,
                        onKillProcess = onKillProcess,
                    )
                }
            }
        }
    }

    if (!showInlineProcessPane && showProcessesSheet) {
        val sheetState = rememberBottomSheetState(initialValue = SheetValue.Expanded)
        ModalBottomSheet(
            onDismissRequest = { showProcessesSheet = false },
            sheetState = sheetState,
        ) {
            TrackedProcessesPanel(
                processes = uiState.processes,
                isRefreshing = uiState.isRefreshingProcesses,
                killingProcessIds = uiState.killingProcessIds,
                onRefresh = onRefreshProcesses,
                onKillProcess = onKillProcess,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun TrackedProcessesPanel(
    processes: List<TerminalProcessEntry>,
    isRefreshing: Boolean,
    killingProcessIds: Set<String>,
    onRefresh: () -> Unit,
    onKillProcess: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (isRefreshing) {
            HermesWavyProgress(
                linear = true,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.terminal_processes_title, processes.size),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            IconButton(
                onClick = onRefresh,
                enabled = !isRefreshing,
            ) {
                if (isRefreshing) {
                    HermesCompactSpinner(
                        size = 18.dp,
                        contentDescription = stringResource(R.string.common_refresh),
                    )
                } else {
                    Icon(
                        imageVector = HermesIcons.Reconnecting,
                        contentDescription = stringResource(R.string.common_refresh),
                    )
                }
            }
        }

        if (processes.isEmpty()) {
            Text(
                text = stringResource(R.string.terminal_processes_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                items(processes, key = { it.processId }) { proc ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = proc.command,
                                style = HermesTheme.codeTypography.inlineCode,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (proc.running) {
                                        "${proc.processId} · ${stringResource(R.string.terminal_process_running)}"
                                    } else {
                                        "${proc.processId} · ${
                                            stringResource(R.string.terminal_process_exited, proc.exitCode ?: 0)
                                        }"
                                    },
                                    style = HermesTheme.codeTypography.telemetry,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (proc.running) {
                                    val isKilling = proc.processId in killingProcessIds
                                    OutlinedButton(
                                        onClick = { onKillProcess(proc.processId) },
                                        enabled = !isKilling,
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                    ) {
                                        if (isKilling) {
                                            HermesCompactSpinner(
                                                size = 16.dp,
                                                modifier = Modifier.padding(end = 6.dp),
                                            )
                                        }
                                        Text(
                                            text = stringResource(R.string.terminal_process_kill),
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
    }
}
