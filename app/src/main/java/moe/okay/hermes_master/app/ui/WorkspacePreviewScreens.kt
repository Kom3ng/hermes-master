package moe.okay.hermes_master.app.ui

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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import moe.okay.hermes_master.AppContainer
import moe.okay.hermes_master.R
import moe.okay.hermes_master.core.designsystem.components.HermesStatusBadge
import moe.okay.hermes_master.core.designsystem.icon.HermesIcons
import moe.okay.hermes_master.core.designsystem.theme.HermesTheme
import moe.okay.hermes_master.core.designsystem.theme.HermesThemeMode
import moe.okay.hermes_master.core.model.ConnectionDiagnostics
import moe.okay.hermes_master.core.model.DiagnosticStepStatus
import moe.okay.hermes_master.feature.chat.components.NodeSwitcherSection
import moe.okay.hermes_master.feature.chat.toBadgeDetail
import moe.okay.hermes_master.feature.chat.toBadgeStatus

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxPreviewScreen(
    container: AppContainer,
    onPromoteToChat: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeClient by container.hermesRepository.activeClient.collectAsStateWithLifecycle()
    val inboxItems by remember(activeClient) { activeClient.inboxItems }
        .collectAsStateWithLifecycle()
    val cronJobs by remember(activeClient) { activeClient.cronJobs }
        .collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    LaunchedEffect(activeClient) {
        activeClient.refreshInbox()
        activeClient.refreshCronJobs()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.inbox_title), style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = stringResource(R.string.inbox_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                items(inboxItems, key = { it.sessionId }) { item ->
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = item.jobName,
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                if (item.running) {
                                    Surface(
                                        shape = MaterialTheme.shapes.extraSmall,
                                        color = HermesTheme.extendedColors.warningContainer,
                                        contentColor = HermesTheme.extendedColors.onWarningContainer,
                                    ) {
                                        Text(
                                            text = stringResource(R.string.inbox_readonly_running),
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        )
                                    }
                                } else if (item.unread) {
                                    Surface(
                                        shape = MaterialTheme.shapes.extraSmall,
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    ) {
                                        Text(
                                            text = stringResource(R.string.inbox_unread),
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }
                            Text(
                                text = item.preview,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = item.deliveredAt,
                                style = HermesTheme.codeTypography.telemetry,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(
                                onClick = {
                                    scope.launch {
                                        activeClient.promoteInboxToChat(item.sessionId)
                                            .onSuccess { session -> onPromoteToChat(session.sessionId) }
                                    }
                                },
                                enabled = !item.running,
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) {
                                Text(stringResource(R.string.inbox_continue_in_chat))
                            }
                        }
                    }
                }

                item("cron_header") {
                    Text(
                        text = stringResource(R.string.inbox_cron_section, cronJobs.size),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

                items(cronJobs, key = { it.id }) { job ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(text = job.name, style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "${job.schedule} · ${job.lastRunSummary}",
                                style = HermesTheme.codeTypography.telemetry,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SkillsPreviewScreen(
    container: AppContainer,
    modifier: Modifier = Modifier,
) {
    val activeClient by container.hermesRepository.activeClient.collectAsStateWithLifecycle()
    val skills by remember(activeClient) { activeClient.skills }.collectAsStateWithLifecycle()
    val memoryOverview by remember(activeClient) { activeClient.memoryOverview }.collectAsStateWithLifecycle()

    LaunchedEffect(activeClient) {
        activeClient.refreshSkills()
        activeClient.refreshMemory()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.skills_title), style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = stringResource(R.string.skills_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                items(skills, key = { it.name }) { skill ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(text = skill.name, style = MaterialTheme.typography.titleMedium)
                                val statusRes = when {
                                    skill.locked -> R.string.skills_locked
                                    skill.enabled -> R.string.skills_enabled
                                    else -> R.string.skills_disabled
                                }
                                Surface(
                                    shape = MaterialTheme.shapes.extraSmall,
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                ) {
                                    Text(
                                        text = stringResource(statusRes),
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            Text(
                                text = skill.description,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                item("memory_header") {
                    Text(
                        text = stringResource(R.string.skills_memory_section, memoryOverview.provider),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

                items(memoryOverview.documents, key = { it.id }) { doc ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(text = doc.title, style = HermesTheme.codeTypography.inlineCode)
                            Text(
                                text = doc.content,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun McpPreviewScreen(
    container: AppContainer,
    modifier: Modifier = Modifier,
) {
    val activeClient by container.hermesRepository.activeClient.collectAsStateWithLifecycle()
    val servers by remember(activeClient) { activeClient.mcpServers }.collectAsStateWithLifecycle()

    LaunchedEffect(activeClient) {
        activeClient.refreshMcpServers()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.mcp_title), style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = stringResource(R.string.mcp_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                items(servers, key = { it.name }) { server ->
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(text = server.name, style = MaterialTheme.typography.titleMedium)
                                Surface(
                                    shape = MaterialTheme.shapes.extraSmall,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                ) {
                                    Text(
                                        text = server.status.name,
                                        style = HermesTheme.codeTypography.telemetry,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            Text(
                                text = "${server.transport} · ${server.endpointOrCommand}",
                                style = HermesTheme.codeTypography.telemetry,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = stringResource(R.string.mcp_tools_count, server.tools.size),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TerminalPreviewScreen(
    container: AppContainer,
    modifier: Modifier = Modifier,
) {
    val activeClient by container.hermesRepository.activeClient.collectAsStateWithLifecycle()
    val mode by remember(activeClient) { activeClient.terminalMode }.collectAsStateWithLifecycle()
    val output by remember(activeClient) { activeClient.terminalOutput }.collectAsStateWithLifecycle()
    val processes by remember(activeClient) { activeClient.terminalProcesses }.collectAsStateWithLifecycle()

    LaunchedEffect(activeClient) {
        activeClient.openTerminal()
        activeClient.refreshProcesses()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.terminal_title), style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = stringResource(R.string.terminal_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.padding(end = 12.dp),
                    ) {
                        Text(
                            text = mode.name,
                            style = HermesTheme.codeTypography.telemetry,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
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
                item("terminal_output") {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = HermesTheme.extendedColors.codeSurface,
                        contentColor = HermesTheme.extendedColors.onCodeSurface,
                        border = BorderStroke(1.dp, HermesTheme.extendedColors.codeBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = output,
                            style = HermesTheme.codeTypography.terminal,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }

                item("proc_header") {
                    Text(
                        text = stringResource(R.string.terminal_processes_title, processes.size),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }

                items(processes, key = { it.processId }) { proc ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(text = proc.command, style = HermesTheme.codeTypography.inlineCode)
                            Text(
                                text = "${proc.processId} · running=${proc.running}",
                                style = HermesTheme.codeTypography.telemetry,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsHubScreen(
    container: AppContainer,
    onNavigateBack: () -> Unit,
    onOpenDiagnostics: (String?) -> Unit,
    onOpenGallery: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val prefs by container.hermesRepository.preferences.collectAsStateWithLifecycle()
    val activeClient by container.hermesRepository.activeClient.collectAsStateWithLifecycle()
    val connectionState by remember(activeClient) { activeClient.connectionState }
        .collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    val themeMode = when (prefs.themeMode) {
        HermesThemeMode.Light.name -> HermesThemeMode.Light
        HermesThemeMode.Dark.name -> HermesThemeMode.Dark
        else -> HermesThemeMode.System
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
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
                        Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = stringResource(R.string.settings_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    HermesStatusBadge(
                        status = connectionState.toBadgeStatus(),
                        detailText = connectionState.toBadgeDetail(),
                        modifier = Modifier.padding(end = 12.dp),
                    )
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
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                item("nodes_section") {
                    NodeSwitcherSection(
                        nodes = prefs.nodes,
                        activeNodeId = prefs.activeNode?.id,
                        useMockMode = prefs.useMockMode,
                        onSelectNode = { id -> scope.launch { container.hermesRepository.switchNode(id) } },
                        onToggleMockMode = { enabled ->
                            scope.launch { container.hermesRepository.setMockMode(enabled) }
                        },
                    )
                }

                item("appearance_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = stringResource(R.string.settings_appearance_section),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ToggleButton(
                                checked = themeMode == HermesThemeMode.System,
                                onCheckedChange = {
                                    if (it) scope.launch {
                                        container.preferencesStore.updateThemeMode(HermesThemeMode.System.name)
                                    }
                                },
                            ) { Text(stringResource(R.string.theme_mode_system)) }
                            ToggleButton(
                                checked = themeMode == HermesThemeMode.Light,
                                onCheckedChange = {
                                    if (it) scope.launch {
                                        container.preferencesStore.updateThemeMode(HermesThemeMode.Light.name)
                                    }
                                },
                            ) { Text(stringResource(R.string.theme_mode_light)) }
                            ToggleButton(
                                checked = themeMode == HermesThemeMode.Dark,
                                onCheckedChange = {
                                    if (it) scope.launch {
                                        container.preferencesStore.updateThemeMode(HermesThemeMode.Dark.name)
                                    }
                                },
                            ) { Text(stringResource(R.string.theme_mode_dark)) }
                        }

                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(stringResource(R.string.theme_dynamic_color), style = MaterialTheme.typography.bodyMedium)
                                    Switch(
                                        checked = prefs.dynamicColor,
                                        onCheckedChange = { next ->
                                            scope.launch { container.preferencesStore.updateDynamicColor(next) }
                                        },
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(stringResource(R.string.theme_reduced_motion), style = MaterialTheme.typography.bodyMedium)
                                    Switch(
                                        checked = prefs.reducedMotionOverride ?: false,
                                        onCheckedChange = { next ->
                                            scope.launch {
                                                container.preferencesStore.updateReducedMotionOverride(
                                                    if (next) true else null,
                                                )
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                item("tools_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = stringResource(R.string.settings_tools_section),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        OutlinedButton(
                            onClick = { onOpenDiagnostics(prefs.activeNode?.id) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp),
                        ) {
                            Icon(imageVector = HermesIcons.Diagnostics, contentDescription = null)
                            Text(
                                text = stringResource(R.string.settings_open_diagnostics),
                                modifier = Modifier.padding(start = 8.dp),
                            )
                        }
                        OutlinedButton(
                            onClick = onOpenGallery,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp),
                        ) {
                            Icon(imageVector = HermesIcons.Palette, contentDescription = null)
                            Text(
                                text = stringResource(R.string.settings_open_gallery),
                                modifier = Modifier.padding(start = 8.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodeDiagnosticsPreviewScreen(
    container: AppContainer,
    nodeId: String?,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val prefs by container.hermesRepository.preferences.collectAsStateWithLifecycle()
    val activeClient by container.hermesRepository.activeClient.collectAsStateWithLifecycle()
    val targetNode = prefs.nodes.firstOrNull { it.id == nodeId } ?: prefs.activeNode
    var diagnostics by remember { mutableStateOf<ConnectionDiagnostics?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(targetNode?.id, activeClient) {
        val node = targetNode ?: return@LaunchedEffect
        diagnostics = activeClient.runDiagnostics(node)
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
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
                        Text(stringResource(R.string.diagnostics_title), style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = targetNode?.baseUrl.orEmpty(),
                            style = HermesTheme.codeTypography.telemetry,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    OutlinedButton(
                        onClick = {
                            val node = targetNode ?: return@OutlinedButton
                            scope.launch { diagnostics = activeClient.runDiagnostics(node) }
                        },
                        modifier = Modifier.padding(end = 12.dp),
                    ) {
                        Text(stringResource(R.string.diagnostics_run))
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
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(diagnostics?.steps.orEmpty(), key = { it.id }) { step ->
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(text = step.title, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = step.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Surface(
                                shape = MaterialTheme.shapes.extraSmall,
                                color = if (step.status == DiagnosticStepStatus.PASSED) {
                                    HermesTheme.extendedColors.successContainer
                                } else {
                                    MaterialTheme.colorScheme.errorContainer
                                },
                            ) {
                                val summary = buildString {
                                    append(step.status.name)
                                    step.latencyMs?.let { append(" · ${it}ms") }
                                }
                                Text(
                                    text = summary,
                                    style = HermesTheme.codeTypography.telemetry,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
