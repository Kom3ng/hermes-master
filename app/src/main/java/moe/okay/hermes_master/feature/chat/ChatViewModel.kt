package moe.okay.hermes_master.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import moe.okay.hermes_master.core.designsystem.components.HermesApprovalDecision
import moe.okay.hermes_master.core.model.ApprovalMode
import moe.okay.hermes_master.core.model.ChatMessage
import moe.okay.hermes_master.core.model.ComposerAttachment
import moe.okay.hermes_master.core.model.ConnectionState
import moe.okay.hermes_master.core.model.HermesUserPreferences
import moe.okay.hermes_master.core.model.OutgoingAttachmentPayload
import moe.okay.hermes_master.core.model.PendingApproval
import moe.okay.hermes_master.core.model.SessionSummary
import moe.okay.hermes_master.core.model.SlashCommandItem
import moe.okay.hermes_master.core.storage.AttachmentReader
import moe.okay.hermes_master.data.hermes.HermesRepository
import moe.okay.hermes_master.data.hermes.SessionOrdering

private data class ClientChatSnapshot(
    val connectionState: ConnectionState,
    val sessions: List<SessionSummary>,
    val activeSessionId: String?,
    val messagesBySession: Map<String, List<ChatMessage>>,
    val pendingApprovals: List<PendingApproval>,
    val approvalMode: ApprovalMode,
    val slashCommands: List<SlashCommandItem>,
    val isBootstrapping: Boolean = false,
    val loadingSessionId: String? = null,
)

private data class LocalChatControls(
    val slashSuggestions: List<SlashCommandItem> = emptyList(),
    val showSlashPalette: Boolean = false,
    val slashOutputNotice: String? = null,
    val errorBanner: String? = null,
    val submittingApprovalKeys: Set<String> = emptySet(),
    val mutatingSessionIds: Set<String> = emptySet(),
    val interruptingSessionIds: Set<String> = emptySet(),
    val isUpdatingApprovalPolicy: Boolean = false,
    val pendingAttachments: List<ComposerAttachment> = emptyList(),
    val isUploadingAttachments: Boolean = false,
    val openingSessionId: String? = null,
    val isCreatingSession: Boolean = false,
    val isSendingPrompt: Boolean = false,
    val isSwitchingNode: Boolean = false,
)

