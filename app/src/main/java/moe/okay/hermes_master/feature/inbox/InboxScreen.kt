package moe.okay.hermes_master.feature.inbox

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
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.window.core.layout.WindowSizeClass
import moe.okay.hermes_master.AppContainer
import moe.okay.hermes_master.R
import moe.okay.hermes_master.core.designsystem.components.HermesCompactSpinner
import moe.okay.hermes_master.core.designsystem.components.HermesEmptyStateView
import moe.okay.hermes_master.core.designsystem.components.HermesErrorRecoveryView
import moe.okay.hermes_master.core.designsystem.components.HermesLoadingMorph
import moe.okay.hermes_master.core.designsystem.components.HermesReconnectingBanner
import moe.okay.hermes_master.core.designsystem.components.HermesWavyProgress
import moe.okay.hermes_master.core.designsystem.icon.HermesIcons
import moe.okay.hermes_master.core.designsystem.theme.HermesTheme
import moe.okay.hermes_master.core.model.ConnectionState
import moe.okay.hermes_master.core.model.CronJob
import moe.okay.hermes_master.core.model.InboxItem
import moe.okay.hermes_master.feature.chat.components.ChatMarkdownView
import moe.okay.hermes_master.hermesViewModelFactory

@Composable
fun InboxRoute(
    container: AppContainer,
    onPromoteToChat: (String) -> Unit,
    onOpenDiagnostics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val inboxViewModel: InboxViewModel = viewModel(
        factory = hermesViewModelFactory { InboxViewModel(container.hermesRepository) },
    )
    val uiState by inboxViewModel.uiState.collectAsStateWithLifecycle()
    val triggeredNotice = stringResource(R.string.inbox_triggered_notice)

    LaunchedEffect(Unit) {
        inboxViewModel.refresh()
    }

    InboxScreen(
        uiState = uiState,
        onRefresh = inboxViewModel::refresh,
        onReconnect = inboxViewModel::reconnect,
        onFilterSelected = inboxViewModel::setFilter,
        onSelectItem = inboxViewModel::selectItem,
        onMarkRead = inboxViewModel::markRead,
        onPromoteToChat = { sessionId, prompt ->
            inboxViewModel.promoteToChat(
                sessionId = sessionId,
                followUpPrompt = prompt,
                onPromoted = onPromoteToChat,
            )
        },
        onToggleCronPaused = inboxViewModel::toggleCronPaused,
        onTriggerCronJob = { jobId -> inboxViewModel.triggerCronJob(jobId, triggeredNotice) },
        onOpenDiagnostics = onOpenDiagnostics,
        onDismissBanner = inboxViewModel::dismissBanner,
        modifier = modifier,
    )
}

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3AdaptiveApi::class,
    ExperimentalLayoutApi::class,
)
@Composable
fun InboxScreen(
    uiState: InboxUiState,
    onRefresh: () -> Unit,
    onReconnect: () -> Unit,
    onFilterSelected: (InboxFilter) -> Unit,
    onSelectItem: (String) -> Unit,
    onMarkRead: (String, Boolean) -> Unit,
    onPromoteToChat: (String, String?) -> Unit,
    onToggleCronPaused: (String, Boolean) -> Unit,
    onTriggerCronJob: (String) -> Unit,
    onOpenDiagnostics: () -> Unit,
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
    var showCompactDetailSheet by rememberSaveable { mutableStateOf(false) }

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
                            text = stringResource(R.string.inbox_title),
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.inbox_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    if (uiState.unreadCount > 0) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(end = 4.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.inbox_unread_pill, uiState.unreadCount),
                                style = HermesTheme.codeTypography.telemetry,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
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
            if (uiState.connectionState is ConnectionState.Reconnecting) {
                HermesReconnectingBanner(
                    attempt = uiState.connectionState.attempt,
                    retryInSeconds = ((uiState.connectionState.nextRetryDelayMs + 999L) / 1000L)
                        .toInt()
                        .coerceAtLeast(1),
                    onRetryNow = onReconnect,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }

            if (uiState.isRefreshing || uiState.promotingSessionId != null) {
                HermesWavyProgress(
                    linear = true,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

            uiState.errorBanner?.let { banner ->
                Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    HermesErrorRecoveryView(
                        surfaceBadge = stringResource(R.string.inbox_title).uppercase(),
                        title = banner,
                        body = stringResource(R.string.error_default_body),
                        retryLabel = stringResource(R.string.common_refresh),
                        onRetry = {
                            onDismissBanner()
                            onRefresh()
                        },
                        diagnoseLabel = stringResource(R.string.error_diagnose_action),
                        onDiagnose = onOpenDiagnostics,
                    )
                }
            }

            ListDetailPaneScaffold(
                directive = scaffoldDirective,
                value = scaffoldValue,
                modifier = Modifier.fillMaxSize(),
                listPane = {
                    AnimatedPane {
                        InboxFeedPane(
                            uiState = uiState,
                            isCompact = isCompact,
                            onFilterSelected = onFilterSelected,
                            onSelectItem = { sessionId ->
                                onSelectItem(sessionId)
                                if (isCompact) showCompactDetailSheet = true
                            },
                            onPromoteToChat = { sessionId -> onPromoteToChat(sessionId, null) },
                            onToggleCronPaused = onToggleCronPaused,
                            onTriggerCronJob = onTriggerCronJob,
                            onRefresh = onRefresh,
                        )
                    }
                },
                detailPane = {
                    AnimatedPane {
                        InboxDetailPane(
                            item = uiState.selectedItem,
                            promoting = uiState.selectedItem?.sessionId == uiState.promotingSessionId,
                            markingRead = uiState.selectedItem?.sessionId in uiState.markingReadSessionIds,
                            onMarkRead = onMarkRead,
                            onPromoteToChat = onPromoteToChat,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                },
            )
        }
    }

    if (isCompact && showCompactDetailSheet && uiState.selectedItem != null) {
        val sheetState = rememberBottomSheetState(initialValue = SheetValue.Expanded)
        ModalBottomSheet(
            onDismissRequest = { showCompactDetailSheet = false },
            sheetState = sheetState,
        ) {
            InboxDetailPane(
                item = uiState.selectedItem,
                promoting = uiState.selectedItem.sessionId == uiState.promotingSessionId,
                markingRead = uiState.selectedItem.sessionId in uiState.markingReadSessionIds,
                onMarkRead = onMarkRead,
                onPromoteToChat = { sessionId, prompt ->
                    showCompactDetailSheet = false
                    onPromoteToChat(sessionId, prompt)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding(),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InboxFeedPane(
    uiState: InboxUiState,
    isCompact: Boolean,
    onFilterSelected: (InboxFilter) -> Unit,
    onSelectItem: (String) -> Unit,
    onPromoteToChat: (String) -> Unit,
    onToggleCronPaused: (String, Boolean) -> Unit,
    onTriggerCronJob: (String) -> Unit,
    onRefresh: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item("filters") {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = uiState.filter == InboxFilter.ALL,
                    onClick = { onFilterSelected(InboxFilter.ALL) },
                    label = { Text(stringResource(R.string.inbox_filter_all)) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
                FilterChip(
                    selected = uiState.filter == InboxFilter.UNREAD,
                    onClick = { onFilterSelected(InboxFilter.UNREAD) },
                    label = { Text(stringResource(R.string.inbox_filter_unread)) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
                FilterChip(
                    selected = uiState.filter == InboxFilter.RUNNING,
                    onClick = { onFilterSelected(InboxFilter.RUNNING) },
                    label = { Text(stringResource(R.string.inbox_filter_running)) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
            }
        }

        if (uiState.isRefreshing && uiState.allItems.isEmpty()) {
            item("loading_inbox") {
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
        } else if (uiState.allItems.isEmpty()) {
            item("empty_inbox") {
                HermesEmptyStateView(
                    title = stringResource(R.string.inbox_empty_title),
                    body = stringResource(R.string.inbox_empty_body),
                    primaryActionLabel = stringResource(R.string.common_refresh),
                    onPrimaryAction = onRefresh,
                    icon = HermesIcons.Inbox,
                )
            }
        } else if (uiState.filteredItems.isEmpty()) {
            item("no_results_inbox") {
                HermesEmptyStateView(
                    title = stringResource(R.string.inbox_no_results_title),
                    body = stringResource(R.string.inbox_no_results_body),
                    primaryActionLabel = stringResource(R.string.common_clear_filters),
                    onPrimaryAction = { onFilterSelected(InboxFilter.ALL) },
                    icon = HermesIcons.Search,
                )
            }
        } else {
            items(uiState.filteredItems, key = { it.sessionId }) { item ->
                val selected = item.sessionId == uiState.selectedSessionId
                InboxDigestCard(
                    item = item,
                    selected = selected,
                    showQuickPromote = isCompact,
                    promoting = item.sessionId == uiState.promotingSessionId,
                    onClick = { onSelectItem(item.sessionId) },
                    onQuickPromote = { onPromoteToChat(item.sessionId) },
                )
            }
        }

        item("cron_header") {
            Text(
                text = stringResource(R.string.inbox_cron_section, uiState.cronJobs.size),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .padding(top = 8.dp)
                    .semantics { heading() },
            )
        }

        items(uiState.cronJobs, key = { it.id }) { job ->
            CronJobRow(
                job = job,
                busy = job.id in uiState.busyJobIds,
                onTogglePaused = { paused -> onToggleCronPaused(job.id, paused) },
                onTriggerNow = { onTriggerCronJob(job.id) },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InboxDigestCard(
    item: InboxItem,
    selected: Boolean,
    showQuickPromote: Boolean,
    promoting: Boolean,
    onClick: () -> Unit,
    onQuickPromote: () -> Unit,
) {
    val containerColor = when {
        selected -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
        item.unread -> MaterialTheme.colorScheme.surfaceContainerLow
        else -> MaterialTheme.colorScheme.surfaceContainerLowest
    }
    val border = if (selected) {
        BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = containerColor,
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
                Text(
                    text = item.jobName,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                InboxStatusPill(item = item)
            }

            Text(
                text = item.preview,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = item.deliveredAt,
                    style = HermesTheme.codeTypography.telemetry,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (showQuickPromote) {
                    Button(
                        onClick = onQuickPromote,
                        enabled = !item.running && !promoting,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        if (promoting) {
                            HermesCompactSpinner(
                                size = 16.dp,
                                modifier = Modifier.padding(end = 6.dp),
                            )
                        }
                        Text(
                            text = stringResource(R.string.inbox_continue_in_chat),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InboxStatusPill(item: InboxItem) {
    when {
        item.running -> Surface(
            shape = MaterialTheme.shapes.extraSmall,
            color = HermesTheme.extendedColors.warningContainer,
            contentColor = HermesTheme.extendedColors.onWarningContainer,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = HermesIcons.Schedule,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = stringResource(R.string.inbox_readonly_running),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
        item.unread -> Surface(
            shape = MaterialTheme.shapes.extraSmall,
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = HermesIcons.MarkUnread,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = stringResource(R.string.inbox_unread),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
        else -> Surface(
            shape = MaterialTheme.shapes.extraSmall,
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ) {
            Text(
                text = stringResource(R.string.inbox_read),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CronJobRow(
    job: CronJob,
    busy: Boolean,
    onTogglePaused: (Boolean) -> Unit,
    onTriggerNow: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(text = job.name, style = MaterialTheme.typography.titleSmall)
                    val nextRunText = job.nextRunAt?.let {
                        stringResource(R.string.inbox_cron_next_run, it)
                    }
                    Text(
                        text = if (nextRunText != null) "${job.schedule} · $nextRunText" else job.schedule,
                        style = HermesTheme.codeTypography.telemetry,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (busy) {
                    HermesCompactSpinner(size = 16.dp)
                }
                if (job.running) {
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = HermesTheme.extendedColors.warningContainer,
                        contentColor = HermesTheme.extendedColors.onWarningContainer,
                    ) {
                        Text(
                            text = stringResource(R.string.inbox_cron_running_badge),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                } else if (job.paused) {
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ) {
                        Text(
                            text = stringResource(R.string.inbox_cron_paused_badge),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            if (!job.lastRunSummary.isNullOrBlank()) {
                Text(
                    text = job.lastRunSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ToggleButton(
                    checked = job.paused,
                    onCheckedChange = { nextPaused -> onTogglePaused(nextPaused) },
                    enabled = !busy,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Icon(
                        imageVector = if (job.paused) HermesIcons.Play else HermesIcons.Pause,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(
                            if (job.paused) R.string.inbox_cron_resume else R.string.inbox_cron_pause,
                        ),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }

                OutlinedButton(
                    onClick = onTriggerNow,
                    enabled = !busy && !job.running,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Icon(
                        imageVector = HermesIcons.Play,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.inbox_cron_trigger),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InboxDetailPane(
    item: InboxItem?,
    promoting: Boolean,
    markingRead: Boolean,
    onMarkRead: (String, Boolean) -> Unit,
    onPromoteToChat: (String, String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (item == null) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.inbox_select_prompt),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.widthIn(max = 420.dp),
            )
        }
        return
    }

    val followUpState = rememberTextFieldState()
    LaunchedEffect(item.sessionId) {
        followUpState.clearText()
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = item.jobName,
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = "${item.deliveredAt} · ${item.sessionId}",
                    style = HermesTheme.codeTypography.telemetry,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            InboxStatusPill(item = item)
        }

        HorizontalDivider()

        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(modifier = Modifier.padding(16.dp)) {
                ChatMarkdownView(markdown = item.preview)
            }
        }

        if (item.running) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = HermesTheme.extendedColors.warningContainer,
                contentColor = HermesTheme.extendedColors.onWarningContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(imageVector = HermesIcons.Lock, contentDescription = null)
                    Text(
                        text = stringResource(R.string.inbox_readonly_hint),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        } else {
            OutlinedTextField(
                state = followUpState,
                label = { Text(stringResource(R.string.inbox_followup_label)) },
                placeholder = { Text(stringResource(R.string.inbox_followup_placeholder)) },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = {
                    val prompt = followUpState.text.toString()
                    onPromoteToChat(item.sessionId, prompt)
                },
                enabled = !item.running && !promoting,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                if (promoting) {
                    HermesCompactSpinner(size = 16.dp)
                } else {
                    Icon(
                        imageVector = HermesIcons.Chat,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    text = stringResource(R.string.inbox_continue_in_chat),
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }

            OutlinedButton(
                onClick = { onMarkRead(item.sessionId, item.unread) },
                enabled = !item.running && !markingRead,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                if (markingRead) {
                    HermesCompactSpinner(size = 16.dp)
                } else {
                    Icon(
                        imageVector = if (item.unread) HermesIcons.MarkRead else HermesIcons.MarkUnread,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    text = stringResource(
                        if (item.unread) R.string.inbox_mark_read else R.string.inbox_mark_unread,
                    ),
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        Spacer(modifier = Modifier.size(8.dp))
    }
}
