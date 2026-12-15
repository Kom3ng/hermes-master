package moe.okay.hermes_master.core.model

import kotlinx.serialization.Serializable

@Serializable
data class NotificationPreferences(
    val enabled: Boolean = true,
    val notifyApprovals: Boolean = true,
    val notifyTurnComplete: Boolean = true,
    val notifyTurnError: Boolean = true,
    val notifyInbox: Boolean = true,
    val backgroundKeepAlive: Boolean = true,
)

sealed interface HermesNotificationEvent {
    data class ApprovalRequested(val approval: PendingApproval) : HermesNotificationEvent
    data class ApprovalResolved(val approvalKey: String) : HermesNotificationEvent
    data class TurnCompleted(
        val sessionId: String,
        val sessionTitle: String,
        val replyPreview: String,
    ) : HermesNotificationEvent

    data class TurnFailed(
        val sessionId: String,
        val sessionTitle: String,
        val errorMessage: String,
    ) : HermesNotificationEvent

    data class InboxArrived(val item: InboxItem) : HermesNotificationEvent
}

data class NotificationNavTarget(
    val tab: String,
    val sessionId: String? = null,
    val nonce: Long = System.nanoTime(),
) {
    companion object {
        const val TAB_CHAT = "chat"
        const val TAB_INBOX = "inbox"
    }
}
