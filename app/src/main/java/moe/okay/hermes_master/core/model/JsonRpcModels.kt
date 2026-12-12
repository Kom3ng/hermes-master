package moe.okay.hermes_master.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

@Serializable
data class JsonRpcError(
    val code: Int,
    val message: String,
    val data: JsonElement? = null,
)

/**
 * Parsed JSON-RPC 2.0 wire envelopes received over `/api/ws`.
 */
sealed interface InboundFrame {
    data class Response(
        val id: String,
        val result: JsonElement? = null,
        val error: JsonRpcError? = null,
    ) : InboundFrame

    data class Event(
        val type: String,
        val sessionId: String? = null,
        val seq: Long? = null,
        val replayEpoch: String? = null,
        val executionGeneration: Long? = null,
        val payload: JsonObject = JsonObject(emptyMap()),
    ) : InboundFrame

    data class ServerRequest(
        val id: String,
        val method: String,
        val params: JsonObject = JsonObject(emptyMap()),
    ) : InboundFrame

    data class ParseError(
        val rawLine: String,
        val reason: String,
    ) : InboundFrame
}

object GatewayErrorCodes {
    const val PARSE_ERROR = -32700
    const val METHOD_NOT_FOUND = -32601
    const val INTERNAL_ERROR = -32603
    const val VALIDATION_SIDECAR = 4000
    const val VALIDATION_CANONICAL = 4001
    const val UNAVAILABLE_PROFILE = 4064
    const val NOT_SHOWN = 4404
    const val RETIRING_BACKEND = 5035
}

object GatewayCloseCodes {
    const val NORMAL_CLOSURE = 1000
    const val INTERNAL_ERROR = 1011
    const val TRY_AGAIN_LATER = 1013
    const val UNAUTHORIZED = 4401
    const val FORBIDDEN = 4403
    const val LOOPBACK_ONLY = 4408
    const val HOST_TERMINAL_SUPERSEDED = 4409
    const val HOST_TERMINAL_EXPIRED = 4410
    const val GATEWAY_UNAVAILABLE = 4513
    const val GATEWAY_LOST = 4514

    val FATAL_CODES: Set<Int> = setOf(UNAUTHORIZED, FORBIDDEN, LOOPBACK_ONLY)
    val RETRYABLE_CODES: Set<Int> = setOf(INTERNAL_ERROR, TRY_AGAIN_LATER, GATEWAY_UNAVAILABLE, GATEWAY_LOST)
}
