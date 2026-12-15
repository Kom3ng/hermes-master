package moe.okay.hermes_master.feature.mcp

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffold
import androidx.compose.material3.adaptive.layout.PaneAdaptedValue
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldValue
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.window.core.layout.WindowSizeClass
import kotlinx.coroutines.flow.distinctUntilChanged
import moe.okay.hermes_master.AppContainer
import moe.okay.hermes_master.R
import moe.okay.hermes_master.core.designsystem.components.HermesCompactSpinner
import moe.okay.hermes_master.core.designsystem.components.HermesEmptyStateView
import moe.okay.hermes_master.core.designsystem.components.HermesErrorRecoveryView
import moe.okay.hermes_master.core.designsystem.components.HermesLoadingMorph
import moe.okay.hermes_master.core.designsystem.components.HermesWavyProgress
import moe.okay.hermes_master.core.designsystem.icon.HermesIcons
import moe.okay.hermes_master.core.designsystem.theme.HermesTheme
import moe.okay.hermes_master.core.model.McpServerInfo
import moe.okay.hermes_master.core.model.McpServerStatus
import moe.okay.hermes_master.core.model.McpToolInfo
import moe.okay.hermes_master.hermesViewModelFactory

@Composable
fun McpRoute(
    container: AppContainer,
    modifier: Modifier = Modifier,
) {
    val mcpViewModel: McpViewModel = viewModel(
        factory = hermesViewModelFactory { McpViewModel(container.hermesRepository) },
    )
    val uiState by mcpViewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        mcpViewModel.refresh()
    }

    McpScreen(
        uiState = uiState,
        onRefresh = mcpViewModel::refresh,
        onSelectServer = mcpViewModel::selectServer,
        onToolSearchChanged = mcpViewModel::onToolSearchChanged,
        onToggleServerEnabled = mcpViewModel::toggleServerEnabled,
        onToggleToolEnabled = mcpViewModel::toggleToolEnabled,
        onTestServer = mcpViewModel::testServer,
        onNotifyCopied = mcpViewModel::notifyCopiedUrl,
        onDismissBanner = mcpViewModel::dismissBanner,
        modifier = modifier,
    )
}

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3AdaptiveApi::class,
)
@Composable
fun McpScreen(
    uiState: McpUiState,
    onRefresh: () -> Unit,
    onSelectServer: (String) -> Unit,
    onToolSearchChanged: (String) -> Unit,
    onToggleServerEnabled: (String, Boolean) -> Unit,
    onToggleToolEnabled: (String, String, Boolean) -> Unit,
    onTestServer: (String) -> Unit,
    onNotifyCopied: (String) -> Unit,
    onDismissBanner: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val adaptiveInfo = currentWindowAdaptiveInfoV2()
    val isCompact = !adaptiveInfo.windowSizeClass.isWidthAtLeastBreakpoint(
        WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND,
    )
    val scaffoldDirective = calculatePaneScaffoldDirective(adaptiveInfo)
    val scaffoldValue = remember(isCompact) {
        if (isCompact) {
            ThreePaneScaffoldValue(
                primary = PaneAdaptedValue.Hidden,
                secondary = PaneAdaptedValue.Expanded,
                tertiary = PaneAdaptedValue.Hidden,
            )
        } else {
            ThreePaneScaffoldValue(
                primary = PaneAdaptedValue.Expanded,
                secondary = PaneAdaptedValue.Expanded,
                tertiary = PaneAdaptedValue.Hidden,
            )
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    var showCompactServerSheet by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(uiState.noticeBanner) {
        val message = uiState.noticeBanner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        onDismissBanner()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.mcp_title),
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.mcp_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = onRefresh,
                        enabled = !uiState.isRefreshing,
                    ) {
                        if (uiState.isRefreshing) {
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
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (uiState.isRefreshing || uiState.testingServerName != null) {
                HermesWavyProgress(
                    linear = true,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

            uiState.errorBanner?.let { banner ->
                Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    HermesErrorRecoveryView(
                        surfaceBadge = stringResource(R.string.mcp_title).uppercase(),
                        title = banner,
                        body = stringResource(R.string.error_default_body),
                        retryLabel = stringResource(R.string.common_refresh),
                        onRetry = {
                            onDismissBanner()
                            onRefresh()
                        },
                    )
                }
            }

            ListDetailPaneScaffold(
                directive = scaffoldDirective,
                value = scaffoldValue,
                modifier = Modifier.fillMaxSize(),
                listPane = {
                    AnimatedPane {
                        McpServerListPane(
                            uiState = uiState,
                            onSelectServer = { name ->
                                onSelectServer(name)
                                if (isCompact) showCompactServerSheet = true
                            },
                            onToggleServerEnabled = onToggleServerEnabled,
                            onTestServer = onTestServer,
                            onRefresh = onRefresh,
                        )
                    }
                },
                detailPane = {
                    AnimatedPane {
                        McpServerDetailPane(
                            server = uiState.selectedServer,
                            filteredTools = uiState.filteredTools,
                            toolSearchQuery = uiState.toolSearchQuery,
                            probeResult = uiState.selectedServer?.name?.let { uiState.lastProbeMessageByServer[it] },
                            isTesting = uiState.selectedServer?.name == uiState.testingServerName,
                            busyKeys = uiState.busyKeys,
                            onToolSearchChanged = onToolSearchChanged,
                            onToggleServerEnabled = onToggleServerEnabled,
                            onToggleToolEnabled = onToggleToolEnabled,
                            onTestServer = onTestServer,
                            onNotifyCopied = onNotifyCopied,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                },
            )
        }
    }

    if (isCompact && showCompactServerSheet && uiState.selectedServer != null) {
        val sheetState = rememberBottomSheetState(initialValue = SheetValue.Expanded)
        ModalBottomSheet(
            onDismissRequest = { showCompactServerSheet = false },
            sheetState = sheetState,
        ) {
            McpServerDetailPane(
                server = uiState.selectedServer,
                filteredTools = uiState.filteredTools,
                toolSearchQuery = uiState.toolSearchQuery,
                probeResult = uiState.lastProbeMessageByServer[uiState.selectedServer.name],
                isTesting = uiState.selectedServer.name == uiState.testingServerName,
                busyKeys = uiState.busyKeys,
                onToolSearchChanged = onToolSearchChanged,
                onToggleServerEnabled = onToggleServerEnabled,
                onToggleToolEnabled = onToggleToolEnabled,
                onTestServer = onTestServer,
                onNotifyCopied = onNotifyCopied,
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding(),
            )
        }
    }
}

@Composable
private fun McpServerListPane(
    uiState: McpUiState,
    onSelectServer: (String) -> Unit,
    onToggleServerEnabled: (String, Boolean) -> Unit,
    onTestServer: (String) -> Unit,
    onRefresh: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (uiState.isRefreshing && uiState.servers.isEmpty()) {
            item("loading_mcp") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    HermesLoadingMorph(
                        contentDescription = stringResource(R.string.loading_morph_a11y),
                        contained = true,
                    )
                }
            }
        } else if (uiState.servers.isEmpty()) {
            item("empty_mcp") {
                HermesEmptyStateView(
                    title = stringResource(R.string.mcp_empty_title),
                    body = stringResource(R.string.mcp_empty_body),
                    primaryActionLabel = stringResource(R.string.common_refresh),
                    onPrimaryAction = onRefresh,
                    icon = HermesIcons.Mcp,
                )
            }
        } else {
            items(uiState.servers, key = { it.name }) { server ->
                val selected = server.name == uiState.selectedServerName
                McpServerCard(
                    server = server,
                    selected = selected,
                    isTesting = server.name == uiState.testingServerName,
                    busy = "srv:${server.name}" in uiState.busyKeys,
                    onClick = { onSelectServer(server.name) },
                    onToggleEnabled = { onToggleServerEnabled(server.name, it) },
                    onTest = { onTestServer(server.name) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun McpServerCard(
    server: McpServerInfo,
    selected: Boolean,
    isTesting: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onTest: () -> Unit,
) {
    val activeTools = server.tools.count { it.enabled }
    val border = if (selected) {
        BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = border,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = server.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${server.transport} · ${server.endpointOrCommand}",
                        style = HermesTheme.codeTypography.telemetry,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                McpStatusPill(status = server.status)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.mcp_tools_count, activeTools, server.tools.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                val switchDescription = stringResource(R.string.mcp_server_toggle)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onTest,
                        enabled = !isTesting && server.enabled,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        if (isTesting) {
                            HermesCompactSpinner(
                                size = 16.dp,
                                modifier = Modifier.padding(end = 6.dp),
                            )
                        }
                        Text(
                            text = stringResource(
                                if (isTesting) R.string.mcp_testing_probe else R.string.mcp_test_probe,
                            ),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    if (busy) {
                        HermesCompactSpinner(size = 16.dp)
                    }
                    Switch(
                        checked = server.enabled,
                        onCheckedChange = onToggleEnabled,
                        enabled = !busy,
                        modifier = Modifier.semantics { contentDescription = switchDescription },
                    )
                }
            }
        }
    }
}

@Composable
private fun McpStatusPill(status: McpServerStatus) {
    val extended = HermesTheme.extendedColors
    val (labelRes, icon, containerColor, contentColor) = when (status) {
        McpServerStatus.CONNECTED -> Quadruple(
            R.string.mcp_status_connected,
            HermesIcons.Connected,
            extended.successContainer,
            extended.onSuccessContainer,
        )
        McpServerStatus.NEEDS_AUTH -> Quadruple(
            R.string.mcp_status_needs_auth,
            HermesIcons.AuthError,
            extended.warningContainer,
            extended.onWarningContainer,
        )
        McpServerStatus.ERROR -> Quadruple(
            R.string.mcp_status_error,
            HermesIcons.Error,
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
        )
        McpServerStatus.DISABLED -> Quadruple(
            R.string.mcp_status_disabled,
            HermesIcons.Offline,
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Surface(
        shape = MaterialTheme.shapes.small,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = stringResource(labelRes),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

private data class Quadruple<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun McpServerDetailPane(
    server: McpServerInfo?,
    filteredTools: List<McpToolInfo>,
    toolSearchQuery: String,
    probeResult: String?,
    isTesting: Boolean,
    busyKeys: Set<String>,
    onToolSearchChanged: (String) -> Unit,
    onToggleServerEnabled: (String, Boolean) -> Unit,
    onToggleToolEnabled: (String, String, Boolean) -> Unit,
    onTestServer: (String) -> Unit,
    onNotifyCopied: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (server == null) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.mcp_select_prompt),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.widthIn(max = 420.dp),
            )
        }
        return
    }

    val searchState = rememberTextFieldState(initialText = toolSearchQuery)
    LaunchedEffect(searchState) {
        snapshotFlow { searchState.text.toString() }
            .distinctUntilChanged()
            .collect { onToolSearchChanged(it) }
    }
    LaunchedEffect(toolSearchQuery) {
        if (toolSearchQuery != searchState.text.toString()) {
            searchState.setTextAndPlaceCursorAtEnd(toolSearchQuery)
        }
    }

    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val copiedLabel = stringResource(R.string.chat_code_copied)

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = server.name,
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = "${server.transport} · ${server.endpointOrCommand}",
                    style = HermesTheme.codeTypography.telemetry,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            McpStatusPill(status = server.status)
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = { onTestServer(server.name) },
                enabled = !isTesting && server.enabled,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                if (isTesting) {
                    HermesCompactSpinner(size = 16.dp)
                } else {
                    Icon(
                        imageVector = HermesIcons.Diagnostics,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    text = stringResource(if (isTesting) R.string.mcp_testing_probe else R.string.mcp_test_probe),
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .toggleable(
                        value = server.enabled,
                        enabled = "srv:${server.name}" !in busyKeys,
                        role = Role.Switch,
                        onValueChange = { onToggleServerEnabled(server.name, it) },
                    )
                    .padding(horizontal = 4.dp),
            ) {
                Text(
                    text = stringResource(R.string.mcp_server_toggle),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    softWrap = false,
                )
                if ("srv:${server.name}" in busyKeys) {
                    HermesCompactSpinner(size = 16.dp)
                }
                Switch(
                    checked = server.enabled,
                    onCheckedChange = null,
                    enabled = "srv:${server.name}" !in busyKeys,
                )
            }
        }

        if (!probeResult.isNullOrBlank()) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = HermesTheme.extendedColors.successContainer,
                contentColor = HermesTheme.extendedColors.onSuccessContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = probeResult,
                    style = HermesTheme.codeTypography.telemetry,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        if (!server.lastError.isNullOrBlank()) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = server.lastError,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        if (server.status == McpServerStatus.NEEDS_AUTH && !server.authUrl.isNullOrBlank()) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = HermesTheme.extendedColors.warningContainer,
                contentColor = HermesTheme.extendedColors.onWarningContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(imageVector = HermesIcons.AuthError, contentDescription = null)
                        Text(
                            text = stringResource(R.string.mcp_oauth_banner_title),
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                    Text(
                        text = stringResource(R.string.mcp_oauth_banner_body),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = {
                                val opened = runCatching { uriHandler.openUri(server.authUrl) }
                                if (opened.isFailure) {
                                    context.getSystemService(ClipboardManager::class.java)
                                        ?.setPrimaryClip(ClipData.newPlainText("oauth_url", server.authUrl))
                                    onNotifyCopied(copiedLabel)
                                }
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Icon(
                                imageVector = HermesIcons.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = stringResource(R.string.mcp_oauth_authorize),
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(start = 6.dp),
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                context.getSystemService(ClipboardManager::class.java)
                                    ?.setPrimaryClip(ClipData.newPlainText("oauth_url", server.authUrl))
                                onNotifyCopied(copiedLabel)
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.common_copy_url),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }

        HorizontalDivider()

        OutlinedTextField(
            state = searchState,
            leadingIcon = { Icon(imageVector = HermesIcons.Search, contentDescription = null) },
            label = { Text(stringResource(R.string.mcp_tools_search_label)) },
            placeholder = { Text(stringResource(R.string.mcp_tools_search_placeholder)) },
            modifier = Modifier.fillMaxWidth(),
        )

        if (filteredTools.isEmpty()) {
            Text(
                text = stringResource(R.string.mcp_no_tools_match),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            filteredTools.forEach { tool ->
                val busy = "tool:${server.name}:${tool.name}" in busyKeys
                val toggleLabel = stringResource(R.string.mcp_tool_toggle, tool.name)
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = tool.name,
                                    style = HermesTheme.codeTypography.inlineCode,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (tool.readOnly) {
                                    Surface(
                                        shape = MaterialTheme.shapes.extraSmall,
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    ) {
                                        Text(
                                            text = stringResource(R.string.mcp_tool_readonly),
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                            if (tool.description.isNotBlank()) {
                                Text(
                                    text = tool.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (busy) {
                            HermesCompactSpinner(size = 16.dp)
                        }
                        Switch(
                            checked = tool.enabled,
                            onCheckedChange = { next -> onToggleToolEnabled(server.name, tool.name, next) },
                            enabled = !busy && server.enabled,
                            modifier = Modifier.semantics { contentDescription = toggleLabel },
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.size(8.dp))
    }
}
