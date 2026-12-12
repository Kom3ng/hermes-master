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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import moe.okay.hermes_master.core.model.ApprovalMode
import moe.okay.hermes_master.core.model.ChatRole
import moe.okay.hermes_master.core.model.ConnectionState
import moe.okay.hermes_master.core.model.GatewayAuthMode
import moe.okay.hermes_master.core.model.GatewayCloseCodes
import moe.okay.hermes_master.core.model.GatewayErrorCodes
import moe.okay.hermes_master.core.model.GatewayNodeConfig
import moe.okay.hermes_master.core.model.GatewayNodeSecret
import moe.okay.hermes_master.core.model.MessageStatus
import moe.okay.hermes_master.core.model.NodeKind
import moe.okay.hermes_master.core.model.ToolCallStatus
import moe.okay.hermes_master.core.storage.InMemoryCredentialVault
import moe.okay.hermes_master.data.hermes.RealHermesClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun clientHelloArrayReplay_acceptedWithoutClassCastException(): Unit = runBlocking {
        val okHttp = HermesOkHttpFactory.create()
        val restClient = HermesRestClient(okHttp)
        val streamAssembler = HermesStreamAssembler()
        streamAssembler.installReplayHold("sess-1")
        streamAssembler.updateSessionWatermark("sess-1", 1L, "ep-1")

        server.enqueue(
            MockResponse.Builder()
                .setHeader("Sec-WebSocket-Protocol", "hermes-gateway-v1")
                .webSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send(
                                """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"heartbeat":false,"resumed_handshake":true,"session_authority":true,"replay_epoch":"ep-1","version":"2026.12.0"}}}""",
                            )
                        }

                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                            webSocket.close(code, reason)
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            val json = HermesJsonRpcCodec.wireJson.parseToJsonElement(text).jsonObject
                            val method = json["method"]?.jsonPrimitive?.content ?: return
                            val id = json["id"]?.jsonPrimitive?.content ?: return
                            when (method) {
                                "client.hello" -> {
                                    val clientKind = json["params"]?.jsonObject
                                        ?.get("capabilities")?.jsonObject
                                        ?.get("client")?.jsonObject
                                        ?.get("kind")?.jsonPrimitive?.content
                                    assertEquals("mobile", clientKind)
                                    webSocket.send(
                                        """{"jsonrpc":"2.0","id":"$id","result":{"capabilities_result":{"server_requests":["approval"]},"skin_etag":"","per_session_replay":[{"session_id":"sess-1","events":[{"type":"message.delta","session_id":"sess-1","seq":2,"replay_epoch":"ep-1","payload":{"turn_id":"t1","text":"hi"}}],"latest_seq":2,"last_sequence":1,"epoch":"ep-1","replay_epoch":"ep-1","truncated":false,"snapshot_required":false,"count":1}],"open_requests":[]}}""",
                                    )
                                }
                                "runtime.describe" -> {
                                    webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"version":"2026.12.0"}}""")
                                }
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
            streamAssembler = streamAssembler,
        )
        val node = GatewayNodeConfig(
            id = "test-array-replay",
            name = "Canonical Replay Gateway",
            baseUrl = server.url("/").toString(),
            kind = NodeKind.LOCAL_LOOPBACK,
            authMode = GatewayAuthMode.NONE,
        )

        withTimeout(5_000L) {
            wsClient.connect(node = node, secretProvider = { null })
            val ready = wsClient.connectionState.first { it is ConnectionState.Ready } as ConnectionState.Ready
            assertTrue(ready.sessionAuthority)
            assertFalse(streamAssembler.isReplayHeld("sess-1"))
            assertEquals(2L, streamAssembler.getLastSeenSeq("sess-1"))
        }

        wsClient.disconnect()
    }

    @Test
    fun realHermesClient_hydratesHistorySubmitsWithoutSurfaceAndStreamsUsage(): Unit = runBlocking {
        val observedSubmitParams = CompletableDeferred<kotlinx.serialization.json.JsonObject>()
        val okHttp = HermesOkHttpFactory.create()
        val client = RealHermesClient(
            okHttpClient = okHttp,
            credentialVault = InMemoryCredentialVault(),
            appScope = clientScope,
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
                            val method = json["method"]?.jsonPrimitive?.content ?: return
                            val id = json["id"]?.jsonPrimitive?.content ?: return
                            val params = json["params"]?.jsonObject ?: buildJsonObject {}
                            when (method) {
                                "client.hello" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"capabilities_result":{"server_requests":["approval"]},"per_session_replay":[],"open_requests":[]}}""",
                                )
                                "runtime.describe" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"version":"2026.12.0"}}""",
                                )
                                "session.list" -> {
                                    val scope = params["scope"]?.jsonPrimitive?.content
                                    val sessionsJson = if (scope == "stored") {
                                        """[{"session_id":"s-1","title":"Advent of Code","model":"gpt-5","preview":"hi"}]"""
                                    } else {
                                        """[]"""
                                    }
                                    webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"sessions":$sessionsJson,"scope":"${scope ?: "live"}"}}""")
                                }
                                "inbox.list" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"items":[{"session_id":"cron-1","job_id":"j1","job_name":"Daily Digest","delivered_at":1765500000.0,"preview":"ok","unread":true,"running":false}],"unread_count":1}}""",
                                )
                                "commands.catalog" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"categories":[{"name":"Session","pairs":[["/new","Start fresh session"],["/model","Switch active model"]]}],"pairs":[["/help","Show help"]],"plugin_commands":{"demo":"Run demo"},"skills":{"git-review":{}}}}""",
                                )
                                "session.resume" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"session_id":"s-1","stored_session_id":"s-1","display_messages":[{"role":"user","text":"prev question","row_id":1,"timestamp":1765500000.0},{"role":"tool","name":"terminal","tool_call_id":"tc-1","context":"ls -la","content":"total 8"},{"role":"assistant","text":"prev answer","reasoning":"checked dir","row_id":2,"timestamp":1765500005.0}],"message_count":3,"running":false,"authority_epoch":1,"replay_epoch":"ep-s1","last_sequence":10,"subscription_id":"sub-1","revision":1,"execution_generation":2,"pending":[],"prompts":[],"info":{"title":"Advent of Code","model":"gpt-5","provider":"openai","source":"gui"}}}""",
                                )
                                "prompt.submit" -> {
                                    observedSubmitParams.complete(params)
                                    webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"status":"started","execution_generation":3}}""")
                                    webSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"message.start","session_id":"s-1","seq":11,"replay_epoch":"ep-s1","payload":{}}}""")
                                    webSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"reasoning.available","session_id":"s-1","seq":12,"replay_epoch":"ep-s1","payload":{"turn_id":"turn-real-1","text":"Thinking..."}}}""")
                                    webSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"message.delta","session_id":"s-1","seq":13,"replay_epoch":"ep-s1","payload":{"turn_id":"turn-real-1","segment":0,"offset":0,"text":"Hello live!"}}}""")
                                    webSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"message.complete","session_id":"s-1","seq":14,"replay_epoch":"ep-s1","payload":{"turn_id":"turn-real-1","text":"Hello live!","status":"complete","usage":{"input":12,"output":5,"reasoning":3,"cache_read":4}}}}""")
                                }
                            }
                        }
                    },
                )
                .build(),
        )

        val node = GatewayNodeConfig(
            id = "test-real-client",
            name = "Local Gateway",
            baseUrl = server.url("/").toString(),
            kind = NodeKind.LOCAL_LOOPBACK,
            authMode = GatewayAuthMode.NONE,
        )

        withTimeout(5_000L) {
            client.connect(node = node, profile = "default")
            client.connectionState.first { it is ConnectionState.Ready }
            val hydrated = client.messagesBySession.first { (it["s-1"]?.size ?: 0) >= 2 }["s-1"].orEmpty()
            assertEquals("prev question", hydrated[0].content)
            assertEquals("prev answer", hydrated[1].content)
            assertEquals("checked dir", hydrated[1].reasoningText)
            assertEquals(1, hydrated[1].toolCalls.size)
            assertEquals("terminal", hydrated[1].toolCalls[0].name)

            val cmds = client.slashCommands.first { it.isNotEmpty() }
            assertTrue(cmds.any { it.name == "/new" && it.category == "Session" })
            assertTrue(cmds.any { it.name == "/demo" && it.kind == "plugin" })

            val inbox = client.inboxItems.first { it.isNotEmpty() }
            assertFalse(inbox[0].deliveredAt.contains(".0"))

            client.sendPrompt("s-1", "hi live").getOrThrow()
            val sentParams = observedSubmitParams.await()
            assertNull(sentParams["surface"])
            assertEquals("s-1", sentParams["session_id"]?.jsonPrimitive?.content)

            val afterComplete = client.messagesBySession.first { map ->
                val list = map["s-1"].orEmpty()
                list.size == 4 && list.last().status == MessageStatus.COMPLETE && list.last().content == "Hello live!"
            }["s-1"].orEmpty()
            val assistantMsg = afterComplete.last()
            assertEquals(ChatRole.ASSISTANT, assistantMsg.role)
            assertEquals("Thinking...", assistantMsg.reasoningText)
            assertEquals(12, assistantMsg.usage?.inputTokens)
            assertEquals(5, assistantMsg.usage?.outputTokens)
            assertEquals(3, assistantMsg.usage?.reasoningTokens)
            assertEquals(4, assistantMsg.usage?.cachedInputTokens)
        }

        client.disconnect()
    }

    @Test
    fun realHermesClient_promptSubmitErrorMarksUserBubbleErrorAndResetsActiveFlag(): Unit = runBlocking {
        val okHttp = HermesOkHttpFactory.create()
        val client = RealHermesClient(
            okHttpClient = okHttp,
            credentialVault = InMemoryCredentialVault(),
            appScope = clientScope,
        )

        server.enqueue(
            MockResponse.Builder()
                .setHeader("Sec-WebSocket-Protocol", "hermes-gateway-v1")
                .webSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send(
                                """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"heartbeat":false,"resumed_handshake":true,"session_authority":true,"replay_epoch":"ep-err","version":"2026.12.0"}}}""",
                            )
                        }

                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                            webSocket.close(code, reason)
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            val json = HermesJsonRpcCodec.wireJson.parseToJsonElement(text).jsonObject
                            val method = json["method"]?.jsonPrimitive?.content ?: return
                            val id = json["id"]?.jsonPrimitive?.content ?: return
                            when (method) {
                                "client.hello" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"capabilities_result":{"server_requests":[]},"per_session_replay":[],"open_requests":[]}}""",
                                )
                                "runtime.describe" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"version":"2026.12.0"}}""",
                                )
                                "session.list" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"sessions":[{"session_id":"s-err","title":"Err Test"}],"scope":"stored"}}""",
                                )
                                "inbox.list" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"items":[],"unread_count":0}}""")
                                "commands.catalog" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"categories":[]}}""")
                                "session.resume" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"session_id":"s-err","stored_session_id":"s-err","messages":[],"message_count":0,"running":false,"authority_epoch":1,"replay_epoch":"ep-err","last_sequence":0,"subscription_id":"sub-err","revision":1,"execution_generation":1,"pending":[],"prompts":[],"info":{"title":"Err Test"}}}""",
                                )
                                "prompt.submit" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","error":{"code":4001,"message":"invalid_params"}}""",
                                )
                            }
                        }
                    },
                )
                .build(),
        )

        val node = GatewayNodeConfig(
            id = "test-err-client",
            name = "Err Gateway",
            baseUrl = server.url("/").toString(),
            kind = NodeKind.LOCAL_LOOPBACK,
            authMode = GatewayAuthMode.NONE,
        )

        withTimeout(5_000L) {
            client.connect(node = node, profile = "default")
            client.connectionState.first { it is ConnectionState.Ready }
            client.activeSessionId.first { it == "s-err" }

            val submitResult = client.sendPrompt("s-err", "fail me")
            assertTrue(submitResult.isFailure)
            val messages = client.messagesBySession.value["s-err"].orEmpty()
            assertEquals(1, messages.size)
            assertEquals(MessageStatus.ERROR, messages[0].status)
            assertEquals("invalid_params", messages[0].errorMessage)
        }

        client.disconnect()
    }

    @Test
    fun restClient_parsesTopLevelArraysAndMintsHostTerminalWithEmptyBody(): Unit = runBlocking {
        val okHttp = HermesOkHttpFactory.create()
        val restClient = HermesRestClient(okHttp)
        val node = GatewayNodeConfig(
            id = "test-rest-arrays",
            name = "REST Gateway",
            baseUrl = server.url("/").toString(),
            kind = NodeKind.LOCAL_LOOPBACK,
            authMode = GatewayAuthMode.BEARER_TOKEN,
        )
        val secret = GatewayNodeSecret(nodeId = node.id, bearerToken = "tok-rest")

        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""[{"id":"cron-1","name":"Advent Reminder","schedule":{"display":"Every day at 09:00"},"enabled":true,"state":"idle","last_status":"ok"}]""")
                .build(),
        )
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""[{"name":"rust-debug","description":"Debug Rust targets","category":"dev","enabled":true,"locked":false,"provenance":"bundled"}]""")
                .build(),
        )
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""{"active":"hindsight","builtin_files":{"memory":2048,"user":512}}""")
                .build(),
        )
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""{"content":"# Soul"}""")
                .build(),
        )
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""{"ticket":"pty-ticket-1","ttl_seconds":30}""")
                .build(),
        )

        val jobsRes = restClient.listCronJobs(node, secret, "default") as RestResult.Success
        assertEquals(1, jobsRes.value.size)
        assertEquals("Advent Reminder", jobsRes.value[0].name)
        assertEquals("Every day at 09:00", jobsRes.value[0].schedule)
        assertFalse(jobsRes.value[0].paused)

        val skillsRes = restClient.listSkills(node, secret, "default") as RestResult.Success
        assertEquals(1, skillsRes.value.size)
        assertEquals("rust-debug", skillsRes.value[0].name)
        assertEquals("bundled", skillsRes.value[0].source)

        val memoryRes = restClient.fetchMemoryOverview(node, secret, "default") as RestResult.Success
        assertEquals("hindsight", memoryRes.value.provider)
        assertEquals(3, memoryRes.value.documents.size)
        assertTrue(memoryRes.value.documents[0].content.contains("2048 bytes"))

        val ticketRes = restClient.mintHostTerminalTicket(node, secret)
        assertEquals(HostTerminalTicketResult.Ticket("pty-ticket-1"), ticketRes)

        repeat(4) { server.takeRequest() }
        val ticketReq = server.takeRequest()
        assertEquals("/api/webapp/socket-ticket", ticketReq.url.encodedPath)
        assertEquals("host-terminal", ticketReq.url.queryParameter("socket"))
        assertEquals(0L, ticketReq.bodySize)
    }

    @Test
    fun realHermesClient_mergesToolGeneratingIntoToolStartWithoutDuplicateCard(): Unit = runBlocking {
        val okHttp = HermesOkHttpFactory.create()
        val client = RealHermesClient(
            okHttpClient = okHttp,
            credentialVault = InMemoryCredentialVault(),
            appScope = clientScope,
        )

        server.enqueue(
            MockResponse.Builder()
                .setHeader("Sec-WebSocket-Protocol", "hermes-gateway-v1")
                .webSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send(
                                """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"heartbeat":false,"resumed_handshake":true,"session_authority":true,"replay_epoch":"ep-tool","version":"2026.12.0"}}}""",
                            )
                        }

                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                            webSocket.close(code, reason)
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            val json = HermesJsonRpcCodec.wireJson.parseToJsonElement(text).jsonObject
                            val method = json["method"]?.jsonPrimitive?.content ?: return
                            val id = json["id"]?.jsonPrimitive?.content ?: return
                            when (method) {
                                "client.hello" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"capabilities_result":{"server_requests":[]},"per_session_replay":[],"open_requests":[]}}""",
                                )
                                "runtime.describe" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"version":"2026.12.0"}}""",
                                )
                                "session.list" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"sessions":[{"session_id":"s-tool","title":"Tool Test"}],"scope":"stored"}}""",
                                )
                                "inbox.list" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"items":[],"unread_count":0}}""")
                                "commands.catalog" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"categories":[]}}""")
                                "session.resume" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"session_id":"s-tool","stored_session_id":"s-tool","messages":[],"message_count":0,"running":false,"authority_epoch":1,"replay_epoch":"ep-tool","last_sequence":0,"subscription_id":"sub-tool","revision":1,"execution_generation":1,"pending":[],"prompts":[],"info":{"title":"Tool Test"}}}""",
                                )
                                "prompt.submit" -> {
                                    webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"status":"started","execution_generation":2}}""")
                                    webSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"message.start","session_id":"s-tool","seq":1,"replay_epoch":"ep-tool","payload":{"turn_id":"t-tool"}}}""")
                                    webSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"tool.generating","session_id":"s-tool","seq":2,"replay_epoch":"ep-tool","payload":{"name":"terminal"}}}""")
                                    webSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"tool.start","session_id":"s-tool","seq":3,"replay_epoch":"ep-tool","payload":{"turn_id":"t-tool","tool_id":"call_123","name":"terminal","context":"uname -a"}}}""")
                                    webSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"tool.complete","session_id":"s-tool","seq":4,"replay_epoch":"ep-tool","payload":{"turn_id":"t-tool","tool_id":"call_123","name":"terminal","duration_s":0.2,"summary":"Linux"}}}""")
                                    webSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"message.complete","session_id":"s-tool","seq":5,"replay_epoch":"ep-tool","payload":{"turn_id":"t-tool","text":"Done","status":"complete"}}}""")
                                }
                            }
                        }
                    },
                )
                .build(),
        )

        val node = GatewayNodeConfig(
            id = "test-tool-merge",
            name = "Tool Merge Gateway",
            baseUrl = server.url("/").toString(),
            kind = NodeKind.LOCAL_LOOPBACK,
            authMode = GatewayAuthMode.NONE,
        )

        withTimeout(5_000L) {
            client.connect(node = node, profile = "default")
            client.connectionState.first { it is ConnectionState.Ready }
            client.activeSessionId.first { it == "s-tool" }

            client.sendPrompt("s-tool", "run tool").getOrThrow()
            val completedMsg = client.messagesBySession.first { map ->
                val last = map["s-tool"]?.lastOrNull()
                last != null && last.role == ChatRole.ASSISTANT && last.status == MessageStatus.COMPLETE
            }["s-tool"].orEmpty().last()
            assertEquals(1, completedMsg.toolCalls.size)
            assertEquals("call_123", completedMsg.toolCalls[0].toolId)
            assertEquals(ToolCallStatus.COMPLETED, completedMsg.toolCalls[0].status)
        }

        client.disconnect()
    }

    @Test
    fun realHermesClient_foldsMultiStepHistoryAndCrossEnrichesTerminalOutput(): Unit = runBlocking {
        val okHttp = HermesOkHttpFactory.create()
        val client = RealHermesClient(
            okHttpClient = okHttp,
            credentialVault = InMemoryCredentialVault(),
            appScope = clientScope,
        )

        val resumePayload = """
            {
              "session_id": "s-multi",
              "stored_session_id": "s-multi",
              "display_messages": [
                {"role": "user", "text": "check host services", "row_id": 1, "timestamp": 1765500000.0},
                {"role": "assistant", "text": "", "reasoning": "Step 1: check systemd units", "row_id": 2, "timestamp": 1765500001.0},
                {"role": "tool", "name": "terminal", "tool_call_id": "call-1", "context": "systemctl list-units --state=running"},
                {"role": "assistant", "text": "", "reasoning": "Step 2: check sing-box config", "row_id": 4, "timestamp": 1765500003.0},
                {"role": "tool", "name": "terminal", "tool_call_id": "call-2", "context": "pgrep -af sing-box"},
                {"role": "assistant", "text": "Only sing-box and ssh are running.", "reasoning": "Ready to summarize", "row_id": 6, "timestamp": 1765500005.0}
              ],
              "messages": [
                {"role": "user", "content": "check host services"},
                {"role": "assistant", "content": "", "tool_calls": [{"id": "call-1", "type": "function", "function": {"name": "terminal", "arguments": "{\"command\":\"systemctl list-units --state=running\"}"}}]},
                {"role": "tool", "tool_call_id": "call-1", "tool_name": "terminal", "content": "{\"output\":\"sing-box.service active running\\nssh.service active running\",\"exit_code\":0}"},
                {"role": "assistant", "content": "", "tool_calls": [{"id": "call-2", "type": "function", "function": {"name": "terminal", "arguments": "{\"command\":\"pgrep -af sing-box\"}"}}]},
                {"role": "tool", "tool_call_id": "call-2", "tool_name": "terminal", "content": "{\"output\":\"412 /usr/bin/sing-box run\",\"exit_code\":0}"},
                {"role": "assistant", "content": "Only sing-box and ssh are running."}
              ],
              "message_count": 6,
              "running": false,
              "authority_epoch": 1,
              "replay_epoch": "ep-multi",
              "last_sequence": 6,
              "subscription_id": "sub-multi",
              "revision": 1,
              "execution_generation": 1,
              "pending": [],
              "prompts": [],
              "info": {"title": "Host Services", "source": "gui"}
            }
        """.trimIndent().replace("\n", "")

        server.enqueue(
            MockResponse.Builder()
                .setHeader("Sec-WebSocket-Protocol", "hermes-gateway-v1")
                .webSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send(
                                """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"heartbeat":false,"resumed_handshake":true,"session_authority":true,"replay_epoch":"ep-multi","version":"2026.12.0"}}}""",
                            )
                        }

                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                            webSocket.close(code, reason)
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            val json = HermesJsonRpcCodec.wireJson.parseToJsonElement(text).jsonObject
                            val method = json["method"]?.jsonPrimitive?.content ?: return
                            val id = json["id"]?.jsonPrimitive?.content ?: return
                            when (method) {
                                "client.hello" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"capabilities_result":{"server_requests":[]},"per_session_replay":[],"open_requests":[]}}""",
                                )
                                "runtime.describe" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"version":"2026.12.0"}}""",
                                )
                                "session.list" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"sessions":[{"session_id":"s-multi","title":"Host Services"}],"scope":"stored"}}""",
                                )
                                "inbox.list" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"items":[],"unread_count":0}}""")
                                "commands.catalog" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"categories":[]}}""")
                                "session.resume" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":$resumePayload}""",
                                )
                            }
                        }
                    },
                )
                .build(),
        )

        val node = GatewayNodeConfig(
            id = "test-multi-step",
            name = "Multi Step Gateway",
            baseUrl = server.url("/").toString(),
            kind = NodeKind.LOCAL_LOOPBACK,
            authMode = GatewayAuthMode.NONE,
        )

        withTimeout(5_000L) {
            client.connect(node = node, profile = "default")
            client.connectionState.first { it is ConnectionState.Ready }
            val messages = client.messagesBySession.first { (it["s-multi"]?.size ?: 0) >= 2 }["s-multi"].orEmpty()

            assertEquals(2, messages.size)
            assertEquals(ChatRole.USER, messages[0].role)
            assertEquals("check host services", messages[0].content)

            val assistant = messages[1]
            assertEquals(ChatRole.ASSISTANT, assistant.role)
            assertEquals("Only sing-box and ssh are running.", assistant.content)
            assertTrue(assistant.reasoningText.contains("Step 1: check systemd units"))
            assertTrue(assistant.reasoningText.contains("Step 2: check sing-box config"))
            assertTrue(assistant.reasoningText.contains("Ready to summarize"))
            assertEquals(2, assistant.toolCalls.size)

            val call1 = assistant.toolCalls[0]
            assertEquals("call-1", call1.toolId)
            assertEquals("systemctl list-units --state=running", call1.context)
            assertEquals("$ systemctl list-units --state=running", call1.argsPreview)
            assertTrue(call1.outputText.orEmpty().contains("sing-box.service active running"))

            val call2 = assistant.toolCalls[1]
            assertEquals("call-2", call2.toolId)
            assertEquals("$ pgrep -af sing-box", call2.argsPreview)
            assertTrue(call2.outputText.orEmpty().contains("412 /usr/bin/sing-box run"))
        }

        client.disconnect()
    }

    @Test
    fun realHermesClient_rebindsPendingTurnAfterReasoningAndToolsAndFormatsObjectPayloads(): Unit = runBlocking {
        val okHttp = HermesOkHttpFactory.create()
        val client = RealHermesClient(
            okHttpClient = okHttp,
            credentialVault = InMemoryCredentialVault(),
            appScope = clientScope,
        )

        server.enqueue(
            MockResponse.Builder()
                .setHeader("Sec-WebSocket-Protocol", "hermes-gateway-v1")
                .webSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send(
                                """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"heartbeat":false,"resumed_handshake":true,"session_authority":true,"replay_epoch":"ep-rebind","version":"2026.12.0"}}}""",
                            )
                        }

                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                            webSocket.close(code, reason)
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            val json = HermesJsonRpcCodec.wireJson.parseToJsonElement(text).jsonObject
                            val method = json["method"]?.jsonPrimitive?.content ?: return
                            val id = json["id"]?.jsonPrimitive?.content ?: return
                            when (method) {
                                "client.hello" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"capabilities_result":{"server_requests":[]},"per_session_replay":[],"open_requests":[]}}""",
                                )
                                "runtime.describe" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"version":"2026.12.0"}}""",
                                )
                                "session.list" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"sessions":[{"session_id":"s-rebind","title":"Rebind Test"}],"scope":"stored"}}""",
                                )
                                "inbox.list" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"items":[],"unread_count":0}}""")
                                "commands.catalog" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"categories":[]}}""")
                                "session.resume" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"session_id":"s-rebind","stored_session_id":"s-rebind","messages":[],"message_count":0,"running":false,"authority_epoch":1,"replay_epoch":"ep-rebind","last_sequence":0,"subscription_id":"sub-rebind","revision":1,"execution_generation":1,"pending":[],"prompts":[],"info":{"title":"Rebind Test"}}}""",
                                )
                                "prompt.submit" -> {
                                    webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"status":"started","execution_generation":2}}""")
                                    webSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"message.start","session_id":"s-rebind","seq":1,"replay_epoch":"ep-rebind","payload":{}}}""")
                                    webSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"reasoning.available","session_id":"s-rebind","seq":2,"replay_epoch":"ep-rebind","payload":{"text":"Inspecting host..."}}}""")
                                    webSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"tool.start","session_id":"s-rebind","seq":3,"replay_epoch":"ep-rebind","payload":{"tool_id":"call_live_1","name":"terminal","args":{"command":"uname -a"}}}}""")
                                    webSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"tool.complete","session_id":"s-rebind","seq":4,"replay_epoch":"ep-rebind","payload":{"tool_id":"call_live_1","name":"terminal","args":{"command":"uname -a"},"result":{"output":"Linux hermes 6.8","exit_code":0}}}}""")
                                    webSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"message.delta","session_id":"s-rebind","seq":5,"replay_epoch":"ep-rebind","payload":{"turn_id":"turn-late-id","segment":0,"offset":0,"text":"Host is Linux."}}}""")
                                    webSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"message.complete","session_id":"s-rebind","seq":6,"replay_epoch":"ep-rebind","payload":{"turn_id":"turn-late-id","text":"Host is Linux.","status":"complete"}}}""")
                                }
                            }
                        }
                    },
                )
                .build(),
        )

        val node = GatewayNodeConfig(
            id = "test-rebind",
            name = "Rebind Gateway",
            baseUrl = server.url("/").toString(),
            kind = NodeKind.LOCAL_LOOPBACK,
            authMode = GatewayAuthMode.NONE,
        )

        withTimeout(5_000L) {
            client.connect(node = node, profile = "default")
            client.connectionState.first { it is ConnectionState.Ready }
            client.activeSessionId.first { it == "s-rebind" }

            client.sendPrompt("s-rebind", "check kernel").getOrThrow()
            val msgs = client.messagesBySession.first { map ->
                val list = map["s-rebind"].orEmpty()
                list.size == 2 && list.last().status == MessageStatus.COMPLETE
            }["s-rebind"].orEmpty()

            assertEquals(2, msgs.size)
            val assistant = msgs[1]
            assertEquals(ChatRole.ASSISTANT, assistant.role)
            assertEquals("turn-late-id", assistant.turnId)
            assertEquals("Inspecting host...", assistant.reasoningText)
            assertEquals("Host is Linux.", assistant.content)
            assertEquals(1, assistant.toolCalls.size)

            val tool = assistant.toolCalls[0]
            assertEquals("call_live_1", tool.toolId)
            assertEquals("uname -a", tool.context)
            assertEquals("$ uname -a", tool.argsPreview)
            assertEquals("Linux hermes 6.8", tool.outputText)
            assertEquals("exit 0 · Linux hermes 6.8", tool.resultSummary)
        }

        client.disconnect()
    }

    @Test
    fun realClient_persistsActiveSession_andSkipsCronOnInitialFallback(): Unit = runBlocking {
        val okHttp = HermesOkHttpFactory.create()
        val persistedSelections = CopyOnWriteArrayList<String?>()
        val pickerFlagsByScope = ConcurrentMapHolder()
        var currentSavedSession: String? = null

        val client = RealHermesClient(
            okHttpClient = okHttp,
            credentialVault = InMemoryCredentialVault(),
            appScope = clientScope,
            preferredSessionIdProvider = { _, _ -> currentSavedSession },
            onActiveSessionChanged = { _, _, sid ->
                currentSavedSession = sid
                persistedSelections.add(sid)
            },
        )

        fun enqueueSessionWsServer() {
            server.enqueue(
                MockResponse.Builder()
                    .setHeader("Sec-WebSocket-Protocol", "hermes-gateway-v1")
                    .webSocketUpgrade(
                        object : WebSocketListener() {
                            override fun onOpen(webSocket: WebSocket, response: Response) {
                                webSocket.send(
                                    """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"heartbeat":false,"resumed_handshake":true,"session_authority":true,"replay_epoch":"ep-startup","version":"2026.12.0"}}}""",
                                )
                            }

                            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                                webSocket.close(code, reason)
                            }

                            override fun onMessage(webSocket: WebSocket, text: String) {
                                val json = HermesJsonRpcCodec.wireJson.parseToJsonElement(text).jsonObject
                                val method = json["method"]?.jsonPrimitive?.content ?: return
                                val id = json["id"]?.jsonPrimitive?.content ?: return
                                val params = json["params"]?.jsonObject ?: buildJsonObject {}
                                when (method) {
                                    "client.hello" -> webSocket.send(
                                        """{"jsonrpc":"2.0","id":"$id","result":{"capabilities_result":{"server_requests":[]},"per_session_replay":[],"open_requests":[]}}""",
                                    )
                                    "runtime.describe" -> webSocket.send(
                                        """{"jsonrpc":"2.0","id":"$id","result":{"version":"2026.12.0"}}""",
                                    )
                                    "session.list" -> {
                                        val scope = params["scope"]?.jsonPrimitive?.content ?: "live"
                                        pickerFlagsByScope[scope] = params["picker"]?.jsonPrimitive?.booleanOrNull == true
                                        val rows = if (scope == "live") {
                                            """[{"session_id":"s-cron-aoc","title":"每天提醒打Advent of Code","source":"cron","last_active_at":1765500900.0,"started_at":1765500900.0,"pinned":false}]"""
                                        } else {
                                            """[{"session_id":"s-cron-aoc","title":"每天提醒打Advent of Code","source":"cron","last_active_at":1765500900.0,"pinned":false},{"session_id":"s-gui-main","title":"Main Workspace","source":"gui","last_active_at":1765500200.0,"pinned":false},{"session_id":"s-gui-alt","title":"Alt Workspace","source":"gui","last_active_at":1765500100.0,"pinned":false}]"""
                                        }
                                        webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"sessions":$rows,"scope":"$scope"}}""")
                                    }
                                    "inbox.list" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"items":[],"unread_count":0}}""")
                                    "commands.catalog" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"categories":[]}}""")
                                    "session.resume" -> {
                                        val sid = params["session_id"]?.jsonPrimitive?.content ?: "s-gui-main"
                                        val title = when (sid) {
                                            "s-cron-aoc" -> "每天提醒打Advent of Code"
                                            "s-gui-alt" -> "Alt Workspace"
                                            else -> "Main Workspace"
                                        }
                                        val source = if (sid == "s-cron-aoc") "cron" else "gui"
                                        webSocket.send(
                                            """{"jsonrpc":"2.0","id":"$id","result":{"session_id":"$sid","stored_session_id":"$sid","messages":[],"message_count":0,"running":false,"authority_epoch":1,"replay_epoch":"ep-startup","last_sequence":0,"subscription_id":"sub-$sid","revision":2,"execution_generation":1,"pending":[],"prompts":[],"info":{"title":"$title","source":"$source"}}}""",
                                        )
                                    }
                                }
                            }
                        },
                    )
                    .build(),
            )
        }

        enqueueSessionWsServer()
        enqueueSessionWsServer()

        val node = GatewayNodeConfig(
            id = "test-startup-session",
            name = "Startup Session Gateway",
            baseUrl = server.url("/").toString(),
            kind = NodeKind.LOCAL_LOOPBACK,
            authMode = GatewayAuthMode.NONE,
        )

        withTimeout(5_000L) {
            client.connect(node = node, profile = "default")
            client.connectionState.first { it is ConnectionState.Ready }
            val firstActive = client.activeSessionId.first { it != null }
            assertEquals("s-gui-main", firstActive)
            assertEquals(true, pickerFlagsByScope["live"])
            assertEquals(true, pickerFlagsByScope["stored"])
            // Auto fallback does not overwrite saved selection yet; explicit switch does
            assertTrue(persistedSelections.isEmpty())

            client.openSession("s-gui-alt").getOrThrow()
            assertEquals("s-gui-alt", currentSavedSession)

            client.disconnect()
            client.connect(node = node, profile = "default")
            client.connectionState.first { it is ConnectionState.Ready }
            val restoredActive = client.activeSessionId.first { it == "s-gui-alt" }
            assertEquals("s-gui-alt", restoredActive)
        }

        client.disconnect()
    }

    @Test
    fun realClient_pinAndDeleteSession_usesFencedRestEndpoints_andUpdatesState(): Unit = runBlocking {
        val okHttp = HermesOkHttpFactory.create()
        var currentSavedSession: String? = "s-two"
        val client = RealHermesClient(
            okHttpClient = okHttp,
            credentialVault = InMemoryCredentialVault(),
            appScope = clientScope,
            preferredSessionIdProvider = { _, _ -> currentSavedSession },
            onActiveSessionChanged = { _, _, sid -> currentSavedSession = sid },
        )

        server.enqueue(
            MockResponse.Builder()
                .setHeader("Sec-WebSocket-Protocol", "hermes-gateway-v1")
                .webSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send(
                                """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"heartbeat":false,"resumed_handshake":true,"session_authority":true,"replay_epoch":"ep-mut","version":"2026.12.0"}}}""",
                            )
                        }

                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                            webSocket.close(code, reason)
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            val json = HermesJsonRpcCodec.wireJson.parseToJsonElement(text).jsonObject
                            val method = json["method"]?.jsonPrimitive?.content ?: return
                            val id = json["id"]?.jsonPrimitive?.content ?: return
                            val params = json["params"]?.jsonObject ?: buildJsonObject {}
                            when (method) {
                                "client.hello" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"capabilities_result":{"server_requests":[]},"per_session_replay":[],"open_requests":[]}}""",
                                )
                                "runtime.describe" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"version":"2026.12.0"}}""",
                                )
                                "session.list" -> {
                                    val scope = params["scope"]?.jsonPrimitive?.content ?: "live"
                                    val rows = if (scope == "stored") {
                                        """[{"session_id":"s-one","title":"Newest Chat","source":"gui","last_active_at":1765500500.0,"pinned":false},{"session_id":"s-two","title":"Older Chat","source":"gui","last_active_at":1765500100.0,"pinned":false}]"""
                                    } else {
                                        """[]"""
                                    }
                                    webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"sessions":$rows,"scope":"$scope"}}""")
                                }
                                "inbox.list" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"items":[],"unread_count":0}}""")
                                "commands.catalog" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"categories":[]}}""")
                                "session.resume" -> {
                                    val sid = params["session_id"]?.jsonPrimitive?.content ?: "s-two"
                                    webSocket.send(
                                        """{"jsonrpc":"2.0","id":"$id","result":{"session_id":"$sid","stored_session_id":"$sid","messages":[],"message_count":0,"running":false,"authority_epoch":1,"replay_epoch":"ep-mut","last_sequence":0,"subscription_id":"sub-$sid","revision":3,"execution_generation":4,"pending":[],"prompts":[],"info":{"title":"Session $sid","source":"gui"}}}""",
                                    )
                                }
                            }
                        }
                    },
                )
                .build(),
        )
        // Pin REST sequence: snapshot -> PATCH
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""{"session_id":"s-two","exists":true,"runtime_revision":3,"runtime_generation":4}""")
                .build(),
        )
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""{"ok":true,"session_id":"s-two","operation":"sidebar","revision":4}""")
                .build(),
        )
        // Delete REST sequence: snapshot -> DELETE
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""{"session_id":"s-two","exists":true,"runtime_revision":4,"runtime_generation":4}""")
                .build(),
        )
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""{"ok":true,"session_id":"s-two","operation":"delete"}""")
                .build(),
        )

        val node = GatewayNodeConfig(
            id = "test-pin-delete",
            name = "Pin Delete Gateway",
            baseUrl = server.url("/").toString(),
            kind = NodeKind.LOCAL_LOOPBACK,
            authMode = GatewayAuthMode.NONE,
        )

        withTimeout(5_000L) {
            client.connect(node = node, profile = "default")
            client.connectionState.first { it is ConnectionState.Ready }
            client.activeSessionId.first { it == "s-two" }

            // Pin older session -> moves to index 0 with revision updated
            val pinnedSummary = client.setSessionPinned("s-two", pinned = true).getOrThrow()
            assertTrue(pinnedSummary.pinned)
            assertEquals(4L, pinnedSummary.revision)
            assertEquals(listOf("s-two", "s-one"), client.sessions.value.map { it.sessionId })

            // Ensure openSession keeps pinned status even though session.resume omits pinned
            client.openSession("s-two").getOrThrow()
            assertTrue(client.sessions.value.first { it.sessionId == "s-two" }.pinned)

            // Delete currently active session -> switches cleanly to s-one and updates saved id
            client.deleteSession("s-two").getOrThrow()
            assertEquals(listOf("s-one"), client.sessions.value.map { it.sessionId })
            assertEquals("s-one", client.activeSessionId.value)
            assertEquals("s-one", currentSavedSession)
        }

        // Verify HTTP requests sent to MockWebServer
        val wsUpgrade = server.takeRequest()
        assertEquals("/api/ws", wsUpgrade.url.encodedPath)

        val pinSnapReq = server.takeRequest()
        assertEquals("GET", pinSnapReq.method)
        assertEquals("/api/sessions/s-two/mutation-snapshot", pinSnapReq.url.encodedPath)

        val pinPatchReq = server.takeRequest()
        assertEquals("PATCH", pinPatchReq.method)
        assertEquals("/api/sessions/s-two", pinPatchReq.url.encodedPath)
        val patchBody = HermesJsonRpcCodec.wireJson.parseToJsonElement(pinPatchReq.body!!.utf8()).jsonObject
        assertEquals(true, patchBody["pinned"]?.jsonPrimitive?.booleanOrNull)
        assertEquals(3L, patchBody["expected_revision"]?.jsonPrimitive?.content?.toLong())
        assertEquals(4L, patchBody["expected_generation"]?.jsonPrimitive?.content?.toLong())
        assertNotNull(patchBody["request_id"]?.jsonPrimitive?.content)

        val delSnapReq = server.takeRequest()
        assertEquals("GET", delSnapReq.method)
        assertEquals("/api/sessions/s-two/mutation-snapshot", delSnapReq.url.encodedPath)

        val delReq = server.takeRequest()
        assertEquals("DELETE", delReq.method)
        assertEquals("/api/sessions/s-two", delReq.url.encodedPath)
        assertEquals("4", delReq.url.queryParameter("expected_revision"))
        assertEquals("4", delReq.url.queryParameter("expected_generation"))
        assertNotNull(delReq.url.queryParameter("request_id"))

        client.disconnect()
    }

    @Test
    fun realClient_syncsApprovalModeAndSessionYolo_viaConfigRpcAndSessionInfo(): Unit = runBlocking {
        val okHttp = HermesOkHttpFactory.create()
        val client = RealHermesClient(
            okHttpClient = okHttp,
            credentialVault = InMemoryCredentialVault(),
            appScope = clientScope,
        )
        val recordedConfigSets = CopyOnWriteArrayList<kotlinx.serialization.json.JsonObject>()
        var socketRef: WebSocket? = null

        server.enqueue(
            MockResponse.Builder()
                .setHeader("Sec-WebSocket-Protocol", "hermes-gateway-v1")
                .webSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            socketRef = webSocket
                            webSocket.send(
                                """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"heartbeat":false,"resumed_handshake":true,"session_authority":true,"replay_epoch":"ep-yolo","version":"2026.12.0"}}}""",
                            )
                        }

                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                            webSocket.close(code, reason)
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            val json = HermesJsonRpcCodec.wireJson.parseToJsonElement(text).jsonObject
                            val method = json["method"]?.jsonPrimitive?.content ?: return
                            val id = json["id"]?.jsonPrimitive?.content ?: return
                            val params = json["params"]?.jsonObject ?: buildJsonObject {}
                            when (method) {
                                "client.hello" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"capabilities_result":{"server_requests":["approval"]},"per_session_replay":[],"open_requests":[]}}""",
                                )
                                "runtime.describe" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"version":"2026.12.0"}}""",
                                )
                                "session.list" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"sessions":[{"session_id":"s-yolo","title":"YOLO Test","source":"gui","last_active_at":2000.0}],"scope":"stored"}}""",
                                )
                                "inbox.list" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"items":[],"unread_count":0}}""")
                                "commands.catalog" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"categories":[]}}""")
                                "session.resume" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"session_id":"s-yolo","stored_session_id":"s-yolo","messages":[],"message_count":0,"running":false,"authority_epoch":1,"replay_epoch":"ep-yolo","last_sequence":0,"subscription_id":"sub-yolo","revision":1,"execution_generation":1,"pending":[],"prompts":[],"info":{"title":"YOLO Test","source":"gui","yolo":false,"approval_mode":"smart"}}}""",
                                )
                                "config.get" -> {
                                    val key = params["key"]?.jsonPrimitive?.content
                                    if (key == "approvals.mode") {
                                        webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"value":"smart"}}""")
                                    }
                                }
                                "config.set" -> {
                                    recordedConfigSets.add(params)
                                    val key = params["key"]?.jsonPrimitive?.content
                                    val value = params["value"]?.jsonPrimitive?.content ?: ""
                                    when (key) {
                                        "yolo" -> webSocket.send(
                                            """{"jsonrpc":"2.0","id":"$id","result":{"key":"yolo","value":"$value","scope":"session"}}""",
                                        )
                                        "approvals.mode" -> webSocket.send(
                                            """{"jsonrpc":"2.0","id":"$id","result":{"key":"approvals.mode","value":"$value"}}""",
                                        )
                                    }
                                }
                            }
                        }
                    },
                )
                .build(),
        )

        val node = GatewayNodeConfig(
            id = "test-yolo-node",
            name = "YOLO Gateway",
            baseUrl = server.url("/").toString(),
            kind = NodeKind.LOCAL_LOOPBACK,
            authMode = GatewayAuthMode.NONE,
        )

        withTimeout(5_000L) {
            client.connect(node = node, profile = "default")
            client.connectionState.first { it is ConnectionState.Ready }
            client.activeSessionId.first { it == "s-yolo" }
            assertEquals(ApprovalMode.SMART, client.approvalMode.first { it == ApprovalMode.SMART })

            val sessionYoloRes = client.setSessionYolo("s-yolo", enabled = true).getOrThrow()
            assertTrue(sessionYoloRes)
            assertTrue(client.sessions.value.first { it.sessionId == "s-yolo" }.yolo)

            val offModeRes = client.setApprovalMode(ApprovalMode.OFF).getOrThrow()
            assertEquals(ApprovalMode.OFF, offModeRes)
            assertEquals(ApprovalMode.OFF, client.approvalMode.value)

            socketRef?.send(
                """{"jsonrpc":"2.0","method":"event","params":{"type":"session.info","session_id":"s-yolo","seq":2,"replay_epoch":"ep-yolo","payload":{"session_id":"s-yolo","approval_mode":"manual","yolo":false}}}""",
            )
            client.approvalMode.first { it == ApprovalMode.MANUAL }
            client.sessions.first { list -> list.firstOrNull { it.sessionId == "s-yolo" }?.yolo == false }

            val slashResult = client.dispatchSlashCommand("/yolo on", "s-yolo").getOrThrow()
            assertTrue(slashResult.notice?.contains("enabled") == true)
            assertTrue(client.sessions.value.first { it.sessionId == "s-yolo" }.yolo)

            assertTrue(
                recordedConfigSets.any {
                    it["key"]?.jsonPrimitive?.content == "yolo" &&
                        it["session_id"]?.jsonPrimitive?.content == "s-yolo" &&
                        it["value"]?.jsonPrimitive?.content == "1"
                },
            )
            assertTrue(
                recordedConfigSets.any {
                    it["key"]?.jsonPrimitive?.content == "approvals.mode" &&
                        it["value"]?.jsonPrimitive?.content == "off"
                },
            )
        }

        client.disconnect()
    }

    private class ConcurrentMapHolder {
        private val map = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
        operator fun get(key: String): Boolean? = map[key]
        operator fun set(key: String, value: Boolean) {
            map[key] = value
        }
    }
}
