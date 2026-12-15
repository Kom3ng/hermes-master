package moe.okay.hermes_master.core.model

import kotlinx.serialization.Serializable

@Serializable
data class TokenUsage(
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val reasoningTokens: Int = 0,
    val cachedInputTokens: Int = 0,
    val contextLimit: Int? = null,
) {
    val totalTokens: Int
        get() = inputTokens + outputTokens
}

@Serializable
data class SessionSummary(
    val sessionId: String,
    val title: String,
    val profile: String = "default",
    val source: String = "gui",
    val running: Boolean = false,
    val unread: Boolean = false,
    val revision: Long = 0L,
    val executionGeneration: Long = 0L,
    val subscriptionId: String? = null,
    val model: String? = null,
    val provider: String? = null,
    val updatedAtEpochMs: Long = 0L,
    val lastPreview: String = "",
    val pinned: Boolean = false,
    val yolo: Boolean = false,
    val replayGapDetected: Boolean = false,
)

enum class ToolCallStatus {
    GENERATING,
    RUNNING,
    COMPLETED,
    FAILED,
}

data class ToolCallStep(
    val toolId: String,
    val name: String,
    val status: ToolCallStatus = ToolCallStatus.RUNNING,
    val context: String? = null,
    val argsPreview: String = "",
    val progressPercent: Int? = null,
    val progressMessage: String? = null,
    val durationSeconds: Double? = null,
    val resultSummary: String? = null,
    val outputText: String? = null,
    val inlineDiff: String? = null,
    val riskRedacted: Boolean = false,
)

enum class ChatRole {
    USER,
    ASSISTANT,
    SYSTEM,
}

enum class MessageStatus {
    STREAMING,
    COMPLETE,
    INTERRUPTED,
    ERROR,
}

data class ChatMessage(
    val id: String,
    val sessionId: String,
    val role: ChatRole,
    val turnId: String? = null,
    val content: String,
    val reasoningText: String = "",
    val toolCalls: List<ToolCallStep> = emptyList(),
    val attachments: List<ChatAttachment> = emptyList(),
    val status: MessageStatus = MessageStatus.COMPLETE,
    val usage: TokenUsage? = null,
    val statusNote: String? = null,
    val errorMessage: String? = null,
    val createdAtEpochMs: Long = 0L,
)

@Serializable
data class SlashCommandItem(
    val name: String,
    val display: String,
    val description: String = "",
    val category: String = "general",
    val kind: String = "command",
)

data class SlashDispatchResult(
    val type: String,
    val output: String? = null,
    val display: String? = null,
    val message: String? = null,
    val name: String? = null,
    val notice: String? = null,
)
