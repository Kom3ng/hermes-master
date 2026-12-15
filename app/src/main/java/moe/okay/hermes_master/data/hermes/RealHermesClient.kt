package moe.okay.hermes_master.data.hermes

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import moe.okay.hermes_master.core.model.ApprovalChoice
import moe.okay.hermes_master.core.model.ApprovalMode
import moe.okay.hermes_master.core.model.ApprovalStatus
import moe.okay.hermes_master.core.model.AttachmentKind
import moe.okay.hermes_master.core.model.ChatAttachment
import moe.okay.hermes_master.core.model.ChatMessage
import moe.okay.hermes_master.core.model.ChatRole
import moe.okay.hermes_master.core.model.ConnectionDiagnostics
import moe.okay.hermes_master.core.model.ConnectionState
import moe.okay.hermes_master.core.model.CronJob
import moe.okay.hermes_master.core.model.DiagnosticStep
import moe.okay.hermes_master.core.model.DiagnosticStepStatus
import moe.okay.hermes_master.core.model.GatewayErrorCodes
import moe.okay.hermes_master.core.model.GatewayNodeConfig
import moe.okay.hermes_master.core.model.HermesNotificationEvent
import moe.okay.hermes_master.core.model.HostTerminalMeta
import moe.okay.hermes_master.core.model.InboundFrame
import moe.okay.hermes_master.core.model.InboxItem
import moe.okay.hermes_master.core.model.McpServerInfo
import moe.okay.hermes_master.core.model.MemoryKind
import moe.okay.hermes_master.core.model.MemoryOverview
import moe.okay.hermes_master.core.model.MessageStatus
import moe.okay.hermes_master.core.model.OutgoingAttachmentPayload
import moe.okay.hermes_master.core.model.PendingApproval
import moe.okay.hermes_master.core.model.parseHistoryAttachmentsAndText
import moe.okay.hermes_master.core.model.SessionSummary
import moe.okay.hermes_master.core.model.SkillItem
import moe.okay.hermes_master.core.model.SlashCommandItem
import moe.okay.hermes_master.core.model.SlashDispatchResult
import moe.okay.hermes_master.core.model.TerminalProcessEntry
import moe.okay.hermes_master.core.model.TerminalTransportMode
import moe.okay.hermes_master.core.model.TokenUsage
import moe.okay.hermes_master.core.model.ToolCallStatus
import moe.okay.hermes_master.core.model.ToolCallStep
import moe.okay.hermes_master.core.network.ApprovalOutboundAction
import moe.okay.hermes_master.core.network.HermesApprovalStateMachine
import moe.okay.hermes_master.core.network.HermesRestClient
import moe.okay.hermes_master.core.network.HermesRpcException
import moe.okay.hermes_master.core.network.HermesStreamAssembler
import moe.okay.hermes_master.core.network.HermesWebSocketClient
import moe.okay.hermes_master.core.network.HostTerminalClient
import moe.okay.hermes_master.core.network.HostTerminalTicketResult
import moe.okay.hermes_master.core.network.RestResult
import moe.okay.hermes_master.core.network.TurnSegmentAccumulator
import moe.okay.hermes_master.core.storage.CredentialVault
import okhttp3.OkHttpClient

/**
 * Production implementation of [HermesClient] backed by OkHttp 5.5.1 REST + `/api/ws` + `/api/host-terminal`.
 */
