package moe.okay.hermes_master.data.hermes

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolPayloadFormatterTest {

    @Test
    fun formatArgs_formatsTerminalCommandAndExtractsContext() {
        val args = buildJsonObject {
            put("command", "systemctl list-units --type=service --state=running")
            put("workdir", "/root")
            put("timeout", 30)
        }

        val formatted = ToolPayloadFormatter.formatArgs(
            toolName = "terminal",
            argsElement = args,
        )

        assertTrue(formatted.argsPreview.startsWith("$ systemctl list-units --type=service --state=running"))
        assertTrue(formatted.argsPreview.contains("workdir: /root"))
        assertTrue(formatted.argsPreview.contains("timeout: 30"))
        assertEquals("systemctl list-units --type=service --state=running", formatted.contextPreview)
    }

    @Test
    fun formatArgs_parsesOpenAiJsonStringFunctionArguments() {
        val jsonArgsString = JsonPrimitive("""{"command":"ss -tulpn | head -n 20"}""")

        val formatted = ToolPayloadFormatter.formatArgs(
            toolName = "terminal",
            argsElement = jsonArgsString,
        )

        assertEquals("$ ss -tulpn | head -n 20", formatted.argsPreview)
        assertEquals("ss -tulpn | head -n 20", formatted.contextPreview)
    }

    @Test
    fun formatResult_unescapesTerminalOutputAndExitCode() {
        val rawJson = """{"output":"sing-box.service loaded active running\nssh.service loaded active running\n","exit_code":0}"""

        val formatted = ToolPayloadFormatter.formatResult(
            toolName = "terminal",
            resultElement = null,
            rawContentText = rawJson,
        )

        assertFalse(formatted.isError)
        assertEquals("exit 0 · sing-box.service loaded active running", formatted.summary)
        assertEquals(
            "sing-box.service loaded active running\nssh.service loaded active running",
            formatted.outputText,
        )
    }

    @Test
    fun formatResult_formatsNonZeroExitWithStderrWithoutForcingErrorUnlessErrorFieldPresent() {
        val obj = buildJsonObject {
            put("output", "")
            put("stderr", "pgrep: no match")
            put("exit_code", 1)
        }

        val formatted = ToolPayloadFormatter.formatResult(
            toolName = "terminal",
            resultElement = obj,
        )

        assertFalse(formatted.isError)
        assertEquals("exit 1 · pgrep: no match", formatted.summary)
        val outputText = requireNotNull(formatted.outputText)
        assertTrue(outputText.contains("[stderr]\npgrep: no match"))
        assertTrue(outputText.contains("[exit=1]"))

        val withErr = buildJsonObject {
            put("error", "permission denied")
            put("exit_code", 1)
        }
        val errFormatted = ToolPayloadFormatter.formatResult(
            toolName = "terminal",
            resultElement = withErr,
        )
        assertTrue(errFormatted.isError)
        assertTrue(requireNotNull(errFormatted.outputText).contains("[error]\npermission denied"))
    }

    @Test
    fun formatResult_capsOversizedOutputAndPrettyPrintsGenericObject() {
        val longText = "x".repeat(20_000)
        val obj = buildJsonObject {
            put("status", "ok")
            put("payload", longText)
        }

        val formatted = ToolPayloadFormatter.formatResult(
            toolName = "inspect",
            resultElement = obj,
        )

        assertFalse(formatted.isError)
        assertEquals("ok", formatted.summary)
        val outputText = requireNotNull(formatted.outputText)
        assertTrue(outputText.length <= 16_030)
        assertTrue(outputText.endsWith("… (truncated)"))
    }

    @Test
    fun formatResult_preservesAnsiInOutputTextWhileStrippingFromSummary() {
        val rawJson = """{"output":"\u001b[32mPASS\u001b[0m all 12 checks\n\u001b[36mDetails\u001b[0m","exit_code":0}"""

        val formatted = ToolPayloadFormatter.formatResult(
            toolName = "terminal",
            resultElement = null,
            rawContentText = rawJson,
        )

        assertFalse(formatted.isError)
        assertEquals("exit 0 · PASS all 12 checks", formatted.summary)
        assertEquals("\u001B[32mPASS\u001B[0m all 12 checks\n\u001B[36mDetails\u001B[0m", formatted.outputText)
    }
}
