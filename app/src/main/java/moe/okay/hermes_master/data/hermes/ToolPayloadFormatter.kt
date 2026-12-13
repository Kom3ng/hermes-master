package moe.okay.hermes_master.data.hermes

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import moe.okay.hermes_master.core.designsystem.text.AnsiTextParser

data class FormattedToolArgs(
    val argsPreview: String,
    val contextPreview: String?,
)

data class FormattedToolResult(
    val summary: String?,
    val outputText: String?,
    val isError: Boolean,
)

/**
 * Normalizes tool arguments and results across both live WebSocket tool events
 * (`tool.start` / `tool.complete`) and stored history rows (`display_messages` / `messages`).
 */
object ToolPayloadFormatter {
    private const val MAX_ARGS_CHARS = 8_000
    private const val MAX_OUTPUT_CHARS = 16_000
    private const val MAX_CONTEXT_CHARS = 100
    private const val MAX_SUMMARY_CHARS = 96
    private const val TRUNCATION_SUFFIX = "\n… (truncated)"

    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = false
        ignoreUnknownKeys = true
    }

    private val contextPriorityKeys = listOf(
        "command",
        "path",
        "file_path",
        "query",
        "search_term",
        "url",
        "pattern",
        "question",
    )

    fun formatArgs(
        toolName: String,
        argsElement: JsonElement?,
        fallbackArgsText: String? = null,
        fallbackContext: String? = null,
    ): FormattedToolArgs {
        val cleanFallbackContext = fallbackContext?.trim()?.takeIf { it.isNotEmpty() }
        val cleanFallbackArgs = fallbackArgsText?.trim().orEmpty()
        val resolved = resolveJsonElement(argsElement)

        if (resolved is JsonObject && resolved.isNotEmpty()) {
            val command = resolved.str("command")?.trim()?.takeIf { it.isNotEmpty() }
            if (command != null) {
                val preview = buildString {
                    append("$ ")
                    append(command)
                    resolved.entries
                        .filter { (key, value) -> key != "command" && value !is JsonNull }
                        .forEach { (key, value) ->
                            val scalar = scalarDisplay(value)
                            if (!scalar.isNullOrBlank()) {
                                append('\n')
                                append(key)
                                append(": ")
                                append(scalar)
                            }
                        }
                }.capWithSuffix(MAX_ARGS_CHARS)
                val derivedContext = cleanFallbackContext ?: command.firstNonBlankLine()?.take(MAX_CONTEXT_CHARS)
                return FormattedToolArgs(
                    argsPreview = preview,
                    contextPreview = derivedContext,
                )
            }

            val pretty = runCatching { prettyJson.encodeToString(JsonElement.serializer(), resolved) }
                .getOrElse { resolved.toString() }
                .capWithSuffix(MAX_ARGS_CHARS)

            val derivedContext = cleanFallbackContext ?: contextPriorityKeys
                .firstNotNullOfOrNull { key -> resolved.str(key)?.trim()?.takeIf { it.isNotEmpty() } }
                ?.firstNonBlankLine()
                ?.take(MAX_CONTEXT_CHARS)

            return FormattedToolArgs(
                argsPreview = pretty,
                contextPreview = derivedContext,
            )
        }

        if (resolved is JsonArray && resolved.isNotEmpty()) {
            val pretty = runCatching { prettyJson.encodeToString(JsonElement.serializer(), resolved) }
                .getOrElse { resolved.toString() }
                .capWithSuffix(MAX_ARGS_CHARS)
            return FormattedToolArgs(
                argsPreview = pretty,
                contextPreview = cleanFallbackContext,
            )
        }

        if (resolved is JsonPrimitive && resolved.isString) {
            val text = resolved.contentOrNull?.trim().orEmpty()
            if (text.isNotEmpty()) {
                val isShell = toolName.contains("terminal", ignoreCase = true) ||
                    toolName.contains("shell", ignoreCase = true)
                return FormattedToolArgs(
                    argsPreview = if (isShell && !text.startsWith("$ ")) {
                        "$ $text".capWithSuffix(MAX_ARGS_CHARS)
                    } else {
                        text.capWithSuffix(MAX_ARGS_CHARS)
                    },
                    contextPreview = cleanFallbackContext ?: text.firstNonBlankLine()?.take(MAX_CONTEXT_CHARS),
                )
            }
        }

        return FormattedToolArgs(
            argsPreview = cleanFallbackArgs.capWithSuffix(MAX_ARGS_CHARS),
            contextPreview = cleanFallbackContext ?: cleanFallbackArgs.firstNonBlankLine()?.take(MAX_CONTEXT_CHARS),
        )
    }

    fun formatResult(
        toolName: String,
        resultElement: JsonElement?,
        rawContentText: String? = null,
        explicitSummary: String? = null,
        explicitIsError: Boolean = false,
    ): FormattedToolResult {
        val cleanExplicitSummary = explicitSummary
            ?.let(AnsiTextParser::stripAnsi)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val resolved = resolveJsonElement(resultElement)
            ?: rawContentText?.trim()?.takeIf { it.isNotEmpty() }?.let(::parseJsonOrPrimitive)

        return when (resolved) {
            is JsonObject -> formatObjectResult(
                toolName = toolName,
                obj = resolved,
                explicitSummary = cleanExplicitSummary,
                explicitIsError = explicitIsError,
            )

            is JsonArray -> {
                val joinedParts = extractArrayText(resolved)
                val output = (joinedParts ?: runCatching {
                    prettyJson.encodeToString(JsonElement.serializer(), resolved)
                }.getOrElse { resolved.toString() })
                    .trimEnd()
                    .capWithSuffix(MAX_OUTPUT_CHARS)
                    .takeIf { it.isNotBlank() }
                val summary = cleanExplicitSummary ?: output?.firstNonBlankLine()?.take(MAX_SUMMARY_CHARS)
                FormattedToolResult(
                    summary = summary,
                    outputText = output,
                    isError = explicitIsError,
                )
            }

            is JsonPrimitive -> {
                val text = resolved.contentOrNull?.trimEnd().orEmpty()
                val capped = text.takeIf { it.isNotBlank() }?.capWithSuffix(MAX_OUTPUT_CHARS)
                FormattedToolResult(
                    summary = cleanExplicitSummary ?: capped?.firstNonBlankLine()?.take(MAX_SUMMARY_CHARS),
                    outputText = capped,
                    isError = explicitIsError,
                )
            }

            is JsonNull, null -> FormattedToolResult(
                summary = cleanExplicitSummary,
                outputText = null,
                isError = explicitIsError,
            )
        }
    }

    private fun formatObjectResult(
        toolName: String,
        obj: JsonObject,
        explicitSummary: String?,
        explicitIsError: Boolean,
    ): FormattedToolResult {
        val stdout = obj.str("output") ?: obj.str("stdout")
        val stderr = obj.str("stderr")
        val err = obj.str("error")
        val exitCode = obj.int("exit_code") ?: obj.int("returncode") ?: obj.int("code")
        val hasCommandFields = stdout != null || stderr != null || err != null || exitCode != null

        if (hasCommandFields) {
            val combined = buildString {
                val outClean = stdout?.trimEnd().orEmpty()
                val errOutClean = stderr?.trimEnd().orEmpty()
                val errMsgClean = err?.trimEnd().orEmpty()

                if (outClean.isNotBlank()) {
                    append(outClean)
                }
                if (errOutClean.isNotBlank()) {
                    if (isNotEmpty()) append("\n\n")
                    append("[stderr]\n")
                    append(errOutClean)
                }
                if (errMsgClean.isNotBlank()) {
                    if (isNotEmpty()) append("\n\n")
                    append("[error]\n")
                    append(errMsgClean)
                }
                if (exitCode != null) {
                    if (isBlank()) {
                        append("[exit=$exitCode] (no output)")
                    } else if (exitCode != 0) {
                        append("\n[exit=$exitCode]")
                    }
                }
            }
                .capWithSuffix(MAX_OUTPUT_CHARS)
                .takeIf { it.isNotBlank() }

            val isError = explicitIsError ||
                !err.isNullOrBlank() ||
                obj.bool("is_error") == true ||
                obj.bool("ok") == false

            val previewLine = stdout?.firstNonBlankLine()
                ?: stderr?.firstNonBlankLine()
                ?: err?.firstNonBlankLine()

            val summary = explicitSummary ?: buildTerminalSummary(
                toolName = toolName,
                exitCode = exitCode,
                firstLine = previewLine,
            )

            return FormattedToolResult(
                summary = summary,
                outputText = combined,
                isError = isError,
            )
        }

        val pretty = runCatching { prettyJson.encodeToString(JsonElement.serializer(), obj) }
            .getOrElse { obj.toString() }
            .capWithSuffix(MAX_OUTPUT_CHARS)
            .takeIf { it.isNotBlank() }

        val isError = explicitIsError ||
            obj.bool("is_error") == true ||
            obj.bool("ok") == false

        val summary = explicitSummary
            ?: obj.str("summary")?.let(AnsiTextParser::stripAnsi)?.trim()?.takeIf { it.isNotEmpty() }
            ?: obj.str("message")?.let(AnsiTextParser::stripAnsi)?.trim()?.takeIf { it.isNotEmpty() }
            ?: obj.str("status")?.let(AnsiTextParser::stripAnsi)?.trim()?.takeIf { it.isNotEmpty() }
            ?: pretty?.firstNonBlankLine()?.take(MAX_SUMMARY_CHARS)

        return FormattedToolResult(
            summary = summary,
            outputText = pretty,
            isError = isError,
        )
    }

    private fun buildTerminalSummary(
        toolName: String,
        exitCode: Int?,
        firstLine: String?,
    ): String? {
        val cleanLine = firstLine?.take(MAX_SUMMARY_CHARS)
        return when {
            exitCode != null && !cleanLine.isNullOrBlank() -> "exit $exitCode · $cleanLine".take(MAX_SUMMARY_CHARS)
            exitCode != null -> "exit $exitCode"
            !cleanLine.isNullOrBlank() -> cleanLine
            toolName.isNotBlank() -> null
            else -> null
        }
    }

    private fun resolveJsonElement(element: JsonElement?): JsonElement? {
        if (element == null || element is JsonNull) return null
        if (element is JsonPrimitive && element.isString) {
            val raw = element.contentOrNull?.trim().orEmpty()
            if (raw.isEmpty()) return null
            if (raw.startsWith("{") || raw.startsWith("[")) {
                return runCatching { Json.parseToJsonElement(raw) }.getOrDefault(element)
            }
        }
        return element
    }

    private fun parseJsonOrPrimitive(text: String): JsonElement {
        val trimmed = text.trim()
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            val parsed = runCatching { Json.parseToJsonElement(trimmed) }.getOrNull()
            if (parsed != null) return parsed
        }
        return JsonPrimitive(text)
    }

    private fun extractArrayText(array: JsonArray): String? {
        val parts = array.mapNotNull { elem ->
            when (elem) {
                is JsonPrimitive -> elem.contentOrNull?.takeIf { it.isNotBlank() }
                is JsonObject -> (elem.str("text") ?: elem.str("content"))?.takeIf { it.isNotBlank() }
                else -> null
            }
        }
        return if (parts.isNotEmpty()) parts.joinToString("\n") else null
    }

    private fun scalarDisplay(element: JsonElement): String? = when (element) {
        is JsonPrimitive -> element.contentOrNull
        is JsonObject, is JsonArray -> element.toString()
        is JsonNull -> null
    }

    private fun String.firstNonBlankLine(): String? =
        AnsiTextParser.stripAnsi(this)
            .lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }

    private fun String.capWithSuffix(maxChars: Int): String =
        if (length <= maxChars) this else take(maxChars) + TRUNCATION_SUFFIX

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
}
