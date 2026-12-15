package moe.okay.hermes_master.data.hermes

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import moe.okay.hermes_master.core.model.ApprovalChoice
import moe.okay.hermes_master.core.model.ApprovalMode
import moe.okay.hermes_master.core.model.ChatMessage
import moe.okay.hermes_master.core.model.ConnectionDiagnostics
import moe.okay.hermes_master.core.model.ConnectionState
import moe.okay.hermes_master.core.model.CronJob
import moe.okay.hermes_master.core.model.GatewayNodeConfig
import moe.okay.hermes_master.core.model.HermesNotificationEvent
import moe.okay.hermes_master.core.model.HostTerminalMeta
import moe.okay.hermes_master.core.model.InboxItem
import moe.okay.hermes_master.core.model.McpServerInfo
import moe.okay.hermes_master.core.model.MemoryKind
import moe.okay.hermes_master.core.model.MemoryOverview
import moe.okay.hermes_master.core.model.OutgoingAttachmentPayload
import moe.okay.hermes_master.core.model.PendingApproval
import moe.okay.hermes_master.core.model.SessionSummary
import moe.okay.hermes_master.core.model.SkillItem
import moe.okay.hermes_master.core.model.SlashCommandItem
import moe.okay.hermes_master.core.model.SlashDispatchResult
import moe.okay.hermes_master.core.model.TerminalProcessEntry
import moe.okay.hermes_master.core.model.TerminalTransportMode

/**
 * Unified gateway workspace contract implemented by both [RealHermesClient] and [MockHermesClient].
 */
interface HermesClient {
    val connectionState: StateFlow<ConnectionState>
    val sessions: StateFlow<List<SessionSummary>>
    val activeSessionId: StateFlow<String?>
    val messagesBySession: StateFlow<Map<String, List<ChatMessage>>>
    val pendingApprovals: StateFlow<List<PendingApproval>>
    val approvalMode: StateFlow<ApprovalMode>
    val inboxItems: StateFlow<List<InboxItem>>
    val cronJobs: StateFlow<List<CronJob>>
    val skills: StateFlow<List<SkillItem>>
    val memoryOverview: StateFlow<MemoryOverview>
    val mcpServers: StateFlow<List<McpServerInfo>>
    val terminalMode: StateFlow<TerminalTransportMode>
    val terminalOutput: StateFlow<String>
    val terminalMeta: StateFlow<HostTerminalMeta?>
    val terminalProcesses: StateFlow<List<TerminalProcessEntry>>
    val slashCommands: StateFlow<List<SlashCommandItem>>
    val notificationEvents: SharedFlow<HermesNotificationEvent>
    val isBootstrapping: StateFlow<Boolean>
    val loadingSessionId: StateFlow<String?>

    suspend fun connect(node: GatewayNodeConfig, profile: String)
    suspend fun disconnect()

    suspend fun refreshSessions(): Result<List<SessionSummary>>
    suspend fun createSession(title: String? = null): Result<SessionSummary>
    suspend fun openSession(sessionId: String): Result<SessionSummary>
    suspend fun setSessionPinned(sessionId: String, pinned: Boolean): Result<SessionSummary>
    suspend fun deleteSession(sessionId: String): Result<Unit>
    suspend fun sendPrompt(
        sessionId: String,
        text: String,
        attachments: List<OutgoingAttachmentPayload> = emptyList(),
    ): Result<Unit>
    suspend fun fetchRemoteMediaBytes(remotePath: String): Result<ByteArray>
    suspend fun interruptSession(sessionId: String): Result<Unit>
    suspend fun steerSession(sessionId: String, text: String): Result<Unit>
    suspend fun respondApproval(approvalKey: String, choice: ApprovalChoice, reason: String? = null): Result<Unit>

    suspend fun refreshApprovalMode(): Result<ApprovalMode>
    suspend fun setApprovalMode(mode: ApprovalMode): Result<ApprovalMode>
    suspend fun setSessionYolo(sessionId: String, enabled: Boolean): Result<Boolean>

    suspend fun fetchSlashSuggestions(prefix: String, sessionId: String? = null): Result<List<SlashCommandItem>>
    suspend fun dispatchSlashCommand(command: String, sessionId: String? = null): Result<SlashDispatchResult>

    suspend fun refreshInbox(): Result<List<InboxItem>>
    suspend fun markInboxRead(sessionId: String, read: Boolean = true): Result<Unit>
    suspend fun promoteInboxToChat(sessionId: String, initialPrompt: String? = null): Result<SessionSummary>

    suspend fun refreshCronJobs(): Result<List<CronJob>>
    suspend fun triggerCronJob(jobId: String): Result<Unit>
    suspend fun setCronPaused(jobId: String, paused: Boolean): Result<Unit>

    suspend fun refreshSkills(): Result<List<SkillItem>>
    suspend fun loadSkillContent(name: String): Result<String>
    suspend fun toggleSkill(name: String, enabled: Boolean): Result<Unit>
    suspend fun lockSkill(name: String, locked: Boolean): Result<Unit>

    suspend fun refreshMemory(): Result<MemoryOverview>
    suspend fun updateMemoryDocument(kind: MemoryKind, content: String): Result<Unit>

    suspend fun refreshMcpServers(): Result<List<McpServerInfo>>
    suspend fun setMcpServerEnabled(name: String, enabled: Boolean): Result<Unit>
    suspend fun setMcpToolEnabled(serverName: String, toolName: String, enabled: Boolean): Result<Unit>
    suspend fun testMcpServer(name: String): Result<String>

    suspend fun openTerminal(cols: Int = 80, rows: Int = 24, cwd: String? = null): Result<TerminalTransportMode>
    suspend fun sendTerminalInput(text: String): Result<Unit>
    suspend fun sendTerminalCtrlC(): Result<Unit>
    suspend fun resizeTerminal(cols: Int, rows: Int): Result<Unit>
    suspend fun refreshProcesses(): Result<List<TerminalProcessEntry>>
    suspend fun killProcess(processId: String): Result<Unit>

    suspend fun runDiagnostics(node: GatewayNodeConfig): ConnectionDiagnostics
}