class ChatViewModel(
    private val repository: HermesRepository,
) : ViewModel() {

    private val localControls = MutableStateFlow(LocalChatControls())

    private val clientSnapshot = combine(
        combine(
            repository.observeFromActiveClient { it.connectionState },
            repository.observeFromActiveClient { it.sessions },
            repository.observeFromActiveClient { it.activeSessionId },
            repository.observeFromActiveClient { it.messagesBySession },
            repository.observeFromActiveClient { it.pendingApprovals },
        ) { connectionState, sessions, activeSessionId, messagesBySession, pendingApprovals ->
            ClientChatSnapshot(
                connectionState = connectionState,
                sessions = sessions,
                activeSessionId = activeSessionId,
                messagesBySession = messagesBySession,
                pendingApprovals = pendingApprovals,
                approvalMode = ApprovalMode.MANUAL,
                slashCommands = emptyList(),
            )
        },
        repository.observeFromActiveClient { it.approvalMode },
        repository.observeFromActiveClient { it.slashCommands },
        repository.observeFromActiveClient { it.isBootstrapping },
        repository.observeFromActiveClient { it.loadingSessionId },
    ) { snapshot, approvalMode, slashCommands, isBootstrapping, loadingSessionId ->
        snapshot.copy(
            approvalMode = approvalMode,
            slashCommands = slashCommands,
            isBootstrapping = isBootstrapping,
            loadingSessionId = loadingSessionId,
        )
    }

    val uiState: StateFlow<ChatUiState> = combine(
        repository.preferences,
        clientSnapshot,
        localControls,
    ) { prefs: HermesUserPreferences, snap: ClientChatSnapshot, local: LocalChatControls ->
        val preferredSessionId = prefs.activeNode?.let { node ->
            prefs.lastActiveSessionIdFor(node.id, prefs.activeProfile)
        }
        val resolvedSessionId = snap.activeSessionId?.takeIf { it.isNotBlank() }
            ?: SessionOrdering.pickInitialSessionId(
                sessions = snap.sessions,
                currentActiveSessionId = null,
                preferredSessionId = preferredSessionId,
            )
        val messages = if (resolvedSessionId != null) {
            snap.messagesBySession[resolvedSessionId].orEmpty()
        } else {
            emptyList()
        }
        val activeSession = snap.sessions.firstOrNull { it.sessionId == resolvedSessionId }
        val activeApprovals = snap.pendingApprovals.filter { it.isActionable() }
        val sessionApprovals = activeApprovals.filter {
            resolvedSessionId == null || it.sessionId == resolvedSessionId || it.sessionId.isBlank()
        }
        val suggestions = if (local.slashSuggestions.isNotEmpty() || local.showSlashPalette) {
            local.slashSuggestions.ifEmpty { snap.slashCommands }
        } else {
            snap.slashCommands
        }

        ChatUiState(
            connectionState = snap.connectionState,
            nodes = prefs.nodes,
            activeNode = prefs.activeNode,
            useMockMode = prefs.useMockMode,
            sessions = snap.sessions,
            activeSessionId = resolvedSessionId,
            activeSession = activeSession,
            messages = messages,
            pendingApprovals = activeApprovals,
            sessionPendingApprovals = sessionApprovals,
            approvalMode = snap.approvalMode,
            isUpdatingApprovalPolicy = local.isUpdatingApprovalPolicy,
            slashCommands = snap.slashCommands,
            slashSuggestions = suggestions,
            showSlashPalette = local.showSlashPalette,
            isStreaming = messages.hasStreamingTurn() || activeSession?.running == true,
            pendingAttachments = local.pendingAttachments,
            isUploadingAttachments = local.isUploadingAttachments,
            slashOutputNotice = local.slashOutputNotice,
            errorBanner = local.errorBanner,
            submittingApprovalKeys = local.submittingApprovalKeys,
            mutatingSessionIds = local.mutatingSessionIds,
            isBootstrapping = snap.isBootstrapping,
            openingSessionId = local.openingSessionId ?: snap.loadingSessionId,
            isCreatingSession = local.isCreatingSession,
            isSendingPrompt = local.isSendingPrompt,
            isInterrupting = resolvedSessionId != null && resolvedSessionId in local.interruptingSessionIds,
            isSwitchingNode = local.isSwitchingNode,
            sessionTokenTotals = messages.accumulateTokenUsage(),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = ChatUiState(),
    )

    fun ensureConnected() {
        viewModelScope.launch {
            repository.ensureConnectedActiveNode()
        }
    }

    fun reconnect() {
        viewModelScope.launch {
            localControls.update { it.copy(errorBanner = null) }
            repository.connectActiveNode()
        }
    }

    fun selectNode(nodeId: String) {
        viewModelScope.launch {
            localControls.update { it.copy(errorBanner = null, showSlashPalette = false, isSwitchingNode = true) }
            try {
                repository.switchNode(nodeId)
            } finally {
                localControls.update { it.copy(isSwitchingNode = false) }
            }
        }
    }

    fun setMockMode(enabled: Boolean) {
        viewModelScope.launch {
            localControls.update { it.copy(errorBanner = null, showSlashPalette = false, isSwitchingNode = true) }
            try {
                repository.setMockMode(enabled)
            } finally {
                localControls.update { it.copy(isSwitchingNode = false) }
            }
        }
    }

    fun createSession(title: String? = null) {
        if (localControls.value.isCreatingSession) return
        viewModelScope.launch {
            localControls.update { it.copy(errorBanner = null, isCreatingSession = true) }
            try {
                repository.activeClient.value.createSession(title)
                    .onFailure { err ->
                        localControls.update { it.copy(errorBanner = err.message ?: "Failed to create session") }
                    }
            } finally {
                localControls.update { it.copy(isCreatingSession = false) }
            }
        }
    }

    fun selectSession(sessionId: String) {
        if (sessionId == repository.activeClient.value.activeSessionId.value) return
        viewModelScope.launch {
            localControls.update { it.copy(errorBanner = null, openingSessionId = sessionId) }
            try {
                repository.activeClient.value.openSession(sessionId)
                    .onFailure { err ->
                        localControls.update { it.copy(errorBanner = err.message ?: "Failed to open session") }
                    }
            } finally {
                localControls.update { state ->
                    if (state.openingSessionId == sessionId) {
                        state.copy(openingSessionId = null)
                    } else {
                        state
                    }
                }
            }
        }
    }

    fun togglePinSession(sessionId: String) {
        val current = uiState.value.sessions.firstOrNull { it.sessionId == sessionId } ?: return
        if (sessionId in localControls.value.mutatingSessionIds) return
        viewModelScope.launch {
            localControls.update {
                it.copy(
                    errorBanner = null,
                    mutatingSessionIds = it.mutatingSessionIds + sessionId,
                )
            }
            repository.activeClient.value.setSessionPinned(sessionId, !current.pinned)
                .onFailure { err ->
                    localControls.update { it.copy(errorBanner = err.message ?: "Failed to update session pin") }
                }
            localControls.update {
                it.copy(mutatingSessionIds = it.mutatingSessionIds - sessionId)
            }
        }
    }

    fun deleteSession(sessionId: String) {
        if (sessionId in localControls.value.mutatingSessionIds) return
        viewModelScope.launch {
            localControls.update {
                it.copy(
                    errorBanner = null,
                    mutatingSessionIds = it.mutatingSessionIds + sessionId,
                )
            }
            repository.activeClient.value.deleteSession(sessionId)
                .onFailure { err ->
                    localControls.update { it.copy(errorBanner = err.message ?: "Failed to delete session") }
                }
            localControls.update {
                it.copy(mutatingSessionIds = it.mutatingSessionIds - sessionId)
            }
        }
    }

    fun onComposerChanged(rawText: String) {
        val prefix = SlashCommandHelper.extractActiveSlashPrefix(rawText)
        if (prefix == null) {
            if (localControls.value.showSlashPalette) {
                localControls.update { it.copy(showSlashPalette = false, slashSuggestions = emptyList()) }
            }
            return
        }
        val cached = SlashCommandHelper.filterSuggestions(
            prefix = prefix,
            commands = repository.activeClient.value.slashCommands.value,
        )
        localControls.update {
            it.copy(
                showSlashPalette = true,
                slashSuggestions = cached,
            )
        }
        viewModelScope.launch {
            val sessionId = uiState.value.activeSessionId
            repository.activeClient.value.fetchSlashSuggestions(prefix, sessionId)
                .onSuccess { remote ->
                    if (localControls.value.showSlashPalette) {
                        localControls.update { it.copy(slashSuggestions = remote) }
                    }
                }
        }
    }

    fun toggleSlashPalette() {
        val next = !localControls.value.showSlashPalette
        localControls.update {
            it.copy(
                showSlashPalette = next,
                slashSuggestions = if (next) repository.activeClient.value.slashCommands.value else emptyList(),
            )
        }
    }

    fun dismissSlashPalette() {
        localControls.update { it.copy(showSlashPalette = false) }
    }

    fun dismissNotice() {
        localControls.update { it.copy(slashOutputNotice = null, errorBanner = null) }
    }

    fun addAttachments(items: List<ComposerAttachment>, maxReachedError: String) {
        if (items.isEmpty()) return
        localControls.update { state ->
            val existingUris = state.pendingAttachments.mapTo(HashSet()) { it.uriString }
            val merged = state.pendingAttachments.toMutableList()
            var hitCap = false
            for (item in items) {
                if (item.uriString in existingUris) continue
                if (merged.size >= AttachmentReader.MAX_ATTACHMENTS_PER_MESSAGE) {
                    hitCap = true
                    break
                }
                existingUris.add(item.uriString)
                merged.add(item)
            }
            state.copy(
                pendingAttachments = merged,
                errorBanner = if (hitCap) maxReachedError else state.errorBanner,
            )
        }
    }

    fun removeAttachment(attachmentId: String) {
        localControls.update { state ->
            state.copy(pendingAttachments = state.pendingAttachments.filterNot { it.id == attachmentId })
        }
    }

    fun reportAttachmentError(message: String) {
        localControls.update { it.copy(errorBanner = message) }
    }

    suspend fun loadRemoteMediaBytes(remotePath: String): ByteArray? =
        repository.activeClient.value.fetchRemoteMediaBytes(remotePath).getOrNull()

    fun sendPromptWithPayloads(
        rawText: String,
        payloads: List<OutgoingAttachmentPayload>,
        onSentSuccess: () -> Unit = {},
    ) {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty() && payloads.isEmpty()) return

        localControls.update {
            it.copy(
                showSlashPalette = false,
                errorBanner = null,
                isSendingPrompt = true,
                isUploadingAttachments = payloads.isNotEmpty(),
            )
        }
        viewModelScope.launch {
            try {
                val client = repository.activeClient.value
                val sessionId = uiState.value.activeSessionId
                    ?: client.createSession().getOrElse { err ->
                        localControls.update {
                            it.copy(
                                errorBanner = err.message ?: "Unable to start session",
                            )
                        }
                        return@launch
                    }.sessionId

                client.sendPrompt(sessionId, trimmed, payloads)
                    .onSuccess {
                        localControls.update {
                            it.copy(pendingAttachments = emptyList())
                        }
                        onSentSuccess()
                    }
                    .onFailure { err ->
                        localControls.update {
                            it.copy(errorBanner = err.message ?: "Failed to send prompt")
                        }
                    }
            } finally {
                localControls.update {
                    it.copy(
                        isSendingPrompt = false,
                        isUploadingAttachments = false,
                    )
                }
            }
        }
    }

    fun setUploadingAttachments(uploading: Boolean) {
        localControls.update { it.copy(isUploadingAttachments = uploading) }
    }

    fun sendOrDispatch(rawText: String) {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return

        localControls.update {
            it.copy(
                showSlashPalette = false,
                errorBanner = null,
                isSendingPrompt = true,
            )
        }
        viewModelScope.launch {
            try {
                val client = repository.activeClient.value
                val sessionId = uiState.value.activeSessionId
                    ?: client.createSession().getOrElse { err ->
                        localControls.update { it.copy(errorBanner = err.message ?: "Unable to start session") }
                        return@launch
                    }.sessionId

                if (SlashCommandHelper.isSlashCommandSubmission(trimmed) &&
                    SlashCommandHelper.shouldDispatchAsRpcSlash(trimmed)
                ) {
                    client.dispatchSlashCommand(trimmed, sessionId)
                        .onSuccess { result ->
                            val summary = result.output
                                ?: result.message
                                ?: result.notice
                                ?: result.display
                                ?: "Executed $trimmed"
                            localControls.update { it.copy(slashOutputNotice = summary) }
                        }
                        .onFailure { err ->
                            localControls.update {
                                it.copy(errorBanner = err.message ?: "Slash command failed")
                            }
                        }
                } else {
                    client.sendPrompt(sessionId, trimmed)
                        .onFailure { err ->
                            localControls.update { it.copy(errorBanner = err.message ?: "Failed to send prompt") }
                        }
                }
            } finally {
                localControls.update { it.copy(isSendingPrompt = false) }
            }
        }
    }

    fun steerActiveTurn(rawText: String) {
        val trimmed = rawText.trim()
        val sessionId = uiState.value.activeSessionId ?: return
        if (trimmed.isEmpty()) return

        viewModelScope.launch {
            localControls.update { it.copy(showSlashPalette = false, errorBanner = null) }
            repository.activeClient.value.steerSession(sessionId, trimmed)
                .onFailure { err ->
                    localControls.update { it.copy(errorBanner = err.message ?: "Failed to steer turn") }
                }
        }
    }

    fun interruptActiveTurn() {
        val sessionId = uiState.value.activeSessionId ?: return
        if (sessionId in localControls.value.interruptingSessionIds) return
        viewModelScope.launch {
            localControls.update {
                it.copy(
                    errorBanner = null,
                    interruptingSessionIds = it.interruptingSessionIds + sessionId,
                )
            }
            try {
                repository.activeClient.value.interruptSession(sessionId)
                    .onFailure { err ->
                        localControls.update { it.copy(errorBanner = err.message ?: "Failed to interrupt turn") }
                    }
            } finally {
                localControls.update {
                    it.copy(interruptingSessionIds = it.interruptingSessionIds - sessionId)
                }
            }
        }
    }

    fun respondApproval(approvalKey: String, decision: HermesApprovalDecision) {
        viewModelScope.launch {
            localControls.update {
                it.copy(
                    errorBanner = null,
                    submittingApprovalKeys = it.submittingApprovalKeys + approvalKey,
                )
            }
            repository.activeClient.value.respondApproval(
                approvalKey = approvalKey,
                choice = decision.toApprovalChoice(),
            ).onFailure { err ->
                localControls.update { it.copy(errorBanner = err.message ?: "Approval response failed") }
            }
            localControls.update {
                it.copy(submittingApprovalKeys = it.submittingApprovalKeys - approvalKey)
            }
        }
    }

    fun setSessionYolo(enabled: Boolean, notice: String? = null) {
        if (localControls.value.isUpdatingApprovalPolicy) return
        viewModelScope.launch {
            localControls.update { it.copy(errorBanner = null, isUpdatingApprovalPolicy = true) }
            val client = repository.activeClient.value
            val sessionId = uiState.value.activeSessionId
                ?: client.createSession().getOrElse { err ->
                    localControls.update {
                        it.copy(
                            isUpdatingApprovalPolicy = false,
                            errorBanner = err.message ?: "Unable to create session for YOLO",
                        )
                    }
                    return@launch
                }.sessionId

            client.setSessionYolo(sessionId, enabled)
                .onSuccess {
                    if (!notice.isNullOrBlank()) {
                        localControls.update { it.copy(slashOutputNotice = notice) }
                    }
                }
                .onFailure { err ->
                    localControls.update { it.copy(errorBanner = err.message ?: "Failed to update session YOLO") }
                }
            localControls.update { it.copy(isUpdatingApprovalPolicy = false) }
        }
    }

    fun setApprovalMode(mode: ApprovalMode, notice: String? = null) {
        if (localControls.value.isUpdatingApprovalPolicy) return
        viewModelScope.launch {
            localControls.update { it.copy(errorBanner = null, isUpdatingApprovalPolicy = true) }
            repository.activeClient.value.setApprovalMode(mode)
                .onSuccess {
                    if (!notice.isNullOrBlank()) {
                        localControls.update { it.copy(slashOutputNotice = notice) }
                    }
                }
                .onFailure { err ->
                    localControls.update { it.copy(errorBanner = err.message ?: "Failed to update approval mode") }
                }
            localControls.update { it.copy(isUpdatingApprovalPolicy = false) }
        }
    }
}