class RealHermesClient(
    private val okHttpClient: OkHttpClient,
    private val credentialVault: CredentialVault,
    private val appScope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val heartbeatIntervalMs: Long = moe.okay.hermes_master.core.network.HermesReconnectPolicy.DEFAULT_HEARTBEAT_INTERVAL_MS,
    private val preferredSessionIdProvider: suspend (nodeId: String, profile: String) -> String? = { _, _ -> null },
    private val onActiveSessionChanged: suspend (nodeId: String, profile: String, sessionId: String?) -> Unit = { _, _, _ -> },
) : HermesClient {
    private val restClient = HermesRestClient(okHttpClient = okHttpClient, nowMs = nowMs)
    private val streamAssembler = HermesStreamAssembler()
    private val approvalStateMachine = HermesApprovalStateMachine(nowMs = nowMs)
    private val hostTerminalClient = HostTerminalClient(okHttpClient = okHttpClient, nowMs = nowMs)

    private val wsClient = HermesWebSocketClient(
        okHttpClient = okHttpClient,
        restClient = restClient,
        scope = appScope,
        streamAssembler = streamAssembler,
        nowMs = nowMs,
        heartbeatIntervalMs = heartbeatIntervalMs,
        onInteractiveServerRequest = { request ->
            if (request.method == "approval") {
                val beforeKeys = activeApprovalKeys()
                val added = approvalStateMachine.onServerApprovalRequest(request)
                if (added != null && added.key !in beforeKeys) {
                    _notificationEvents.tryEmit(HermesNotificationEvent.ApprovalRequested(added))
                }
                added != null
            } else {
                false
            }
        },
        onReplayOpenRequests = { sid, openRequests ->
            approvalStateMachine.restoreOpenRequests(sid, openRequests)
        },
    )

    private val _sessions = MutableStateFlow<List<SessionSummary>>(emptyList())
    override val sessions: StateFlow<List<SessionSummary>> = _sessions.asStateFlow()

    private val _activeSessionId = MutableStateFlow<String?>(null)
    override val activeSessionId: StateFlow<String?> = _activeSessionId.asStateFlow()

    private val _messagesBySession = MutableStateFlow<Map<String, List<ChatMessage>>>(emptyMap())
    override val messagesBySession: StateFlow<Map<String, List<ChatMessage>>> = _messagesBySession.asStateFlow()

    override val connectionState: StateFlow<ConnectionState> = wsClient.connectionState
    override val pendingApprovals: StateFlow<List<PendingApproval>> = approvalStateMachine.approvals

    private val _approvalMode = MutableStateFlow(ApprovalMode.MANUAL)
    override val approvalMode: StateFlow<ApprovalMode> = _approvalMode.asStateFlow()

    private val _inboxItems = MutableStateFlow<List<InboxItem>>(emptyList())
    override val inboxItems: StateFlow<List<InboxItem>> = _inboxItems.asStateFlow()

    private val _cronJobs = MutableStateFlow<List<CronJob>>(emptyList())
    override val cronJobs: StateFlow<List<CronJob>> = _cronJobs.asStateFlow()

    private val _skills = MutableStateFlow<List<SkillItem>>(emptyList())
    override val skills: StateFlow<List<SkillItem>> = _skills.asStateFlow()

    private val _memoryOverview = MutableStateFlow(MemoryOverview())
    override val memoryOverview: StateFlow<MemoryOverview> = _memoryOverview.asStateFlow()

    private val _mcpServers = MutableStateFlow<List<McpServerInfo>>(emptyList())
    override val mcpServers: StateFlow<List<McpServerInfo>> = _mcpServers.asStateFlow()

    private val _terminalMode = MutableStateFlow(TerminalTransportMode.HOST_PTY)
    override val terminalMode: StateFlow<TerminalTransportMode> = _terminalMode.asStateFlow()

    private val _terminalOutput = MutableStateFlow("")
    override val terminalOutput: StateFlow<String> = _terminalOutput.asStateFlow()

    override val terminalMeta: StateFlow<HostTerminalMeta?> = hostTerminalClient.meta

    private val _terminalProcesses = MutableStateFlow<List<TerminalProcessEntry>>(emptyList())
    override val terminalProcesses: StateFlow<List<TerminalProcessEntry>> = _terminalProcesses.asStateFlow()

    private val _slashCommands = MutableStateFlow<List<SlashCommandItem>>(emptyList())
    override val slashCommands: StateFlow<List<SlashCommandItem>> = _slashCommands.asStateFlow()

    private val _notificationEvents = MutableSharedFlow<HermesNotificationEvent>(extraBufferCapacity = 64)
    override val notificationEvents: SharedFlow<HermesNotificationEvent> = _notificationEvents.asSharedFlow()

    private val _isBootstrapping = MutableStateFlow(false)
    override val isBootstrapping: StateFlow<Boolean> = _isBootstrapping.asStateFlow()

    private val _loadingSessionId = MutableStateFlow<String?>(null)
    override val loadingSessionId: StateFlow<String?> = _loadingSessionId.asStateFlow()

    private val turnAccumulators = ConcurrentHashMap<String, TurnSegmentAccumulator>()
    private val subscribedSessions = ConcurrentHashMap.newKeySet<String>()
    private val interruptedGenerationBySession = ConcurrentHashMap<String, Long>()
    private val interruptedTurnIdsBySession = ConcurrentHashMap<String, MutableSet<String>>()
    private val lastInterruptedTurnIdBySession = ConcurrentHashMap<String, String>()
    private val knownInboxSessionIds = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var hasBaselineInboxSnapshot = false

    @Volatile
    private var currentNode: GatewayNodeConfig? = null

    @Volatile
    private var currentProfile: String = "default"

    @Volatile
    private var scopedScope: CoroutineScope? = null

    private var inboxRefreshDebounceJob: Job? = null

    init {
        appScope.launch {
            wsClient.events.collect { event ->
                handleInboundEvent(event)
            }
        }
        appScope.launch {
            hostTerminalClient.output.collect { chunk ->
                appendTerminalText(chunk.text)
            }
        }
        appScope.launch {
            var previousActiveKeys = emptySet<String>()
            approvalStateMachine.approvals.collect { list ->
                val activeKeys = list.asSequence()
                    .filter { it.status == ApprovalStatus.PENDING || it.status == ApprovalStatus.SUBMITTED }
                    .map { it.key }
                    .toSet()
                val resolvedKeys = previousActiveKeys - activeKeys
                resolvedKeys.forEach { key ->
                    _notificationEvents.tryEmit(HermesNotificationEvent.ApprovalResolved(key))
                }
                previousActiveKeys = activeKeys
            }
        }
    }

    override suspend fun connect(node: GatewayNodeConfig, profile: String) {
        scopedScope?.cancel("Switched owner scope")
        scopedScope = CoroutineScope(appScope.coroutineContext + SupervisorJob())
        currentNode = node
        currentProfile = profile.ifBlank { node.defaultProfile }

        _sessions.value = emptyList()
        _activeSessionId.value = null
        _messagesBySession.value = emptyMap()
        _approvalMode.value = ApprovalMode.MANUAL
        _isBootstrapping.value = false
        _loadingSessionId.value = null
        turnAccumulators.clear()
        subscribedSessions.clear()
        interruptedGenerationBySession.clear()
        interruptedTurnIdsBySession.clear()
        lastInterruptedTurnIdBySession.clear()
        knownInboxSessionIds.clear()
        hasBaselineInboxSnapshot = false
        approvalStateMachine.clearAll()

        wsClient.connect(
            node = node,
            secretProvider = { nodeId -> credentialVault.getSecret(nodeId) },
            trackedSessionIdsProvider = { _sessions.value.map { it.sessionId } },
        )

        scopedScope?.launch {
            var needsSocketBootstrap = true
            wsClient.connectionState.collect { state ->
                when (state) {
                    is ConnectionState.Ready -> {
                        if (!needsSocketBootstrap) return@collect
                        needsSocketBootstrap = false
                        _isBootstrapping.value = true
                        try {
                            val sessionsResult = refreshSessions()
                            refreshInbox()
                            refreshCommandsCatalog()
                            val preferredSessionId = currentNode?.let { activeNode ->
                                runCatching {
                                    preferredSessionIdProvider(activeNode.id, currentProfile)
                                }.getOrNull()
                            }
                            val targetSessionId = _activeSessionId.value?.takeIf { it.isNotBlank() }
                                ?: SessionOrdering.pickInitialSessionId(
                                    sessions = sessionsResult.getOrNull().orEmpty(),
                                    currentActiveSessionId = null,
                                    preferredSessionId = preferredSessionId,
                                )
                            if (!targetSessionId.isNullOrBlank()) {
                                val hasLocalMessages = _messagesBySession.value[targetSessionId].orEmpty().isNotEmpty()
                                val hasReplayGap = _sessions.value
                                    .firstOrNull { it.sessionId == targetSessionId }
                                    ?.replayGapDetected == true
                                openSessionInternal(
                                    sessionId = targetSessionId,
                                    persistSelection = false,
                                    omitMessages = hasLocalMessages && !hasReplayGap,
                                )
                            }
                            scopedScope?.launch {
                                if (refreshApprovalMode().isFailure) {
                                    // Older gateways may omit config.get approvals.mode; snapshot/session.info still updates it.
                                }
                            }
                        } finally {
                            _isBootstrapping.value = false
                        }
                    }

                    is ConnectionState.Connecting,
                    is ConnectionState.Reconnecting,
                    is ConnectionState.Disconnected,
                    is ConnectionState.AuthRequired,
                    is ConnectionState.Idle,
                    -> {
                        needsSocketBootstrap = true
                        _isBootstrapping.value = false
                        _loadingSessionId.value = null
                        subscribedSessions.clear()
                    }

                    is ConnectionState.Handshaking -> {
                        needsSocketBootstrap = true
                        _isBootstrapping.value = false
                        _loadingSessionId.value = null
                    }

                    is ConnectionState.StallProbing -> Unit
                }
            }
        }
    }

    override suspend fun disconnect() {
        scopedScope?.cancel("Disconnected")
        scopedScope = null
        _isBootstrapping.value = false
        _loadingSessionId.value = null
        subscribedSessions.clear()
        interruptedGenerationBySession.clear()
        interruptedTurnIdsBySession.clear()
        lastInterruptedTurnIdBySession.clear()
        knownInboxSessionIds.clear()
        hasBaselineInboxSnapshot = false
        hostTerminalClient.disconnect()
        wsClient.disconnect()
        currentNode = null
    }

    override suspend fun refreshSessions(): Result<List<SessionSummary>> = runCatching {
        val storedRes = runCatching {
            wsClient.callRpc(
                method = "session.list",
                params = buildJsonObject {
                    put("profile", currentProfile)
                    put("scope", "stored")
                    put("picker", true)
                    put("limit", 50)
                },
            ) as? JsonObject
        }.getOrNull()

        val liveRes = runCatching {
            wsClient.callRpc(
                method = "session.list",
                params = buildJsonObject {
                    put("profile", currentProfile)
                    put("scope", "live")
                    put("picker", true)
                    put("limit", 50)
                },
            ) as? JsonObject
        }.getOrNull()

        if (storedRes == null && liveRes == null) {
            error("Failed to fetch session list from gateway")
        }

        val existingById = _sessions.value.associateBy { it.sessionId }
        val defaultYolo = _approvalMode.value == ApprovalMode.OFF
        val liveItems = parseSessionListItems(liveRes)
        val storedItems = parseSessionListItems(storedRes)
        val mergedById = LinkedHashMap<String, SessionSummary>()

        liveItems.forEach { item ->
            val prev = existingById[item.sessionId]
            mergedById[item.sessionId] = item.copy(
                revision = maxOf(item.revision, prev?.revision ?: 0L),
                executionGeneration = maxOf(item.executionGeneration, prev?.executionGeneration ?: 0L),
                subscriptionId = item.subscriptionId ?: prev?.subscriptionId,
                yolo = prev?.yolo ?: defaultYolo,
            )
        }
        storedItems.forEach { stored ->
            val existing = mergedById[stored.sessionId]
            val prev = existingById[stored.sessionId]
            mergedById[stored.sessionId] = if (existing != null) {
                existing.copy(
                    title = existing.title.takeUnless { it == existing.sessionId }.orEmpty().ifBlank { stored.title },
                    source = existing.source.ifBlank { stored.source },
                    model = existing.model ?: stored.model,
                    provider = existing.provider ?: stored.provider,
                    lastPreview = existing.lastPreview.ifBlank { stored.lastPreview },
                    pinned = existing.pinned || stored.pinned,
                    revision = maxOf(existing.revision, stored.revision, prev?.revision ?: 0L),
                    executionGeneration = maxOf(
                        existing.executionGeneration,
                        stored.executionGeneration,
                        prev?.executionGeneration ?: 0L,
                    ),
                    subscriptionId = existing.subscriptionId ?: stored.subscriptionId ?: prev?.subscriptionId,
                    yolo = existing.yolo || (prev?.yolo ?: defaultYolo),
                    updatedAtEpochMs = maxOf(existing.updatedAtEpochMs, stored.updatedAtEpochMs),
                )
            } else {
                stored.copy(
                    revision = maxOf(stored.revision, prev?.revision ?: 0L),
                    executionGeneration = maxOf(stored.executionGeneration, prev?.executionGeneration ?: 0L),
                    subscriptionId = stored.subscriptionId ?: prev?.subscriptionId,
                    yolo = prev?.yolo ?: defaultYolo,
                )
            }
        }

        val activeSid = _activeSessionId.value
        if (!activeSid.isNullOrBlank() && !mergedById.containsKey(activeSid)) {
            existingById[activeSid]?.let { mergedById[activeSid] = it }
        }

        val items = SessionOrdering.sortForDisplay(mergedById.values.toList())
        _sessions.value = items
        items
    }

    override suspend fun createSession(title: String?): Result<SessionSummary> = runCatching {
        val params = buildJsonObject {
            put("profile", currentProfile)
            put("request_id", UUID.randomUUID().toString())
            put("source", "gui")
            if (!title.isNullOrBlank()) put("title", title)
        }
        val res = wsClient.callRpc("session.create", params) as JsonObject
        updateApprovalModeFromSnapshot(res)
        val summary = parseSessionSnapshot(res, fallbackTitle = title ?: "New Session")
        subscribedSessions.add(summary.sessionId)
        _activeSessionId.value = summary.sessionId
        upsertSessionSummary(summary)
        updateStreamWatermarkFromSnapshot(summary.sessionId, res)
        hydrateSnapshotMessages(summary.sessionId, res)
        restorePendingRequestsFromSnapshot(summary.sessionId, res)
        persistActiveSession(summary.sessionId)
        summary
    }

    override suspend fun openSession(sessionId: String): Result<SessionSummary> =
        openSessionInternal(sessionId, persistSelection = true)

    private suspend fun openSessionInternal(
        sessionId: String,
        persistSelection: Boolean,
        omitMessages: Boolean = false,
    ): Result<SessionSummary> = runCatching {
        if (!omitMessages) {
            _loadingSessionId.value = sessionId
        }
        try {
            val params = buildJsonObject {
                put("session_id", sessionId)
                put("profile", currentProfile)
                if (omitMessages) {
                    put("omit_messages", true)
                } else {
                    put("display_projection", true)
                }
            }
            val res = wsClient.callRpc("session.resume", params) as JsonObject
            updateApprovalModeFromSnapshot(res)
            val existing = _sessions.value.firstOrNull { it.sessionId == sessionId }
            val summary = parseSessionSnapshot(
                res = res,
                fallbackTitle = existing?.title?.takeIf { it.isNotBlank() } ?: sessionId,
                existing = existing,
            ).copy(
                replayGapDetected = if (omitMessages) existing?.replayGapDetected ?: false else false,
            )
            subscribedSessions.add(summary.sessionId)
            _activeSessionId.value = summary.sessionId
            upsertSessionSummary(summary)
            updateStreamWatermarkFromSnapshot(summary.sessionId, res)
            if (!omitMessages) {
                hydrateSnapshotMessages(summary.sessionId, res, snapshotRunning = summary.running)
            }
            restorePendingRequestsFromSnapshot(summary.sessionId, res)
            if (persistSelection) {
                persistActiveSession(summary.sessionId)
            }
            summary
        } finally {
            if (_loadingSessionId.value == sessionId) {
                _loadingSessionId.value = null
            }
        }
    }

    override suspend fun setSessionPinned(sessionId: String, pinned: Boolean): Result<SessionSummary> = runCatching {
        val node = requireNode()
        val secret = credentialVault.getSecret(node.id)
        val existing = _sessions.value.firstOrNull { it.sessionId == sessionId }
        val updatedRevision = patchPinnedWithFencedRetry(node, secret, sessionId, pinned)
            ?: mutatePinOverWebSocket(sessionId, pinned, existing)

        var updatedSummary: SessionSummary? = null
        _sessions.update { list ->
            val mapped = list.map { session ->
                if (session.sessionId == sessionId) {
                    session.copy(
                        pinned = pinned,
                        revision = updatedRevision ?: session.revision,
                    ).also { updatedSummary = it }
                } else {
                    session
                }
            }
            SessionOrdering.sortForDisplay(mapped)
        }
        updatedSummary ?: existing?.copy(pinned = pinned, revision = updatedRevision ?: existing.revision)
            ?: SessionSummary(
                sessionId = sessionId,
                title = sessionId,
                profile = currentProfile,
                pinned = pinned,
                revision = updatedRevision ?: 0L,
            )
    }

    override suspend fun deleteSession(sessionId: String): Result<Unit> = runCatching {
        val node = requireNode()
        val secret = credentialVault.getSecret(node.id)
        val existing = _sessions.value.firstOrNull { it.sessionId == sessionId }
        val deletedViaRest = deleteSessionWithFencedRetry(node, secret, sessionId)
        if (!deletedViaRest) {
            mutateDeleteOverWebSocket(sessionId, existing)
        }

        subscribedSessions.remove(sessionId)
        _sessions.update { list -> list.filterNot { it.sessionId == sessionId } }
        _messagesBySession.update { it - sessionId }
        _inboxItems.update { list -> list.filterNot { it.sessionId == sessionId } }
        approvalStateMachine.reconcileSessionApprovals(sessionId, emptySet())

        val preferredSessionId = runCatching {
            preferredSessionIdProvider(node.id, currentProfile)
        }.getOrNull()
        if (_activeSessionId.value == sessionId) {
            val nextId = SessionOrdering.pickInitialSessionId(
                sessions = _sessions.value,
                currentActiveSessionId = null,
                preferredSessionId = preferredSessionId?.takeUnless { it == sessionId },
            )
            if (!nextId.isNullOrBlank()) {
                _activeSessionId.value = nextId
                persistActiveSession(nextId)
                if (openSessionInternal(nextId, persistSelection = true).isFailure) {
                    // Deletion already succeeded; history for the replacement session will load on retry.
                }
            } else {
                _activeSessionId.value = null
                persistActiveSession(null)
            }
        } else if (preferredSessionId == sessionId) {
            persistActiveSession(_activeSessionId.value)
        }
    }

    override suspend fun sendPrompt(
        sessionId: String,
        text: String,
        attachments: List<OutgoingAttachmentPayload>,
    ): Result<Unit> = runCatching {
        if (sessionId !in subscribedSessions) {
            val openError = openSessionInternal(sessionId, persistSelection = true).exceptionOrNull()
            if (openError != null) throw openError
        }
        clearInterruptSuppression(sessionId)

        val isCanonical = (wsClient.connectionState.value as? ConnectionState.Ready)?.sessionAuthority == true
        val canonicalImages = mutableListOf<Pair<String, String>>()
        val fileRefs = mutableListOf<String>()
        val uploadedChatAttachments = mutableListOf<ChatAttachment>()

        for (item in attachments) {
            when (item.kind) {
                AttachmentKind.IMAGE -> {
                    val encoded = Base64.getEncoder().encodeToString(item.bytes)
                    val attachRes = wsClient.callRpc(
                        method = "image.attach_bytes",
                        params = buildJsonObject {
                            put("session_id", sessionId)
                            put("content_base64", encoded)
                            put("filename", item.displayName)
                        },
                        timeoutMs = 60_000L,
                    ) as? JsonObject ?: error("Invalid image.attach_bytes response for ${item.displayName}")
                    val attached = attachRes.bool("attached") ?: false
                    val remotePath = attachRes.str("path")?.takeIf { it.isNotBlank() }
                    if (!attached || remotePath == null) {
                        throw IllegalStateException(
                            attachRes.str("message") ?: "Failed to attach image ${item.displayName}",
                        )
                    }
                    val resolvedMime = attachRes.str("mime")?.takeIf { it.isNotBlank() } ?: item.mimeType
                    canonicalImages.add(remotePath to resolvedMime)
                    uploadedChatAttachments.add(
                        ChatAttachment(
                            id = item.id,
                            displayName = item.displayName,
                            mimeType = resolvedMime,
                            kind = AttachmentKind.IMAGE,
                            sizeBytes = item.bytes.size.toLong(),
                            localUri = item.localUri,
                            remotePath = remotePath,
                        ),
                    )
                }

                AttachmentKind.FILE -> {
                    val encoded = Base64.getEncoder().encodeToString(item.bytes)
                    val mime = item.mimeType.ifBlank { "application/octet-stream" }
                    val dataUrl = "data:$mime;base64,$encoded"
                    val attachRes = wsClient.callRpc(
                        method = "file.attach",
                        params = buildJsonObject {
                            put("session_id", sessionId)
                            put("data_url", dataUrl)
                            put("name", item.displayName)
                        },
                        timeoutMs = 60_000L,
                    ) as? JsonObject ?: error("Invalid file.attach response for ${item.displayName}")
                    val attached = attachRes.bool("attached") ?: false
                    val refText = attachRes.str("ref_text")?.takeIf { it.isNotBlank() }
                    val remotePath = attachRes.str("ref_path")?.takeIf { it.isNotBlank() }
                        ?: attachRes.str("path")?.takeIf { it.isNotBlank() }
                    if (!attached || refText == null) {
                        throw IllegalStateException("Failed to attach file ${item.displayName}")
                    }
                    fileRefs.add(refText)
                    uploadedChatAttachments.add(
                        ChatAttachment(
                            id = item.id,
                            displayName = attachRes.str("name")?.takeIf { it.isNotBlank() } ?: item.displayName,
                            mimeType = mime,
                            kind = AttachmentKind.FILE,
                            sizeBytes = item.bytes.size.toLong(),
                            localUri = item.localUri,
                            remotePath = remotePath,
                            refText = refText,
                        ),
                    )
                }
            }
        }

        val cleanUserText = text.trim()
        val wireText = (fileRefs + listOfNotNull(cleanUserText.takeIf { it.isNotEmpty() })).joinToString("\n")

        val userMsg = ChatMessage(
            id = "u-${UUID.randomUUID()}",
            sessionId = sessionId,
            role = ChatRole.USER,
            content = cleanUserText,
            attachments = uploadedChatAttachments,
            status = MessageStatus.COMPLETE,
            createdAtEpochMs = nowMs(),
        )
        appendMessage(sessionId, userMsg)
        _sessions.update { list ->
            val updated = list.map {
                if (it.sessionId == sessionId) {
                    it.copy(
                        running = true,
                        updatedAtEpochMs = nowMs(),
                    )
                } else {
                    it
                }
            }
            SessionOrdering.sortForDisplay(updated)
        }
        persistActiveSession(sessionId)
        wsClient.isTurnActive = true

        val params = buildJsonObject {
            put("session_id", sessionId)
            put("text", wireText)
            put("submission_id", UUID.randomUUID().toString())
            if (isCanonical && canonicalImages.isNotEmpty()) {
                putJsonArray("attachments") {
                    canonicalImages.forEach { (path, mime) ->
                        addJsonObject {
                            put("path", path)
                            put("mime", mime)
                        }
                    }
                }
            }
        }
        try {
            val res = wsClient.callRpc("prompt.submit", params) as? JsonObject
            val nextGen = res?.long("execution_generation")
            if (nextGen != null) {
                _sessions.update { list ->
                    list.map {
                        if (it.sessionId == sessionId) {
                            it.copy(executionGeneration = maxOf(it.executionGeneration, nextGen))
                        } else {
                            it
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            wsClient.isTurnActive = false
            _sessions.update { list ->
                list.map { if (it.sessionId == sessionId) it.copy(running = false) else it }
            }
            _messagesBySession.update { map ->
                val list = map[sessionId].orEmpty().map { msg ->
                    if (msg.id == userMsg.id) {
                        msg.copy(
                            status = MessageStatus.ERROR,
                            errorMessage = t.message ?: "Prompt submit failed",
                        )
                    } else {
                        msg
                    }
                }
                map + (sessionId to list)
            }
            throw t
        }
    }.map { }

    override suspend fun fetchRemoteMediaBytes(remotePath: String): Result<ByteArray> = runCatching {
        val node = requireNode()
        val secret = credentialVault.getSecret(node.id)
        when (
            val res = restClient.getMediaDataUrl(
                node = node,
                secret = secret,
                remotePath = remotePath,
                profile = currentProfile,
            )
        ) {
            is RestResult.Success -> res.value
            is RestResult.Unauthorized -> error(res.message)
            is RestResult.NotFound -> error(res.message)
            is RestResult.Failure -> error(res.message)
        }
    }

    override suspend fun interruptSession(sessionId: String): Result<Unit> = runCatching {
        var currentGen = _sessions.value.firstOrNull { it.sessionId == sessionId }?.executionGeneration ?: 0L
        var interruptResult: JsonObject? = null
        var alreadyFinishedOnServer = false

        try {
            interruptResult = sendSessionInterruptRpc(sessionId, currentGen)
        } catch (err: Throwable) {
            if (!isStaleGenerationOrSessionError(err)) throw err
            val hintGen = (err as? HermesRpcException)?.data?.let { (it as? JsonObject)?.long("execution_generation") }
            if (hintGen != null && hintGen != currentGen) {
                currentGen = hintGen
                updateSessionFences(sessionId, generation = hintGen, revision = null)
                try {
                    interruptResult = sendSessionInterruptRpc(sessionId, hintGen)
                } catch (hintErr: Throwable) {
                    if (!isStaleGenerationOrSessionError(hintErr)) throw hintErr
                }
            }
            if (interruptResult == null) {
                val fresh = refreshSessionHandle(sessionId) ?: throw err
                currentGen = maxOf(currentGen, fresh.executionGeneration)
                if (!fresh.running) {
                    alreadyFinishedOnServer = true
                } else {
                    try {
                        interruptResult = sendSessionInterruptRpc(sessionId, fresh.executionGeneration)
                    } catch (retryErr: Throwable) {
                        if (!isStaleGenerationOrSessionError(retryErr)) throw retryErr
                        val postCheck = refreshSessionHandle(sessionId)
                        if (postCheck?.running == false) {
                            currentGen = maxOf(currentGen, postCheck.executionGeneration)
                            alreadyFinishedOnServer = true
                        } else {
                            throw retryErr
                        }
                    }
                }
            }
        }

        val resultGen = interruptResult?.long("execution_generation") ?: currentGen
        val resultRev = interruptResult?.long("revision")
        finalizeInterruptedSessionLocally(
            sessionId = sessionId,
            effectiveGeneration = maxOf(currentGen, resultGen),
            updatedRevision = resultRev,
            finishedNormallyOnServer = alreadyFinishedOnServer,
        )
    }

    override suspend fun steerSession(sessionId: String, text: String): Result<Unit> = runCatching {
        val gen = _sessions.value.firstOrNull { it.sessionId == sessionId }?.executionGeneration ?: 0L
        try {
            wsClient.callRpc(
                method = "session.steer",
                params = buildJsonObject {
                    put("session_id", sessionId)
                    put("profile", currentProfile)
                    put("execution_generation", gen)
                    put("text", text)
                },
            )
        } catch (err: Throwable) {
            if (!isStaleGenerationOrSessionError(err)) throw err
            val fresh = refreshSessionHandle(sessionId)
            if (fresh != null && fresh.running) {
                wsClient.callRpc(
                    method = "session.steer",
                    params = buildJsonObject {
                        put("session_id", sessionId)
                        put("profile", currentProfile)
                        put("execution_generation", fresh.executionGeneration)
                        put("text", text)
                    },
                )
            } else {
                throw err
            }
        }
    }.map { }

    override suspend fun respondApproval(
        approvalKey: String,
        choice: ApprovalChoice,
        reason: String?,
    ): Result<Unit> = runCatching {
        val action = approvalStateMachine.buildDecisionAction(approvalKey, choice, reason)
            ?: error("Approval $approvalKey is no longer pending")
        when (action) {
            is ApprovalOutboundAction.ReplyServerRequest -> {
                val payload = buildJsonObject {
                    put("choice", action.choice.wireValue)
                    if (!action.reason.isNullOrBlank()) put("reason", action.reason)
                }
                val sent = wsClient.replyServerRequestResult(action.rpcId, payload)
                if (!sent) {
                    approvalStateMachine.revertToPending(approvalKey)
                    throw IllegalStateException("Failed to send approval reply")
                }
            }

            is ApprovalOutboundAction.RpcApprovalRespond -> {
                if (action.sessionId !in subscribedSessions) {
                    openSessionInternal(action.sessionId, persistSelection = false, omitMessages = true)
                }
                val strictParams = buildJsonObject {
                    action.toStrictParams().forEach { (k, v) -> put(k, v) }
                    if (currentProfile.isNotBlank() && !currentProfile.equals("default", ignoreCase = true)) {
                        put("profile", currentProfile)
                    }
                }
                suspend fun callStrict(): JsonElement = wsClient.callRpc(
                    method = "approval.respond",
                    params = strictParams,
                    timeoutMs = moe.okay.hermes_master.core.network.HermesReconnectPolicy.APPROVAL_RESPOND_TIMEOUT_MS,
                )
                suspend fun callLegacy(): JsonElement = wsClient.callRpc(
                    method = "approval.respond",
                    params = buildJsonObject {
                        put("session_id", action.sessionId)
                        put("request_id", action.promptId)
                        put("choice", action.choice.wireValue)
                        if (!reason.isNullOrBlank()) put("reason", reason)
                        if (currentProfile.isNotBlank() && !currentProfile.equals("default", ignoreCase = true)) {
                            put("profile", currentProfile)
                        }
                    },
                    timeoutMs = moe.okay.hermes_master.core.network.HermesReconnectPolicy.APPROVAL_RESPOND_TIMEOUT_MS,
                )
                try {
                    try {
                        callStrict()
                    } catch (firstErr: HermesRpcException) {
                        val reasonTag = (firstErr.data as? JsonObject)?.str("reason")
                        when {
                            reasonTag == "permission_denied" ||
                                firstErr.message.contains("permission_denied", ignoreCase = true) -> {
                                openSessionInternal(action.sessionId, persistSelection = false, omitMessages = true)
                                callStrict()
                            }
                            firstErr.code == GatewayErrorCodes.VALIDATION_SIDECAR -> callLegacy()
                            else -> throw firstErr
                        }
                    }
                    approvalStateMachine.markPathBSettled(action.promptId)
                    approvalStateMachine.markResolvedByKey(approvalKey)
                } catch (rpcError: HermesRpcException) {
                    if (isStaleApprovalRpcError(rpcError)) {
                        approvalStateMachine.markCancelledByKey(approvalKey)
                        return@runCatching
                    }
                    approvalStateMachine.revertToPending(approvalKey)
                    throw rpcError
                } catch (t: Throwable) {
                    approvalStateMachine.revertToPending(approvalKey)
                    throw t
                }
            }
        }
    }

    override suspend fun refreshApprovalMode(): Result<ApprovalMode> = runCatching {
        val res = wsClient.callRpc(
            method = "config.get",
            params = buildJsonObject {
                put("key", "approvals.mode")
                put("profile", currentProfile)
            },
        ) as? JsonObject ?: error("Invalid config.get response for approvals.mode")
        val mode = ApprovalMode.fromWire(res.str("value"))
            ?: error("Unknown approvals.mode value: ${res.str("value")}")
        _approvalMode.value = mode
        if (mode == ApprovalMode.OFF) {
            _sessions.update { list -> list.map { it.copy(yolo = true) } }
        }
        mode
    }

    override suspend fun setApprovalMode(mode: ApprovalMode): Result<ApprovalMode> = runCatching {
        val previous = _approvalMode.value
        val res = wsClient.callRpc(
            method = "config.set",
            params = buildJsonObject {
                put("key", "approvals.mode")
                put("value", mode.wireValue)
                put("profile", currentProfile)
            },
        ) as? JsonObject ?: error("Invalid config.set response for approvals.mode")
        val applied = ApprovalMode.fromWire(res.str("value")) ?: mode
        _approvalMode.value = applied
        if (applied == ApprovalMode.OFF) {
            _sessions.update { list -> list.map { it.copy(yolo = true) } }
        } else if (previous == ApprovalMode.OFF) {
            _sessions.update { list -> list.map { it.copy(yolo = false) } }
        }
        applied
    }

    override suspend fun setSessionYolo(sessionId: String, enabled: Boolean): Result<Boolean> = runCatching {
        suspend fun sendYoloSet(): JsonObject {
            return wsClient.callRpc(
                method = "config.set",
                params = buildJsonObject {
                    put("key", "yolo")
                    put("session_id", sessionId)
                    put("value", if (enabled) "1" else "0")
                    put("profile", currentProfile)
                },
            ) as? JsonObject ?: error("Invalid config.set response for yolo")
        }

        val res = try {
            sendYoloSet()
        } catch (rpcError: HermesRpcException) {
            if (rpcError.code == 4001) {
                val resumeErr = openSessionInternal(sessionId, persistSelection = false).exceptionOrNull()
                if (resumeErr != null) throw resumeErr
                sendYoloSet()
            } else {
                throw rpcError
            }
        }
        val active = parseBooleanWord(res.str("value")) ?: enabled
        val effective = active || _approvalMode.value == ApprovalMode.OFF
        _sessions.update { list ->
            list.map { if (it.sessionId == sessionId) it.copy(yolo = effective) else it }
        }
        active
    }

    override suspend fun fetchSlashSuggestions(
        prefix: String,
        sessionId: String?,
    ): Result<List<SlashCommandItem>> = runCatching {
        val res = wsClient.callRpc(
            method = "complete.slash",
            params = buildJsonObject {
                put("text", prefix)
                if (sessionId != null) put("session_id", sessionId)
                put("profile", currentProfile)
            },
        ) as? JsonObject ?: JsonObject(emptyMap())
        (res["items"] as? JsonArray).orEmpty().mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val text = obj.str("text") ?: return@mapNotNull null
            SlashCommandItem(
                name = text,
                display = obj.str("display") ?: text,
                description = obj.str("meta").orEmpty(),
                kind = obj.str("kind") ?: "command",
            )
        }
    }

    override suspend fun dispatchSlashCommand(
        command: String,
        sessionId: String?,
    ): Result<SlashDispatchResult> = runCatching {
        val trimmed = command.trim()
        val splitIdx = trimmed.indexOfFirst { it.isWhitespace() }
        val name = if (splitIdx > 0) trimmed.substring(0, splitIdx) else trimmed
        val arg = if (splitIdx > 0) trimmed.substring(splitIdx).trim() else ""
        val lowerName = name.lowercase()

        if (lowerName == "/yolo") {
            return@runCatching dispatchYoloSlashCommand(arg = arg, sessionId = sessionId)
        }
        if (lowerName == "/approvals") {
            return@runCatching dispatchApprovalsSlashCommand(arg = arg)
        }

        val res = wsClient.callRpc(
            method = "command.dispatch",
            params = buildJsonObject {
                put("name", name)
                if (arg.isNotEmpty()) put("arg", arg)
                if (sessionId != null) put("session_id", sessionId)
                put("profile", currentProfile)
            },
        ) as? JsonObject ?: JsonObject(emptyMap())

        SlashDispatchResult(
            type = res.str("type") ?: "exec",
            output = res.str("output"),
            display = res.str("display"),
            message = res.str("message"),
            name = res.str("name"),
            notice = res.str("notice"),
        )
    }

    private suspend fun dispatchYoloSlashCommand(
        arg: String,
        sessionId: String?,
    ): SlashDispatchResult {
        val tokens = arg.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val isGlobal = tokens.firstOrNull()?.equals("global", ignoreCase = true) == true
        if (isGlobal) {
            val word = tokens.getOrNull(1)
            val enable = if (word == null) {
                _approvalMode.value != ApprovalMode.OFF
            } else {
                parseBooleanWord(word)
                    ?: error("Usage: /yolo [on|off] or /yolo global [on|off]")
            }
            val applied = setApprovalMode(if (enable) ApprovalMode.OFF else ApprovalMode.MANUAL).getOrThrow()
            val notice = if (applied == ApprovalMode.OFF) {
                "Global YOLO enabled (approvals.mode=off)"
            } else {
                "Global YOLO disabled (approvals.mode=${applied.wireValue})"
            }
            return SlashDispatchResult(type = "exec", output = notice, notice = notice, name = "/yolo")
        }

        val word = tokens.firstOrNull()
        if (tokens.size > 1) {
            error("Usage: /yolo [on|off] or /yolo global [on|off]")
        }
        val targetSid = sessionId ?: _activeSessionId.value ?: error("No active session selected")
        val currentSessionYolo = _sessions.value.firstOrNull { it.sessionId == targetSid }?.yolo ?: false
        val desired = if (word == null) {
            !currentSessionYolo
        } else {
            parseBooleanWord(word) ?: error("Usage: /yolo [on|off] or /yolo global [on|off]")
        }
        val active = setSessionYolo(targetSid, desired).getOrThrow()
        val notice = if (active) {
            "Session YOLO enabled for $targetSid"
        } else {
            "Session YOLO disabled for $targetSid"
        }
        return SlashDispatchResult(type = "exec", output = notice, notice = notice, name = "/yolo")
    }

    private suspend fun dispatchApprovalsSlashCommand(arg: String): SlashDispatchResult {
        val word = arg.trim().lowercase()
        if (word.isEmpty()) {
            val mode = refreshApprovalMode().getOrElse { _approvalMode.value }
            val notice = "Approval mode: ${mode.wireValue} (manual | smart | off)"
            return SlashDispatchResult(type = "exec", output = notice, notice = notice, name = "/approvals")
        }
        val targetMode = ApprovalMode.fromWire(word)
            ?: error("Unknown approval mode: $word (pick manual, smart, or off)")
        val applied = setApprovalMode(targetMode).getOrThrow()
        val notice = "Approval mode set to ${applied.wireValue}"
        return SlashDispatchResult(type = "exec", output = notice, notice = notice, name = "/approvals")
    }

    override suspend fun refreshInbox(): Result<List<InboxItem>> = runCatching {
        val res = wsClient.callRpc(
            method = "inbox.list",
            params = buildJsonObject {
                put("profile", currentProfile)
                put("limit", 50)
            },
        ) as? JsonObject ?: JsonObject(emptyMap())
        val items = (res["items"] as? JsonArray).orEmpty().mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val sid = obj.str("session_id") ?: return@mapNotNull null
            InboxItem(
                sessionId = sid,
                jobId = obj.str("job_id").orEmpty(),
                jobName = obj.str("job_name") ?: sid,
                deliveredAt = formatDeliveredAt(obj["delivered_at"] as? JsonPrimitive),
                preview = obj.str("preview").orEmpty(),
                unread = obj.bool("unread") ?: false,
                running = obj.bool("running") ?: false,
            )
        }
        _inboxItems.value = items
        if (!hasBaselineInboxSnapshot) {
            items.forEach { knownInboxSessionIds.add(it.sessionId) }
            hasBaselineInboxSnapshot = true
        } else {
            items.forEach { item ->
                val isNew = knownInboxSessionIds.add(item.sessionId)
                if (isNew && item.unread) {
                    _notificationEvents.tryEmit(HermesNotificationEvent.InboxArrived(item))
                }
            }
        }
        items
    }

    override suspend fun markInboxRead(sessionId: String, read: Boolean): Result<Unit> = runCatching {
        wsClient.callRpc(
            method = "inbox.read",
            params = buildJsonObject {
                put("profile", currentProfile)
                put("session_id", sessionId)
                put("read", read)
            },
        )
        _inboxItems.update { list ->
            list.map { if (it.sessionId == sessionId) it.copy(unread = !read) else it }
        }
    }

    override suspend fun promoteInboxToChat(
        sessionId: String,
        initialPrompt: String?,
    ): Result<SessionSummary> {
        val item = _inboxItems.value.firstOrNull { it.sessionId == sessionId }
        if (item?.running == true) {
            return Result.failure(IllegalStateException("Running cron session is read-only until completed"))
        }
        markInboxRead(sessionId, read = true)
        val opened = openSession(sessionId)
        if (opened.isSuccess && !initialPrompt.isNullOrBlank()) {
            sendPrompt(sessionId, initialPrompt)
        }
        return opened
    }

    override suspend fun refreshCronJobs(): Result<List<CronJob>> = runCatching {
        val node = requireNode()
        val secret = credentialVault.getSecret(node.id)
        when (val res = restClient.listCronJobs(node, secret, currentProfile)) {
            is RestResult.Success -> {
                _cronJobs.value = res.value
                res.value
            }
            is RestResult.Unauthorized -> error(res.message)
            is RestResult.NotFound -> error(res.message)
            is RestResult.Failure -> error(res.message)
        }
    }

    override suspend fun triggerCronJob(jobId: String): Result<Unit> = runCatching {
        val node = requireNode()
        val secret = credentialVault.getSecret(node.id)
        val jobProfile = _cronJobs.value.firstOrNull { it.id == jobId }?.profile?.takeIf { it.isNotBlank() }
            ?: currentProfile
        when (val res = restClient.controlCronJob(node, secret, jobId, "trigger", profile = jobProfile)) {
            is RestResult.Success -> refreshCronJobs().getOrThrow()
            is RestResult.Unauthorized -> error(res.message)
            is RestResult.NotFound -> error(res.message)
            is RestResult.Failure -> error(res.message)
        }
    }.map { }

    override suspend fun setCronPaused(jobId: String, paused: Boolean): Result<Unit> = runCatching {
        val node = requireNode()
        val secret = credentialVault.getSecret(node.id)
        val jobProfile = _cronJobs.value.firstOrNull { it.id == jobId }?.profile?.takeIf { it.isNotBlank() }
            ?: currentProfile
        val action = if (paused) "pause" else "resume"
        when (val res = restClient.controlCronJob(node, secret, jobId, action, profile = jobProfile)) {
            is RestResult.Success -> {
                _cronJobs.update { list ->
                    list.map { job ->
                        if (job.id == jobId) {
                            job.copy(
                                paused = paused,
                                running = if (paused) false else job.running,
                            )
                        } else {
                            job
                        }
                    }
                }
                refreshCronJobs().getOrThrow()
            }
            is RestResult.Unauthorized -> error(res.message)
            is RestResult.NotFound -> error(res.message)
            is RestResult.Failure -> error(res.message)
        }
    }.map { }

    override suspend fun refreshSkills(): Result<List<SkillItem>> = runCatching {
        val node = requireNode()
        val secret = credentialVault.getSecret(node.id)
        when (val res = restClient.listSkills(node, secret, currentProfile)) {
            is RestResult.Success -> {
                _skills.value = res.value
                res.value
            }
            is RestResult.Unauthorized -> error(res.message)
            is RestResult.NotFound -> error(res.message)
            is RestResult.Failure -> error(res.message)
        }
    }

    override suspend fun loadSkillContent(name: String): Result<String> = runCatching {
        val node = requireNode()
        val secret = credentialVault.getSecret(node.id)
        when (val res = restClient.readSkillContent(node, secret, name)) {
            is RestResult.Success -> res.value
            is RestResult.Unauthorized -> error(res.message)
            is RestResult.NotFound -> error(res.message)
            is RestResult.Failure -> error(res.message)
        }
    }

    override suspend fun toggleSkill(name: String, enabled: Boolean): Result<Unit> = runCatching {
        val node = requireNode()
        val secret = credentialVault.getSecret(node.id)
        when (val res = restClient.toggleSkill(node, secret, name, enabled)) {
            is RestResult.Success -> {
                _skills.update { list -> list.map { if (it.name == name) it.copy(enabled = enabled) else it } }
            }
            is RestResult.Unauthorized -> error(res.message)
            is RestResult.NotFound -> error(res.message)
            is RestResult.Failure -> error(res.message)
        }
    }

    override suspend fun lockSkill(name: String, locked: Boolean): Result<Unit> = runCatching {
        val node = requireNode()
        val secret = credentialVault.getSecret(node.id)
        when (val res = restClient.lockSkill(node, secret, name, locked)) {
            is RestResult.Success -> {
                _skills.update { list -> list.map { if (it.name == name) it.copy(locked = locked) else it } }
            }
            is RestResult.Unauthorized -> error(res.message)
            is RestResult.NotFound -> error(res.message)
            is RestResult.Failure -> error(res.message)
        }
    }

    override suspend fun refreshMemory(): Result<MemoryOverview> = runCatching {
        val node = requireNode()
        val secret = credentialVault.getSecret(node.id)
        when (val res = restClient.fetchMemoryOverview(node, secret, currentProfile)) {
            is RestResult.Success -> {
                _memoryOverview.value = res.value
                res.value
            }
            is RestResult.Unauthorized -> error(res.message)
            is RestResult.NotFound -> error(res.message)
            is RestResult.Failure -> error(res.message)
        }
    }

    override suspend fun updateMemoryDocument(kind: MemoryKind, content: String): Result<Unit> = runCatching {
        val node = requireNode()
        val secret = credentialVault.getSecret(node.id)
        when (kind) {
            MemoryKind.SOUL -> {
                when (val res = restClient.saveSoulDocument(node, secret, currentProfile, content)) {
                    is RestResult.Success -> refreshMemory()
                    is RestResult.Unauthorized -> error(res.message)
                    is RestResult.NotFound -> error(res.message)
                    is RestResult.Failure -> error(res.message)
                }
            }
            MemoryKind.MEMORY, MemoryKind.USER -> {
                val targetDoc = _memoryOverview.value.documents.firstOrNull { it.kind == kind }
                    ?: error("Memory document $kind not loaded")
                wsClient.callRpc(
                    method = "learning.edit",
                    params = buildJsonObject {
                        put("id", targetDoc.id)
                        put("content", content)
                    },
                )
                refreshMemory()
            }
        }
    }

    override suspend fun refreshMcpServers(): Result<List<McpServerInfo>> = runCatching {
        val node = requireNode()
        val secret = credentialVault.getSecret(node.id)
        when (val res = restClient.listMcpServers(node, secret, currentProfile)) {
            is RestResult.Success -> {
                _mcpServers.value = res.value
                res.value
            }
            is RestResult.Unauthorized -> error(res.message)
            is RestResult.NotFound -> error(res.message)
            is RestResult.Failure -> error(res.message)
        }
    }

    override suspend fun setMcpServerEnabled(name: String, enabled: Boolean): Result<Unit> = runCatching {
        val node = requireNode()
        val secret = credentialVault.getSecret(node.id)
        when (val res = restClient.setMcpServerEnabled(node, secret, name, enabled)) {
            is RestResult.Success -> refreshMcpServers()
            is RestResult.Unauthorized -> error(res.message)
            is RestResult.NotFound -> error(res.message)
            is RestResult.Failure -> error(res.message)
        }
    }

    override suspend fun setMcpToolEnabled(
        serverName: String,
        toolName: String,
        enabled: Boolean,
    ): Result<Unit> = runCatching {
        val node = requireNode()
        val secret = credentialVault.getSecret(node.id)
        val server = _mcpServers.value.firstOrNull { it.name == serverName }
            ?: error("Unknown MCP server: $serverName")
        val updatedTools = server.tools.map { tool ->
            if (tool.name == toolName) tool.copy(enabled = enabled) else tool
        }
        val include = updatedTools.filter { it.enabled }.map { it.name }
        val exclude = updatedTools.filterNot { it.enabled }.map { it.name }
        when (val res = restClient.setMcpToolFilters(node, secret, serverName, include, exclude)) {
            is RestResult.Success -> refreshMcpServers()
            is RestResult.Unauthorized -> error(res.message)
            is RestResult.NotFound -> error(res.message)
            is RestResult.Failure -> error(res.message)
        }
    }

    override suspend fun testMcpServer(name: String): Result<String> = runCatching {
        val node = requireNode()
        val secret = credentialVault.getSecret(node.id)
        when (val res = restClient.testMcpServer(node, secret, name)) {
            is RestResult.Success -> {
                refreshMcpServers()
                if (res.value.bool("oauth_needed") == true) {
                    "OAuth authorization required"
                } else {
                    "Probe passed"
                }
            }
            is RestResult.Unauthorized -> error(res.message)
            is RestResult.NotFound -> error(res.message)
            is RestResult.Failure -> error(res.message)
        }
    }

    override suspend fun openTerminal(
        cols: Int,
        rows: Int,
        cwd: String?,
    ): Result<TerminalTransportMode> = runCatching {
        val node = requireNode()
        val secret = credentialVault.getSecret(node.id)
        when (val ticket = restClient.mintHostTerminalTicket(node, secret)) {
            is HostTerminalTicketResult.Ticket -> {
                _terminalMode.value = TerminalTransportMode.HOST_PTY
                hostTerminalClient.connectWithTicket(
                    node = node,
                    ticket = ticket.ticket,
                    cols = cols,
                    rows = rows,
                    cwd = cwd,
                    profile = currentProfile,
                )
                TerminalTransportMode.HOST_PTY
            }

            is HostTerminalTicketResult.Unsupported404 -> {
                _terminalMode.value = TerminalTransportMode.RPC_FALLBACK
                appendTerminalText("[Fallback] /api/host-terminal unavailable (HTTP 404); using WS shell.exec + process.list.\n")
                refreshProcesses()
                TerminalTransportMode.RPC_FALLBACK
            }

            is HostTerminalTicketResult.Unauthorized -> error(ticket.message)
            is HostTerminalTicketResult.Failure -> {
                _terminalMode.value = TerminalTransportMode.RPC_FALLBACK
                appendTerminalText("[Fallback] Host PTY unavailable (${ticket.message}); using WS shell.exec.\n")
                TerminalTransportMode.RPC_FALLBACK
            }
        }
    }

    override suspend fun sendTerminalInput(text: String): Result<Unit> = runCatching {
        if (_terminalMode.value == TerminalTransportMode.HOST_PTY && hostTerminalClient.isConnected.value) {
            check(hostTerminalClient.sendInput(text)) { "Host PTY WebSocket not connected" }
        } else {
            val cleaned = text.trimEnd('\r', '\n')
            if (cleaned.isNotEmpty()) {
                val sid = _activeSessionId.value
                val res = wsClient.callRpc(
                    method = "shell.exec",
                    params = buildJsonObject {
                        put("command", cleaned)
                        if (sid != null) put("session_id", sid)
                        put("profile", currentProfile)
                    },
                ) as? JsonObject ?: JsonObject(emptyMap())
                val stdout = res.str("stdout").orEmpty()
                val stderr = res.str("stderr").orEmpty()
                val code = res["code"]?.let { (it as? JsonPrimitive)?.intOrNull } ?: 0
                appendTerminalText("$ $cleaned\n$stdout${if (stderr.isNotEmpty()) "[stderr]\n$stderr" else ""}\n[exit=$code]\n")
            }
        }
    }

    override suspend fun sendTerminalCtrlC(): Result<Unit> = runCatching {
        if (_terminalMode.value == TerminalTransportMode.HOST_PTY && hostTerminalClient.isConnected.value) {
            hostTerminalClient.sendCtrlC()
        } else {
            val running = _terminalProcesses.value.firstOrNull { it.running }
            if (running != null) {
                killProcess(running.processId)
            }
        }
    }

    override suspend fun resizeTerminal(cols: Int, rows: Int): Result<Unit> = runCatching {
        if (_terminalMode.value == TerminalTransportMode.HOST_PTY && hostTerminalClient.isConnected.value) {
            hostTerminalClient.resize(cols, rows)
        }
    }

    override suspend fun refreshProcesses(): Result<List<TerminalProcessEntry>> = runCatching {
        val sid = _activeSessionId.value ?: return@runCatching emptyList()
        val res = wsClient.callRpc(
            method = "process.list",
            params = buildJsonObject {
                put("session_id", sid)
                put("profile", currentProfile)
            },
        ) as? JsonObject ?: JsonObject(emptyMap())
        val entries = (res["processes"] as? JsonArray).orEmpty().mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            TerminalProcessEntry(
                processId = obj.str("process_id") ?: obj.str("id") ?: return@mapNotNull null,
                command = obj.str("command").orEmpty(),
                running = obj.bool("running") ?: true,
                exitCode = obj["exit_code"]?.let { (it as? JsonPrimitive)?.intOrNull },
            )
        }
        _terminalProcesses.value = entries
        entries
    }

    override suspend fun killProcess(processId: String): Result<Unit> = runCatching {
        val sid = _activeSessionId.value ?: error("No active session for process.kill")
        wsClient.callRpc(
            method = "process.kill",
            params = buildJsonObject {
                put("session_id", sid)
                put("process_id", processId)
                put("profile", currentProfile)
            },
        )
        refreshProcesses().getOrThrow()
    }.map { }

    override suspend fun runDiagnostics(node: GatewayNodeConfig): ConnectionDiagnostics {
        val secret = credentialVault.getSecret(node.id)
        val baseDiag = restClient.probeHttpDiagnostics(node, secret)
        val wsState = wsClient.connectionState.value
        val wsStep = when (wsState) {
            is ConnectionState.Ready -> DiagnosticStep(
                id = "ws_gateway",
                title = "WS /api/ws Handshake",
                status = DiagnosticStepStatus.PASSED,
                latencyMs = wsState.rttMs,
                detail = "Ready (version=${wsState.serverVersion ?: "unknown"}, authority=${wsState.sessionAuthority})",
            )
            is ConnectionState.AuthRequired -> DiagnosticStep(
                id = "ws_gateway",
                title = "WS /api/ws Handshake",
                status = DiagnosticStepStatus.FAILED,
                httpOrCloseCode = wsState.closeCode,
                detail = wsState.reason,
            )
            is ConnectionState.Reconnecting -> DiagnosticStep(
                id = "ws_gateway",
                title = "WS /api/ws Handshake",
                status = DiagnosticStepStatus.FAILED,
                detail = "Reconnecting attempt ${wsState.attempt}: ${wsState.lastError.orEmpty()}",
            )
            else -> DiagnosticStep(
                id = "ws_gateway",
                title = "WS /api/ws Handshake",
                status = DiagnosticStepStatus.PENDING,
                detail = wsState.javaClass.simpleName,
            )
        }
        return baseDiag.copy(steps = baseDiag.steps + wsStep)
    }

    private suspend fun refreshCommandsCatalog() {
        runCatching {
            val res = wsClient.callRpc(
                method = "commands.catalog",
                params = buildJsonObject { put("profile", currentProfile) },
            ) as? JsonObject ?: return
            val seen = LinkedHashMap<String, SlashCommandItem>()

            fun addCommand(name: String, description: String, category: String, kind: String) {
                val cleanName = if (name.startsWith("/")) name else "/$name"
                if (cleanName.length <= 1 || seen.containsKey(cleanName)) return
                seen[cleanName] = SlashCommandItem(
                    name = cleanName,
                    display = cleanName,
                    description = description,
                    category = category,
                    kind = kind,
                )
            }

            (res["categories"] as? JsonArray).orEmpty().forEach { catElem ->
                val catObj = catElem as? JsonObject ?: return@forEach
                val categoryName = catObj.str("name") ?: "general"
                (catObj["pairs"] as? JsonArray).orEmpty().forEach { pairElem ->
                    val pair = pairElem as? JsonArray ?: return@forEach
                    val cmd = (pair.getOrNull(0) as? JsonPrimitive)?.contentOrNull ?: return@forEach
                    val desc = (pair.getOrNull(1) as? JsonPrimitive)?.contentOrNull.orEmpty()
                    addCommand(cmd, desc, categoryName, "command")
                }
            }

            (res["pairs"] as? JsonArray).orEmpty().forEach { pairElem ->
                val pair = pairElem as? JsonArray ?: return@forEach
                val cmd = (pair.getOrNull(0) as? JsonPrimitive)?.contentOrNull ?: return@forEach
                val desc = (pair.getOrNull(1) as? JsonPrimitive)?.contentOrNull.orEmpty()
                addCommand(cmd, desc, "general", "command")
            }

            (res["plugin_commands"] as? JsonObject)?.forEach { (cmd, descElem) ->
                val desc = (descElem as? JsonPrimitive)?.contentOrNull.orEmpty()
                addCommand(cmd, desc, "plugin", "plugin")
            }

            (res["skills"] as? JsonObject)?.forEach { (skillName, _) ->
                addCommand(skillName, "Invoke skill /$skillName", "skills", "skill")
            }

            (res["commands"] as? JsonArray).orEmpty().forEach { elem ->
                val obj = elem as? JsonObject ?: return@forEach
                val name = obj.str("name") ?: return@forEach
                addCommand(
                    name = name,
                    description = obj.str("description").orEmpty(),
                    category = obj.str("category") ?: "general",
                    kind = obj.str("kind") ?: "command",
                )
            }

            addCommand(
                name = "/yolo",
                description = "Toggle YOLO auto-approve for this session or globally",
                category = "safety",
                kind = "command",
            )
            addCommand(
                name = "/approvals",
                description = "Show or set global approval mode (manual | smart | off)",
                category = "safety",
                kind = "command",
            )

            if (seen.isNotEmpty()) {
                _slashCommands.value = seen.values.toList()
            }
        }.getOrElse { }
    }

    private fun handleInboundEvent(event: InboundFrame.Event) {
        val beforeApprovalKeys = activeApprovalKeys()
        val canonicalAdded = approvalStateMachine.onCanonicalApprovalEvent(event)
        if (canonicalAdded != null && canonicalAdded.key !in beforeApprovalKeys) {
            _notificationEvents.tryEmit(HermesNotificationEvent.ApprovalRequested(canonicalAdded))
        }

        val sid = event.sessionId
            ?: event.payload.str("session_id")
            ?: event.payload.str("stored_session_id")
            ?: _activeSessionId.value
        val eventGen = event.executionGeneration ?: event.payload.long("execution_generation")
        val eventRev = event.payload.long("revision")

        if (!sid.isNullOrBlank() && (eventGen != null || eventRev != null)) {
            if (eventGen != null) {
                val suppressedGen = interruptedGenerationBySession[sid]
                if (suppressedGen != null && eventGen > suppressedGen) {
                    clearInterruptSuppression(sid)
                }
            }
            updateSessionFences(sessionId = sid, generation = eventGen, revision = eventRev)
        }

        when (event.type) {
            "sessions.changed" -> {
                inboxRefreshDebounceJob?.cancel()
                inboxRefreshDebounceJob = scopedScope?.launch {
                    delay(1_500L)
                    refreshSessions()
                    refreshInbox()
                }
            }

            "session.title" -> {
                val targetSid = event.payload.str("session_id") ?: sid
                val newTitle = event.payload.str("title")
                if (!targetSid.isNullOrBlank() && !newTitle.isNullOrBlank()) {
                    _sessions.update { list ->
                        list.map { if (it.sessionId == targetSid) it.copy(title = newTitle) else it }
                    }
                }
            }

            "session.info" -> {
                val infoApprovalMode = ApprovalMode.fromWire(event.payload.str("approval_mode"))
                if (infoApprovalMode != null) {
                    _approvalMode.value = infoApprovalMode
                }
                val targetSid = event.payload.str("session_id")
                    ?: event.payload.str("stored_session_id")
                    ?: sid
                val infoYolo = event.payload.bool("yolo")
                val infoTitle = event.payload.str("title")
                val infoModel = event.payload.str("model")
                val infoProvider = event.payload.str("provider")
                val infoRunning = event.payload.bool("running")
                if (!targetSid.isNullOrBlank()) {
                    val suppressedGen = interruptedGenerationBySession[targetSid]
                    val effectiveRunning = if (
                        infoRunning == true &&
                        suppressedGen != null &&
                        (eventGen == null || eventGen <= suppressedGen)
                    ) {
                        null
                    } else {
                        infoRunning
                    }
                    _sessions.update { list ->
                        list.map { session ->
                            if (session.sessionId == targetSid) {
                                session.copy(
                                    yolo = infoYolo
                                        ?: if (infoApprovalMode == ApprovalMode.OFF) true else session.yolo,
                                    title = infoTitle?.takeIf { it.isNotBlank() } ?: session.title,
                                    model = infoModel?.takeIf { it.isNotBlank() } ?: session.model,
                                    provider = infoProvider?.takeIf { it.isNotBlank() } ?: session.provider,
                                    running = effectiveRunning ?: session.running,
                                    executionGeneration = if (eventGen != null) {
                                        maxOf(session.executionGeneration, eventGen)
                                    } else {
                                        session.executionGeneration
                                    },
                                    revision = if (eventRev != null) {
                                        maxOf(session.revision, eventRev)
                                    } else {
                                        session.revision
                                    },
                                )
                            } else {
                                session
                            }
                        }
                    }
                }
            }

            "error" -> if (sid != null) {
                wsClient.isTurnActive = false
                setSessionRunning(sid, false)
                approvalStateMachine.reconcileCompletedTurnApprovals(sid, eventGen)
                val errMsg = event.payload.str("message") ?: "Gateway session error"
                val activeTurnId = latestStreamingTurnId(sid)
                if (activeTurnId != null) {
                    updateStreamingAssistant(sid, activeTurnId) { msg ->
                        msg.copy(
                            status = MessageStatus.ERROR,
                            errorMessage = errMsg,
                        )
                    }
                } else {
                    appendMessage(
                        sid,
                        ChatMessage(
                            id = "err-${UUID.randomUUID()}",
                            sessionId = sid,
                            role = ChatRole.ASSISTANT,
                            content = "",
                            status = MessageStatus.ERROR,
                            errorMessage = errMsg,
                            createdAtEpochMs = nowMs(),
                        ),
                    )
                }
                _notificationEvents.tryEmit(
                    HermesNotificationEvent.TurnFailed(
                        sessionId = sid,
                        sessionTitle = resolveSessionTitle(sid),
                        errorMessage = errMsg,
                    ),
                )
            }

            "agent.terminal.output" -> {
                val chunk = event.payload.str("chunk").orEmpty()
                if (chunk.isNotEmpty()) appendTerminalText(chunk)
            }

            "terminal.close" -> {
                val pid = event.payload.str("process_id").orEmpty()
                appendTerminalText("\n[Process $pid exited]\n")
            }

            "message.start" -> if (sid != null) {
                val suppressedGen = interruptedGenerationBySession[sid]
                if (eventGen != null && suppressedGen != null && eventGen <= suppressedGen) {
                    return
                }
                clearInterruptSuppression(sid)
                setSessionRunning(sid, true)
                val turnId = event.payload.str("turn_id")
                    ?: latestEmptyPendingTurnId(sid)
                    ?: "turn-pending-${nowMs()}"
                if (!turnAccumulators.containsKey(turnId)) {
                    turnAccumulators[turnId] = TurnSegmentAccumulator(turnId)
                }
                ensureStreamingAssistantMessage(sid, turnId)
            }

            "message.delta" -> if (sid != null) {
                val rawTurnId = event.payload.str("turn_id")
                if (isEventSuppressedByInterrupt(sid, rawTurnId, eventGen)) return
                val resolvedTurnId = if (!rawTurnId.isNullOrBlank()) {
                    rebindPendingTurnIfNeeded(sid, rawTurnId)
                    rawTurnId
                } else {
                    latestStreamingTurnId(sid) ?: "turn-pending-${nowMs()}"
                }
                val parsed = TurnSegmentAccumulator.parseDeltaEvent(event)
                val acc = turnAccumulators.getOrPut(resolvedTurnId) { TurnSegmentAccumulator(resolvedTurnId) }
                val updatedText = acc.applyDelta(parsed.text, parsed.segment, parsed.offset)
                updateStreamingAssistant(sid, resolvedTurnId) { msg ->
                    msg.copy(content = updatedText)
                }
            }

            "reasoning.delta", "thinking.delta", "reasoning.available" -> if (sid != null) {
                val rawTurnId = event.payload.str("turn_id")
                if (isEventSuppressedByInterrupt(sid, rawTurnId, eventGen)) return
                val turnId = if (!rawTurnId.isNullOrBlank()) {
                    rebindPendingTurnIfNeeded(sid, rawTurnId)
                    rawTurnId
                } else {
                    latestStreamingTurnId(sid) ?: "turn-pending-${nowMs()}"
                }
                val deltaText = event.payload.str("text").orEmpty()
                val acc = turnAccumulators.getOrPut(turnId) { TurnSegmentAccumulator(turnId) }
                val updatedReasoning = acc.appendReasoning(deltaText)
                updateStreamingAssistant(sid, turnId) { msg ->
                    msg.copy(reasoningText = updatedReasoning)
                }
            }

            "message.interim" -> if (sid != null) {
                val rawTurnId = event.payload.str("turn_id")
                if (isEventSuppressedByInterrupt(sid, rawTurnId, eventGen)) return
                val turnId = if (!rawTurnId.isNullOrBlank()) {
                    rebindPendingTurnIfNeeded(sid, rawTurnId)
                    rawTurnId
                } else {
                    latestStreamingTurnId(sid) ?: "turn-pending-${nowMs()}"
                }
                val acc = turnAccumulators.getOrPut(turnId) { TurnSegmentAccumulator(turnId) }
                val updatedText = acc.sealInterim(
                    text = event.payload.str("text"),
                    alreadyStreamed = event.payload.bool("already_streamed") ?: true,
                    segment = (event.payload["segment"] as? JsonPrimitive)?.intOrNull,
                )
                updateStreamingAssistant(sid, turnId) { msg ->
                    msg.copy(content = updatedText)
                }
            }

            "tool.generating", "tool.start", "tool.progress", "tool.complete", "tool.output_risk" -> if (sid != null) {
                val rawTurnId = event.payload.str("turn_id")
                if (isEventSuppressedByInterrupt(sid, rawTurnId, eventGen)) return
                val turnId = if (!rawTurnId.isNullOrBlank()) {
                    rebindPendingTurnIfNeeded(sid, rawTurnId)
                    rawTurnId
                } else {
                    latestStreamingTurnId(sid) ?: "turn-pending-${nowMs()}"
                }
                applyToolEvent(sid, turnId, event)
            }

            "message.complete" -> if (sid != null) {
                wsClient.isTurnActive = false
                setSessionRunning(sid, false)
                approvalStateMachine.reconcileCompletedTurnApprovals(sid, eventGen)
                val rawTurnId = event.payload.str("turn_id")
                val turnId = if (!rawTurnId.isNullOrBlank()) {
                    rebindPendingTurnIfNeeded(sid, rawTurnId, includeInterrupted = true)
                    rawTurnId
                } else {
                    latestStreamingTurnId(sid) ?: lastInterruptedTurnIdBySession.remove(sid) ?: "turn-default"
                }
                val wasLocallyInterrupted = interruptedTurnIdsBySession[sid]?.remove(turnId) == true
                if (lastInterruptedTurnIdBySession[sid] == turnId) {
                    lastInterruptedTurnIdBySession.remove(sid)
                }
                val suppressedByGen = eventGen != null &&
                    interruptedGenerationBySession[sid]?.let { eventGen <= it } == true
                val acc = turnAccumulators.remove(turnId) ?: TurnSegmentAccumulator(turnId)
                val finalContent = acc.applyComplete(
                    finalText = event.payload.str("text"),
                    reasoning = event.payload.str("reasoning"),
                )
                val rawStatus = event.payload.str("status") ?: "complete"
                val finalStatus = when {
                    rawStatus == "error" -> MessageStatus.ERROR
                    rawStatus == "interrupted" || wasLocallyInterrupted || suppressedByGen -> MessageStatus.INTERRUPTED
                    else -> MessageStatus.COMPLETE
                }
                val hasExistingTurnMsg = _messagesBySession.value[sid]
                    ?.any { it.turnId == turnId && it.role == ChatRole.ASSISTANT } == true
                if (suppressedByGen && !wasLocallyInterrupted && !hasExistingTurnMsg && finalContent.isBlank()) {
                    return
                }
                val usageObj = event.payload["usage"] as? JsonObject
                val usage = usageObj?.let {
                    TokenUsage(
                        inputTokens = it.int("input") ?: it.int("input_tokens") ?: it.int("prompt") ?: 0,
                        outputTokens = it.int("output") ?: it.int("output_tokens") ?: it.int("completion") ?: 0,
                        reasoningTokens = it.int("reasoning") ?: it.int("reasoning_tokens") ?: 0,
                        cachedInputTokens = it.int("cache_read") ?: it.int("cached_input_tokens") ?: 0,
                    )
                }
                var resolvedReplyPreview = finalContent
                val errorReason = event.payload.str("error") ?: event.payload.str("failure_reason")
                updateStreamingAssistant(sid, turnId) { msg ->
                    val cleanedTools = msg.toolCalls.filterNot { it.status == ToolCallStatus.GENERATING }
                    val mergedContent = finalContent.ifEmpty { msg.content }
                    resolvedReplyPreview = mergedContent
                    msg.copy(
                        content = mergedContent,
                        reasoningText = acc.renderedReasoning().ifEmpty { msg.reasoningText },
                        toolCalls = cleanedTools,
                        status = finalStatus,
                        usage = usage ?: msg.usage,
                        errorMessage = errorReason,
                    )
                }
                val sessionTitle = resolveSessionTitle(sid)
                when (finalStatus) {
                    MessageStatus.COMPLETE -> {
                        _notificationEvents.tryEmit(
                            HermesNotificationEvent.TurnCompleted(
                                sessionId = sid,
                                sessionTitle = sessionTitle,
                                replyPreview = resolvedReplyPreview,
                            ),
                        )
                    }
                    MessageStatus.ERROR -> {
                        _notificationEvents.tryEmit(
                            HermesNotificationEvent.TurnFailed(
                                sessionId = sid,
                                sessionTitle = sessionTitle,
                                errorMessage = errorReason ?: "Turn failed",
                            ),
                        )
                    }
                    MessageStatus.STREAMING,
                    MessageStatus.INTERRUPTED,
                    -> Unit
                }
            }

            "session.replay_gap" -> if (sid != null) {
                _sessions.update { list ->
                    list.map { if (it.sessionId == sid) it.copy(replayGapDetected = true) else it }
                }
            }
        }
    }

    private fun applyToolEvent(sessionId: String, turnId: String, event: InboundFrame.Event) {
        val payload = event.payload
        val explicitToolId = payload.str("tool_id")
        val name = payload.str("name") ?: explicitToolId ?: return
        updateStreamingAssistant(sessionId, turnId) { msg ->
            val currentTools = msg.toolCalls.toMutableList()
            val directIndex = if (explicitToolId != null) {
                currentTools.indexOfFirst { it.toolId == explicitToolId }
            } else {
                -1
            }
            val generatingIndex = currentTools.indexOfLast {
                it.status == ToolCallStatus.GENERATING && it.name == name
            }
            val runningSyntheticIndex = if (explicitToolId == null) {
                currentTools.indexOfLast {
                    it.status == ToolCallStatus.RUNNING &&
                        it.name == name &&
                        (it.toolId == name || it.toolId.startsWith("tool-live-"))
                }
            } else {
                -1
            }

            val index = when {
                directIndex >= 0 -> directIndex
                event.type == "tool.generating" && generatingIndex >= 0 -> generatingIndex
                event.type != "tool.generating" && generatingIndex >= 0 -> generatingIndex
                runningSyntheticIndex >= 0 -> runningSyntheticIndex
                else -> -1
            }

            val assignedToolId = explicitToolId
                ?: if (event.type == "tool.generating") {
                    name
                } else {
                    "tool-live-$name-${currentTools.size}"
                }

            val base = if (index >= 0) {
                currentTools[index].let { existing ->
                    if (explicitToolId != null && existing.toolId != explicitToolId) {
                        existing.copy(toolId = explicitToolId)
                    } else {
                        existing
                    }
                }
            } else {
                ToolCallStep(toolId = assignedToolId, name = name)
            }

            val updated = when (event.type) {
                "tool.generating" -> base.copy(status = ToolCallStatus.GENERATING)
                "tool.start" -> {
                    val formattedArgs = ToolPayloadFormatter.formatArgs(
                        toolName = name,
                        argsElement = payload["args"] ?: payload["arguments"] ?: payload["input"],
                        fallbackArgsText = payload.str("args_text") ?: payload.str("preview"),
                        fallbackContext = payload.str("context"),
                    )
                    base.copy(
                        status = ToolCallStatus.RUNNING,
                        context = formattedArgs.contextPreview ?: base.context,
                        argsPreview = formattedArgs.argsPreview.ifBlank { base.argsPreview },
                    )
                }
                "tool.progress" -> base.copy(
                    status = ToolCallStatus.RUNNING,
                    progressPercent = (payload["percent"] as? JsonPrimitive)?.intOrNull,
                    progressMessage = payload.str("message"),
                )
                "tool.complete" -> {
                    val formattedArgs = ToolPayloadFormatter.formatArgs(
                        toolName = name,
                        argsElement = payload["args"] ?: payload["arguments"],
                        fallbackArgsText = payload.str("args_text") ?: payload.str("preview"),
                        fallbackContext = payload.str("context"),
                    )
                    val formattedResult = ToolPayloadFormatter.formatResult(
                        toolName = name,
                        resultElement = payload["result"],
                        rawContentText = payload.str("result_text"),
                        explicitSummary = payload.str("summary"),
                        explicitIsError = payload.bool("is_error") == true,
                    )
                    base.copy(
                        status = if (formattedResult.isError) ToolCallStatus.FAILED else ToolCallStatus.COMPLETED,
                        progressPercent = 100,
                        context = base.context?.takeIf { it.isNotBlank() } ?: formattedArgs.contextPreview,
                        argsPreview = base.argsPreview.ifBlank { formattedArgs.argsPreview },
                        durationSeconds = payload["duration_s"]?.let { (it as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() },
                        resultSummary = formattedResult.summary ?: base.resultSummary,
                        outputText = formattedResult.outputText ?: base.outputText,
                        inlineDiff = payload.str("inline_diff") ?: base.inlineDiff,
                    )
                }
                "tool.output_risk" -> base.copy(
                    riskRedacted = payload.bool("redacted") ?: true,
                )
                else -> base
            }
            if (index >= 0) currentTools[index] = updated else currentTools.add(updated)
            msg.copy(toolCalls = currentTools)
        }
    }

    private fun parseSessionListItems(result: JsonObject?): List<SessionSummary> {
        if (result == null) return emptyList()
        return (result["sessions"] as? JsonArray).orEmpty().mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val sid = obj.str("session_id") ?: return@mapNotNull null
            val rawTitle = obj.str("title").orEmpty()
            val preview = obj.str("preview").orEmpty().ifBlank { obj.str("last_reply").orEmpty() }
            val activeSeconds = obj.double("last_active_at") ?: obj.double("started_at")
            val updatedAtMs = activeSeconds?.let { (it * 1_000.0).toLong() } ?: 0L
            SessionSummary(
                sessionId = sid,
                title = rawTitle.ifBlank { preview.take(48).ifBlank { sid } },
                profile = obj.str("profile") ?: currentProfile,
                source = obj.str("source") ?: "gui",
                running = obj.bool("running") ?: false,
                unread = obj.bool("unread") ?: false,
                revision = obj.long("revision") ?: 0L,
                executionGeneration = obj.long("execution_generation") ?: 0L,
                model = obj.str("model"),
                provider = obj.str("provider"),
                updatedAtEpochMs = updatedAtMs,
                lastPreview = preview,
                pinned = obj.bool("pinned") ?: false,
            )
        }
    }

    private fun parseSessionSnapshot(
        res: JsonObject,
        fallbackTitle: String,
        existing: SessionSummary? = null,
    ): SessionSummary {
        val sid = res.str("session_id") ?: error("Missing session_id in snapshot")
        val info = res["info"] as? JsonObject
        val title = info?.str("title")?.takeIf { it.isNotBlank() }
            ?: res.str("title")?.takeIf { it.isNotBlank() }
            ?: fallbackTitle
        val preview = info?.str("preview")?.takeIf { it.isNotBlank() }
            ?: res.str("preview")?.takeIf { it.isNotBlank() }
            ?: existing?.lastPreview.orEmpty()
        val lastActiveSeconds = info?.double("last_active_at") ?: info?.double("started_at")
        val snapshotUpdatedAt = lastActiveSeconds?.let { (it * 1_000.0).toLong() } ?: 0L
        return SessionSummary(
            sessionId = sid,
            title = title,
            profile = info?.str("profile_name")?.takeIf { it.isNotBlank() }
                ?: res.str("profile")
                ?: existing?.profile
                ?: currentProfile,
            source = info?.str("source") ?: res.str("source") ?: existing?.source ?: "gui",
            running = res.bool("running") ?: info?.bool("running") ?: false,
            unread = existing?.unread ?: false,
            revision = res.long("revision") ?: existing?.revision ?: 0L,
            executionGeneration = res.long("execution_generation") ?: existing?.executionGeneration ?: 0L,
            subscriptionId = res.str("subscription_id"),
            model = info?.str("model")?.takeIf { it.isNotBlank() } ?: res.str("model") ?: existing?.model,
            provider = info?.str("provider")?.takeIf { it.isNotBlank() } ?: res.str("provider") ?: existing?.provider,
            updatedAtEpochMs = maxOf(snapshotUpdatedAt, existing?.updatedAtEpochMs ?: 0L),
            lastPreview = preview,
            pinned = info?.bool("pinned") ?: res.bool("pinned") ?: existing?.pinned ?: false,
            yolo = info?.bool("yolo")
                ?: res.bool("yolo")
                ?: existing?.yolo
                ?: (_approvalMode.value == ApprovalMode.OFF),
        )
    }

    private fun updateApprovalModeFromSnapshot(res: JsonObject) {
        val info = res["info"] as? JsonObject
        val mode = ApprovalMode.fromWire(info?.str("approval_mode") ?: res.str("approval_mode")) ?: return
        _approvalMode.value = mode
    }

    private fun parseBooleanWord(raw: String?): Boolean? = when (raw?.trim()?.lowercase()) {
        "1", "true", "on", "yes", "enable", "enabled" -> true
        "0", "false", "off", "no", "disable", "disabled" -> false
        else -> null
    }

    private fun updateStreamWatermarkFromSnapshot(sessionId: String, res: JsonObject) {
        streamAssembler.updateSessionWatermark(
            sessionId = sessionId,
            seq = res.long("last_sequence"),
            replayEpoch = res.str("replay_epoch"),
        )
    }

    private data class RawToolCallMeta(
        val name: String?,
        val argsElement: JsonElement?,
    )

    private data class TranscriptEnrichmentMaps(
        val rawToolMetaByCallId: Map<String, ArrayDeque<RawToolCallMeta>>,
        val rawToolContentByCallId: Map<String, ArrayDeque<String>>,
        val rawToolContentByName: Map<String, ArrayDeque<String>>,
        val rawInlineDiffByCallId: Map<String, ArrayDeque<String>>,
    )

    private fun hydrateSnapshotMessages(
        sessionId: String,
        res: JsonObject,
        snapshotRunning: Boolean = false,
    ) {
        val omitted = res.bool("messages_omitted") ?: false
        val existing = _messagesBySession.value[sessionId].orEmpty()
        if (omitted && existing.isNotEmpty()) {
            return
        }
        val displayRows = res["display_messages"] as? JsonArray
        val rawRows = res["messages"] as? JsonArray
        val rows = displayRows ?: rawRows ?: return
        val enrichment = buildTranscriptEnrichment(rawRows ?: displayRows)
        val parsed = parseTranscriptMessages(sessionId, rows, enrichment)

        val hasInFlightLocal = existing.any { it.status == MessageStatus.STREAMING || it.id.startsWith("u-") }
        if (parsed.isEmpty() && existing.isNotEmpty() && hasInFlightLocal) {
            return
        }

        val merged = if (snapshotRunning && existing.isNotEmpty()) {
            val tail = mutableListOf<ChatMessage>()
            val last = existing.lastOrNull()
            if (last != null && last.role == ChatRole.ASSISTANT && last.status == MessageStatus.STREAMING) {
                val prevUser = existing.dropLast(1).lastOrNull()
                if (prevUser != null && prevUser.role == ChatRole.USER && prevUser.id.startsWith("u-")) {
                    val lastParsedUser = parsed.lastOrNull { it.role == ChatRole.USER }
                    if (lastParsedUser?.content?.trim() != prevUser.content.trim()) {
                        tail += prevUser
                    }
                }
                tail += last
            }
            val parsedIds = parsed.mapTo(HashSet()) { it.id }
            val parsedTurnIds = parsed.mapNotNullTo(HashSet()) { it.turnId }
            val filteredTail = tail.filter { candidate ->
                candidate.id !in parsedIds && (candidate.turnId == null || candidate.turnId !in parsedTurnIds)
            }
            parsed + filteredTail
        } else {
            parsed
        }

        if (!omitted || merged.isNotEmpty()) {
            _messagesBySession.update { map -> map + (sessionId to merged) }
        }
    }

    private fun buildTranscriptEnrichment(rawRows: JsonArray?): TranscriptEnrichmentMaps {
        val rawToolMetaByCallId = LinkedHashMap<String, ArrayDeque<RawToolCallMeta>>()
        val rawToolContentByCallId = LinkedHashMap<String, ArrayDeque<String>>()
        val rawToolContentByName = LinkedHashMap<String, ArrayDeque<String>>()
        val rawInlineDiffByCallId = LinkedHashMap<String, ArrayDeque<String>>()

        rawRows.orEmpty().forEach { elem ->
            val obj = elem as? JsonObject ?: return@forEach
            when (obj.str("role")) {
                "assistant" -> {
                    (obj["tool_calls"] as? JsonArray).orEmpty().forEach { callElem ->
                        val callObj = callElem as? JsonObject ?: return@forEach
                        val fnObj = callObj["function"] as? JsonObject
                        val callId = callObj.str("id") ?: callObj.str("tool_call_id") ?: return@forEach
                        val callName = callObj.str("name") ?: callObj.str("tool_name") ?: fnObj?.str("name")
                        val argsEl = callObj["args"]
                            ?: callObj["arguments"]
                            ?: fnObj?.get("arguments")
                            ?: callObj["input"]
                        rawToolMetaByCallId.getOrPut(callId) { ArrayDeque() }
                            .addLast(RawToolCallMeta(name = callName, argsElement = argsEl))
                    }
                }

                "tool" -> {
                    val callId = obj.str("tool_call_id")
                    val toolName = obj.str("tool_name") ?: obj.str("name")
                    val content = extractTranscriptText(obj)
                    if (content.isNotBlank()) {
                        if (!callId.isNullOrBlank()) {
                            rawToolContentByCallId.getOrPut(callId) { ArrayDeque() }.addLast(content)
                        }
                        if (!toolName.isNullOrBlank()) {
                            rawToolContentByName.getOrPut(toolName) { ArrayDeque() }.addLast(content)
                        }
                    }
                    val inlineDiff = extractToolInlineDiff(obj)
                    if (!callId.isNullOrBlank() && !inlineDiff.isNullOrBlank()) {
                        rawInlineDiffByCallId.getOrPut(callId) { ArrayDeque() }.addLast(inlineDiff)
                    }
                }
            }
        }

        return TranscriptEnrichmentMaps(
            rawToolMetaByCallId = rawToolMetaByCallId,
            rawToolContentByCallId = rawToolContentByCallId,
            rawToolContentByName = rawToolContentByName,
            rawInlineDiffByCallId = rawInlineDiffByCallId,
        )
    }

    private fun parseTranscriptMessages(
        sessionId: String,
        rows: JsonArray,
        enrichment: TranscriptEnrichmentMaps,
    ): List<ChatMessage> {
        val result = mutableListOf<ChatMessage>()
        val pendingTools = mutableListOf<ToolCallStep>()
        var activeAssistantIdx: Int? = null

        fun appendToolStep(target: MutableList<ToolCallStep>, step: ToolCallStep) {
            val existingIdx = if (step.toolId.isNotBlank() && !step.toolId.startsWith("tool-hist-")) {
                target.indexOfLast { it.toolId == step.toolId }
            } else {
                -1
            }
            if (existingIdx >= 0) {
                val prev = target[existingIdx]
                target[existingIdx] = prev.copy(
                    status = step.status,
                    context = step.context?.takeIf { it.isNotBlank() } ?: prev.context,
                    argsPreview = step.argsPreview.ifBlank { prev.argsPreview },
                    resultSummary = step.resultSummary?.takeIf { it.isNotBlank() } ?: prev.resultSummary,
                    outputText = step.outputText?.takeIf { it.isNotBlank() } ?: prev.outputText,
                    inlineDiff = step.inlineDiff?.takeIf { it.isNotBlank() } ?: prev.inlineDiff,
                )
            } else {
                target.add(step)
            }
        }

        fun mergeToolsIntoList(existing: List<ToolCallStep>, additions: List<ToolCallStep>): List<ToolCallStep> {
            val merged = existing.toMutableList()
            additions.forEach { appendToolStep(merged, it) }
            return merged
        }

        fun flushToolsIntoTurn() {
            if (pendingTools.isEmpty()) return
            val targetIdx = activeAssistantIdx?.takeIf { idx ->
                idx in result.indices && result[idx].role == ChatRole.ASSISTANT
            }
            if (targetIdx != null) {
                val existing = result[targetIdx]
                result[targetIdx] = existing.copy(toolCalls = mergeToolsIntoList(existing.toolCalls, pendingTools))
            } else {
                result.add(
                    ChatMessage(
                        id = "hist-tools-${result.size}",
                        sessionId = sessionId,
                        role = ChatRole.ASSISTANT,
                        content = "",
                        toolCalls = pendingTools.toList(),
                        status = MessageStatus.COMPLETE,
                        createdAtEpochMs = nowMs(),
                    ),
                )
                activeAssistantIdx = result.lastIndex
            }
            pendingTools.clear()
        }

        rows.forEachIndexed { index, elem ->
            val obj = elem as? JsonObject ?: return@forEachIndexed
            val role = obj.str("role") ?: return@forEachIndexed
            val displayKind = obj.str("display_kind")
            val displayMetadata = obj["display_metadata"] as? JsonObject
            if (displayKind == "hidden" || displayMetadata?.bool("model_only") == true) {
                return@forEachIndexed
            }
            if (role == "system" && displayKind !in MACHINE_NOTICE_DISPLAY_KINDS) {
                return@forEachIndexed
            }

            val tsSeconds = obj.double("timestamp")
            val createdMs = tsSeconds?.let { (it * 1_000.0).toLong() } ?: 0L

            if (displayKind in MACHINE_NOTICE_DISPLAY_KINDS) {
                flushToolsIntoTurn()
                activeAssistantIdx = null
                val noticeText = formatMachineNoticeText(displayKind, obj, displayMetadata)
                if (noticeText.isNotBlank()) {
                    val rowId = obj.long("row_id")
                    result.add(
                        ChatMessage(
                            id = rowId?.let { "row-$it" } ?: "hist-sys-$index",
                            sessionId = sessionId,
                            role = ChatRole.SYSTEM,
                            content = noticeText,
                            status = MessageStatus.COMPLETE,
                            createdAtEpochMs = createdMs,
                        ),
                    )
                }
                return@forEachIndexed
            }

            when (role) {
                "tool" -> {
                    val explicitCallId = obj.str("tool_call_id")?.takeIf { it.isNotBlank() }
                    val toolId = explicitCallId ?: "tool-hist-$index"
                    val rawMeta = explicitCallId?.let { enrichment.rawToolMetaByCallId[it]?.removeFirstOrNull() }
                    val name = obj.str("name") ?: obj.str("tool_name") ?: rawMeta?.name ?: "tool"
                    val argsEl = obj["args"]?.takeUnless { it is JsonObject && it.isEmpty() } ?: rawMeta?.argsElement
                    val formattedArgs = ToolPayloadFormatter.formatArgs(
                        toolName = name,
                        argsElement = argsEl,
                        fallbackContext = obj.str("context"),
                    )
                    val rawContent = explicitCallId?.let { enrichment.rawToolContentByCallId[it]?.removeFirstOrNull() }
                        ?: enrichment.rawToolContentByName[name]?.removeFirstOrNull()
                    val resolvedContent = extractTranscriptText(obj).ifBlank { rawContent.orEmpty() }
                    val formattedResult = ToolPayloadFormatter.formatResult(
                        toolName = name,
                        resultElement = null,
                        rawContentText = resolvedContent,
                    )
                    val inlineDiff = extractToolInlineDiff(obj)
                        ?: explicitCallId?.let { enrichment.rawInlineDiffByCallId[it]?.removeFirstOrNull() }
                    val step = ToolCallStep(
                        toolId = toolId,
                        name = name,
                        status = if (formattedResult.isError) ToolCallStatus.FAILED else ToolCallStatus.COMPLETED,
                        context = formattedArgs.contextPreview,
                        argsPreview = formattedArgs.argsPreview,
                        resultSummary = formattedResult.summary,
                        outputText = formattedResult.outputText,
                        inlineDiff = inlineDiff,
                    )
                    val targetIdx = activeAssistantIdx?.takeIf { idx ->
                        idx in result.indices && result[idx].role == ChatRole.ASSISTANT
                    }
                    if (targetIdx != null) {
                        val existing = result[targetIdx]
                        result[targetIdx] = existing.copy(
                            toolCalls = mergeToolsIntoList(existing.toolCalls, listOf(step)),
                        )
                    } else {
                        appendToolStep(pendingTools, step)
                    }
                }

                "user" -> {
                    flushToolsIntoTurn()
                    activeAssistantIdx = null
                    val rawText = extractTranscriptText(obj)
                    val (cleanedText, parsedAttachments) = parseHistoryAttachmentsAndText(
                        rawText = rawText,
                        contentArray = obj["content"] as? JsonArray,
                    )
                    if (cleanedText.isNotBlank() || parsedAttachments.isNotEmpty()) {
                        val rowId = obj.long("row_id")
                        result.add(
                            ChatMessage(
                                id = rowId?.let { "row-$it" } ?: "hist-u-$index",
                                sessionId = sessionId,
                                role = ChatRole.USER,
                                content = cleanedText,
                                attachments = parsedAttachments,
                                status = MessageStatus.COMPLETE,
                                createdAtEpochMs = createdMs,
                            ),
                        )
                    }
                }

                "assistant" -> {
                    val text = extractTranscriptText(obj)
                    val reasoning = obj.str("reasoning")
                        ?: obj.str("reasoning_content")
                        .orEmpty()
                    val storedToolSteps = extractStoredAssistantToolSteps(obj)
                    val turnAdditions = mergeToolsIntoList(pendingTools, storedToolSteps)
                    pendingTools.clear()

                    if (text.isBlank() && reasoning.isBlank() && turnAdditions.isEmpty()) {
                        return@forEachIndexed
                    }

                    val existingIdx = activeAssistantIdx?.takeIf { idx ->
                        idx in result.indices && result[idx].role == ChatRole.ASSISTANT
                    }
                    if (existingIdx != null) {
                        val existing = result[existingIdx]
                        result[existingIdx] = existing.copy(
                            content = mergeDistinctSections(existing.content, text),
                            reasoningText = mergeDistinctSections(existing.reasoningText, reasoning),
                            toolCalls = mergeToolsIntoList(existing.toolCalls, turnAdditions),
                            createdAtEpochMs = when {
                                existing.createdAtEpochMs > 0L -> existing.createdAtEpochMs
                                else -> createdMs
                            },
                        )
                    } else {
                        val rowId = obj.long("row_id")
                        result.add(
                            ChatMessage(
                                id = rowId?.let { "row-$it" } ?: "hist-a-$index",
                                sessionId = sessionId,
                                role = ChatRole.ASSISTANT,
                                content = text,
                                reasoningText = reasoning,
                                toolCalls = turnAdditions,
                                status = MessageStatus.COMPLETE,
                                createdAtEpochMs = createdMs,
                            ),
                        )
                        activeAssistantIdx = result.lastIndex
                    }
                }
            }
        }
        flushToolsIntoTurn()
        return result
    }

    private fun extractStoredAssistantToolSteps(obj: JsonObject): List<ToolCallStep> {
        val rawCalls = obj["tool_calls"] as? JsonArray ?: return emptyList()
        return rawCalls.mapIndexedNotNull { idx, callElem ->
            val callObj = callElem as? JsonObject ?: return@mapIndexedNotNull null
            val fnObj = callObj["function"] as? JsonObject
            val callId = callObj.str("id") ?: callObj.str("tool_call_id") ?: "tool-call-$idx"
            val name = callObj.str("name") ?: callObj.str("tool_name") ?: fnObj?.str("name") ?: "tool"
            val argsEl = callObj["args"]
                ?: callObj["arguments"]
                ?: fnObj?.get("arguments")
                ?: callObj["input"]
            val formattedArgs = ToolPayloadFormatter.formatArgs(toolName = name, argsElement = argsEl)
            ToolCallStep(
                toolId = callId,
                name = name,
                status = ToolCallStatus.COMPLETED,
                context = formattedArgs.contextPreview,
                argsPreview = formattedArgs.argsPreview,
            )
        }
    }

    private fun extractToolInlineDiff(obj: JsonObject): String? {
        val displayMeta = obj["display_metadata"] as? JsonObject ?: return null
        val toolResultMeta = displayMeta["tool_result_metadata"] as? JsonObject ?: return null
        return toolResultMeta.str("inline_diff")?.takeIf { it.isNotBlank() }
    }

    private fun formatMachineNoticeText(
        displayKind: String?,
        obj: JsonObject,
        displayMetadata: JsonObject?,
    ): String {
        val explicitDisplayText = displayMetadata?.str("display_text")?.trim()?.takeIf { it.isNotEmpty() }
        if (explicitDisplayText != null) return explicitDisplayText
        return when (displayKind) {
            "model_switch" -> "Model switched"
            "personality_switch" -> "Personality switched"
            "auto_continue" -> "Resumed interrupted turn"
            else -> extractTranscriptText(obj)
        }
    }

    private fun mergeDistinctSections(existing: String, incoming: String): String {
        val left = existing.trim()
        val right = incoming.trim()
        return when {
            left.isEmpty() -> incoming
            right.isEmpty() -> existing
            left == right || left.endsWith(right) -> existing
            else -> "$left\n\n$right"
        }
    }

    private fun extractTranscriptText(obj: JsonObject): String {
        val textField = obj.str("text")
        if (!textField.isNullOrEmpty()) return textField
        val contentElem = obj["content"] ?: return ""
        return when (contentElem) {
            is JsonPrimitive -> contentElem.contentOrNull.orEmpty()
            is JsonArray -> buildString {
                contentElem.forEach { part ->
                    val partObj = part as? JsonObject ?: return@forEach
                    val partText = partObj.str("text") ?: partObj.str("content")
                    if (!partText.isNullOrEmpty()) {
                        if (isNotEmpty()) append('\n')
                        append(partText)
                    }
                }
            }
            is JsonObject -> contentElem.toString()
        }
    }

    private fun restorePendingRequestsFromSnapshot(sessionId: String, res: JsonObject) {
        val hasOpenRequests = res.containsKey("open_requests")
        val hasPrompts = res.containsKey("prompts")
        if (!hasOpenRequests && !hasPrompts) return

        val genFallback = res.long("execution_generation")
        val activeKeys = LinkedHashSet<String>()
        if (hasOpenRequests) {
            approvalStateMachine.restoreOpenRequests(
                sessionIdFallback = sessionId,
                openRequests = res["open_requests"] as? JsonArray,
                executionGenerationFallback = genFallback,
            ).forEach { activeKeys.add(it.key) }
        }
        if (hasPrompts) {
            val prompts = res["prompts"] as? JsonArray
            val approvalPrompts = prompts?.let { array ->
                JsonArray(
                    array.mapNotNull { elem ->
                        val obj = elem as? JsonObject ?: return@mapNotNull null
                        if (obj.str("kind") == "approval") obj else null
                    },
                )
            }
            approvalStateMachine.restoreOpenRequests(
                sessionIdFallback = sessionId,
                openRequests = approvalPrompts,
                executionGenerationFallback = genFallback,
            ).forEach { activeKeys.add(it.key) }
        }
        approvalStateMachine.reconcileSessionApprovals(sessionId, activeKeys)
    }

    private fun isStaleApprovalRpcError(error: HermesRpcException): Boolean {
        val reason = (error.data as? JsonObject)?.str("reason")
        return reason in setOf("stale_generation", "not_found", "already_resolved") ||
            error.code in setOf(4004, 4009) ||
            STALE_APPROVAL_REGEX.containsMatchIn(error.message)
    }

    private fun latestEmptyPendingTurnId(sessionId: String): String? =
        _messagesBySession.value[sessionId]
            ?.lastOrNull {
                it.role == ChatRole.ASSISTANT &&
                    it.status == MessageStatus.STREAMING &&
                    it.turnId?.startsWith("turn-pending-") == true &&
                    it.content.isEmpty() &&
                    it.reasoningText.isEmpty() &&
                    it.toolCalls.isEmpty()
            }
            ?.turnId

    private fun latestPendingTurnId(
        sessionId: String,
        includeInterrupted: Boolean = false,
    ): String? =
        _messagesBySession.value[sessionId]
            ?.lastOrNull {
                it.role == ChatRole.ASSISTANT &&
                    (it.status == MessageStatus.STREAMING || (includeInterrupted && it.status == MessageStatus.INTERRUPTED)) &&
                    it.turnId?.startsWith("turn-pending-") == true
            }
            ?.turnId

    private fun rebindPendingTurnIfNeeded(
        sessionId: String,
        realTurnId: String,
        includeInterrupted: Boolean = false,
    ) {
        val pendingTurnId = latestPendingTurnId(sessionId, includeInterrupted = includeInterrupted) ?: return
        if (pendingTurnId == realTurnId) return
        val existingAcc = turnAccumulators.remove(pendingTurnId)
        turnAccumulators.putIfAbsent(realTurnId, existingAcc ?: TurnSegmentAccumulator(realTurnId))
        interruptedTurnIdsBySession[sessionId]?.let { set ->
            if (set.remove(pendingTurnId)) {
                set.add(realTurnId)
            }
        }
        if (lastInterruptedTurnIdBySession[sessionId] == pendingTurnId) {
            lastInterruptedTurnIdBySession[sessionId] = realTurnId
        }
        _messagesBySession.update { map ->
            val list = map[sessionId].orEmpty().map { msg ->
                if (msg.turnId == pendingTurnId && msg.role == ChatRole.ASSISTANT) {
                    msg.copy(turnId = realTurnId)
                } else {
                    msg
                }
            }
            map + (sessionId to list)
        }
    }

    private data class SessionHandleRefresh(
        val executionGeneration: Long,
        val revision: Long,
        val running: Boolean,
    )

    private fun clearInterruptSuppression(sessionId: String) {
        interruptedGenerationBySession.remove(sessionId)
        interruptedTurnIdsBySession.remove(sessionId)
        lastInterruptedTurnIdBySession.remove(sessionId)
    }

    private fun isStaleGenerationOrSessionError(t: Throwable): Boolean {
        if (t !is HermesRpcException) return false
        val reason = (t.data as? JsonObject)?.str("reason")
        return reason == "stale_generation" ||
            t.message.contains("stale_generation", ignoreCase = true) ||
            t.code == 4001
    }

    private fun isEventSuppressedByInterrupt(
        sessionId: String,
        rawTurnId: String?,
        eventGen: Long?,
    ): Boolean {
        val suppressedGen = interruptedGenerationBySession[sessionId]
        if (eventGen != null && suppressedGen != null && eventGen <= suppressedGen) {
            return true
        }
        if (!rawTurnId.isNullOrBlank()) {
            return rawTurnId in interruptedTurnIdsBySession[sessionId].orEmpty()
        }
        return latestStreamingTurnId(sessionId) == null && lastInterruptedTurnIdBySession[sessionId] != null
    }

    private fun updateSessionFences(
        sessionId: String,
        generation: Long?,
        revision: Long?,
    ) {
        _sessions.update { list ->
            list.map { session ->
                if (session.sessionId == sessionId) {
                    session.copy(
                        executionGeneration = if (generation != null) {
                            maxOf(session.executionGeneration, generation)
                        } else {
                            session.executionGeneration
                        },
                        revision = if (revision != null) {
                            maxOf(session.revision, revision)
                        } else {
                            session.revision
                        },
                    )
                } else {
                    session
                }
            }
        }
    }

    private fun setSessionRunning(sessionId: String, running: Boolean) {
        _sessions.update { list ->
            list.map { session ->
                if (session.sessionId == sessionId && session.running != running) {
                    session.copy(running = running)
                } else {
                    session
                }
            }
        }
    }

    private suspend fun sendSessionInterruptRpc(sessionId: String, generation: Long): JsonObject? =
        wsClient.callRpc(
            method = "session.interrupt",
            params = buildJsonObject {
                put("session_id", sessionId)
                put("profile", currentProfile)
                put("execution_generation", generation)
            },
        ) as? JsonObject

    private suspend fun refreshSessionHandle(sessionId: String): SessionHandleRefresh? {
        val res = runCatching {
            wsClient.callRpc(
                method = "session.resume",
                params = buildJsonObject {
                    put("session_id", sessionId)
                    put("profile", currentProfile)
                    put("omit_messages", true)
                },
            ) as? JsonObject
        }.getOrNull() ?: return null

        val resolvedSid = res.str("session_id") ?: sessionId
        val freshGen = res.long("execution_generation")
            ?: _sessions.value.firstOrNull { it.sessionId == resolvedSid || it.sessionId == sessionId }?.executionGeneration
            ?: 0L
        val freshRev = res.long("revision")
            ?: _sessions.value.firstOrNull { it.sessionId == resolvedSid || it.sessionId == sessionId }?.revision
            ?: 0L
        val freshRunning = res.bool("running") ?: (res["info"] as? JsonObject)?.bool("running") ?: false
        subscribedSessions.add(resolvedSid)
        _sessions.update { list ->
            list.map { session ->
                if (session.sessionId == resolvedSid || session.sessionId == sessionId) {
                    session.copy(
                        executionGeneration = maxOf(session.executionGeneration, freshGen),
                        revision = maxOf(session.revision, freshRev),
                        running = freshRunning,
                        subscriptionId = res.str("subscription_id") ?: session.subscriptionId,
                    )
                } else {
                    session
                }
            }
        }
        return SessionHandleRefresh(
            executionGeneration = freshGen,
            revision = freshRev,
            running = freshRunning,
        )
    }

    private fun finalizeInterruptedSessionLocally(
        sessionId: String,
        effectiveGeneration: Long,
        updatedRevision: Long?,
        finishedNormallyOnServer: Boolean,
    ) {
        wsClient.isTurnActive = false
        if (effectiveGeneration > 0L) {
            interruptedGenerationBySession[sessionId] = effectiveGeneration
        }
        val recordedTurnIds = interruptedTurnIdsBySession.computeIfAbsent(sessionId) {
            ConcurrentHashMap.newKeySet()
        }
        val targetStatus = if (finishedNormallyOnServer) MessageStatus.COMPLETE else MessageStatus.INTERRUPTED

        _messagesBySession.update { map ->
            val current = map[sessionId].orEmpty()
            var changed = false
            val updated = current.map { msg ->
                if (msg.role == ChatRole.ASSISTANT && msg.status == MessageStatus.STREAMING) {
                    changed = true
                    msg.turnId?.let { turnId ->
                        recordedTurnIds.add(turnId)
                        lastInterruptedTurnIdBySession[sessionId] = turnId
                        turnAccumulators.remove(turnId)
                    }
                    val cleanedTools = msg.toolCalls
                        .filterNot { it.status == ToolCallStatus.GENERATING }
                        .map { step ->
                            if (step.status == ToolCallStatus.RUNNING) {
                                step.copy(
                                    status = ToolCallStatus.FAILED,
                                    resultSummary = step.resultSummary ?: "Interrupted",
                                )
                            } else {
                                step
                            }
                        }
                    msg.copy(
                        toolCalls = cleanedTools,
                        status = targetStatus,
                    )
                } else {
                    msg
                }
            }
            if (changed) map + (sessionId to updated) else map
        }

        _sessions.update { list ->
            list.map { session ->
                if (session.sessionId == sessionId) {
                    session.copy(
                        running = false,
                        executionGeneration = maxOf(session.executionGeneration, effectiveGeneration),
                        revision = maxOf(session.revision, updatedRevision ?: 0L),
                    )
                } else {
                    session
                }
            }
        }
        approvalStateMachine.reconcileSessionApprovals(sessionId, emptySet())
    }

    private fun formatDeliveredAt(primitive: JsonPrimitive?): String {
        if (primitive == null) return ""
        val epochSeconds = primitive.doubleOrNull
        if (epochSeconds != null && epochSeconds > 0.0) {
            return runCatching {
                val instant = Instant.ofEpochMilli((epochSeconds * 1_000.0).toLong())
                INBOX_TIME_FORMATTER.format(instant.atZone(ZoneId.systemDefault()))
            }.getOrElse { primitive.contentOrNull.orEmpty() }
        }
        return primitive.contentOrNull.orEmpty()
    }

    private suspend fun persistActiveSession(sessionId: String?) {
        val nodeId = currentNode?.id ?: return
        try {
            onActiveSessionChanged(nodeId, currentProfile, sessionId)
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (_: Throwable) {
        }
    }

    private suspend fun patchPinnedWithFencedRetry(
        node: GatewayNodeConfig,
        secret: moe.okay.hermes_master.core.model.GatewayNodeSecret?,
        sessionId: String,
        pinned: Boolean,
    ): Long? {
        repeat(2) { attempt ->
            val snapshot = when (val snapRes = restClient.getSessionMutationSnapshot(node, secret, sessionId, currentProfile)) {
                is RestResult.Success -> snapRes.value
                is RestResult.NotFound -> return null
                is RestResult.Unauthorized -> error(snapRes.message)
                is RestResult.Failure -> error(snapRes.message)
            }
            if (!snapshot.exists) {
                error("Session $sessionId no longer exists")
            }
            val patchRes = restClient.patchSessionPinned(
                node = node,
                secret = secret,
                sessionId = sessionId,
                pinned = pinned,
                profile = currentProfile,
                requestId = UUID.randomUUID().toString(),
                expectedRevision = snapshot.runtimeRevision,
                expectedGeneration = snapshot.runtimeGeneration,
            )
            when (patchRes) {
                is RestResult.Success -> return patchRes.value.long("revision")
                is RestResult.NotFound -> return null
                is RestResult.Unauthorized -> error(patchRes.message)
                is RestResult.Failure -> {
                    val isRetryableConflict = attempt == 0 &&
                        patchRes.httpCode == 409 &&
                        (
                            patchRes.message.contains("revision_conflict", ignoreCase = true) ||
                                patchRes.message.contains("stale_generation", ignoreCase = true)
                            )
                    if (!isRetryableConflict) {
                        error(patchRes.message)
                    }
                }
            }
        }
        error("Session update conflicted after retry")
    }

    private suspend fun mutatePinOverWebSocket(
        sessionId: String,
        pinned: Boolean,
        existing: SessionSummary?,
    ): Long? {
        val res = wsClient.callRpc(
            method = "session.mutate",
            params = buildJsonObject {
                put("session_id", sessionId)
                put("request_id", UUID.randomUUID().toString())
                put("expected_revision", existing?.revision ?: 0L)
                existing?.executionGeneration?.let { put("expected_generation", it) }
                put("operation", "sidebar")
                put("payload", buildJsonObject { put("pinned", pinned) })
            },
        ) as? JsonObject
        return res?.long("revision")
    }

    private suspend fun deleteSessionWithFencedRetry(
        node: GatewayNodeConfig,
        secret: moe.okay.hermes_master.core.model.GatewayNodeSecret?,
        sessionId: String,
    ): Boolean {
        repeat(2) { attempt ->
            val snapshot = when (val snapRes = restClient.getSessionMutationSnapshot(node, secret, sessionId, currentProfile)) {
                is RestResult.Success -> snapRes.value
                is RestResult.NotFound -> return false
                is RestResult.Unauthorized -> error(snapRes.message)
                is RestResult.Failure -> error(snapRes.message)
            }
            if (!snapshot.exists) {
                return true
            }
            val delRes = restClient.deleteSession(
                node = node,
                secret = secret,
                sessionId = sessionId,
                profile = currentProfile,
                requestId = UUID.randomUUID().toString(),
                expectedRevision = snapshot.runtimeRevision,
                expectedGeneration = snapshot.runtimeGeneration,
            )
            when (delRes) {
                is RestResult.Success -> return true
                is RestResult.NotFound -> {
                    if (delRes.message.contains("No such API endpoint", ignoreCase = true)) {
                        return false
                    }
                    error(delRes.message)
                }
                is RestResult.Unauthorized -> error(delRes.message)
                is RestResult.Failure -> {
                    val isRetryableConflict = attempt == 0 &&
                        delRes.httpCode == 409 &&
                        (
                            delRes.message.contains("revision_conflict", ignoreCase = true) ||
                                delRes.message.contains("stale_generation", ignoreCase = true)
                            )
                    if (!isRetryableConflict) {
                        error(delRes.message)
                    }
                }
            }
        }
        error("Session delete conflicted after retry")
    }

    private suspend fun mutateDeleteOverWebSocket(
        sessionId: String,
        existing: SessionSummary?,
    ) {
        wsClient.callRpc(
            method = "session.mutate",
            params = buildJsonObject {
                put("session_id", sessionId)
                put("request_id", UUID.randomUUID().toString())
                put("expected_revision", existing?.revision ?: 0L)
                put("expected_generation", existing?.executionGeneration ?: 0L)
                put("operation", "delete")
                put("payload", buildJsonObject {})
            },
        )
    }

    private fun upsertSessionSummary(summary: SessionSummary) {
        _sessions.update { list ->
            val idx = list.indexOfFirst { it.sessionId == summary.sessionId }
            val updated = if (idx >= 0) {
                val existing = list[idx]
                val merged = summary.copy(
                    revision = maxOf(summary.revision, existing.revision),
                    executionGeneration = maxOf(summary.executionGeneration, existing.executionGeneration),
                    subscriptionId = summary.subscriptionId ?: existing.subscriptionId,
                )
                list.toMutableList().apply { set(idx, merged) }
            } else {
                listOf(summary) + list
            }
            SessionOrdering.sortForDisplay(updated)
        }
    }

    private fun appendMessage(sessionId: String, message: ChatMessage) {
        _messagesBySession.update { map ->
            val current = map[sessionId].orEmpty()
            map + (sessionId to (current + message))
        }
    }

    private fun ensureStreamingAssistantMessage(sessionId: String, turnId: String) {
        _messagesBySession.update { map ->
            val current = map[sessionId].orEmpty()
            if (current.any { it.turnId == turnId && it.role == ChatRole.ASSISTANT }) {
                map
            } else {
                val created = ChatMessage(
                    id = "a-$turnId",
                    sessionId = sessionId,
                    role = ChatRole.ASSISTANT,
                    turnId = turnId,
                    content = "",
                    status = MessageStatus.STREAMING,
                    createdAtEpochMs = nowMs(),
                )
                map + (sessionId to (current + created))
            }
        }
    }

    private fun updateStreamingAssistant(
        sessionId: String,
        turnId: String,
        transform: (ChatMessage) -> ChatMessage,
    ) {
        ensureStreamingAssistantMessage(sessionId, turnId)
        _messagesBySession.update { map ->
            val list = map[sessionId].orEmpty().map { msg ->
                if (msg.turnId == turnId && msg.role == ChatRole.ASSISTANT) transform(msg) else msg
            }
            map + (sessionId to list)
        }
    }

    private fun latestStreamingTurnId(sessionId: String): String? =
        _messagesBySession.value[sessionId]
            ?.lastOrNull { it.role == ChatRole.ASSISTANT && it.status == MessageStatus.STREAMING }
            ?.turnId

    private fun appendTerminalText(text: String) {
        _terminalOutput.update { existing ->
            val combined = existing + text
            if (combined.length > MAX_TERMINAL_BUFFER_CHARS) {
                combined.takeLast(MAX_TERMINAL_BUFFER_CHARS)
            } else {
                combined
            }
        }
    }

    private fun activeApprovalKeys(): Set<String> =
        approvalStateMachine.approvals.value
            .asSequence()
            .filter { it.status == ApprovalStatus.PENDING || it.status == ApprovalStatus.SUBMITTED }
            .map { it.key }
            .toSet()

    private fun resolveSessionTitle(sessionId: String): String =
        _sessions.value.firstOrNull { it.sessionId == sessionId }?.title?.takeIf { it.isNotBlank() }
            ?: "Hermes"

    private fun requireNode(): GatewayNodeConfig =
        currentNode ?: error("No active gateway node connected")

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.double(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull

    companion object {
        private const val MAX_TERMINAL_BUFFER_CHARS = 64_000
        private val STALE_APPROVAL_REGEX =
            Regex("stale|expired|settled|not.?pending|not.?found|already", RegexOption.IGNORE_CASE)
        private val INBOX_TIME_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("MM-dd HH:mm")
        private val MACHINE_NOTICE_DISPLAY_KINDS = setOf(
            "model_switch",
            "personality_switch",
            "auto_continue",
            "failed_turn",
            "content_refused",
            "async_delegation_complete",
            "process_complete",
            "plugin_card",
        )
    }
}
