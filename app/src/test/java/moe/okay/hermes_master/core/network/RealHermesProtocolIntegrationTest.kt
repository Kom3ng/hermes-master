package moe.okay.hermes_master.core.network

import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import moe.okay.hermes_master.core.model.ConnectionState
import moe.okay.hermes_master.core.model.GatewayAuthMode
import moe.okay.hermes_master.core.model.GatewayCloseCodes
import moe.okay.hermes_master.core.model.GatewayErrorCodes
import moe.okay.hermes_master.core.model.GatewayNodeConfig
import moe.okay.hermes_master.core.model.GatewayNodeSecret
import moe.okay.hermes_master.core.model.NodeKind
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RealHermesProtocolIntegrationTest {
    private lateinit var server: MockWebServer
    private lateinit var clientScope: CoroutineScope

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        clientScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @After
    fun tearDown() {
        clientScope.cancel()
        server.close()
    }

    @Test
    fun handshake_clientHelloAndRuntimeDescribeAndDesktopReject(): Unit = runBlocking {
        val observedMethods = CopyOnWriteArrayList<String>()
        val desktopRejectErrorCode = CompletableDeferred<Int>()
        val helloCapabilitiesOk = CompletableDeferred<Boolean>()
        val okHttp = HermesOkHttpFactory.create()
        val restClient = HermesRestClient(okHttp)

        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""{"ticket":"ticket-xyz","ttl_seconds":30}""")
                .build(),
        )
        server.enqueue(
            MockResponse.Builder()
                .setHeader("Sec-WebSocket-Protocol", "hermes-gateway-v1")
                .webSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send(
                                """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"heartbeat":false,"resumed_handshake":true,"session_authority":true,"replay_epoch":"ep-live","version":"2026.12.0"}}}""",
                            )
                        }

                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                            webSocket.close(code, reason)
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            val json = HermesJsonRpcCodec.wireJson.parseToJsonElement(text).jsonObject
                            val method = json["method"]?.jsonPrimitive?.content
                            val id = json["id"]?.jsonPrimitive?.content
                            if (method != null && id != null) {
                                observedMethods.add(method)
                                when (method) {
                                    "client.hello" -> {
                                        val sr = json["params"]?.jsonObject
                                            ?.get("capabilities")?.jsonObject
                                            ?.get("server_requests")?.jsonPrimitive?.booleanOrNull == true
                                        helloCapabilitiesOk.complete(sr)
                                        webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"open_requests":[]}}""")
                                    }
                                    "runtime.describe" -> {
                                        webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"version":"2026.12.0","session_create":true}}""")
                                        // Send desktop-only bridge request; Android must reply -32601
                                        webSocket.send("""{"jsonrpc":"2.0","id":"srq-win-1","method":"window.read","params":{}}""")
                                    }
                                }
                            } else if (id == "srq-win-1") {
                                val errCode = json["error"]?.jsonObject?.get("code")?.jsonPrimitive?.content?.toIntOrNull()
                                if (errCode != null) desktopRejectErrorCode.complete(errCode)
                            }
                        }
                    },
                )
                .build(),
        )

        val wsClient = HermesWebSocketClient(
            okHttpClient = okHttp,
            restClient = restClient,
            scope = clientScope,
        )
        val node = GatewayNodeConfig(
            id = "test-ws",
            name = "Test Gateway",
            baseUrl = server.url("/").toString(),
            kind = NodeKind.LOCAL_LOOPBACK,
            authMode = GatewayAuthMode.WS_TICKET,
        )

        withTimeout(5_000L) {
            wsClient.connect(
                node = node,
                secretProvider = { GatewayNodeSecret(nodeId = it, bearerToken = "bearer-abc") },
            )
            val ready = wsClient.connectionState.first { it is ConnectionState.Ready } as ConnectionState.Ready
            assertEquals("2026.12.0", ready.serverVersion)
            assertTrue(ready.sessionAuthority)
            assertTrue(helloCapabilitiesOk.await())
            assertEquals(GatewayErrorCodes.METHOD_NOT_FOUND, desktopRejectErrorCode.await())
        }

        val ticketReq = server.takeRequest()
        assertEquals("POST", ticketReq.method)
        assertEquals("/api/auth/ws-ticket", ticketReq.url.encodedPath)
        assertEquals("Bearer bearer-abc", ticketReq.headers["Authorization"])

        val wsReq = server.takeRequest()
        assertNull(wsReq.headers["Origin"])
        assertTrue(wsReq.headers["Sec-WebSocket-Protocol"].orEmpty().contains("hermes-gateway-ticket.ticket-xyz"))
        assertTrue("client.hello" in observedMethods)
        assertTrue("runtime.describe" in observedMethods)

        wsClient.disconnect()
    }

    @Test
    fun handshake_fallsBackSameSocketOnClientHello32601(): Unit = runBlocking {
        val observedMethods = CopyOnWriteArrayList<String>()
        val okHttp = HermesOkHttpFactory.create()
        val restClient = HermesRestClient(okHttp)

        server.enqueue(
            MockResponse.Builder()
                .webSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send(
                                """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"heartbeat":false,"resumed_handshake":true,"session_authority":false}}}""",
                            )
                        }

                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                            webSocket.close(code, reason)
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            val json = HermesJsonRpcCodec.wireJson.parseToJsonElement(text).jsonObject
                            val method = json["method"]?.jsonPrimitive?.content ?: return
                            val id = json["id"]?.jsonPrimitive?.content ?: return
                            observedMethods.add(method)
                            when (method) {
                                "client.hello" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","error":{"code":-32601,"message":"client.hello unsupported"}}""",
                                )
                                "client.capabilities" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"server_requests":["approval"]}}""",
                                )
                            }
                        }
                    },
                )
                .build(),
        )

        val wsClient = HermesWebSocketClient(
            okHttpClient = okHttp,
            restClient = restClient,
            scope = clientScope,
        )
        val node = GatewayNodeConfig(
            id = "test-fallback",
            name = "Legacy Gateway",
            baseUrl = server.url("/").toString(),
            kind = NodeKind.LOCAL_LOOPBACK,
            authMode = GatewayAuthMode.NONE,
        )

        withTimeout(5_000L) {
            wsClient.connect(node = node, secretProvider = { null })
            val ready = wsClient.connectionState.first { it is ConnectionState.Ready } as ConnectionState.Ready
            assertNotNull(ready)
        }

        assertEquals(listOf("client.hello", "client.capabilities"), observedMethods)
        assertEquals(1, server.requestCount)
        wsClient.disconnect()
    }

    @Test
    fun fatalCloseCode4401_transitionsToAuthRequiredWithoutReconnect(): Unit = runBlocking {
        val okHttp = HermesOkHttpFactory.create()
        val restClient = HermesRestClient(okHttp)

        server.enqueue(
            MockResponse.Builder()
                .webSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.close(GatewayCloseCodes.UNAUTHORIZED, "Expired token")
                        }
                    },
                )
                .build(),
        )

        val wsClient = HermesWebSocketClient(
            okHttpClient = okHttp,
            restClient = restClient,
            scope = clientScope,
        )
        val node = GatewayNodeConfig(
            id = "test-4401",
            name = "Auth Rejected",
            baseUrl = server.url("/").toString(),
            kind = NodeKind.LOCAL_LOOPBACK,
            authMode = GatewayAuthMode.NONE,
        )

        withTimeout(5_000L) {
            wsClient.connect(node = node, secretProvider = { null })
            val authState = wsClient.connectionState.first { it is ConnectionState.AuthRequired }
                as ConnectionState.AuthRequired
            assertEquals(GatewayCloseCodes.UNAUTHORIZED, authState.closeCode)
        }
        assertEquals(1, server.requestCount)
        wsClient.disconnect()
    }

    @Test
    fun hostTerminalTicket404_returnsUnsupported404(): Unit = runBlocking {
        val okHttp = HermesOkHttpFactory.create()
        val restClient = HermesRestClient(okHttp)
        server.enqueue(
            MockResponse.Builder()
                .code(404)
                .body("""{"detail":"host terminal disabled"}""")
                .build(),
        )
        val node = GatewayNodeConfig(
            id = "test-term-404",
            name = "Windows Gateway",
            baseUrl = server.url("/").toString(),
            kind = NodeKind.LAN,
            authMode = GatewayAuthMode.BEARER_TOKEN,
        )

        val res = restClient.mintHostTerminalTicket(
            node = node,
            secret = GatewayNodeSecret(nodeId = node.id, bearerToken = "tok-1"),
        )
        assertEquals(HostTerminalTicketResult.Unsupported404, res)
    }

    @Test
    fun cleartextDisabledNodeIsBlockedBeforeDispatchingHttpOrWebSocketRequests(): Unit = runBlocking {
        val okHttp = HermesOkHttpFactory.create()
        val restClient = HermesRestClient(okHttp)
        val wsClient = HermesWebSocketClient(
            okHttpClient = okHttp,
            restClient = restClient,
            scope = clientScope,
        )
        val blockedNode = GatewayNodeConfig(
            id = "blocked-cleartext",
            name = "Strict HTTPS Node",
            baseUrl = server.url("/").toString(),
            kind = NodeKind.HTTPS_PROXY,
            authMode = GatewayAuthMode.NONE,
            allowInsecureCleartext = false,
        )

        val healthRes = restClient.health(blockedNode)
        assertTrue(healthRes is RestResult.Failure)
        assertTrue((healthRes as RestResult.Failure).message.contains("Strict HTTPS Node"))

        withTimeout(5_000L) {
            wsClient.connect(node = blockedNode, secretProvider = { null })
            val stopped = wsClient.connectionState.first { it is ConnectionState.Disconnected }
                as ConnectionState.Disconnected
            assertTrue(stopped.reason.orEmpty().contains("Strict HTTPS Node"))
        }

        assertEquals(0, server.requestCount)
        wsClient.disconnect()
    }
}
