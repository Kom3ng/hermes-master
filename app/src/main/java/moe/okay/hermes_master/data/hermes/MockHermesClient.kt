package moe.okay.hermes_master.data.hermes

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import moe.okay.hermes_master.core.model.ApprovalChoice
import moe.okay.hermes_master.core.model.ApprovalMode
import moe.okay.hermes_master.core.model.ApprovalPath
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
import moe.okay.hermes_master.core.model.GatewayNodeConfig
import moe.okay.hermes_master.core.model.HermesNotificationEvent
import moe.okay.hermes_master.core.model.HostTerminalMeta
import moe.okay.hermes_master.core.model.InboxItem
import moe.okay.hermes_master.core.model.McpServerInfo
import moe.okay.hermes_master.core.model.McpServerStatus
import moe.okay.hermes_master.core.model.McpToolInfo
import moe.okay.hermes_master.core.model.MemoryDocument
import moe.okay.hermes_master.core.model.MemoryKind
import moe.okay.hermes_master.core.model.MemoryOverview
import moe.okay.hermes_master.core.model.MessageStatus
import moe.okay.hermes_master.core.model.OutgoingAttachmentPayload
import moe.okay.hermes_master.core.model.PendingApproval
import moe.okay.hermes_master.core.model.SessionSummary
import moe.okay.hermes_master.core.model.SkillItem
import moe.okay.hermes_master.core.model.SlashCommandItem
import moe.okay.hermes_master.core.model.SlashDispatchResult
import moe.okay.hermes_master.core.model.TerminalProcessEntry
import moe.okay.hermes_master.core.model.TerminalTransportMode
import moe.okay.hermes_master.core.model.TokenUsage
import moe.okay.hermes_master.core.model.ToolCallStatus
import moe.okay.hermes_master.core.model.ToolCallStep

/**
 * High-fidelity offline simulator implementing every contract item in
 * `docs/HERMES_API_CONTRACT.md` Section 11 (streaming Markdown, Reasoning collapse,
 * Tool Calls, Path A & Path B dual approvals, Inbox cron promotion & running guard,
 * Skills/Memory/SOUL.md, MCP tool toggles, dual-mode Terminal, and disconnect recovery).
 */
