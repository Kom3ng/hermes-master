package moe.okay.hermes_master.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class ApprovalMode(val wireValue: String) {
    MANUAL("manual"),
    SMART("smart"),
    OFF("off");

    companion object {
        fun fromWire(value: String?): ApprovalMode? {
            val normalized = value?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.wireValue == normalized }
        }
    }
}

enum class ApprovalPath {
    PATH_A_SERVER_REQUEST,
    PATH_B_CANONICAL_EVENT,
}

enum class ApprovalChoice(val wireValue: String) {
    ONCE("once"),
    SESSION("session"),
    ALWAYS("always"),
    DENY("deny");

    companion object {
        fun fromWire(value: String): ApprovalChoice? =
            entries.firstOrNull { it.wireValue.equals(value.trim(), ignoreCase = true) }
    }
}

enum class ApprovalStatus {
    PENDING,
    SUBMITTED,
    RESOLVED,
    CANCELLED,
    TIMED_OUT,
}

data class PendingApproval(
    val key: String,
    val path: ApprovalPath,
    val sessionId: String,
    val requestId: String? = null,
    val promptId: String? = null,
    val serverRpcId: String? = null,
    val executionGeneration: Long? = null,
    val toolName: String = "shell",
    val kind: String = "command",
    val command: String = "",
    val description: String = "",
    val host: String? = null,
    val filePath: String? = null,
    val access: String? = null,
    val risk: String = "high",
    val choices: List<ApprovalChoice> = listOf(
        ApprovalChoice.ONCE,
        ApprovalChoice.SESSION,
        ApprovalChoice.ALWAYS,
        ApprovalChoice.DENY,
    ),
    val allowSession: Boolean = true,
    val allowPermanent: Boolean = true,
    val smartDenied: Boolean = false,
    val createdAtMs: Long = 0L,
    val deadlineAtMs: Long = 0L,
    val status: ApprovalStatus = ApprovalStatus.PENDING,
)
