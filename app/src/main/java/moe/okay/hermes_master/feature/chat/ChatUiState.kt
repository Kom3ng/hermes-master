package moe.okay.hermes_master.feature.chat

import moe.okay.hermes_master.BuildConfig
import moe.okay.hermes_master.core.designsystem.components.HermesApprovalDecision
import moe.okay.hermes_master.core.designsystem.components.HermesConnectionStatus
import moe.okay.hermes_master.core.model.ApprovalChoice
import moe.okay.hermes_master.core.model.ApprovalMode
import moe.okay.hermes_master.core.model.ApprovalStatus
import moe.okay.hermes_master.core.model.ChatMessage
import moe.okay.hermes_master.core.model.ChatRole
import moe.okay.hermes_master.core.model.ComposerAttachment
import moe.okay.hermes_master.core.model.ConnectionState
import moe.okay.hermes_master.core.model.GatewayNodeConfig
import moe.okay.hermes_master.core.model.MessageStatus
import moe.okay.hermes_master.core.model.PendingApproval
import moe.okay.hermes_master.core.model.SessionSummary
import moe.okay.hermes_master.core.model.SlashCommandItem
import moe.okay.hermes_master.core.model.TokenUsage

data class ChatUiState(
    val connectionState: ConnectionState = ConnectionState.Idle,
    val nodes: List<GatewayNodeConfig> = emptyList(),
    val activeNode: GatewayNodeConfig? = null,
    val useMockMode: Boolean = BuildConfig.DEBUG,
    val sessions: List<SessionSummary> = emptyList(),
    val activeSessionId: String? = null,
    val activeSession: SessionSummary? = null,
    val messages: List<ChatMessage> = emptyList(),
    val pendingApprovals: List<PendingApproval> = emptyList(),
    val sessionPendingApprovals: List<PendingApproval> = emptyList(),
    val approvalMode: ApprovalMode = ApprovalMode.MANUAL,
    val isUpdatingApprovalPolicy: Boolean = false,
    val slashCommands: List<SlashCommandItem> = emptyList(),
    val slashSuggestions: List<SlashCommandItem> = emptyList(),
    val showSlashPalette: Boolean = false,
    val isStreaming: Boolean = false,
    val pendingAttachments: List<ComposerAttachment> = emptyList(),
    val isUploadingAttachments: Boolean = false,
    val slashOutputNotice: String? = null,
    val errorBanner: String? = null,
    val submittingApprovalKeys: Set<String> = emptySet(),
    val mutatingSessionIds: Set<String> = emptySet(),
    val isBootstrapping: Boolean = false,
    val openingSessionId: String? = null,
    val isCreatingSession: Boolean = false,
    val isSendingPrompt: Boolean = false,
    val isInterrupting: Boolean = false,
    val isSwitchingNode: Boolean = false,
    val sessionTokenTotals: TokenUsage = TokenUsage(),
) {
    val isSessionYolo: Boolean
        get() = activeSession?.yolo == true

    val isEffectiveYolo: Boolean
        get() = approvalMode == ApprovalMode.OFF || isSessionYolo

    val isAwaitingFirstAssistantToken: Boolean
        get() = isStreaming && messages.lastOrNull()?.role == ChatRole.USER

    val hasTopBarActivity: Boolean
        get() = openingSessionId != null ||
            isCreatingSession ||
            isSendingPrompt ||
            isUploadingAttachments ||
            isSwitchingNode ||
            (isBootstrapping && messages.isNotEmpty())
}

fun ConnectionState.toBadgeStatus(): HermesConnectionStatus = when (this) {
    is ConnectionState.Ready -> if (isMock) HermesConnectionStatus.Mock else HermesConnectionStatus.Connected
    is ConnectionState.Connecting,
    is ConnectionState.Handshaking,
    -> HermesConnectionStatus.Connecting
    is ConnectionState.Reconnecting,
    is ConnectionState.StallProbing,
    -> HermesConnectionStatus.Reconnecting
    is ConnectionState.AuthRequired -> HermesConnectionStatus.AuthError
    ConnectionState.Idle,
    is ConnectionState.Disconnected,
    -> HermesConnectionStatus.Offline
}

fun ConnectionState.toBadgeDetail(): String? = when (this) {
    is ConnectionState.Ready -> rttMs?.let { "${it} ms" } ?: if (isMock) "9119" else null
    is ConnectionState.Connecting -> if (attempt > 0) "#$attempt" else null
    is ConnectionState.Handshaking -> if (resumedHandshake) "resume" else "hello"
    is ConnectionState.Reconnecting -> "#$attempt"
    is ConnectionState.StallProbing -> "probe #$consecutiveFailures"
    is ConnectionState.AuthRequired -> closeCode?.let { "WS $it" } ?: "auth"
    is ConnectionState.Disconnected -> null
    ConnectionState.Idle -> null
}

fun HermesApprovalDecision.toApprovalChoice(): ApprovalChoice = when (this) {
    HermesApprovalDecision.Deny -> ApprovalChoice.DENY
    HermesApprovalDecision.Once -> ApprovalChoice.ONCE
    HermesApprovalDecision.Session -> ApprovalChoice.SESSION
    HermesApprovalDecision.Always -> ApprovalChoice.ALWAYS
}

fun PendingApproval.isActionable(): Boolean =
    status == ApprovalStatus.PENDING

fun PendingApproval.toAllowedDecisions(): Set<HermesApprovalDecision> {
    val allowed = LinkedHashSet<HermesApprovalDecision>()
    val wireChoices = choices.ifEmpty {
        listOf(ApprovalChoice.ONCE, ApprovalChoice.SESSION, ApprovalChoice.ALWAYS, ApprovalChoice.DENY)
    }
    for (choice in wireChoices) {
        when (choice) {
            ApprovalChoice.DENY -> allowed.add(HermesApprovalDecision.Deny)
            ApprovalChoice.ONCE -> allowed.add(HermesApprovalDecision.Once)
            ApprovalChoice.SESSION -> if (allowSession && !smartDenied) {
                allowed.add(HermesApprovalDecision.Session)
            }
            ApprovalChoice.ALWAYS -> if (allowPermanent && !smartDenied) {
                allowed.add(HermesApprovalDecision.Always)
            }
        }
    }
    return allowed.ifEmpty {
        setOf(HermesApprovalDecision.Deny, HermesApprovalDecision.Once)
    }
}

fun List<ChatMessage>.hasStreamingTurn(): Boolean =
    any { it.status == MessageStatus.STREAMING }

fun List<ChatMessage>.accumulateTokenUsage(): TokenUsage {
    var input = 0
    var output = 0
    var reasoning = 0
    var cached = 0
    for (msg in this) {
        val usage = msg.usage ?: continue
        input += usage.inputTokens
        output += usage.outputTokens
        reasoning += usage.reasoningTokens
        cached += usage.cachedInputTokens
    }
    return TokenUsage(
        inputTokens = input,
        outputTokens = output,
        reasoningTokens = reasoning,
        cachedInputTokens = cached,
    )
}
