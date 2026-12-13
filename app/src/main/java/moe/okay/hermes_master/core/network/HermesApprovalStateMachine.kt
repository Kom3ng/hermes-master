package moe.okay.hermes_master.core.network

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import moe.okay.hermes_master.core.model.ApprovalChoice
import moe.okay.hermes_master.core.model.ApprovalPath
import moe.okay.hermes_master.core.model.ApprovalStatus
import moe.okay.hermes_master.core.model.InboundFrame
import moe.okay.hermes_master.core.model.PendingApproval

sealed interface ApprovalOutboundAction {
    data class ReplyServerRequest(
        val rpcId: String,
        val choice: ApprovalChoice,
        val reason: String? = null,
    ) : ApprovalOutboundAction

    data class RpcApprovalRespond(
        val sessionId: String,
        val executionGeneration: Long,
        val promptId: String,
        val choice: ApprovalChoice,
    ) : ApprovalOutboundAction {
        fun toStrictParams(): JsonObject = buildJsonObject {
            put("session_id", sessionId)
            put("execution_generation", executionGeneration)
            put("prompt_id", promptId)
            put("choice", choice.wireValue)
        }
    }
}

/**
 * Dual-path approval state machine supporting both Path A (`srq-*` server->client
 * `approval` requests) and Path B (`approval.request` -> `approval.respond` -> `approval.settled`).
 */