class MockHermesClient(
    private val scope: CoroutineScope,
    private val stepDelayMs: Long = 28L,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : HermesClient {
    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Idle)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _sessions = MutableStateFlow(seedSessions(nowMs()))
    override val sessions: StateFlow<List<SessionSummary>> = _sessions.asStateFlow()

    private val _activeSessionId = MutableStateFlow<String?>("mock-session-1")
    override val activeSessionId: StateFlow<String?> = _activeSessionId.asStateFlow()

    private val _messagesBySession = MutableStateFlow(seedMessages(nowMs()))
    override val messagesBySession: StateFlow<Map<String, List<ChatMessage>>> = _messagesBySession.asStateFlow()

    private val _pendingApprovals = MutableStateFlow<List<PendingApproval>>(emptyList())
    override val pendingApprovals: StateFlow<List<PendingApproval>> = _pendingApprovals.asStateFlow()

    private val _approvalMode = MutableStateFlow(ApprovalMode.MANUAL)
    override val approvalMode: StateFlow<ApprovalMode> = _approvalMode.asStateFlow()

    private val _inboxItems = MutableStateFlow(seedInbox())
    override val inboxItems: StateFlow<List<InboxItem>> = _inboxItems.asStateFlow()

    private val _cronJobs = MutableStateFlow(seedCronJobs())
    override val cronJobs: StateFlow<List<CronJob>> = _cronJobs.asStateFlow()

    private val _skills = MutableStateFlow(seedSkills())
    override val skills: StateFlow<List<SkillItem>> = _skills.asStateFlow()

    private val _memoryOverview = MutableStateFlow(seedMemory())
    override val memoryOverview: StateFlow<MemoryOverview> = _memoryOverview.asStateFlow()

    private val _mcpServers = MutableStateFlow(seedMcpServers())
    override val mcpServers: StateFlow<List<McpServerInfo>> = _mcpServers.asStateFlow()

    private val _terminalMode = MutableStateFlow(TerminalTransportMode.MOCK_PTY)
    override val terminalMode: StateFlow<TerminalTransportMode> = _terminalMode.asStateFlow()

    private val _terminalOutput = MutableStateFlow(
        "Hermes Host Shell Ready (mock@gateway:~/workspace)\n$ ",
    )
    override val terminalOutput: StateFlow<String> = _terminalOutput.asStateFlow()

    private val _terminalMeta = MutableStateFlow<HostTerminalMeta?>(
        HostTerminalMeta(
            shell = "/bin/zsh",
            cwd = "/home/hermes/workspace",
            terminalId = "mock-pty-01",
            reconnected = false,
        ),
    )
    override val terminalMeta: StateFlow<HostTerminalMeta?> = _terminalMeta.asStateFlow()

    private val _terminalProcesses = MutableStateFlow(
        listOf(
            TerminalProcessEntry(processId = "proc-9119", command = "hermes serve --port 9119", running = true),
            TerminalProcessEntry(processId = "proc-9204", command = "pytest -q tests/gateway", running = true),
        ),
    )
    override val terminalProcesses: StateFlow<List<TerminalProcessEntry>> = _terminalProcesses.asStateFlow()

    private val _slashCommands = MutableStateFlow(seedSlashCommands())
    override val slashCommands: StateFlow<List<SlashCommandItem>> = _slashCommands.asStateFlow()

    private val _notificationEvents = MutableSharedFlow<HermesNotificationEvent>(extraBufferCapacity = 32)
    override val notificationEvents: SharedFlow<HermesNotificationEvent> = _notificationEvents.asSharedFlow()

    private val _isBootstrapping = MutableStateFlow(false)
    override val isBootstrapping: StateFlow<Boolean> = _isBootstrapping.asStateFlow()

    private val _loadingSessionId = MutableStateFlow<String?>(null)
    override val loadingSessionId: StateFlow<String?> = _loadingSessionId.asStateFlow()

    private val activeTurnJobs = ConcurrentHashMap<String, Job>()
    private val pendingVerdicts = ConcurrentHashMap<String, CompletableDeferred<ApprovalChoice>>()
    private var simulatedPtyUnavailable = false

    override suspend fun connect(node: GatewayNodeConfig, profile: String) {
        _connectionState.value = ConnectionState.Handshaking(node.id, resumedHandshake = true)
        if (stepDelayMs > 0) delay(stepDelayMs)
        _connectionState.value = ConnectionState.Ready(
            nodeId = node.id,
            serverVersion = "mock-2026.12",
            rttMs = 14L,
            sessionAuthority = true,
            replayEpoch = "mock-epoch-1",
            isMock = true,
        )
    }

    override suspend fun disconnect() {
        activeTurnJobs.values.forEach { it.cancel() }
        activeTurnJobs.clear()
        _connectionState.value = ConnectionState.Disconnected(nodeId = "mock-local", reason = "Mock disconnected")
    }

    override suspend fun refreshSessions(): Result<List<SessionSummary>> = Result.success(_sessions.value)

    override suspend fun createSession(title: String?): Result<SessionSummary> {
        val sid = "mock-session-${_sessions.value.size + 1}"
        val summary = SessionSummary(
            sessionId = sid,
            title = title?.takeIf { it.isNotBlank() } ?: "Session ${_sessions.value.size + 1}",
            updatedAtEpochMs = nowMs(),
            lastPreview = "Ready for commands",
        )
        _sessions.update { SessionOrdering.sortForDisplay(listOf(summary) + it) }
        _activeSessionId.value = sid
        _messagesBySession.update { it + (sid to emptyList()) }
        return Result.success(summary)
    }

    override suspend fun openSession(sessionId: String): Result<SessionSummary> {
        _loadingSessionId.value = sessionId
        return try {
            val found = _sessions.value.firstOrNull { it.sessionId == sessionId }
                ?: return Result.failure(IllegalArgumentException("Unknown session $sessionId"))
            _activeSessionId.value = sessionId
            Result.success(found)
        } finally {
            if (_loadingSessionId.value == sessionId) {
                _loadingSessionId.value = null
            }
        }
    }

    override suspend fun setSessionPinned(sessionId: String, pinned: Boolean): Result<SessionSummary> {
        var updated: SessionSummary? = null
        _sessions.update { list ->
            val mapped = list.map { session ->
                if (session.sessionId == sessionId) {
                    session.copy(pinned = pinned).also { updated = it }
                } else {
                    session
                }
            }
            SessionOrdering.sortForDisplay(mapped)
        }
        val result = updated
            ?: return Result.failure(IllegalArgumentException("Unknown session $sessionId"))
        return Result.success(result)
    }

    override suspend fun deleteSession(sessionId: String): Result<Unit> {
        if (_sessions.value.none { it.sessionId == sessionId }) {
            return Result.failure(IllegalArgumentException("Unknown session $sessionId"))
        }
        activeTurnJobs.remove(sessionId)?.cancel()
        _sessions.update { list -> list.filterNot { it.sessionId == sessionId } }
        _messagesBySession.update { it - sessionId }
        _pendingApprovals.update { list -> list.filterNot { it.sessionId == sessionId } }
        _inboxItems.update { list -> list.filterNot { it.sessionId == sessionId } }
        if (_activeSessionId.value == sessionId) {
            _activeSessionId.value = SessionOrdering.pickInitialSessionId(
                sessions = _sessions.value,
                currentActiveSessionId = null,
                preferredSessionId = null,
            )
        }
        return Result.success(Unit)
    }

    override suspend fun sendPrompt(
        sessionId: String,
        text: String,
        attachments: List<OutgoingAttachmentPayload>,
    ): Result<Unit> {
        activeTurnJobs[sessionId]?.cancel()
        val chatAttachments = attachments.map { payload ->
            ChatAttachment(
                id = payload.id,
                displayName = payload.displayName,
                mimeType = payload.mimeType,
                kind = payload.kind,
                sizeBytes = payload.bytes.size.toLong(),
                localUri = payload.localUri,
                remotePath = if (payload.kind == AttachmentKind.IMAGE) {
                    "/mock/images/${payload.displayName}"
                } else {
                    "attachments/${payload.displayName}"
                },
                refText = if (payload.kind == AttachmentKind.FILE) {
                    "@file:attachments/${payload.displayName}"
                } else {
                    null
                },
            )
        }
        val userMessage = ChatMessage(
            id = "u-${UUID.randomUUID()}",
            sessionId = sessionId,
            role = ChatRole.USER,
            content = text,
            attachments = chatAttachments,
            status = MessageStatus.COMPLETE,
            createdAtEpochMs = nowMs(),
        )
        appendMessage(sessionId, userMessage)

        val turnId = "turn-${UUID.randomUUID()}"
        val assistantId = "a-$turnId"
        appendMessage(
            sessionId,
            ChatMessage(
                id = assistantId,
                sessionId = sessionId,
                role = ChatRole.ASSISTANT,
                turnId = turnId,
                content = "",
                status = MessageStatus.STREAMING,
                createdAtEpochMs = nowMs(),
            ),
        )

        val dangerous = isDangerousPrompt(text)
        val usePathB = text.contains("pathb", ignoreCase = true) ||
            text.contains("deploy", ignoreCase = true) ||
            text.contains("migrate", ignoreCase = true)

        _sessions.update { list ->
            list.map { if (it.sessionId == sessionId) it.copy(running = true) else it }
        }
        val job = scope.launch {
            if (stepDelayMs > 0) delay(stepDelayMs)
            updateAssistant(sessionId, assistantId) {
                it.copy(reasoningText = "Inspecting workspace status and validating remote execution safety bounds...")
            }

            if (stepDelayMs > 0) delay(stepDelayMs)
            val toolId = "tool-${UUID.randomUUID().toString().take(8)}"
            updateAssistant(sessionId, assistantId) {
                it.copy(
                    toolCalls = listOf(
                        ToolCallStep(
                            toolId = toolId,
                            name = if (dangerous) "terminal_exec" else "read_gateway_status",
                            status = ToolCallStatus.RUNNING,
                            argsPreview = if (dangerous) text else "profile=default",
                            progressPercent = 40,
                            progressMessage = "Preparing command plan",
                        ),
                    ),
                )
            }

            if (dangerous) {
                val sessionYolo = _sessions.value.firstOrNull { it.sessionId == sessionId }?.yolo == true
                val effectiveYolo = _approvalMode.value == ApprovalMode.OFF || sessionYolo
                val smartVerdict = when {
                    effectiveYolo -> "yolo"
                    _approvalMode.value == ApprovalMode.SMART -> evaluateMockSmartVerdict(text)
                    else -> "escalate"
                }

                if (smartVerdict == "yolo" || smartVerdict == "approve") {
                    if (stepDelayMs > 0) delay(stepDelayMs)
                    val summary = if (smartVerdict == "yolo") {
                        "Auto-approved (YOLO mode)"
                    } else {
                        "Auto-approved by Smart AI reviewer"
                    }
                    updateAssistant(sessionId, assistantId) { msg ->
                        msg.copy(
                            toolCalls = msg.toolCalls.map {
                                it.copy(
                                    status = ToolCallStatus.COMPLETED,
                                    progressPercent = 100,
                                    durationSeconds = 0.24,
                                    resultSummary = summary,
                                )
                            },
                        )
                    }
                } else {
                    val isSmartDenied = smartVerdict == "deny"
                    val approvalKey = "mock-appr-${UUID.randomUUID().toString().take(8)}"
                    val verdictDeferred = CompletableDeferred<ApprovalChoice>()
                    pendingVerdicts[approvalKey] = verdictDeferred
                    val approval = PendingApproval(
                        key = approvalKey,
                        path = if (usePathB) ApprovalPath.PATH_B_CANONICAL_EVENT else ApprovalPath.PATH_A_SERVER_REQUEST,
                        sessionId = sessionId,
                        requestId = if (!usePathB) approvalKey else null,
                        promptId = if (usePathB) approvalKey else null,
                        serverRpcId = if (!usePathB) "srq-$approvalKey" else null,
                        executionGeneration = if (usePathB) 2L else null,
                        toolName = "shell_exec",
                        kind = "command",
                        command = text.trim(),
                        description = if (isSmartDenied) {
                            "AI guardian flagged this command as high-risk (DENY). Single-use manual override requires explicit operator decision."
                        } else {
                            "High-impact remote action requires explicit operator approval before execution."
                        },
                        risk = "critical",
                        allowSession = !isSmartDenied,
                        allowPermanent = !isSmartDenied,
                        smartDenied = isSmartDenied,
                    )
                    _pendingApprovals.update { it + approval }
                    _notificationEvents.tryEmit(HermesNotificationEvent.ApprovalRequested(approval))

                    val verdict = verdictDeferred.await()
                    _pendingApprovals.update { list -> list.filterNot { it.key == approvalKey } }
                    _notificationEvents.tryEmit(HermesNotificationEvent.ApprovalResolved(approvalKey))

                    if (verdict == ApprovalChoice.DENY) {
                        updateAssistant(sessionId, assistantId) { msg ->
                            msg.copy(
                                toolCalls = msg.toolCalls.map {
                                    it.copy(status = ToolCallStatus.FAILED, resultSummary = "Denied by operator")
                                },
                                content = "Command blocked (`deny`). No changes were executed on the remote host.",
                                status = MessageStatus.COMPLETE,
                                usage = TokenUsage(inputTokens = 412, outputTokens = 28, reasoningTokens = 64),
                            )
                        }
                        _sessions.update { list ->
                            list.map { if (it.sessionId == sessionId) it.copy(running = false) else it }
                        }
                        return@launch
                    }

                    updateAssistant(sessionId, assistantId) { msg ->
                        msg.copy(
                            toolCalls = msg.toolCalls.map {
                                it.copy(
                                    status = ToolCallStatus.COMPLETED,
                                    progressPercent = 100,
                                    durationSeconds = 0.42,
                                    resultSummary = "Approved (${verdict.wireValue}) & completed safely",
                                )
                            },
                        )
                    }
                }
            } else {
                if (stepDelayMs > 0) delay(stepDelayMs)
                updateAssistant(sessionId, assistantId) { msg ->
                    msg.copy(
                        toolCalls = msg.toolCalls.map {
                            it.copy(
                                status = ToolCallStatus.COMPLETED,
                                progressPercent = 100,
                                durationSeconds = 0.18,
                                resultSummary = "All checks healthy",
                            )
                        },
                    )
                }
            }

            val markdownChunks = buildMockMarkdownChunks(text, chatAttachments)
            for (chunk in markdownChunks) {
                if (stepDelayMs > 0) delay(stepDelayMs)
                updateAssistant(sessionId, assistantId) { msg ->
                    msg.copy(content = msg.content + chunk)
                }
            }

            val finalContent = markdownChunks.joinToString("")
            updateAssistant(sessionId, assistantId) { msg ->
                msg.copy(
                    status = MessageStatus.COMPLETE,
                    usage = TokenUsage(inputTokens = 640, outputTokens = 185, reasoningTokens = 92),
                )
            }
            val sessionTitle = _sessions.value.firstOrNull { it.sessionId == sessionId }?.title ?: "Hermes"
            val previewSource = text.trim().ifBlank {
                chatAttachments.joinToString(", ") { it.displayName }
            }
            _sessions.update { list ->
                val updated = list.map {
                    if (it.sessionId == sessionId) {
                        it.copy(running = false, lastPreview = previewSource.take(48), updatedAtEpochMs = nowMs())
                    } else {
                        it
                    }
                }
                SessionOrdering.sortForDisplay(updated)
            }
            _notificationEvents.tryEmit(
                HermesNotificationEvent.TurnCompleted(
                    sessionId = sessionId,
                    sessionTitle = sessionTitle,
                    replyPreview = finalContent,
                ),
            )
        }
        activeTurnJobs[sessionId] = job
        return Result.success(Unit)
    }

    override suspend fun fetchRemoteMediaBytes(remotePath: String): Result<ByteArray> =
        Result.failure(UnsupportedOperationException("Mock remote media fetch not available for $remotePath"))

    override suspend fun interruptSession(sessionId: String): Result<Unit> {
        activeTurnJobs.remove(sessionId)?.cancel()
        val cancelledApprovals = _pendingApprovals.value.filter { it.sessionId == sessionId }.map { it.key }.toSet()
        cancelledApprovals.forEach { key ->
            pendingVerdicts.remove(key)?.complete(ApprovalChoice.DENY)
            _notificationEvents.tryEmit(HermesNotificationEvent.ApprovalResolved(key))
        }
        _pendingApprovals.update { list -> list.filterNot { it.sessionId == sessionId } }
        _sessions.update { list ->
            list.map { if (it.sessionId == sessionId) it.copy(running = false) else it }
        }
        _messagesBySession.update { map ->
            val updated = map[sessionId].orEmpty().map { msg ->
                if (msg.status == MessageStatus.STREAMING) {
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
                        content = msg.content.ifBlank { "[Interrupted before output completed]" },
                        toolCalls = cleanedTools,
                        status = MessageStatus.INTERRUPTED,
                    )
                } else {
                    msg
                }
            }
            map + (sessionId to updated)
        }
        return Result.success(Unit)
    }

    override suspend fun steerSession(sessionId: String, text: String): Result<Unit> {
        appendMessage(
            sessionId,
            ChatMessage(
                id = "steer-${UUID.randomUUID()}",
                sessionId = sessionId,
                role = ChatRole.SYSTEM,
                content = "Steered turn: $text",
                status = MessageStatus.COMPLETE,
                createdAtEpochMs = nowMs(),
            ),
        )
        return Result.success(Unit)
    }

    override suspend fun respondApproval(
        approvalKey: String,
        choice: ApprovalChoice,
        reason: String?,
    ): Result<Unit> {
        val deferred = pendingVerdicts.remove(approvalKey)
            ?: return Result.failure(IllegalStateException("Approval $approvalKey not pending"))
        _pendingApprovals.update { list ->
            list.map { if (it.key == approvalKey) it.copy(status = ApprovalStatus.RESOLVED) else it }
        }
        _notificationEvents.tryEmit(HermesNotificationEvent.ApprovalResolved(approvalKey))
        deferred.complete(choice)
        return Result.success(Unit)
    }

    override suspend fun refreshApprovalMode(): Result<ApprovalMode> = Result.success(_approvalMode.value)

    override suspend fun setApprovalMode(mode: ApprovalMode): Result<ApprovalMode> {
        val previous = _approvalMode.value
        _approvalMode.value = mode
        if (mode == ApprovalMode.OFF) {
            _sessions.update { list -> list.map { it.copy(yolo = true) } }
        } else if (previous == ApprovalMode.OFF) {
            _sessions.update { list -> list.map { it.copy(yolo = false) } }
        }
        return Result.success(mode)
    }

    override suspend fun setSessionYolo(sessionId: String, enabled: Boolean): Result<Boolean> {
        if (_sessions.value.none { it.sessionId == sessionId }) {
            return Result.failure(IllegalArgumentException("Unknown session $sessionId"))
        }
        val effective = enabled || _approvalMode.value == ApprovalMode.OFF
        _sessions.update { list ->
            list.map { if (it.sessionId == sessionId) it.copy(yolo = effective) else it }
        }
        return Result.success(enabled)
    }

    override suspend fun fetchSlashSuggestions(
        prefix: String,
        sessionId: String?,
    ): Result<List<SlashCommandItem>> {
        val clean = prefix.trim()
        val matches = _slashCommands.value.filter {
            clean.isEmpty() || it.name.startsWith(clean, ignoreCase = true) ||
                it.display.contains(clean, ignoreCase = true)
        }
        return Result.success(matches)
    }

    override suspend fun dispatchSlashCommand(
        command: String,
        sessionId: String?,
    ): Result<SlashDispatchResult> {
        val trimmed = command.trim()
        val splitIdx = trimmed.indexOfFirst { it.isWhitespace() }
        val name = (if (splitIdx > 0) trimmed.substring(0, splitIdx) else trimmed).lowercase()
        val arg = if (splitIdx > 0) trimmed.substring(splitIdx).trim() else ""

        if (name == "/yolo") {
            val tokens = arg.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.firstOrNull()?.equals("global", ignoreCase = true) == true) {
                val enable = when (tokens.getOrNull(1)?.lowercase()) {
                    null -> _approvalMode.value != ApprovalMode.OFF
                    "1", "true", "on" -> true
                    "0", "false", "off" -> false
                    else -> return Result.failure(IllegalArgumentException("Usage: /yolo global [on|off]"))
                }
                setApprovalMode(if (enable) ApprovalMode.OFF else ApprovalMode.MANUAL)
                val notice = "Global YOLO ${if (enable) "enabled" else "disabled"} (Mock)"
                return Result.success(SlashDispatchResult(type = "exec", output = notice, notice = notice, display = trimmed))
            }
            val targetSid = sessionId ?: _activeSessionId.value
                ?: return Result.failure(IllegalStateException("No active session"))
            val current = _sessions.value.firstOrNull { it.sessionId == targetSid }?.yolo ?: false
            val next = when (tokens.firstOrNull()?.lowercase()) {
                null -> !current
                "1", "true", "on" -> true
                "0", "false", "off" -> false
                else -> return Result.failure(IllegalArgumentException("Usage: /yolo [on|off]"))
            }
            setSessionYolo(targetSid, next)
            val notice = "Session YOLO ${if (next) "enabled" else "disabled"} (Mock)"
            return Result.success(SlashDispatchResult(type = "exec", output = notice, notice = notice, display = trimmed))
        }

        if (name == "/approvals") {
            if (arg.isEmpty()) {
                val notice = "Approval mode: ${_approvalMode.value.wireValue} (manual | smart | off)"
                return Result.success(SlashDispatchResult(type = "exec", output = notice, notice = notice, display = trimmed))
            }
            val mode = ApprovalMode.fromWire(arg)
                ?: return Result.failure(IllegalArgumentException("Unknown approval mode: $arg"))
            setApprovalMode(mode)
            val notice = "Approval mode set to ${mode.wireValue} (Mock)"
            return Result.success(SlashDispatchResult(type = "exec", output = notice, notice = notice, display = trimmed))
        }

        return Result.success(
            SlashDispatchResult(
                type = "exec",
                output = "Mock executed `$command` on profile default",
                display = command,
            ),
        )
    }

    override suspend fun refreshInbox(): Result<List<InboxItem>> = Result.success(_inboxItems.value)

    override suspend fun markInboxRead(sessionId: String, read: Boolean): Result<Unit> {
        _inboxItems.update { list ->
            list.map { if (it.sessionId == sessionId) it.copy(unread = !read) else it }
        }
        return Result.success(Unit)
    }

    override suspend fun promoteInboxToChat(
        sessionId: String,
        initialPrompt: String?,
    ): Result<SessionSummary> {
        val item = _inboxItems.value.firstOrNull { it.sessionId == sessionId }
            ?: return Result.failure(IllegalArgumentException("Unknown inbox session $sessionId"))
        if (item.running) {
            return Result.failure(IllegalStateException("Running cron session is read-only until completed"))
        }
        markInboxRead(sessionId, read = true)

        val summary = _sessions.value.firstOrNull { it.sessionId == sessionId } ?: SessionSummary(
            sessionId = sessionId,
            title = item.jobName,
            source = "gui",
            running = false,
            lastPreview = item.preview,
            updatedAtEpochMs = nowMs(),
        ).also { created ->
            _sessions.update { SessionOrdering.sortForDisplay(listOf(created) + it) }
            _messagesBySession.update { map ->
                if (sessionId in map) {
                    map
                } else {
                    map + (
                        sessionId to listOf(
                            ChatMessage(
                                id = "cron-$sessionId",
                                sessionId = sessionId,
                                role = ChatRole.ASSISTANT,
                                content = "### Routine Digest: ${item.jobName}\n\n${item.preview}",
                                status = MessageStatus.COMPLETE,
                                createdAtEpochMs = nowMs(),
                            ),
                        )
                    )
                }
            }
        }
        _activeSessionId.value = sessionId
        if (!initialPrompt.isNullOrBlank()) {
            sendPrompt(sessionId, initialPrompt)
        }
        return Result.success(summary)
    }

    override suspend fun refreshCronJobs(): Result<List<CronJob>> = Result.success(_cronJobs.value)

    override suspend fun triggerCronJob(jobId: String): Result<Unit> {
        val job = _cronJobs.value.firstOrNull { it.id == jobId }
        _cronJobs.update { list ->
            list.map { if (it.id == jobId) it.copy(lastRunSummary = "Triggered from Android") else it }
        }
        if (job != null) {
            val newItem = InboxItem(
                sessionId = "inbox-${job.id}-${nowMs()}",
                jobId = job.id,
                jobName = job.name,
                deliveredAt = "Just now",
                preview = "Triggered run completed successfully.",
                unread = true,
                running = false,
            )
            _inboxItems.update { listOf(newItem) + it }
            _notificationEvents.tryEmit(HermesNotificationEvent.InboxArrived(newItem))
        }
        return Result.success(Unit)
    }

    override suspend fun setCronPaused(jobId: String, paused: Boolean): Result<Unit> {
        _cronJobs.update { list ->
            list.map { if (it.id == jobId) it.copy(paused = paused) else it }
        }
        return Result.success(Unit)
    }

    override suspend fun refreshSkills(): Result<List<SkillItem>> = Result.success(_skills.value)

    override suspend fun loadSkillContent(name: String): Result<String> {
        val skill = _skills.value.firstOrNull { it.name == name }
            ?: return Result.failure(IllegalArgumentException("Unknown skill $name"))
        return Result.success(skill.content)
    }

    override suspend fun toggleSkill(name: String, enabled: Boolean): Result<Unit> {
        _skills.update { list -> list.map { if (it.name == name) it.copy(enabled = enabled) else it } }
        return Result.success(Unit)
    }

    override suspend fun lockSkill(name: String, locked: Boolean): Result<Unit> {
        _skills.update { list -> list.map { if (it.name == name) it.copy(locked = locked) else it } }
        return Result.success(Unit)
    }

    override suspend fun refreshMemory(): Result<MemoryOverview> = Result.success(_memoryOverview.value)

    override suspend fun updateMemoryDocument(kind: MemoryKind, content: String): Result<Unit> {
        _memoryOverview.update { overview ->
            overview.copy(
                documents = overview.documents.map { doc ->
                    if (doc.kind == kind) doc.copy(content = content, updatedAt = "Just now") else doc
                },
            )
        }
        return Result.success(Unit)
    }

    override suspend fun refreshMcpServers(): Result<List<McpServerInfo>> = Result.success(_mcpServers.value)

    override suspend fun setMcpServerEnabled(name: String, enabled: Boolean): Result<Unit> {
        _mcpServers.update { list ->
            list.map { srv ->
                if (srv.name == name) {
                    srv.copy(
                        enabled = enabled,
                        status = if (enabled) McpServerStatus.CONNECTED else McpServerStatus.DISABLED,
                    )
                } else {
                    srv
                }
            }
        }
        return Result.success(Unit)
    }

    override suspend fun setMcpToolEnabled(
        serverName: String,
        toolName: String,
        enabled: Boolean,
    ): Result<Unit> {
        _mcpServers.update { list ->
            list.map { srv ->
                if (srv.name == serverName) {
                    srv.copy(
                        tools = srv.tools.map { tool ->
                            if (tool.name == toolName) tool.copy(enabled = enabled) else tool
                        },
                    )
                } else {
                    srv
                }
            }
        }
        return Result.success(Unit)
    }

    override suspend fun testMcpServer(name: String): Result<String> =
        Result.success("Mock MCP server `$name` responded in 18 ms")

    override suspend fun openTerminal(
        cols: Int,
        rows: Int,
        cwd: String?,
    ): Result<TerminalTransportMode> {
        val mode = if (simulatedPtyUnavailable) {
            TerminalTransportMode.RPC_FALLBACK
        } else {
            TerminalTransportMode.MOCK_PTY
        }
        _terminalMode.value = mode
        return Result.success(mode)
    }

    override suspend fun sendTerminalInput(text: String): Result<Unit> {
        when (text) {
            "\t" -> {
                _terminalOutput.update { "$it[Tab] app/  docs/  gradle/  settings.gradle.kts\n$ " }
                return Result.success(Unit)
            }
            "\u001b" -> {
                _terminalOutput.update { "$it[Esc]\n$ " }
                return Result.success(Unit)
            }
            "\u001b[A" -> {
                _terminalOutput.update { "$it[↑] hermes status\n$ " }
                return Result.success(Unit)
            }
            "\u001b[B" -> {
                _terminalOutput.update { "$it[↓]\n$ " }
                return Result.success(Unit)
            }
            "\u001b[C" -> {
                _terminalOutput.update { "$it[→]" }
                return Result.success(Unit)
            }
            "\u001b[D" -> {
                _terminalOutput.update { "$it[←]" }
                return Result.success(Unit)
            }
        }
        val cmd = text.trimEnd('\r', '\n')
        val output = when {
            cmd == "ls" -> "app/\ndocs/\ngradle/\nbuild.gradle.kts\nsettings.gradle.kts\n"
            cmd == "pwd" -> "/home/hermes/workspace\n"
            cmd.startsWith("hermes status") -> "hermes-agent v2026.12 | gateway: 127.0.0.1:9119 | status: healthy\n"
            cmd.isEmpty() -> ""
            else -> "Executed: $cmd\n"
        }
        _terminalOutput.update { "$it$cmd\n$output$ " }
        return Result.success(Unit)
    }

    override suspend fun sendTerminalCtrlC(): Result<Unit> {
        _terminalOutput.update { "$it^C\n$ " }
        return Result.success(Unit)
    }

    override suspend fun resizeTerminal(cols: Int, rows: Int): Result<Unit> = Result.success(Unit)

    override suspend fun refreshProcesses(): Result<List<TerminalProcessEntry>> =
        Result.success(_terminalProcesses.value)

    override suspend fun killProcess(processId: String): Result<Unit> {
        _terminalProcesses.update { list ->
            list.map { if (it.processId == processId) it.copy(running = false, exitCode = 137) else it }
        }
        return Result.success(Unit)
    }

    override suspend fun runDiagnostics(node: GatewayNodeConfig): ConnectionDiagnostics =
        ConnectionDiagnostics(
            nodeId = node.id,
            targetUrl = node.baseUrl,
            checkedAtEpochMs = nowMs(),
            steps = listOf(
                DiagnosticStep("http_health", "HTTP /api/health", DiagnosticStepStatus.PASSED, 11L, 200, "Mock v2026.12 OK"),
                DiagnosticStep("auth_me", "Auth /api/auth/me", DiagnosticStepStatus.PASSED, 8L, 200, "Mock Sandbox Operator"),
                DiagnosticStep("ws_gateway", "WS /api/ws Handshake", DiagnosticStepStatus.PASSED, 14L, 101, "client.hello + session_authority"),
            ),
        )

    fun setSimulatedFallbackMode(enabled: Boolean) {
        simulatedPtyUnavailable = enabled
        _terminalMode.value = if (enabled) TerminalTransportMode.RPC_FALLBACK else TerminalTransportMode.MOCK_PTY
    }

    suspend fun simulateTransientDisconnect(nodeId: String = "mock-local") {
        _connectionState.value = ConnectionState.Reconnecting(
            nodeId = nodeId,
            attempt = 1,
            nextRetryDelayMs = 450L,
            lastError = "Simulated gateway restart (1013)",
        )
        if (stepDelayMs > 0) delay(stepDelayMs)
        _connectionState.value = ConnectionState.Ready(
            nodeId = nodeId,
            serverVersion = "mock-2026.12",
            rttMs = 16L,
            sessionAuthority = true,
            replayEpoch = "mock-epoch-2",
            isMock = true,
        )
    }

    private fun appendMessage(sessionId: String, message: ChatMessage) {
        _messagesBySession.update { map ->
            map + (sessionId to (map[sessionId].orEmpty() + message))
        }
    }

    private fun updateAssistant(
        sessionId: String,
        messageId: String,
        transform: (ChatMessage) -> ChatMessage,
    ) {
        _messagesBySession.update { map ->
            val updated = map[sessionId].orEmpty().map { msg ->
                if (msg.id == messageId) transform(msg) else msg
            }
            map + (sessionId to updated)
        }
    }

    private fun isDangerousPrompt(text: String): Boolean {
        val lower = text.lowercase()
        return listOf("rm ", "sudo", "deploy", "delete", "drop ", "migrate", "/danger").any { it in lower }
    }

    private fun buildMockMarkdownChunks(
        prompt: String,
        attachments: List<ChatAttachment> = emptyList(),
    ): List<String> {
        val attachmentNote = if (attachments.isNotEmpty()) {
            val labels = attachments.joinToString(", ") { "`${it.displayName}`" }
            "Received ${attachments.size} attachment(s): $labels.\n\n"
        } else {
            ""
        }
        val title = prompt.trim().ifBlank { attachments.firstOrNull()?.displayName ?: "request" }.take(60)
        return listOf(
            "${attachmentNote}Completed analysis for **$title**.\n\n",
            "| Check | Scope | Result |\n|---|---|---|\n| Gateway | `/api/ws` | Ready |\n| Storage | Tink AEAD | Verified |\n\n",
            "```kotlin\nval status = gateway.probeHealth(profile = \"default\")\nprintln(status.displayVersion)\n```\n",
        )
    }

    companion object {
        private fun seedSessions(now: Long): List<SessionSummary> = listOf(
            SessionSummary(
                sessionId = "mock-session-1",
                title = "Gateway Operations",
                lastPreview = "All gateway health probes passed",
                updatedAtEpochMs = now - 60_000L,
                model = "claude-sonnet-4.5",
                provider = "anthropic",
            ),
            SessionSummary(
                sessionId = "mock-session-2",
                title = "Kotlin Build & Deploy Audit",
                lastPreview = "Ready to inspect Gradle toolchain",
                updatedAtEpochMs = now - 300_000L,
                model = "gpt-5.2-codex",
                provider = "openai",
            ),
        )

        private fun seedMessages(now: Long): Map<String, List<ChatMessage>> = mapOf(
            "mock-session-1" to listOf(
                ChatMessage(
                    id = "seed-msg-1",
                    sessionId = "mock-session-1",
                    role = ChatRole.ASSISTANT,
                    content = "Connected to **Offline Demo Sandbox**. Try sending a normal prompt, or type `sudo deploy release` to trigger the M3 Expressive Danger Approval flow.",
                    status = MessageStatus.COMPLETE,
                    usage = TokenUsage(inputTokens = 120, outputTokens = 34),
                    createdAtEpochMs = now - 60_000L,
                ),
            ),
        )

        private fun seedInbox(): List<InboxItem> = listOf(
            InboxItem(
                sessionId = "inbox-cron-nightly",
                jobId = "cron-nightly-audit",
                jobName = "Nightly Security Audit",
                deliveredAt = "2026-12-11T04:00:00Z",
                preview = "0 critical vulnerabilities; 2 dependencies eligible for minor security updates.",
                unread = true,
                running = false,
            ),
            InboxItem(
                sessionId = "inbox-cron-disk",
                jobId = "cron-disk-watch",
                jobName = "Host Disk & Tailscale Check",
                deliveredAt = "2026-12-11T08:30:00Z",
                preview = "NVMe usage at 41%. Tailscale peer latency 12 ms.",
                unread = false,
                running = false,
            ),
            InboxItem(
                sessionId = "inbox-cron-live",
                jobId = "cron-backup-sync",
                jobName = "Incremental Snapshot Sync (Running)",
                deliveredAt = "Just now",
                preview = "Streaming archive verification (read-only until job completes)...",
                unread = true,
                running = true,
            ),
        )

        private fun seedCronJobs(): List<CronJob> = listOf(
            CronJob(
                id = "cron-nightly-audit",
                name = "Nightly Security Audit",
                schedule = "0 4 * * *",
                prompt = "Audit dependencies and open ports on host gateway",
                lastRunSummary = "0 critical vulnerabilities",
                nextRunAt = "Tomorrow 04:00",
            ),
            CronJob(
                id = "cron-backup-sync",
                name = "Incremental Snapshot Sync",
                schedule = "*/30 * * * *",
                prompt = "Verify offsite snapshot checksums",
                running = true,
                lastRunSummary = "Running...",
            ),
        )

        private fun seedSkills(): List<SkillItem> = listOf(
            SkillItem(
                name = "git-release-guard",
                description = "Verifies clean git tree, changelog, and release tags before publishing.",
                category = "devops",
                enabled = true,
                locked = false,
                content = "# git-release-guard\n\nEnsures no untracked secrets or failing tests before tagging.",
            ),
            SkillItem(
                name = "postgres-read-audit",
                description = "Read-only query planner and index advisor for production PostgreSQL.",
                category = "data",
                enabled = true,
                locked = true,
                content = "# postgres-read-audit\n\nLocked by operator policy. Executes EXPLAIN (ANALYZE, BUFFERS) safely.",
            ),
        )

        private fun seedMemory(): MemoryOverview = MemoryOverview(
            provider = "builtin",
            documents = listOf(
                MemoryDocument(
                    id = "builtin:memory",
                    title = "MEMORY.md",
                    kind = MemoryKind.MEMORY,
                    content = "- Primary workstation runs AGP 9.3.3 on JDK 25.\n- Remote gateway listens on 127.0.0.1:9119 behind Tailscale.",
                ),
                MemoryDocument(
                    id = "builtin:user",
                    title = "USER.md",
                    kind = MemoryKind.USER,
                    content = "- Prefers concise engineering diagnostics and strict explicit approvals for destructive shell calls.",
                ),
                MemoryDocument(
                    id = "profile:default:soul",
                    title = "SOUL.md",
                    kind = MemoryKind.SOUL,
                    content = "# Hermes Persona\nCalm, accurate systems collaborator prioritizing safety and verifiable facts.",
                ),
            ),
        )

        private fun seedMcpServers(): List<McpServerInfo> = listOf(
            McpServerInfo(
                name = "github-mcp",
                transport = "stdio",
                endpointOrCommand = "npx @modelcontextprotocol/server-github",
                enabled = true,
                status = McpServerStatus.CONNECTED,
                tools = listOf(
                    McpToolInfo("list_pull_requests", "List open PRs", enabled = true, readOnly = true),
                    McpToolInfo("create_issue", "Create GitHub issue", enabled = false, readOnly = false),
                ),
            ),
            McpServerInfo(
                name = "sentry-remote",
                transport = "streamable-http",
                endpointOrCommand = "https://mcp.sentry.example/sse",
                enabled = true,
                status = McpServerStatus.NEEDS_AUTH,
                authUrl = "https://sentry.example/oauth/authorize",
                tools = listOf(
                    McpToolInfo("query_issues", "Search error groups", enabled = true, readOnly = true),
                ),
            ),
        )

        private fun evaluateMockSmartVerdict(prompt: String): String {
            val lower = prompt.lowercase()
            return when {
                listOf("rm -rf", "drop ", "wipe", "mkfs", "smart_deny").any { it in lower } -> "deny"
                listOf("escalate", "deploy", "migrate", "/danger").any { it in lower } -> "escalate"
                else -> "approve"
            }
        }

        private fun seedSlashCommands(): List<SlashCommandItem> = listOf(
            SlashCommandItem("/help", "/help", "List available gateway slash commands"),
            SlashCommandItem("/status", "/status", "Inspect gateway & active model telemetry"),
            SlashCommandItem("/compress", "/compress", "Summarize older context to reduce token load"),
            SlashCommandItem("/yolo", "/yolo", "Toggle YOLO auto-approve for this session or globally"),
            SlashCommandItem("/approvals", "/approvals", "Show or set global approval mode (manual | smart | off)"),
            SlashCommandItem("/danger", "/danger", "Simulate dangerous shell approval flow"),
        )
    }
}
