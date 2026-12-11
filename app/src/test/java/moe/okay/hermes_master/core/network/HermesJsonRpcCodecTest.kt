package moe.okay.hermes_master.core.network

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import moe.okay.hermes_master.core.model.InboundFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesJsonRpcCodecTest {
    @Test
    fun encodeRequest_producesSingleJsonObjectWithoutUnescapedNewlines() {
        val frame = HermesJsonRpcCodec.encodeRequest(
            id = "r42",
            method = "prompt.submit",
            params = buildJsonObject {
                put("session_id", "s-1")
                put("text", "line1\nline2")
            },
        )
        assertFalse(frame.contains('\n'))
        assertFalse(frame.contains('\r'))
        val obj = HermesJsonRpcCodec.wireJson.parseToJsonElement(frame).jsonObject
        assertEquals("2.0", obj["jsonrpc"]?.jsonPrimitive?.content)
        assertEquals("r42", obj["id"]?.jsonPrimitive?.content)
        assertEquals("prompt.submit", obj["method"]?.jsonPrimitive?.content)
    }

    @Test
    fun decodeFrame_parsesMixedEnvelopeAndDefensiveNewlineBatches() {
        val bundled = listOf(
            """{"jsonrpc":"2.0","method":"event","params":{"type":"message.delta","session_id":"s1","seq":10,"payload":{"text":"hi"}}}""",
            """{"jsonrpc":"2.0","id":"r1","result":{"ok":true}}""",
            """{"jsonrpc":"2.0","id":"srq-abc123","method":"approval","params":{"session_id":"s1","request_id":"req-1","command":"rm -rf /tmp/x"}}""",
            """not valid json""",
        ).joinToString("\n")

        val parsed = HermesJsonRpcCodec.decodeFrame(bundled)
        assertEquals(4, parsed.size)
        val ev = parsed[0] as InboundFrame.Event
        assertEquals("message.delta", ev.type)
        assertEquals("s1", ev.sessionId)
        assertEquals(10L, ev.seq)

        val resp = parsed[1] as InboundFrame.Response
        assertEquals("r1", resp.id)
        assertTrue(resp.error == null)

        val srvReq = parsed[2] as InboundFrame.ServerRequest
        assertEquals("srq-abc123", srvReq.id)
        assertEquals("approval", srvReq.method)

        assertTrue(parsed[3] is InboundFrame.ParseError)
    }

    @Test
    fun urlResolver_preservesSubpathsAndRedactsSecrets() {
        val wsUrl = HermesUrlResolver.gatewayWebSocketUrl(
            baseUrl = "https://gateway.example.ts.net/hermes/",
            queryToken = "secret-tok-123",
        )
        assertTrue(wsUrl.startsWith("wss://gateway.example.ts.net/hermes/api/ws"))
        assertEquals(
            "wss://gateway.example.ts.net/hermes/api/ws?token=REDACTED",
            HermesUrlResolver.redactUrl(wsUrl),
        )

        val termUrl = HermesUrlResolver.hostTerminalWebSocketUrl(
            baseUrl = "http://127.0.0.1:9119",
            cols = 120,
            rows = 40,
            attachTerminalId = "term-7",
            profile = "ops",
        )
        assertTrue(termUrl.startsWith("ws://127.0.0.1:9119/api/host-terminal"))
        assertTrue(termUrl.contains("cols=120"))
        assertTrue(termUrl.contains("rows=40"))
        assertTrue(termUrl.contains("attach=term-7"))
        assertTrue(termUrl.contains("profile=ops"))
    }

    @Test
    fun sanitizeLogLine_neverLeaksAuthHeadersOrTickets() {
        val headerLine = HermesOkHttpFactory.sanitizeLogLine("Authorization: Bearer super-secret-jwt")
        val sessionHeader = HermesOkHttpFactory.sanitizeLogLine("X-Hermes-Session-Token: tok-999")
        val protocolHeader = HermesOkHttpFactory.sanitizeLogLine("Sec-WebSocket-Protocol: hermes-gateway-v1, hermes-gateway-ticket.xyz")
        val urlLine = HermesOkHttpFactory.sanitizeLogLine("GET https://gw.local/api/ws?ticket=t-secret&foo=bar HTTP/1.1")

        assertFalse(headerLine.contains("super-secret-jwt"))
        assertFalse(sessionHeader.contains("tok-999"))
        assertFalse(protocolHeader.contains("ticket.xyz"))
        assertFalse(urlLine.contains("t-secret"))
        assertTrue(urlLine.contains("ticket=REDACTED"))
    }
}
