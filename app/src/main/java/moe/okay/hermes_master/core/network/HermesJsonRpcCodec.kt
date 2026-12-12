package moe.okay.hermes_master.core.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import moe.okay.hermes_master.core.model.InboundFrame
import moe.okay.hermes_master.core.model.JsonRpcError

/**
 * JSON-RPC 2.0 wire codec for `/api/ws`.
 *
 * Outbound messages always serialize strictly ONE JSON object per WebSocket text frame
 * (never multiple `\n`-delimited objects in one frame). Inbound decoding defensively
 * splits non-empty lines if a proxy or future transport batches lines.
 */
object HermesJsonRpcCodec {
    val wireJson: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = false
    }

    fun encodeRequest(
        id: String,
        method: String,
        params: JsonObject = JsonObject(emptyMap()),
    ): String {
        val payload = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            put("params", params)
        }
        return wireJson.encodeToString(JsonObject.serializer(), payload)
    }

    fun encodeClientReplyResult(
        id: String,
        result: JsonElement,
    ): String {
        val payload = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("result", result)
        }
        return wireJson.encodeToString(JsonObject.serializer(), payload)
    }

    fun encodeClientReplyError(
        id: String,
        code: Int,
        message: String,
        data: JsonElement? = null,
    ): String {
        val payload = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put(
                "error",
                buildJsonObject {
                    put("code", code)
                    put("message", message)
                    if (data != null) put("data", data)
                },
            )
        }
        return wireJson.encodeToString(JsonObject.serializer(), payload)
    }

    fun decodeFrame(rawText: String): List<InboundFrame> {
        val lines = rawText
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (lines.isEmpty()) return emptyList()
        return lines.map(::decodeSingleObject)
    }

    private fun decodeSingleObject(rawLine: String): InboundFrame {
        val root = try {
            wireJson.parseToJsonElement(rawLine).jsonObject
        } catch (t: Throwable) {
            return InboundFrame.ParseError(
                rawLine = rawLine,
                reason = t.message ?: "Malformed JSON-RPC object",
            )
        }

        val idElement = root["id"]
        val idString = idElement.asRpcIdString()
        val method = (root["method"] as? JsonPrimitive)?.contentOrNull

        if (method != null) {
            val paramsObj = (root["params"] as? JsonObject) ?: JsonObject(emptyMap())
            if (idString != null) {
                return InboundFrame.ServerRequest(
                    id = idString,
                    method = method,
                    params = paramsObj,
                )
            }
            if (method == "event") {
                val type = (paramsObj["type"] as? JsonPrimitive)?.contentOrNull ?: "unknown"
                val sessionId = (paramsObj["session_id"] as? JsonPrimitive)?.contentOrNull
                val seq = (paramsObj["seq"] as? JsonPrimitive)?.longOrNull
                val replayEpoch = (paramsObj["replay_epoch"] as? JsonPrimitive)?.contentOrNull
                val executionGeneration = (paramsObj["execution_generation"] as? JsonPrimitive)?.longOrNull
                val payloadObj = (paramsObj["payload"] as? JsonObject) ?: JsonObject(emptyMap())
                return InboundFrame.Event(
                    type = type,
                    sessionId = sessionId,
                    seq = seq,
                    replayEpoch = replayEpoch,
                    executionGeneration = executionGeneration,
                    payload = payloadObj,
                )
            }
            return InboundFrame.Event(
                type = method,
                sessionId = (paramsObj["session_id"] as? JsonPrimitive)?.contentOrNull,
                seq = (paramsObj["seq"] as? JsonPrimitive)?.longOrNull,
                replayEpoch = (paramsObj["replay_epoch"] as? JsonPrimitive)?.contentOrNull,
                executionGeneration = (paramsObj["execution_generation"] as? JsonPrimitive)?.longOrNull,
                payload = paramsObj,
            )
        }

        if (idString != null) {
            val errorObj = root["error"] as? JsonObject
            if (errorObj != null) {
                val code = errorObj["code"]?.jsonPrimitive?.intOrNull ?: -32603
                val message = errorObj["message"]?.jsonPrimitive?.contentOrNull ?: "RPC error $code"
                val data = errorObj["data"]
                return InboundFrame.Response(
                    id = idString,
                    result = null,
                    error = JsonRpcError(code = code, message = message, data = data),
                )
            }
            return InboundFrame.Response(
                id = idString,
                result = root["result"],
                error = null,
            )
        }

        return InboundFrame.ParseError(
            rawLine = rawLine,
            reason = "JSON-RPC object has neither method nor id",
        )
    }

    private fun JsonElement?.asRpcIdString(): String? {
        val primitive = this as? JsonPrimitive ?: return null
        return primitive.contentOrNull
    }
}