class HermesApprovalStateMachine(
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val timeoutMs: Long = HermesReconnectPolicy.APPROVAL_RESPOND_TIMEOUT_MS,
) {
    private val _approvals = MutableStateFlow<List<PendingApproval>>(emptyList())
    val approvals: StateFlow<List<PendingApproval>> = _approvals.asStateFlow()

    private val lock = Any()

    fun onServerApprovalRequest(request: InboundFrame.ServerRequest): PendingApproval? {
        if (request.method != "approval") return null
        val params = request.params
        val sessionId = params.str("session_id") ?: return null
        val requestId = params.str("request_id") ?: request.id
        val key = "pathA:$requestId"
        val created = nowMs()
        val choices = parseChoices(params["choices"] as? JsonArray)
        val item = PendingApproval(
            key = key,
            path = ApprovalPath.PATH_A_SERVER_REQUEST,
            sessionId = sessionId,
            requestId = requestId,
            serverRpcId = request.id,
            toolName = params.str("tool_name") ?: "shell",
            kind = params.str("kind") ?: "command",
            command = params.str("command").orEmpty(),
            description = params.str("description").orEmpty(),
            host = params.str("host"),
            filePath = params.str("path"),
            access = params.str("access"),
            risk = params.str("risk") ?: "high",
            choices = choices,
            allowSession = params.bool("allow_session") ?: (ApprovalChoice.SESSION in choices),
            allowPermanent = params.bool("allow_permanent") ?: (ApprovalChoice.ALWAYS in choices),
            smartDenied = params.bool("smart_denied") ?: false,
            createdAtMs = created,
            deadlineAtMs = created + timeoutMs,
            status = ApprovalStatus.PENDING,
        )
        upsertApproval(item)
        return item
    }

    fun onCanonicalApprovalEvent(event: InboundFrame.Event): PendingApproval? {
        val payload = event.payload
        return when (event.type) {
            "approval.request" -> {
                val sid = event.sessionId ?: payload.str("session_id") ?: return null
                val promptId = payload.str("prompt_id") ?: payload.str("request_id") ?: return null
                val gen = payload.long("execution_generation") ?: event.executionGeneration ?: 0L
                val created = nowMs()
                val timeout = payload.long("timeout_s")?.times(1_000L) ?: timeoutMs
                val choices = parseChoices(payload["choices"] as? JsonArray)
                val item = PendingApproval(
                    key = "pathB:$promptId",
                    path = ApprovalPath.PATH_B_CANONICAL_EVENT,
                    sessionId = sid,
                    promptId = promptId,
                    executionGeneration = gen,
                    toolName = payload.str("tool_name") ?: "shell",
                    kind = payload.str("kind") ?: "command",
                    command = payload.str("command").orEmpty(),
                    description = payload.str("description").orEmpty(),
                    host = payload.str("host"),
                    filePath = payload.str("path"),
                    access = payload.str("access"),
                    risk = payload.str("risk") ?: "high",
                    choices = choices,
                    allowSession = ApprovalChoice.SESSION in choices,
                    allowPermanent = ApprovalChoice.ALWAYS in choices,
                    createdAtMs = created,
                    deadlineAtMs = created + timeout,
                    status = ApprovalStatus.PENDING,
                )
                upsertApproval(item)
                item
            }

            "approval.settled" -> {
                val promptId = payload.str("prompt_id")
                val requestId = payload.str("request_id")
                markStatus(promptId = promptId, requestId = requestId, newStatus = ApprovalStatus.RESOLVED)
                null
            }

            "request.cancel", "approval.cancelled" -> {
                val collectedIds = LinkedHashSet<String>()
                (payload["request_ids"] as? JsonArray)?.forEach { elem ->
                    (elem as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let { collectedIds.add(it) }
                }
                payload.str("prompt_id")?.takeIf { it.isNotBlank() }?.let { collectedIds.add(it) }
                payload.str("request_id")?.takeIf { it.isNotBlank() }?.let { collectedIds.add(it) }
                payload.str("id")?.takeIf { it.isNotBlank() }?.let { collectedIds.add(it) }

                if (collectedIds.isNotEmpty()) {
                    collectedIds.forEach { id ->
                        markStatus(promptId = id, requestId = id, newStatus = ApprovalStatus.CANCELLED)
                    }
                } else if ((payload.long("cancelled_count") ?: 0L) > 0L) {
                    val targetSid = event.sessionId
                        ?: payload.str("session_id")
                        ?: payload.str("stored_session_id")
                    if (!targetSid.isNullOrBlank()) {
                        cancelSessionNonSandboxApprovals(targetSid)
                    }
                }
                null
            }

            else -> null
        }
    }

    fun restoreOpenRequests(
        sessionIdFallback: String? = null,
        openRequests: JsonArray?,
        executionGenerationFallback: Long? = null,
    ): List<PendingApproval> {
        if (openRequests == null) return emptyList()
        val restored = mutableListOf<PendingApproval>()
        openRequests.forEach { element ->
            val obj = element as? JsonObject ?: return@forEach
            val method = obj.str("method")
            if (method != null && method != "approval") return@forEach
            val body = (obj["params"] as? JsonObject) ?: obj
            if (body.str("kind") == "clarify") return@forEach

            val sid = body.str("session_id") ?: obj.str("session_id") ?: sessionIdFallback ?: return@forEach
            val promptId = body.str("prompt_id") ?: obj.str("prompt_id")
            val requestId = body.str("request_id") ?: obj.str("request_id")
            val rpcId = obj.str("id") ?: body.str("id")
            val gen = body.long("execution_generation")
                ?: obj.long("execution_generation")
                ?: executionGenerationFallback
            val created = nowMs()
            val choices = parseChoices(body["choices"] as? JsonArray)

            val item = if (promptId != null && gen != null) {
                PendingApproval(
                    key = "pathB:$promptId",
                    path = ApprovalPath.PATH_B_CANONICAL_EVENT,
                    sessionId = sid,
                    promptId = promptId,
                    executionGeneration = gen,
                    toolName = body.str("tool_name") ?: "shell",
                    kind = body.str("kind") ?: "command",
                    command = body.str("command").orEmpty(),
                    description = body.str("description").orEmpty(),
                    host = body.str("host"),
                    filePath = body.str("path"),
                    access = body.str("access"),
                    risk = body.str("risk") ?: "high",
                    choices = choices,
                    allowSession = body.bool("allow_session") ?: (ApprovalChoice.SESSION in choices),
                    allowPermanent = body.bool("allow_permanent") ?: (ApprovalChoice.ALWAYS in choices),
                    smartDenied = body.bool("smart_denied") ?: false,
                    createdAtMs = created,
                    deadlineAtMs = created + timeoutMs,
                )
            } else {
                val effectiveReqId = requestId ?: rpcId ?: return@forEach
                PendingApproval(
                    key = "pathA:$effectiveReqId",
                    path = ApprovalPath.PATH_A_SERVER_REQUEST,
                    sessionId = sid,
                    requestId = effectiveReqId,
                    serverRpcId = rpcId ?: effectiveReqId,
                    toolName = body.str("tool_name") ?: "shell",
                    kind = body.str("kind") ?: "command",
                    command = body.str("command").orEmpty(),
                    description = body.str("description").orEmpty(),
                    host = body.str("host"),
                    filePath = body.str("path"),
                    access = body.str("access"),
                    risk = body.str("risk") ?: "high",
                    choices = choices,
                    allowSession = body.bool("allow_session") ?: (ApprovalChoice.SESSION in choices),
                    allowPermanent = body.bool("allow_permanent") ?: (ApprovalChoice.ALWAYS in choices),
                    smartDenied = body.bool("smart_denied") ?: false,
                    createdAtMs = created,
                    deadlineAtMs = created + timeoutMs,
                )
            }
            upsertApproval(item)
            restored.add(item)
        }
        return restored
    }

    fun buildDecisionAction(
        approvalKey: String,
        choice: ApprovalChoice,
        reason: String? = null,
    ): ApprovalOutboundAction? {
        val current = synchronized(lock) {
            val found = _approvals.value.firstOrNull { it.key == approvalKey } ?: return null
            if (found.status != ApprovalStatus.PENDING) return null
            _approvals.update { list ->
                val nextStatus = if (found.path == ApprovalPath.PATH_A_SERVER_REQUEST) {
                    ApprovalStatus.RESOLVED
                } else {
                    ApprovalStatus.SUBMITTED
                }
                list.map {
                    if (matchesSameApproval(it, found)) {
                        it.copy(status = nextStatus)
                    } else {
                        it
                    }
                }
            }
            found
        }

        return when (current.path) {
            ApprovalPath.PATH_A_SERVER_REQUEST -> {
                val rpcId = current.serverRpcId ?: current.requestId ?: return null
                ApprovalOutboundAction.ReplyServerRequest(
                    rpcId = rpcId,
                    choice = choice,
                    reason = reason,
                )
            }

            ApprovalPath.PATH_B_CANONICAL_EVENT -> {
                val promptId = current.promptId ?: return null
                val gen = current.executionGeneration ?: 0L
                ApprovalOutboundAction.RpcApprovalRespond(
                    sessionId = current.sessionId,
                    executionGeneration = gen,
                    promptId = promptId,
                    choice = choice,
                )
            }
        }
    }

    fun markPathBSettled(promptId: String) {
        markStatus(promptId = promptId, requestId = null, newStatus = ApprovalStatus.RESOLVED)
    }

    fun revertToPending(approvalKey: String) {
        synchronized(lock) {
            _approvals.update { list ->
                list.map { item ->
                    if (item.key == approvalKey &&
                        (item.status == ApprovalStatus.SUBMITTED || item.status == ApprovalStatus.RESOLVED)
                    ) {
                        item.copy(status = ApprovalStatus.PENDING)
                    } else {
                        item
                    }
                }
            }
        }
    }

    fun markResolvedByKey(approvalKey: String) {
        synchronized(lock) {
            _approvals.update { list ->
                val found = list.firstOrNull { it.key == approvalKey } ?: return@update list
                list.map { if (matchesSameApproval(it, found)) it.copy(status = ApprovalStatus.RESOLVED) else it }
            }
        }
    }

    fun markCancelledByKey(approvalKey: String) {
        synchronized(lock) {
            _approvals.update { list ->
                val found = list.firstOrNull { it.key == approvalKey } ?: return@update list
                list.map { if (matchesSameApproval(it, found)) it.copy(status = ApprovalStatus.CANCELLED) else it }
            }
        }
    }

    fun reconcileSessionApprovals(sessionId: String, activeKeys: Set<String>) {
        synchronized(lock) {
            _approvals.update { list ->
                list.map { item ->
                    if (item.sessionId == sessionId && item.key !in activeKeys) {
                        when (item.status) {
                            ApprovalStatus.PENDING -> item.copy(status = ApprovalStatus.CANCELLED)
                            ApprovalStatus.SUBMITTED -> item.copy(status = ApprovalStatus.RESOLVED)
                            else -> item
                        }
                    } else {
                        item
                    }
                }
            }
        }
    }

    fun reconcileCompletedTurnApprovals(sessionId: String, executionGeneration: Long? = null) {
        synchronized(lock) {
            _approvals.update { list ->
                list.map { item ->
                    val sameSession = item.sessionId == sessionId
                    val isSandbox = item.kind in SANDBOX_APPROVAL_KINDS
                    val matchesGen = executionGeneration == null ||
                        item.executionGeneration == null ||
                        item.executionGeneration <= executionGeneration
                    if (sameSession && !isSandbox && matchesGen) {
                        when (item.status) {
                            ApprovalStatus.SUBMITTED -> item.copy(status = ApprovalStatus.RESOLVED)
                            ApprovalStatus.PENDING -> item.copy(status = ApprovalStatus.CANCELLED)
                            else -> item
                        }
                    } else {
                        item
                    }
                }
            }
        }
    }

    fun sweepExpired(): List<PendingApproval> {
        val currentMs = nowMs()
        val expired = mutableListOf<PendingApproval>()
        synchronized(lock) {
            _approvals.update { list ->
                list.map { item ->
                    if (item.status == ApprovalStatus.PENDING && currentMs >= item.deadlineAtMs) {
                        val updated = item.copy(status = ApprovalStatus.TIMED_OUT)
                        expired.add(updated)
                        updated
                    } else {
                        item
                    }
                }
            }
        }
        return expired
    }

    fun dismissCompleted(approvalKey: String) {
        synchronized(lock) {
            _approvals.update { list -> list.filterNot { it.key == approvalKey } }
        }
    }

    fun clearAll() {
        synchronized(lock) {
            _approvals.value = emptyList()
        }
    }

    private fun upsertApproval(item: PendingApproval) {
        synchronized(lock) {
            _approvals.update { list ->
                val idx = list.indexOfFirst { matchesSameApproval(it, item) }
                if (idx >= 0) {
                    val existing = list[idx]
                    if (existing.status != ApprovalStatus.PENDING) {
                        list
                    } else {
                        val merged = if (
                            existing.path == ApprovalPath.PATH_A_SERVER_REQUEST &&
                            item.path == ApprovalPath.PATH_A_SERVER_REQUEST &&
                            !existing.serverRpcId.isNullOrBlank() &&
                            item.serverRpcId.isNullOrBlank()
                        ) {
                            item.copy(serverRpcId = existing.serverRpcId)
                        } else {
                            item
                        }
                        list.toMutableList().apply { set(idx, merged) }
                    }
                } else {
                    list + item
                }
            }
        }
    }

    private fun cancelSessionNonSandboxApprovals(sessionId: String) {
        synchronized(lock) {
            _approvals.update { list ->
                list.map { item ->
                    if (item.sessionId == sessionId &&
                        item.kind !in SANDBOX_APPROVAL_KINDS &&
                        (item.status == ApprovalStatus.PENDING || item.status == ApprovalStatus.SUBMITTED)
                    ) {
                        item.copy(status = ApprovalStatus.CANCELLED)
                    } else {
                        item
                    }
                }
            }
        }
    }

    private fun logicalId(item: PendingApproval): String? =
        item.promptId?.takeIf { it.isNotBlank() } ?: item.requestId?.takeIf { it.isNotBlank() }

    private fun matchesSameApproval(a: PendingApproval, b: PendingApproval): Boolean =
        a.key == b.key || (a.sessionId == b.sessionId && logicalId(a) != null && logicalId(a) == logicalId(b))

    private fun markStatus(promptId: String?, requestId: String?, newStatus: ApprovalStatus) {
        synchronized(lock) {
            _approvals.update { list ->
                list.map { item ->
                    val matchesPrompt = promptId != null && (item.promptId == promptId || item.requestId == promptId)
                    val matchesReq = requestId != null && (
                        item.requestId == requestId ||
                            item.serverRpcId == requestId ||
                            item.promptId == requestId
                        )
                    if (matchesPrompt || matchesReq) {
                        item.copy(status = newStatus)
                    } else {
                        item
                    }
                }
            }
        }
    }

    private fun parseChoices(array: JsonArray?): List<ApprovalChoice> {
        val parsed = array
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let(ApprovalChoice::fromWire) }
            .orEmpty()
        return parsed.ifEmpty {
            listOf(
                ApprovalChoice.ONCE,
                ApprovalChoice.SESSION,
                ApprovalChoice.ALWAYS,
                ApprovalChoice.DENY,
            )
        }
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull

    private fun JsonObject.long(key: String): Long? =
        this[key]?.jsonPrimitive?.longOrNull

    companion object {
        private val SANDBOX_APPROVAL_KINDS = setOf("access", "network")
    }
}
