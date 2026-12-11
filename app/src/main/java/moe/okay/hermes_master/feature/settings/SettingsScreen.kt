package moe.okay.hermes_master.feature.settings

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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import moe.okay.hermes_master.AppContainer
import moe.okay.hermes_master.R
import moe.okay.hermes_master.core.designsystem.components.HermesStatusBadge
import moe.okay.hermes_master.core.designsystem.icon.HermesIcons
import moe.okay.hermes_master.core.designsystem.theme.HermesTheme
import moe.okay.hermes_master.core.designsystem.theme.HermesThemeMode
import moe.okay.hermes_master.core.model.GatewayAuthMode
import moe.okay.hermes_master.core.model.GatewayNodeConfig
import moe.okay.hermes_master.core.model.HermesUserPreferences
import moe.okay.hermes_master.core.model.NodeKind
import moe.okay.hermes_master.feature.chat.toBadgeDetail
import moe.okay.hermes_master.feature.chat.toBadgeStatus
import moe.okay.hermes_master.hermesViewModelFactory

@Composable
fun SettingsRoute(
    container: AppContainer,
    onNavigateBack: () -> Unit,
    onOpenDiagnostics: (String?) -> Unit,
    onOpenGallery: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settingsViewModel: SettingsViewModel = viewModel(
        factory = hermesViewModelFactory { SettingsViewModel(container.hermesRepository) },
    )
    val uiState by settingsViewModel.uiState.collectAsStateWithLifecycle()

    SettingsScreen(
        uiState = uiState,
        onNavigateBack = onNavigateBack,
        onSelectNode = settingsViewModel::selectNode,
        onToggleMockMode = settingsViewModel::setMockMode,
        onThemeModeChange = settingsViewModel::updateThemeMode,
        onDynamicColorChange = settingsViewModel::updateDynamicColor,
        onReducedMotionChange = settingsViewModel::updateReducedMotion,
        onApplyProfile = settingsViewModel::updateActiveProfile,
        onOpenNewNodeEditor = settingsViewModel::openNewNodeEditor,
        onOpenEditNodeEditor = settingsViewModel::openEditNodeEditor,
        onCloseNodeEditor = settingsViewModel::closeNodeEditor,
        onSaveNode = settingsViewModel::saveNode,
        onDeleteNode = settingsViewModel::deleteNode,
        onOpenDiagnostics = onOpenDiagnostics,
        onOpenGallery = onOpenGallery,
        onDismissBanner = settingsViewModel::dismissBanner,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    uiState: SettingsUiState,
    onNavigateBack: () -> Unit,
    onSelectNode: (String) -> Unit,
    onToggleMockMode: (Boolean) -> Unit,
    onThemeModeChange: (String) -> Unit,
    onDynamicColorChange: (Boolean) -> Unit,
    onReducedMotionChange: (Boolean) -> Unit,
    onApplyProfile: (String, String) -> Unit,
    onOpenNewNodeEditor: () -> Unit,
    onOpenEditNodeEditor: (GatewayNodeConfig) -> Unit,
    onCloseNodeEditor: () -> Unit,
    onSaveNode: (
        existingId: String?,
        name: String,
        rawBaseUrl: String,
        kind: NodeKind,
        authMode: GatewayAuthMode,
        defaultProfile: String,
        allowCleartext: Boolean,
        newBearerToken: String,
        newSessionToken: String,
        clearExistingSecret: Boolean,
        savedNotice: String,
        invalidInputMessage: String,
    ) -> Unit,
    onDeleteNode: (String, String) -> Unit,
    onOpenDiagnostics: (String?) -> Unit,
    onOpenGallery: () -> Unit,
    onDismissBanner: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val prefs = uiState.preferences
    val snackbarHostState = remember { SnackbarHostState() }
    var pendingDeleteNode by remember { mutableStateOf<GatewayNodeConfig?>(null) }

    LaunchedEffect(uiState.noticeBanner) {
        val message = uiState.noticeBanner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        onDismissBanner()
    }

    val themeMode = when (prefs.themeMode) {
        HermesThemeMode.Light.name -> HermesThemeMode.Light
        HermesThemeMode.Dark.name -> HermesThemeMode.Dark
        else -> HermesThemeMode.System
    }

    val profileState = rememberTextFieldState(initialText = prefs.activeProfile)
    LaunchedEffect(prefs.activeProfile) {
        if (profileState.text.toString() != prefs.activeProfile) {
            profileState.setTextAndPlaceCursorAtEnd(prefs.activeProfile)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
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
                        Text(
                            text = stringResource(R.string.settings_title),
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.settings_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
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
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item("nodes_header") {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        HermesStatusBadge(
                            status = uiState.connectionState.toBadgeStatus(),
                            detailText = uiState.connectionState.toBadgeDetail(),
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.Start),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.settings_nodes_section),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.semantics { heading() },
                            )
                            Button(
                                onClick = onOpenNewNodeEditor,
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) {
                                Icon(
                                    imageVector = HermesIcons.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = stringResource(R.string.settings_add_node),
                                    modifier = Modifier.padding(start = 6.dp),
                                )
                            }
                        }
                    }
                }

                item("mock_mode_switch") {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 52.dp)
                                .toggleable(
                                    value = prefs.useMockMode,
                                    role = Role.Switch,
                                    onValueChange = onToggleMockMode,
                                )
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.chat_mock_toggle),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Switch(
                                checked = prefs.useMockMode,
                                onCheckedChange = null,
                            )
                        }
                    }
                }

                items(prefs.nodes, key = { it.id }) { node ->
                    val isSelected = node.id == prefs.activeNode?.id
                    val hasSecret = node.id in uiState.configuredSecretNodeIds
                    GatewayNodeManagementRow(
                        node = node,
                        isSelected = isSelected,
                        hasStoredSecret = hasSecret,
                        onSelect = { onSelectNode(node.id) },
                        onDiagnose = { onOpenDiagnostics(node.id) },
                        onEdit = { onOpenEditNodeEditor(node) },
                        onDelete = { pendingDeleteNode = node },
                    )
                }

                item("profile_section") {
                    val appliedMsg = stringResource(R.string.settings_profile_section)
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        HorizontalDivider()
                        Text(
                            text = stringResource(R.string.settings_profile_section),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.semantics { heading() },
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                state = profileState,
                                label = { Text(stringResource(R.string.settings_node_profile_label)) },
                                textStyle = HermesTheme.codeTypography.inlineCode,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedButton(
                                onClick = {
                                    onApplyProfile(profileState.text.toString(), appliedMsg)
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) {
                                Text(stringResource(R.string.settings_profile_apply))
                            }
                        }
                    }
                }

                item("appearance_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        HorizontalDivider()
                        Text(
                            text = stringResource(R.string.settings_appearance_section),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.semantics { heading() },
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ToggleButton(
                                checked = themeMode == HermesThemeMode.System,
                                onCheckedChange = {
                                    if (it) onThemeModeChange(HermesThemeMode.System.name)
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) { Text(stringResource(R.string.theme_mode_system)) }
                            ToggleButton(
                                checked = themeMode == HermesThemeMode.Light,
                                onCheckedChange = {
                                    if (it) onThemeModeChange(HermesThemeMode.Light.name)
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) { Text(stringResource(R.string.theme_mode_light)) }
                            ToggleButton(
                                checked = themeMode == HermesThemeMode.Dark,
                                onCheckedChange = {
                                    if (it) onThemeModeChange(HermesThemeMode.Dark.name)
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) { Text(stringResource(R.string.theme_mode_dark)) }
                        }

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
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .toggleable(
                                            value = prefs.dynamicColor,
                                            role = Role.Switch,
                                            onValueChange = onDynamicColorChange,
                                        ),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(R.string.theme_dynamic_color),
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Switch(
                                        checked = prefs.dynamicColor,
                                        onCheckedChange = null,
                                    )
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .toggleable(
                                            value = prefs.reducedMotionOverride ?: false,
                                            role = Role.Switch,
                                            onValueChange = onReducedMotionChange,
                                        ),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(R.string.theme_reduced_motion),
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Switch(
                                        checked = prefs.reducedMotionOverride ?: false,
                                        onCheckedChange = null,
                                    )
                                }
                            }
                        }
                    }
                }

                item("tools_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        HorizontalDivider()
                        Text(
                            text = stringResource(R.string.settings_tools_section),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.semantics { heading() },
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

    pendingDeleteNode?.let { nodeToDelete ->
        val deletedNotice = stringResource(R.string.settings_node_deleted)
        AlertDialog(
            onDismissRequest = { pendingDeleteNode = null },
            title = { Text(stringResource(R.string.settings_node_delete_title)) },
            text = { Text(stringResource(R.string.settings_node_delete_body, nodeToDelete.name)) },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDeleteNode = null
                        onDeleteNode(nodeToDelete.id, deletedNotice)
                    },
                ) {
                    Text(stringResource(R.string.common_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteNode = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    if (uiState.isNodeEditorOpen) {
        val sheetState = rememberBottomSheetState(initialValue = SheetValue.Expanded)
        ModalBottomSheet(
            onDismissRequest = onCloseNodeEditor,
            sheetState = sheetState,
        ) {
            GatewayNodeEditorSheet(
                editingNode = uiState.editingNode,
                hasExistingSecret = uiState.editingNode?.id in uiState.configuredSecretNodeIds,
                errorBanner = uiState.errorBanner,
                onDismiss = onCloseNodeEditor,
                onSave = onSaveNode,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GatewayNodeManagementRow(
    node: GatewayNodeConfig,
    isSelected: Boolean,
    hasStoredSecret: Boolean,
    onSelect: () -> Unit,
    onDiagnose: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val isBuiltInMock = node.id == HermesUserPreferences.DEFAULT_MOCK_NODE_ID
    val border = if (isSelected) {
        BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (isSelected) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = border,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RadioButton(
                    selected = isSelected,
                    onClick = onSelect,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = node.name, style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "${node.baseUrl} · ${node.kind.name} · ${node.authMode.name}",
                        style = HermesTheme.codeTypography.telemetry,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (isSelected) {
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ) {
                        Text(
                            text = stringResource(R.string.settings_node_active),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = MaterialTheme.shapes.extraSmall,
                    color = if (hasStoredSecret) {
                        HermesTheme.extendedColors.successContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                    contentColor = if (hasStoredSecret) {
                        HermesTheme.extendedColors.onSuccessContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (hasStoredSecret) HermesIcons.VerifiedUser else HermesIcons.VaultKey,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = stringResource(
                                if (hasStoredSecret) {
                                    R.string.settings_node_vault_encrypted
                                } else {
                                    R.string.settings_node_vault_empty
                                },
                            ),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    OutlinedButton(
                        onClick = onDiagnose,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(stringResource(R.string.settings_node_diagnose))
                    }
                    if (!isBuiltInMock) {
                        IconButton(
                            onClick = onEdit,
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Icon(
                                imageVector = HermesIcons.Edit,
                                contentDescription = stringResource(R.string.common_edit),
                            )
                        }
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Icon(
                                imageVector = HermesIcons.Delete,
                                contentDescription = stringResource(R.string.common_delete),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GatewayNodeEditorSheet(
    editingNode: GatewayNodeConfig?,
    hasExistingSecret: Boolean,
    errorBanner: String?,
    onDismiss: () -> Unit,
    onSave: (
        existingId: String?,
        name: String,
        rawBaseUrl: String,
        kind: NodeKind,
        authMode: GatewayAuthMode,
        defaultProfile: String,
        allowCleartext: Boolean,
        newBearerToken: String,
        newSessionToken: String,
        clearExistingSecret: Boolean,
        savedNotice: String,
        invalidInputMessage: String,
    ) -> Unit,
) {
    val nameState = rememberTextFieldState(initialText = editingNode?.name.orEmpty())
    val urlState = rememberTextFieldState(initialText = editingNode?.baseUrl.orEmpty())
    val profileState = rememberTextFieldState(initialText = editingNode?.defaultProfile ?: "default")
    val bearerState = rememberTextFieldState()
    val sessionTokenState = rememberTextFieldState()

    var selectedKind by rememberSaveable(editingNode?.id) {
        mutableStateOf(editingNode?.kind ?: NodeKind.TAILSCALE)
    }
    var selectedAuthMode by rememberSaveable(editingNode?.id) {
        mutableStateOf(editingNode?.authMode ?: GatewayAuthMode.BEARER_TOKEN)
    }
    var allowCleartext by rememberSaveable(editingNode?.id) {
        mutableStateOf(editingNode?.allowInsecureCleartext ?: false)
    }
    var clearExistingSecret by rememberSaveable(editingNode?.id) {
        mutableStateOf(false)
    }

    val invalidMessage = stringResource(R.string.settings_node_invalid_input)
    val savedNotice = stringResource(
        R.string.settings_node_saved,
        nameState.text.toString().trim().ifEmpty { "Gateway" },
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(
                if (editingNode == null) {
                    R.string.settings_node_editor_add_title
                } else {
                    R.string.settings_node_editor_edit_title
                },
            ),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )

        if (!errorBanner.isNullOrBlank()) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = errorBanner,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        OutlinedTextField(
            state = nameState,
            label = { Text(stringResource(R.string.settings_node_name_label)) },
            placeholder = { Text(stringResource(R.string.settings_node_name_placeholder)) },
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            state = urlState,
            textStyle = HermesTheme.codeTypography.inlineCode,
            label = { Text(stringResource(R.string.settings_node_url_label)) },
            placeholder = { Text(stringResource(R.string.settings_node_url_placeholder)) },
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            state = profileState,
            textStyle = HermesTheme.codeTypography.inlineCode,
            label = { Text(stringResource(R.string.settings_node_profile_label)) },
            modifier = Modifier.fillMaxWidth(),
        )

        Text(
            text = stringResource(R.string.settings_node_kind_label),
            style = MaterialTheme.typography.labelLarge,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(
                NodeKind.TAILSCALE to R.string.settings_node_kind_tailscale,
                NodeKind.HTTPS_PROXY to R.string.settings_node_kind_https,
                NodeKind.LAN to R.string.settings_node_kind_lan,
                NodeKind.LOCAL_LOOPBACK to R.string.settings_node_kind_loopback,
            ).forEach { (kind, labelRes) ->
                FilterChip(
                    selected = selectedKind == kind,
                    onClick = { selectedKind = kind },
                    label = { Text(stringResource(labelRes)) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
            }
        }

        Text(
            text = stringResource(R.string.settings_node_auth_label),
            style = MaterialTheme.typography.labelLarge,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(
                GatewayAuthMode.NONE to R.string.settings_node_auth_none,
                GatewayAuthMode.BEARER_TOKEN to R.string.settings_node_auth_bearer,
                GatewayAuthMode.SESSION_TOKEN to R.string.settings_node_auth_session,
                GatewayAuthMode.WS_TICKET to R.string.settings_node_auth_ticket,
            ).forEach { (auth, labelRes) ->
                FilterChip(
                    selected = selectedAuthMode == auth,
                    onClick = { selectedAuthMode = auth },
                    label = { Text(stringResource(labelRes)) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .toggleable(
                    value = allowCleartext,
                    role = Role.Switch,
                    onValueChange = { allowCleartext = it },
                ),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.settings_node_cleartext),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = allowCleartext,
                onCheckedChange = null,
            )
        }

        if (selectedAuthMode != GatewayAuthMode.NONE) {
            OutlinedSecureTextField(
                state = bearerState,
                label = { Text(stringResource(R.string.settings_node_bearer_label)) },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedSecureTextField(
                state = sessionTokenState,
                label = { Text(stringResource(R.string.settings_node_session_label)) },
                modifier = Modifier.fillMaxWidth(),
            )
            if (hasExistingSecret) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .toggleable(
                            value = clearExistingSecret,
                            role = Role.Checkbox,
                            onValueChange = { clearExistingSecret = it },
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Checkbox(
                        checked = clearExistingSecret,
                        onCheckedChange = null,
                    )
                    Text(
                        text = stringResource(R.string.settings_node_clear_secret),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.common_cancel))
            }
            Button(
                onClick = {
                    onSave(
                        editingNode?.id,
                        nameState.text.toString(),
                        urlState.text.toString(),
                        selectedKind,
                        selectedAuthMode,
                        profileState.text.toString(),
                        allowCleartext,
                        bearerState.text.toString(),
                        sessionTokenState.text.toString(),
                        clearExistingSecret,
                        savedNotice,
                        invalidMessage,
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.common_save))
            }
        }
        Spacer(modifier = Modifier.size(16.dp))
    }
}
