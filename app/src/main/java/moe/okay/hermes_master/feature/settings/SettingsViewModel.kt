package moe.okay.hermes_master.feature.settings

import java.util.UUID
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import moe.okay.hermes_master.core.model.ApprovalMode
import moe.okay.hermes_master.core.model.CodeFontPreset
import moe.okay.hermes_master.core.model.ConnectionDiagnostics
import moe.okay.hermes_master.core.model.ConnectionState
import moe.okay.hermes_master.core.model.GatewayAuthMode
import moe.okay.hermes_master.core.model.GatewayNodeConfig
import moe.okay.hermes_master.core.model.GatewayNodeSecret
import moe.okay.hermes_master.core.model.HermesUserPreferences
import moe.okay.hermes_master.core.model.NodeKind
import moe.okay.hermes_master.core.model.NotificationPreferences
import moe.okay.hermes_master.core.network.HermesUrlResolver
import moe.okay.hermes_master.data.hermes.HermesRepository

data class SettingsUiState(
    val preferences: HermesUserPreferences = HermesUserPreferences(),
    val configuredSecretNodeIds: Set<String> = emptySet(),
    val connectionState: ConnectionState = ConnectionState.Idle,
    val approvalMode: ApprovalMode = ApprovalMode.MANUAL,
    val isUpdatingApprovalMode: Boolean = false,
    val isNodeEditorOpen: Boolean = false,
    val editingNode: GatewayNodeConfig? = null,
    val isSavingNode: Boolean = false,
    val isApplyingProfile: Boolean = false,
    val deletingNodeIds: Set<String> = emptySet(),
    val diagnostics: ConnectionDiagnostics? = null,
    val isRunningDiagnostics: Boolean = false,
    val errorBanner: String? = null,
    val noticeBanner: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModel(
    private val repository: HermesRepository,
) : ViewModel() {

    private data class LocalSettingsState(
        val isNodeEditorOpen: Boolean = false,
        val editingNode: GatewayNodeConfig? = null,
        val isSavingNode: Boolean = false,
        val isApplyingProfile: Boolean = false,
        val deletingNodeIds: Set<String> = emptySet(),
        val diagnostics: ConnectionDiagnostics? = null,
        val isRunningDiagnostics: Boolean = false,
        val isUpdatingApprovalMode: Boolean = false,
        val errorBanner: String? = null,
        val noticeBanner: String? = null,
    )

    private val localState = MutableStateFlow(LocalSettingsState())
    private val connectionFlow = repository.activeClient.flatMapLatest { it.connectionState }
    private val approvalModeFlow = repository.activeClient.flatMapLatest { it.approvalMode }

    val uiState: StateFlow<SettingsUiState> = combine(
        repository.preferences,
        repository.configuredSecretNodeIds,
        connectionFlow,
        approvalModeFlow,
        localState,
    ) { prefs, secretNodeIds, connState, approvalMode, local ->
        SettingsUiState(
            preferences = prefs,
            configuredSecretNodeIds = secretNodeIds,
            connectionState = connState,
            approvalMode = approvalMode,
            isUpdatingApprovalMode = local.isUpdatingApprovalMode,
            isNodeEditorOpen = local.isNodeEditorOpen,
            editingNode = local.editingNode,
            isSavingNode = local.isSavingNode,
            isApplyingProfile = local.isApplyingProfile,
            deletingNodeIds = local.deletingNodeIds,
            diagnostics = local.diagnostics,
            isRunningDiagnostics = local.isRunningDiagnostics,
            errorBanner = local.errorBanner,
            noticeBanner = local.noticeBanner,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SettingsUiState(),
    )

    fun selectNode(nodeId: String) {
        viewModelScope.launch {
            repository.switchNode(nodeId)
        }
    }

    fun setMockMode(enabled: Boolean) {
        viewModelScope.launch {
            repository.setMockMode(enabled)
        }
    }

    fun updateThemeMode(themeModeName: String) {
        viewModelScope.launch {
            repository.preferencesStore.updateThemeMode(themeModeName)
        }
    }

    fun updateDynamicColor(enabled: Boolean) {
        viewModelScope.launch {
            repository.preferencesStore.updateDynamicColor(enabled)
        }
    }

    fun updateReducedMotion(enabled: Boolean) {
        viewModelScope.launch {
            repository.preferencesStore.updateReducedMotionOverride(if (enabled) true else null)
        }
    }

    fun updateCodeFontPreset(preset: CodeFontPreset) {
        viewModelScope.launch {
            repository.preferencesStore.updateCodeFontPreset(preset)
        }
    }

    fun updateCodeFontSizeSp(sizeSp: Int) {
        viewModelScope.launch {
            repository.preferencesStore.updateCodeFontSizeSp(sizeSp)
        }
    }

    fun applyCustomCodeFont(path: String, displayName: String, notice: String) {
        viewModelScope.launch {
            repository.preferencesStore.updateCustomCodeFont(path = path, displayName = displayName)
            localState.update { it.copy(errorBanner = null, noticeBanner = notice) }
        }
    }

    fun reportCustomFontError(message: String) {
        localState.update { it.copy(errorBanner = message) }
    }

    fun clearCustomCodeFont(notice: String) {
        viewModelScope.launch {
            repository.preferencesStore.clearCustomCodeFont()
            localState.update { it.copy(errorBanner = null, noticeBanner = notice) }
        }
    }

    fun updateActiveProfile(profile: String, appliedNotice: String) {
        if (localState.value.isApplyingProfile) return
        viewModelScope.launch {
            localState.update { it.copy(isApplyingProfile = true, errorBanner = null) }
            try {
                repository.updateActiveProfile(profile)
                localState.update { it.copy(noticeBanner = appliedNotice) }
            } finally {
                localState.update { it.copy(isApplyingProfile = false) }
            }
        }
    }

    fun updateApprovalMode(mode: ApprovalMode, appliedNotice: String) {
        if (localState.value.isUpdatingApprovalMode) return
        viewModelScope.launch {
            localState.update { it.copy(isUpdatingApprovalMode = true, errorBanner = null) }
            try {
                repository.activeClient.value.setApprovalMode(mode)
                    .onSuccess {
                        localState.update { it.copy(noticeBanner = appliedNotice) }
                    }
                    .onFailure { err ->
                        localState.update { it.copy(errorBanner = err.message ?: "Failed to update approval mode") }
                    }
            } finally {
                localState.update { it.copy(isUpdatingApprovalMode = false) }
            }
        }
    }

    fun openNewNodeEditor() {
        localState.update { it.copy(isNodeEditorOpen = true, editingNode = null, errorBanner = null) }
    }

    fun openEditNodeEditor(node: GatewayNodeConfig) {
        localState.update { it.copy(isNodeEditorOpen = true, editingNode = node, errorBanner = null) }
    }

    fun closeNodeEditor() {
        localState.update { it.copy(isNodeEditorOpen = false, editingNode = null) }
    }

    fun saveNode(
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
    ) {
        val cleanName = name.trim()
        val normalizedUrl = runCatching {
            HermesUrlResolver.normalizeBaseUrl(rawBaseUrl)
        }.getOrNull()

        if (cleanName.isEmpty() || normalizedUrl == null) {
            localState.update { it.copy(errorBanner = invalidInputMessage) }
            return
        }

        val nodeId = existingId ?: "node-${UUID.randomUUID().toString().take(8)}"
        val cleanProfile = defaultProfile.trim().ifEmpty { "default" }
        val node = GatewayNodeConfig(
            id = nodeId,
            name = cleanName,
            baseUrl = normalizedUrl,
            kind = kind,
            authMode = authMode,
            defaultProfile = cleanProfile,
            allowInsecureCleartext = allowCleartext,
        )

        val cleanBearer = newBearerToken.trim()
        val cleanSession = newSessionToken.trim()

        viewModelScope.launch {
            localState.update { it.copy(isSavingNode = true, errorBanner = null) }
            try {
                if (clearExistingSecret) {
                    repository.clearNodeSecret(nodeId)
                }
                val secret = if (cleanBearer.isNotEmpty() || cleanSession.isNotEmpty()) {
                    val existing = if (!clearExistingSecret) repository.credentialVault.getSecret(nodeId) else null
                    GatewayNodeSecret(
                        nodeId = nodeId,
                        bearerToken = cleanBearer.ifEmpty { existing?.bearerToken.orEmpty() },
                        sessionToken = cleanSession.ifEmpty { existing?.sessionToken.orEmpty() },
                        refreshToken = existing?.refreshToken.orEmpty(),
                        customHeaders = existing?.customHeaders.orEmpty(),
                    )
                } else {
                    null
                }
                repository.saveNodeWithSecret(node = node, secret = secret)
                localState.update {
                    it.copy(
                        isNodeEditorOpen = false,
                        editingNode = null,
                        errorBanner = null,
                        noticeBanner = savedNotice,
                    )
                }
            } finally {
                localState.update { it.copy(isSavingNode = false) }
            }
        }
    }

    fun deleteNode(nodeId: String, deletedNotice: String) {
        if (nodeId == HermesUserPreferences.DEFAULT_MOCK_NODE_ID) return
        if (nodeId in localState.value.deletingNodeIds) return
        viewModelScope.launch {
            localState.update { it.copy(deletingNodeIds = it.deletingNodeIds + nodeId, errorBanner = null) }
            try {
                repository.deleteNode(nodeId)
                localState.update { it.copy(noticeBanner = deletedNotice) }
            } finally {
                localState.update { it.copy(deletingNodeIds = it.deletingNodeIds - nodeId) }
            }
        }
    }

    fun runDiagnostics(nodeId: String? = null) {
        viewModelScope.launch {
            val prefs = repository.preferences.value
            val targetNode = prefs.nodes.firstOrNull { it.id == nodeId }
                ?: prefs.activeNode
                ?: return@launch
            localState.update { it.copy(isRunningDiagnostics = true, errorBanner = null) }
            try {
                val result = repository.activeClient.value.runDiagnostics(targetNode)
                localState.update { it.copy(diagnostics = result) }
            } finally {
                localState.update { it.copy(isRunningDiagnostics = false) }
            }
        }
    }

    fun dismissBanner() {
        localState.update { it.copy(errorBanner = null, noticeBanner = null) }
    }

    fun updateNotificationPreferences(transform: (NotificationPreferences) -> NotificationPreferences) {
        viewModelScope.launch {
            repository.preferencesStore.updateNotificationPreferences(transform)
        }
    }

    fun showNotificationNotice(message: String, isError: Boolean = false) {
        localState.update {
            if (isError) {
                it.copy(errorBanner = message, noticeBanner = null)
            } else {
                it.copy(noticeBanner = message, errorBanner = null)
            }
        }
    }
}
