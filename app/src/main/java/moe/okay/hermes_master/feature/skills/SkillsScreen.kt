package moe.okay.hermes_master.feature.skills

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
import androidx.compose.runtime.snapshotFlow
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
import moe.okay.hermes_master.core.model.MemoryDocument
import moe.okay.hermes_master.core.model.MemoryKind
import moe.okay.hermes_master.core.model.MemoryOverview
import moe.okay.hermes_master.core.model.SkillItem
import moe.okay.hermes_master.feature.chat.components.ChatMarkdownView
import moe.okay.hermes_master.hermesViewModelFactory

@Composable
fun SkillsRoute(
    container: AppContainer,
    onOpenChatSession: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val skillsViewModel: SkillsViewModel = viewModel(
        factory = hermesViewModelFactory { SkillsViewModel(container.hermesRepository) },
    )
    val uiState by skillsViewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        skillsViewModel.refresh()
    }

    SkillsScreen(
        uiState = uiState,
        onRefresh = skillsViewModel::refresh,
        onSelectSection = skillsViewModel::selectSection,
        onCategorySelected = skillsViewModel::setCategory,
        onSearchQueryChanged = skillsViewModel::onSearchQueryChanged,
        onClearFilters = skillsViewModel::clearFilters,
        onSelectSkill = skillsViewModel::selectSkill,
        onToggleSkillEnabled = skillsViewModel::toggleSkillEnabled,
        onToggleSkillLocked = skillsViewModel::toggleSkillLocked,
        onAskAboutSkill = { prompt ->
            skillsViewModel.askAboutSkillInChat(prompt, onOpenChatSession)
        },
        onSelectMemoryKind = skillsViewModel::selectMemoryDocument,
        onSaveMemory = skillsViewModel::saveMemoryDocument,
        onDismissBanner = skillsViewModel::dismissBanner,
        modifier = modifier,
    )
}

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3AdaptiveApi::class,
    ExperimentalLayoutApi::class,
)
@Composable
fun SkillsScreen(
    uiState: SkillsUiState,
    onRefresh: () -> Unit,
    onSelectSection: (SkillsSection) -> Unit,
    onCategorySelected: (String?) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onClearFilters: () -> Unit,
    onSelectSkill: (String) -> Unit,
    onToggleSkillEnabled: (String, Boolean) -> Unit,
    onToggleSkillLocked: (String, Boolean) -> Unit,
    onAskAboutSkill: (String) -> Unit,
    onSelectMemoryKind: (MemoryKind) -> Unit,
    onSaveMemory: (MemoryKind, String, String) -> Unit,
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
    var showCompactSkillSheet by rememberSaveable { mutableStateOf(false) }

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
                            text = stringResource(R.string.skills_title),
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.skills_subtitle),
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
            if (uiState.isRefreshing || uiState.isSavingMemory || uiState.isStartingSkillChat) {
                HermesWavyProgress(
                    linear = true,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ToggleButton(
                    checked = uiState.section == SkillsSection.SKILLS,
                    onCheckedChange = { if (it) onSelectSection(SkillsSection.SKILLS) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Icon(
                        imageVector = HermesIcons.Skills,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.skills_tab_catalog, uiState.allSkills.size),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
                ToggleButton(
                    checked = uiState.section == SkillsSection.MEMORY,
                    onCheckedChange = { if (it) onSelectSection(SkillsSection.MEMORY) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Icon(
                        imageVector = HermesIcons.Memory,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.skills_tab_memory),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }

            uiState.errorBanner?.let { banner ->
                Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    HermesErrorRecoveryView(
                        surfaceBadge = stringResource(R.string.skills_title).uppercase(),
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

            if (uiState.section == SkillsSection.SKILLS) {
                ListDetailPaneScaffold(
                    directive = scaffoldDirective,
                    value = scaffoldValue,
                    modifier = Modifier.fillMaxSize(),
                    listPane = {
                        AnimatedPane {
                            SkillsCatalogListPane(
                                uiState = uiState,
                                onSearchQueryChanged = onSearchQueryChanged,
                                onCategorySelected = onCategorySelected,
                                onClearFilters = onClearFilters,
                                onSelectSkill = { name ->
                                    onSelectSkill(name)
                                    if (isCompact) showCompactSkillSheet = true
                                },
                                onToggleSkillEnabled = onToggleSkillEnabled,
                                onToggleSkillLocked = onToggleSkillLocked,
                                onRefresh = onRefresh,
                            )
                        }
                    },
                    detailPane = {
                        AnimatedPane {
                            SkillDetailPane(
                                skill = uiState.selectedSkill,
                                markdownContent = uiState.selectedSkillContent,
                                loading = uiState.isLoadingSkillContent,
                                busy = uiState.selectedSkill?.name in uiState.busySkillNames,
                                isStartingChat = uiState.isStartingSkillChat,
                                onToggleEnabled = onToggleSkillEnabled,
                                onToggleLocked = onToggleSkillLocked,
                                onAskAboutSkill = onAskAboutSkill,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    },
                )
            } else {
                MemoryEditorWorkspace(
                    overview = uiState.memoryOverview,
                    selectedKind = uiState.selectedMemoryKind,
                    selectedDocument = uiState.selectedMemoryDoc,
                    isLoading = uiState.isRefreshing && uiState.selectedMemoryDoc == null,
                    isSaving = uiState.isSavingMemory,
                    onSelectKind = onSelectMemoryKind,
                    onSaveDocument = onSaveMemory,
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding(),
                )
            }
        }
    }

    if (isCompact &&
        uiState.section == SkillsSection.SKILLS &&
        showCompactSkillSheet &&
        uiState.selectedSkill != null
    ) {
        val sheetState = rememberBottomSheetState(initialValue = SheetValue.Expanded)
        ModalBottomSheet(
            onDismissRequest = { showCompactSkillSheet = false },
            sheetState = sheetState,
        ) {
            SkillDetailPane(
                skill = uiState.selectedSkill,
                markdownContent = uiState.selectedSkillContent,
                loading = uiState.isLoadingSkillContent,
                busy = uiState.selectedSkill.name in uiState.busySkillNames,
                isStartingChat = uiState.isStartingSkillChat,
                onToggleEnabled = onToggleSkillEnabled,
                onToggleLocked = onToggleSkillLocked,
                onAskAboutSkill = { skillName ->
                    showCompactSkillSheet = false
                    onAskAboutSkill(skillName)
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SkillsCatalogListPane(
    uiState: SkillsUiState,
    onSearchQueryChanged: (String) -> Unit,
    onCategorySelected: (String?) -> Unit,
    onClearFilters: () -> Unit,
    onSelectSkill: (String) -> Unit,
    onToggleSkillEnabled: (String, Boolean) -> Unit,
    onToggleSkillLocked: (String, Boolean) -> Unit,
    onRefresh: () -> Unit,
) {
    val searchState = rememberTextFieldState(initialText = uiState.searchQuery)
    LaunchedEffect(searchState) {
        snapshotFlow { searchState.text.toString() }
            .distinctUntilChanged()
            .collect { onSearchQueryChanged(it) }
    }
    LaunchedEffect(uiState.searchQuery) {
        if (uiState.searchQuery != searchState.text.toString()) {
            searchState.setTextAndPlaceCursorAtEnd(uiState.searchQuery)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item("search_and_filters") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    state = searchState,
                    leadingIcon = { Icon(imageVector = HermesIcons.Search, contentDescription = null) },
                    label = { Text(stringResource(R.string.skills_search_label)) },
                    placeholder = { Text(stringResource(R.string.skills_search_placeholder)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (uiState.categories.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChip(
                            selected = uiState.selectedCategory == null,
                            onClick = { onCategorySelected(null) },
                            label = { Text(stringResource(R.string.skills_category_all)) },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        )
                        uiState.categories.forEach { category ->
                            FilterChip(
                                selected = uiState.selectedCategory == category,
                                onClick = {
                                    onCategorySelected(if (uiState.selectedCategory == category) null else category)
                                },
                                label = { Text(category) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            )
                        }
                    }
                }
            }
        }

        if (uiState.isRefreshing && uiState.allSkills.isEmpty()) {
            item("loading_skills") {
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
        } else if (uiState.allSkills.isEmpty()) {
            item("empty_skills") {
                HermesEmptyStateView(
                    title = stringResource(R.string.skills_empty_title),
                    body = stringResource(R.string.skills_empty_body),
                    primaryActionLabel = stringResource(R.string.common_refresh),
                    onPrimaryAction = onRefresh,
                    icon = HermesIcons.Skills,
                )
            }
        } else if (uiState.filteredSkills.isEmpty()) {
            item("no_matching_skills") {
                HermesEmptyStateView(
                    title = stringResource(R.string.skills_no_results_title),
                    body = stringResource(R.string.skills_no_results_body),
                    primaryActionLabel = stringResource(R.string.common_clear_filters),
                    onPrimaryAction = onClearFilters,
                    icon = HermesIcons.Search,
                )
            }
        } else {
            items(uiState.filteredSkills, key = { it.name }) { skill ->
                val selected = skill.name == uiState.selectedSkillName
                SkillCatalogCard(
                    skill = skill,
                    selected = selected,
                    busy = skill.name in uiState.busySkillNames,
                    onClick = { onSelectSkill(skill.name) },
                    onToggleEnabled = { onToggleSkillEnabled(skill.name, it) },
                    onToggleLocked = { onToggleSkillLocked(skill.name, it) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SkillCatalogCard(
    skill: SkillItem,
    selected: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleLocked: (Boolean) -> Unit,
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val border = if (selected) {
        BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    }

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = containerColor,
        border = border,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = skill.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "${skill.category} · ${skill.source}",
                        style = HermesTheme.codeTypography.telemetry,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (busy) {
                    HermesCompactSpinner(size = 16.dp)
                }
                SkillStatusBadge(skill = skill)
            }

            Text(
                text = skill.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ToggleButton(
                    checked = skill.enabled,
                    onCheckedChange = onToggleEnabled,
                    enabled = !busy && !skill.locked,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(
                        text = stringResource(
                            if (skill.enabled) R.string.skills_enabled else R.string.skills_disabled,
                        ),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                ToggleButton(
                    checked = skill.locked,
                    onCheckedChange = onToggleLocked,
                    enabled = !busy,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Icon(
                        imageVector = if (skill.locked) HermesIcons.Lock else HermesIcons.LockOpen,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(
                            if (skill.locked) R.string.skills_locked else R.string.skills_unlocked,
                        ),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SkillStatusBadge(skill: SkillItem) {
    val (labelRes, containerColor, contentColor) = when {
        skill.locked -> Triple(
            R.string.skills_locked,
            HermesTheme.extendedColors.warningContainer,
            HermesTheme.extendedColors.onWarningContainer,
        )
        skill.enabled -> Triple(
            R.string.skills_enabled,
            HermesTheme.extendedColors.successContainer,
            HermesTheme.extendedColors.onSuccessContainer,
        )
        else -> Triple(
            R.string.skills_disabled,
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Surface(
        shape = MaterialTheme.shapes.extraSmall,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SkillDetailPane(
    skill: SkillItem?,
    markdownContent: String,
    loading: Boolean,
    busy: Boolean,
    isStartingChat: Boolean,
    onToggleEnabled: (String, Boolean) -> Unit,
    onToggleLocked: (String, Boolean) -> Unit,
    onAskAboutSkill: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (skill == null) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.skills_select_prompt),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.widthIn(max = 420.dp),
            )
        }
        return
    }

    val askPrompt = stringResource(R.string.skills_ask_prompt_template, skill.name)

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
                    text = skill.name,
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = "${skill.category} · ${skill.source}",
                    style = HermesTheme.codeTypography.telemetry,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (busy) {
                HermesCompactSpinner(size = 16.dp)
            }
            SkillStatusBadge(skill = skill)
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = { onAskAboutSkill(askPrompt) },
                enabled = !isStartingChat,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                if (isStartingChat) {
                    HermesCompactSpinner(size = 16.dp)
                } else {
                    Icon(
                        imageVector = HermesIcons.Chat,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    text = stringResource(R.string.skills_ask_in_chat),
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }

            ToggleButton(
                checked = skill.enabled,
                onCheckedChange = { onToggleEnabled(skill.name, it) },
                enabled = !busy && !skill.locked,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(
                    text = stringResource(R.string.skills_toggle_enable),
                    maxLines = 1,
                    softWrap = false,
                )
            }

            ToggleButton(
                checked = skill.locked,
                onCheckedChange = { onToggleLocked(skill.name, it) },
                enabled = !busy,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(
                    text = stringResource(R.string.skills_toggle_lock),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        HorizontalDivider()

        if (loading) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                HermesLoadingMorph(contentDescription = stringResource(R.string.loading_morph_a11y))
            }
        } else {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(modifier = Modifier.padding(16.dp)) {
                    ChatMarkdownView(markdown = markdownContent.ifBlank { skill.description })
                }
            }
        }
        Spacer(modifier = Modifier.size(8.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MemoryEditorWorkspace(
    overview: MemoryOverview,
    selectedKind: MemoryKind,
    selectedDocument: MemoryDocument?,
    isLoading: Boolean,
    isSaving: Boolean,
    onSelectKind: (MemoryKind) -> Unit,
    onSaveDocument: (MemoryKind, String, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (isLoading) {
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            HermesLoadingMorph(
                contentDescription = stringResource(R.string.loading_morph_a11y),
                contained = true,
            )
        }
        return
    }
    val activeDoc = selectedDocument
    val editorState = rememberTextFieldState(initialText = activeDoc?.content.orEmpty())

    LaunchedEffect(activeDoc?.id, activeDoc?.content) {
        val nextText = activeDoc?.content.orEmpty()
        if (editorState.text.toString() != nextText) {
            editorState.setTextAndPlaceCursorAtEnd(nextText)
        }
    }

    val isDirty = activeDoc != null && editorState.text.toString() != activeDoc.content
    val provenancePath = when (selectedKind) {
        MemoryKind.MEMORY -> overview.builtinMemoryPath
        MemoryKind.USER -> overview.builtinUserPath
        MemoryKind.SOUL -> overview.soulPath
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 820.dp)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.skills_memory_section, overview.provider),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                MemoryKind.entries.forEach { kind ->
                    FilterChip(
                        selected = kind == selectedKind,
                        onClick = { onSelectKind(kind) },
                        label = {
                            Text(
                                when (kind) {
                                    MemoryKind.MEMORY -> "MEMORY.md"
                                    MemoryKind.USER -> "USER.md"
                                    MemoryKind.SOUL -> "SOUL.md"
                                },
                            )
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = provenancePath,
                    style = HermesTheme.codeTypography.telemetry,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (isDirty) {
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = HermesTheme.extendedColors.warningContainer,
                        contentColor = HermesTheme.extendedColors.onWarningContainer,
                    ) {
                        Text(
                            text = stringResource(R.string.skills_memory_unsaved),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            OutlinedTextField(
                state = editorState,
                textStyle = HermesTheme.codeTypography.inlineCode,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 240.dp),
            )

            val savedNotice = stringResource(
                R.string.skills_memory_saved,
                activeDoc?.title ?: selectedKind.name,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = {
                        onSaveDocument(selectedKind, editorState.text.toString(), savedNotice)
                    },
                    enabled = !isSaving && isDirty,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    if (isSaving) {
                        HermesCompactSpinner(size = 16.dp)
                    } else {
                        Icon(
                            imageVector = HermesIcons.Save,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Text(
                        text = stringResource(R.string.skills_memory_save),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }

                OutlinedButton(
                    onClick = {
                        editorState.setTextAndPlaceCursorAtEnd(activeDoc?.content.orEmpty())
                    },
                    enabled = !isSaving && isDirty,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(
                        text = stringResource(R.string.skills_memory_reset),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}
