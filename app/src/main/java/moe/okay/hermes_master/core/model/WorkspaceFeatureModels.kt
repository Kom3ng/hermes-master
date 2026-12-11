package moe.okay.hermes_master.core.model

import kotlinx.serialization.Serializable

@Serializable
data class InboxItem(
    val sessionId: String,
    val jobId: String,
    val jobName: String,
    val deliveredAt: String,
    val preview: String,
    val unread: Boolean,
    val running: Boolean,
)

@Serializable
data class CronJob(
    val id: String,
    val name: String,
    val schedule: String,
    val prompt: String,
    val profile: String = "default",
    val deliver: String = "inbox",
    val paused: Boolean = false,
    val running: Boolean = false,
    val lastRunSummary: String? = null,
    val nextRunAt: String? = null,
)

@Serializable
data class SkillItem(
    val name: String,
    val description: String,
    val category: String = "general",
    val enabled: Boolean = true,
    val locked: Boolean = false,
    val source: String = "builtin",
    val content: String = "",
)

enum class MemoryKind {
    MEMORY,
    USER,
    SOUL,
}

@Serializable
data class MemoryDocument(
    val id: String,
    val title: String,
    val kind: MemoryKind,
    val content: String,
    val updatedAt: String = "",
)

@Serializable
data class MemoryOverview(
    val provider: String = "builtin",
    val builtinMemoryPath: String = "~/.hermes/MEMORY.md",
    val builtinUserPath: String = "~/.hermes/USER.md",
    val soulPath: String = "~/.hermes/SOUL.md",
    val documents: List<MemoryDocument> = emptyList(),
)

enum class McpServerStatus {
    CONNECTED,
    NEEDS_AUTH,
    ERROR,
    DISABLED,
}

@Serializable
data class McpToolInfo(
    val name: String,
    val description: String = "",
    val enabled: Boolean = true,
    val readOnly: Boolean = false,
)

@Serializable
data class McpServerInfo(
    val name: String,
    val transport: String = "stdio",
    val endpointOrCommand: String = "",
    val enabled: Boolean = true,
    val status: McpServerStatus = McpServerStatus.CONNECTED,
    val authUrl: String? = null,
    val lastError: String? = null,
    val tools: List<McpToolInfo> = emptyList(),
)

enum class TerminalTransportMode {
    HOST_PTY,
    RPC_FALLBACK,
    MOCK_PTY,
}

@Serializable
data class HostTerminalMeta(
    val shell: String = "/bin/bash",
    val cwd: String = "~",
    val terminalId: String = "",
    val reconnected: Boolean = false,
    val truncated: Boolean = false,
)

@Serializable
data class TerminalProcessEntry(
    val processId: String,
    val command: String,
    val running: Boolean = true,
    val exitCode: Int? = null,
)

data class TerminalOutputChunk(
    val text: String,
    val isError: Boolean = false,
    val receivedAtMs: Long = 0L,
)
