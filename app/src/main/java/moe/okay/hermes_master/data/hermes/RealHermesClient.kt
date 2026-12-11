package moe.okay.hermes_master.data.hermes

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import moe.okay.hermes_master.core.model.ApprovalChoice
import moe.okay.hermes_master.core.model.ChatMessage
import moe.okay.hermes_master.core.model.ChatRole
import moe.okay.hermes_master.core.model.ConnectionDiagnostics
import moe.okay.hermes_master.core.model.ConnectionState
import moe.okay.hermes_master.core.model.CronJob
import moe.okay.hermes_master.core.model.DiagnosticStep
import moe.okay.hermes_master.core.model.DiagnosticStepStatus
import moe.okay.hermes_master.core.model.GatewayNodeConfig
import moe.okay.hermes_master.core.model.HostTerminalMeta
import moe.okay.hermes_master.core.model.InboundFrame
import moe.okay.hermes_master.core.model.InboxItem
import moe.okay.hermes_master.core.model.McpServerInfo
import moe.okay.hermes_master.core.model.MemoryKind
import moe.okay.hermes_master.core.model.MemoryOverview
import moe.okay.hermes_master.core.model.MessageStatus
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
import moe.okay.hermes_master.core.network.ApprovalOutboundAction
import moe.okay.hermes_master.core.network.HermesApprovalStateMachine
import moe.okay.hermes_master.core.network.HermesRestClient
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
        onInteractiveServerRequest = { request ->
            if (request.method == "approval") {
                approvalStateMachine.onServerApprovalRequest(request) != null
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

    private val turnAccumulators = ConcurrentHashMap<String, TurnSegmentAccumulator>()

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
    }

    override suspend fun connect(node: GatewayNodeConfig, profile: String) {
        scopedScope?.cancel("Switched owner scope")
        scopedScope = CoroutineScope(appScope.coroutineContext + SupervisorJob())
        currentNode = node
        currentProfile = profile.ifBlank { node.defaultProfile }

        _sessions.value = emptyList()
        _activeSessionId.value = null
        _messagesBySession.value = emptyMap()
        turnAccumulators.clear()
        approvalStateMachine.clearAll()

        wsClient.connect(
            node = node,
            secretProvider = { nodeId -> credentialVault.getSecret(nodeId) },
            trackedSessionIdsProvider = { _sessions.value.map { it.sessionId } },
        )

        scopedScope?.launch {
            wsClient.connectionState.collect { state ->
                if (state is ConnectionState.Ready) {
                    refreshSessions()
                    refreshInbox()
                    refreshCommandsCatalog()
                }
            }
        }
    }

    override suspend fun disconnect() {
        scopedScope?.cancel("Disconnected")
        scopedScope = null
        hostTerminalClient.disconnect()
        wsClient.disconnect()
        currentNode = null
    }

    override suspend fun refreshSessions(): Result<List<SessionSummary>> = runCatching {
        val result = wsClient.callRpc(
            method = "session.list",
            params = buildJsonObject {
                put("profile", currentProfile)
                put("limit", 50)
            },
        ) as? JsonObject ?: JsonObject(emptyMap())
        val items = (result["sessions"] as? JsonArray).orEmpty().mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val sid = obj.str("session_id") ?: return@mapNotNull null
            SessionSummary(
                sessionId = sid,
                title = obj.str("title") ?: sid,
                profile = obj.str("profile") ?: currentProfile,
                source = obj.str("source") ?: "gui",
                running = obj.bool("running") ?: false,
                unread = obj.bool("unread") ?: false,
                revision = obj.long("revision") ?: 0L,
                executionGeneration = obj.long("execution_generation") ?: 0L,
                model = obj.str("model"),
                provider = obj.str("provider"),
                lastPreview = obj.str("preview").orEmpty(),
            )
        }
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
        val summary = parseSessionSnapshot(res, fallbackTitle = title ?: "New Session")
        _activeSessionId.value = summary.sessionId
        upsertSessionSummary(summary)
        approvalStateMachine.restoreOpenRequests(summary.sessionId, res["open_requests"] as? JsonArray)
        summary
    }

    override suspend fun openSession(sessionId: String): Result<SessionSummary> = runCatching {
        val params = buildJsonObject {
            put("session_id", sessionId)
            put("profile", currentProfile)
        }
        val res = wsClient.callRpc("session.resume", params) as JsonObject
        val summary = parseSessionSnapshot(res, fallbackTitle = sessionId)
        _activeSessionId.value = summary.sessionId
        upsertSessionSummary(summary)
        approvalStateMachine.restoreOpenRequests(summary.sessionId, res["open_requests"] as? JsonArray)
        summary
    }

    override suspend fun sendPrompt(sessionId: String, text: String): Result<Unit> = runCatching {
        val userMsg = ChatMessage(
            id = "u-${UUID.randomUUID()}",
            sessionId = sessionId,
            role = ChatRole.USER,
            content = text,
            status = MessageStatus.COMPLETE,
            createdAtEpochMs = nowMs(),
        )
        appendMessage(sessionId, userMsg)
        wsClient.isTurnActive = true

        val params = buildJsonObject {
            put("session_id", sessionId)
            put("text", text)
            put("submission_id", UUID.randomUUID().toString())
            put("surface", "android")
        }
        wsClient.callRpc("prompt.submit", params)
    }.map { }

    override suspend fun interruptSession(sessionId: String): Result<Unit> = runCatching {
        val gen = _sessions.value.firstOrNull { it.sessionId == sessionId }?.executionGeneration ?: 0L
        wsClient.callRpc(
            method = "session.interrupt",
            params = buildJsonObject {
                put("session_id", sessionId)
                put("execution_generation", gen)
            },
        )
        wsClient.isTurnActive = false
    }

    override suspend fun steerSession(sessionId: String, text: String): Result<Unit> = runCatching {
        val gen = _sessions.value.firstOrNull { it.sessionId == sessionId }?.executionGeneration ?: 0L
        wsClient.callRpc(
            method = "session.steer",
            params = buildJsonObject {
                put("session_id", sessionId)
                put("execution_generation", gen)
                put("text", text)
            },
        )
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
                if (!sent) error("Failed to send approval reply")
            }

            is ApprovalOutboundAction.RpcApprovalRespond -> {
                wsClient.callRpc(
                    method = "approval.respond",
                    params = action.toStrictParams(),
                    timeoutMs = moe.okay.hermes_master.core.network.HermesReconnectPolicy.APPROVAL_RESPOND_TIMEOUT_MS,
                )
            }
        }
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
                deliveredAt = obj.str("delivered_at").orEmpty(),
                preview = obj.str("preview").orEmpty(),
                unread = obj.bool("unread") ?: false,
                running = obj.bool("running") ?: false,
            )
        }
        _inboxItems.value = items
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
        when (val res = restClient.controlCronJob(node, secret, jobId, "trigger")) {
            is RestResult.Success -> refreshCronJobs().getOrThrow()
            is RestResult.Unauthorized -> error(res.message)
            is RestResult.NotFound -> error(res.message)
            is RestResult.Failure -> error(res.message)
        }
    }.map { }

    override suspend fun setCronPaused(jobId: String, paused: Boolean): Result<Unit> = runCatching {
        val node = requireNode()
        val secret = credentialVault.getSecret(node.id)
        val action = if (paused) "pause" else "resume"
        when (val res = restClient.controlCronJob(node, secret, jobId, action)) {
            is RestResult.Success -> refreshCronJobs().getOrThrow()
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
            val commands = (res["commands"] as? JsonArray).orEmpty().mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val name = obj.str("name") ?: return@mapNotNull null
                SlashCommandItem(
                    name = name,
                    display = obj.str("display") ?: name,
                    description = obj.str("description").orEmpty(),
                    category = obj.str("category") ?: "general",
                    kind = obj.str("kind") ?: "command",
                )
            }
            if (commands.isNotEmpty()) {
                _slashCommands.value = commands
            }
        }.getOrElse { }
    }

    private fun handleInboundEvent(event: InboundFrame.Event) {
        approvalStateMachine.onCanonicalApprovalEvent(event)

        val sid = event.sessionId ?: _activeSessionId.value
        when (event.type) {
            "sessions.changed" -> {
                inboxRefreshDebounceJob?.cancel()
                inboxRefreshDebounceJob = scopedScope?.launch {
                    delay(1_500L)
                    refreshInbox()
                }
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
                val turnId = event.payload.str("turn_id") ?: "turn-${nowMs()}"
                if (!turnAccumulators.containsKey(turnId)) {
                    turnAccumulators[turnId] = TurnSegmentAccumulator(turnId)
                }
                ensureStreamingAssistantMessage(sid, turnId)
            }

            "message.delta" -> if (sid != null) {
                val delta = TurnSegmentAccumulator.parseDeltaEvent(event)
                val acc = turnAccumulators.getOrPut(delta.turnId) { TurnSegmentAccumulator(delta.turnId) }
                val updatedText = acc.applyDelta(delta.text, delta.segment, delta.offset)
                updateStreamingAssistant(sid, delta.turnId) { msg ->
                    msg.copy(content = updatedText)
                }
            }

            "reasoning.delta", "thinking.delta" -> if (sid != null) {
                val turnId = event.payload.str("turn_id") ?: latestStreamingTurnId(sid) ?: "turn-default"
                val deltaText = event.payload.str("text").orEmpty()
                val acc = turnAccumulators.getOrPut(turnId) { TurnSegmentAccumulator(turnId) }
                val updatedReasoning = acc.appendReasoning(deltaText)
                updateStreamingAssistant(sid, turnId) { msg ->
                    msg.copy(reasoningText = updatedReasoning)
                }
            }

            "message.interim" -> if (sid != null) {
                val turnId = event.payload.str("turn_id") ?: latestStreamingTurnId(sid) ?: "turn-default"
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
                val turnId = event.payload.str("turn_id") ?: latestStreamingTurnId(sid) ?: "turn-default"
                applyToolEvent(sid, turnId, event)
            }

            "message.complete" -> if (sid != null) {
                wsClient.isTurnActive = false
                val turnId = event.payload.str("turn_id") ?: latestStreamingTurnId(sid) ?: "turn-default"
                val acc = turnAccumulators.remove(turnId) ?: TurnSegmentAccumulator(turnId)
                val finalContent = acc.applyComplete(
                    finalText = event.payload.str("text"),
                    reasoning = event.payload.str("reasoning"),
                )
                val rawStatus = event.payload.str("status") ?: "complete"
                val finalStatus = when (rawStatus) {
                    "interrupted" -> MessageStatus.INTERRUPTED
                    "error" -> MessageStatus.ERROR
                    else -> MessageStatus.COMPLETE
                }
                val usageObj = event.payload["usage"] as? JsonObject
                val usage = usageObj?.let {
                    TokenUsage(
                        inputTokens = (it["input_tokens"] as? JsonPrimitive)?.intOrNull ?: 0,
                        outputTokens = (it["output_tokens"] as? JsonPrimitive)?.intOrNull ?: 0,
                        reasoningTokens = (it["reasoning_tokens"] as? JsonPrimitive)?.intOrNull ?: 0,
                        cachedInputTokens = (it["cached_input_tokens"] as? JsonPrimitive)?.intOrNull ?: 0,
                    )
                }
                updateStreamingAssistant(sid, turnId) { msg ->
                    msg.copy(
                        content = finalContent.ifEmpty { msg.content },
                        reasoningText = acc.renderedReasoning().ifEmpty { msg.reasoningText },
                        status = finalStatus,
                        usage = usage ?: msg.usage,
                        errorMessage = event.payload.str("error") ?: event.payload.str("failure_reason"),
                    )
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
        val toolId = payload.str("tool_id") ?: payload.str("name") ?: return
        val name = payload.str("name") ?: toolId
        updateStreamingAssistant(sessionId, turnId) { msg ->
            val currentTools = msg.toolCalls.toMutableList()
            val index = currentTools.indexOfFirst { it.toolId == toolId }
            val existing = if (index >= 0) currentTools[index] else ToolCallStep(toolId = toolId, name = name)
            val updated = when (event.type) {
                "tool.generating" -> existing.copy(status = ToolCallStatus.GENERATING)
                "tool.start" -> existing.copy(
                    status = ToolCallStatus.RUNNING,
                    context = payload.str("context"),
                    argsPreview = payload.str("args_text") ?: payload.str("preview").orEmpty(),
                )
                "tool.progress" -> existing.copy(
                    status = ToolCallStatus.RUNNING,
                    progressPercent = (payload["percent"] as? JsonPrimitive)?.intOrNull,
                    progressMessage = payload.str("message"),
                )
                "tool.complete" -> existing.copy(
                    status = ToolCallStatus.COMPLETED,
                    progressPercent = 100,
                    durationSeconds = payload["duration_s"]?.let { (it as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() },
                    resultSummary = payload.str("summary") ?: payload.str("result_text"),
                    inlineDiff = payload.str("inline_diff"),
                )
                "tool.output_risk" -> existing.copy(
                    riskRedacted = payload.bool("redacted") ?: true,
                )
                else -> existing
            }
            if (index >= 0) currentTools[index] = updated else currentTools.add(updated)
            msg.copy(toolCalls = currentTools)
        }
    }

    private fun parseSessionSnapshot(res: JsonObject, fallbackTitle: String): SessionSummary {
        val sid = res.str("session_id") ?: error("Missing session_id in snapshot")
        return SessionSummary(
            sessionId = sid,
            title = res.str("title") ?: fallbackTitle,
            profile = res.str("profile") ?: currentProfile,
            running = res.bool("running") ?: false,
            revision = res.long("revision") ?: 0L,
            executionGeneration = res.long("execution_generation") ?: 0L,
            subscriptionId = res.str("subscription_id"),
            model = res.str("model"),
            provider = res.str("provider"),
        )
    }

    private fun upsertSessionSummary(summary: SessionSummary) {
        _sessions.update { list ->
            val idx = list.indexOfFirst { it.sessionId == summary.sessionId }
            if (idx >= 0) list.toMutableList().apply { set(idx, summary) } else listOf(summary) + list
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

    private fun requireNode(): GatewayNodeConfig =
        currentNode ?: error("No active gateway node connected")

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

    companion object {
        private const val MAX_TERMINAL_BUFFER_CHARS = 64_000
    }
}
