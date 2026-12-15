package moe.okay.hermes_master.core.network

import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import moe.okay.hermes_master.core.model.ApprovalChoice
import moe.okay.hermes_master.core.model.AttachmentKind
import moe.okay.hermes_master.core.model.ConnectionState
import moe.okay.hermes_master.core.model.GatewayAuthMode
import moe.okay.hermes_master.core.model.GatewayNodeConfig
import moe.okay.hermes_master.core.model.GatewayNodeSecret
import moe.okay.hermes_master.core.model.HermesNotificationEvent
import moe.okay.hermes_master.core.model.NodeKind
import moe.okay.hermes_master.core.model.OutgoingAttachmentPayload
import moe.okay.hermes_master.core.storage.InMemoryCredentialVault
import moe.okay.hermes_master.data.hermes.RealHermesClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AttachmentProtocolTest {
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
    fun canonicalGateway_sendPromptWithImageAndFileUploadsBothAndEmitsAttachmentsOnSubmit(): Unit = runBlocking {
        val observedImageParams = CompletableDeferred<JsonObject>()
        val observedFileParams = CompletableDeferred<JsonObject>()
        val observedSubmitParams = CompletableDeferred<JsonObject>()
        val observedInboxCount = java.util.concurrent.atomic.AtomicInteger(0)

        val okHttp = HermesOkHttpFactory.create()
        val vault = InMemoryCredentialVault(
            mapOf("node-can" to GatewayNodeSecret(nodeId = "node-can", bearerToken = "tok-can")),
        )
        val client = RealHermesClient(
            okHttpClient = okHttp,
            credentialVault = vault,
            appScope = clientScope,
        )

        val approvalRequested = CompletableDeferred<HermesNotificationEvent.ApprovalRequested>()
        val approvalResolved = CompletableDeferred<HermesNotificationEvent.ApprovalResolved>()
        val turnCompleted = CompletableDeferred<HermesNotificationEvent.TurnCompleted>()
        val inboxArrived = CompletableDeferred<HermesNotificationEvent.InboxArrived>()
        val collectedEvents = CopyOnWriteArrayList<HermesNotificationEvent>()
        val eventCollector = clientScope.launch(start = CoroutineStart.UNDISPATCHED) {
            client.notificationEvents.collect { event ->
                collectedEvents.add(event)
                when (event) {
                    is HermesNotificationEvent.ApprovalRequested -> approvalRequested.complete(event)
                    is HermesNotificationEvent.ApprovalResolved -> approvalResolved.complete(event)
                    is HermesNotificationEvent.TurnCompleted -> turnCompleted.complete(event)
                    is HermesNotificationEvent.InboxArrived -> inboxArrived.complete(event)
                    is HermesNotificationEvent.TurnFailed -> Unit
                }
            }
        }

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
                            val req = HermesJsonRpcCodec.wireJson.parseToJsonElement(text).jsonObject
                            val method = req["method"]?.jsonPrimitive?.content
                            val id = req["id"]?.jsonPrimitive?.content ?: return
                            val params = req["params"]?.jsonObject ?: JsonObject(emptyMap())
                            when (method) {
                                "client.hello" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"open_requests":[]}}""",
                                )
                                "runtime.describe" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"version":"2026.12.0"}}""",
                                )
                                "session.list" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"sessions":[{"session_id":"sess-1","title":"Canonical Chat","updated_at":1700000000}]}}""",
                                )
                                "session.open", "session.resume" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"session_id":"sess-1","stored_session_id":"sess-1","title":"Canonical Chat","messages":[],"revision":1,"execution_generation":1,"subscription_id":"sub-1"}}""",
                                )
                                "commands.list", "commands.catalog" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"categories":[],"commands":[]}}""",
                                )
                                "config.get" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"value":"manual"}}""",
                                )
                                "inbox.list" -> {
                                    val callNum = observedInboxCount.incrementAndGet()
                                    if (callNum == 1) {
                                        // Baseline item already present at connect: must NOT notify
                                        webSocket.send(
                                            """{"jsonrpc":"2.0","id":"$id","result":{"items":[{"session_id":"cron-old","job_id":"j1","job_name":"Old Job","preview":"Already seen","unread":true}]}}""",
                                        )
                                    } else {
                                        webSocket.send(
                                            """{"jsonrpc":"2.0","id":"$id","result":{"items":[{"session_id":"cron-new","job_id":"j2","job_name":"Nightly Job","preview":"Fresh report","unread":true},{"session_id":"cron-old","job_id":"j1","job_name":"Old Job","preview":"Already seen","unread":true}]}}""",
                                        )
                                    }
                                }
                                "image.attach_bytes" -> {
                                    observedImageParams.complete(params)
                                    webSocket.send(
                                        """{"jsonrpc":"2.0","id":"$id","result":{"attached":true,"path":"/home/hermes/cache/images/upload_shot.png","mime":"image/png","name":"upload_shot.png","count":1}}""",
                                    )
                                }
                                "file.attach" -> {
                                    observedFileParams.complete(params)
                                    webSocket.send(
                                        """{"jsonrpc":"2.0","id":"$id","result":{"attached":true,"name":"spec.txt","path":"/home/hermes/attachments/spec.txt","ref_path":"attachments/spec.txt","ref_text":"@file:attachments/spec.txt","uploaded":true}}""",
                                    )
                                }
                                "prompt.submit" -> {
                                    observedSubmitParams.complete(params)
                                    webSocket.send(
                                        """{"jsonrpc":"2.0","id":"$id","result":{"status":"streaming","execution_generation":2}}""",
                                    )
                                    webSocket.send(
                                        """{"jsonrpc":"2.0","method":"event","params":{"type":"approval.request","session_id":"sess-1","execution_generation":2,"payload":{"session_id":"sess-1","prompt_id":"pr-9","execution_generation":2,"tool_name":"terminal","command":"ls -la","choices":["once","deny"]}}}""",
                                    )
                                }
                                "approval.respond" -> {
                                    webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"acknowledged":true}}""")
                                    webSocket.send(
                                        """{"jsonrpc":"2.0","method":"event","params":{"type":"message.start","session_id":"sess-1","execution_generation":2,"payload":{"turn_id":"turn-can"}}}""",
                                    )
                                    webSocket.send(
                                        """{"jsonrpc":"2.0","method":"event","params":{"type":"message.complete","session_id":"sess-1","execution_generation":2,"payload":{"turn_id":"turn-can","text":"Analyzed your image and spec.txt."}}}""",
                                    )
                                }
                            }
                        }
                    },
                )
                .build(),
        )

        val node = GatewayNodeConfig(
            id = "node-can",
            name = "Canonical Gateway",
            baseUrl = server.url("/").toString(),
            kind = NodeKind.LOCAL_LOOPBACK,
            authMode = GatewayAuthMode.BEARER_TOKEN,
            allowInsecureCleartext = true,
        )

        withTimeout(6_000L) {
            client.connect(node, "default")
            client.connectionState.first { it is ConnectionState.Ready }
            client.activeSessionId.first { it == "sess-1" }

            // Baseline inbox arrived without emitting InboxArrived notification
            assertFalse(collectedEvents.any { it is HermesNotificationEvent.InboxArrived })

            val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x01)
            val txtBytes = "hello attachment".toByteArray(Charsets.UTF_8)
            val payloads = listOf(
                OutgoingAttachmentPayload(
                    id = "img-1",
                    displayName = "shot.png",
                    mimeType = "image/png",
                    kind = AttachmentKind.IMAGE,
                    bytes = pngBytes,
                ),
                OutgoingAttachmentPayload(
                    id = "file-1",
                    displayName = "spec.txt",
                    mimeType = "text/plain",
                    kind = AttachmentKind.FILE,
                    bytes = txtBytes,
                ),
            )

            val res = client.sendPrompt("sess-1", "Please inspect", payloads)
            assertTrue(res.isSuccess)

            val imgRpc = observedImageParams.await()
            assertEquals("shot.png", imgRpc["filename"]?.jsonPrimitive?.content)
            assertEquals(Base64.getEncoder().encodeToString(pngBytes), imgRpc["content_base64"]?.jsonPrimitive?.content)

            val fileRpc = observedFileParams.await()
            assertEquals("spec.txt", fileRpc["name"]?.jsonPrimitive?.content)
            assertTrue(fileRpc["data_url"]?.jsonPrimitive?.content.orEmpty().startsWith("data:text/plain;base64,"))

            val submitRpc = observedSubmitParams.await()
            assertEquals("@file:attachments/spec.txt\nPlease inspect", submitRpc["text"]?.jsonPrimitive?.content)
            val submitAttachments = submitRpc["attachments"]?.jsonArray
            assertNotNull(submitAttachments)
            assertEquals(1, submitAttachments!!.size)
            val firstAtt = submitAttachments[0].jsonObject
            assertEquals(setOf("path", "mime"), firstAtt.keys)
            assertEquals("/home/hermes/cache/images/upload_shot.png", firstAtt["path"]?.jsonPrimitive?.content)
            assertEquals("image/png", firstAtt["mime"]?.jsonPrimitive?.content)

            // Wait for approval notification, resolve it, then check TurnCompleted & post-baseline InboxArrived
            client.pendingApprovals.first { it.isNotEmpty() }
            assertEquals("pathB:pr-9", approvalRequested.await().approval.key)
            client.respondApproval("pathB:pr-9", ApprovalChoice.ONCE).getOrThrow()

            client.messagesBySession.first { map ->
                map["sess-1"].orEmpty().any { it.content.contains("Analyzed your image") }
            }
            assertEquals("pathB:pr-9", approvalResolved.await().approvalKey)
            assertEquals("sess-1", turnCompleted.await().sessionId)

            val refreshedInbox = client.refreshInbox().getOrThrow()
            assertTrue(refreshedInbox.isNotEmpty())
            assertEquals("cron-new", inboxArrived.await().item.sessionId)
            val inboxNotified = collectedEvents.filterIsInstance<HermesNotificationEvent.InboxArrived>()
            assertEquals(1, inboxNotified.size)
        }

        eventCollector.cancel()
        client.disconnect()
    }

    @Test
    fun legacyGateway_sendPromptWithImageOmitsAttachmentsKeyInSubmitAndFetchesRemoteMedia(): Unit = runBlocking {
        val observedSubmitParams = CompletableDeferred<JsonObject>()
        val okHttp = HermesOkHttpFactory.create()
        val vault = InMemoryCredentialVault(
            mapOf("node-leg" to GatewayNodeSecret(nodeId = "node-leg", bearerToken = "tok-leg")),
        )
        val client = RealHermesClient(
            okHttpClient = okHttp,
            credentialVault = vault,
            appScope = clientScope,
        )

        server.enqueue(
            MockResponse.Builder()
                .setHeader("Sec-WebSocket-Protocol", "hermes-gateway-v1")
                .webSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send(
                                """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"heartbeat":false,"resumed_handshake":false,"session_authority":false,"version":"2026.10.0"}}}""",
                            )
                        }

                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                            webSocket.close(code, reason)
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            val req = HermesJsonRpcCodec.wireJson.parseToJsonElement(text).jsonObject
                            val method = req["method"]?.jsonPrimitive?.content
                            val id = req["id"]?.jsonPrimitive?.content ?: return
                            val params = req["params"]?.jsonObject ?: JsonObject(emptyMap())
                            when (method) {
                                "client.capabilities" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{}}""")
                                "session.list" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"sessions":[{"session_id":"leg-1","title":"Legacy Session","updated_at":1700000000}]}}""",
                                )
                                "session.open", "session.resume" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"session_id":"leg-1","stored_session_id":"leg-1","title":"Legacy Session","messages":[],"subscription_id":"sub-leg"}}""",
                                )
                                "commands.list", "commands.catalog" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"categories":[],"commands":[]}}""")
                                "inbox.list" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"items":[]}}""")
                                "config.get" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"value":"manual"}}""")
                                "image.attach_bytes" -> webSocket.send(
                                    """{"jsonrpc":"2.0","id":"$id","result":{"attached":true,"path":"/home/hermes/images/upload_1.jpg","mime":"image/jpeg","count":1}}""",
                                )
                                "prompt.submit" -> {
                                    observedSubmitParams.complete(params)
                                    webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"status":"streaming"}}""")
                                }
                            }
                        }
                    },
                )
                .build(),
        )

        val expectedMediaBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x42, 0x43)
        val encodedMedia = Base64.getEncoder().encodeToString(expectedMediaBytes)
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body("""{"data_url":"data:image/png;base64,$encodedMedia"}""")
                .build(),
        )

        val node = GatewayNodeConfig(
            id = "node-leg",
            name = "Legacy Gateway",
            baseUrl = server.url("/").toString(),
            kind = NodeKind.LOCAL_LOOPBACK,
            authMode = GatewayAuthMode.BEARER_TOKEN,
            allowInsecureCleartext = true,
        )

        withTimeout(6_000L) {
            client.connect(node, "default")
            client.connectionState.first { it is ConnectionState.Ready }
            client.activeSessionId.first { it == "leg-1" }

            val jpgBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
            val res = client.sendPrompt(
                sessionId = "leg-1",
                text = "Legacy photo",
                attachments = listOf(
                    OutgoingAttachmentPayload(
                        id = "img-leg",
                        displayName = "photo.jpg",
                        mimeType = "image/jpeg",
                        kind = AttachmentKind.IMAGE,
                        bytes = jpgBytes,
                    ),
                ),
            )
            assertTrue(res.isSuccess)

            val submitRpc = observedSubmitParams.await()
            assertEquals("Legacy photo", submitRpc["text"]?.jsonPrimitive?.content)
            assertFalse(submitRpc.containsKey("attachments"))

            val mediaResult = client.fetchRemoteMediaBytes("/home/hermes/images/upload_1.jpg")
            assertTrue(mediaResult.isSuccess)
            assertArrayEquals(expectedMediaBytes, mediaResult.getOrThrow())
        }

        // Discard WS upgrade request, inspect /api/media HTTP request
        server.takeRequest()
        val mediaReq = server.takeRequest()
        assertEquals("/api/media", mediaReq.url.encodedPath)
        assertEquals("/home/hermes/images/upload_1.jpg", mediaReq.url.queryParameter("path"))
        assertEquals("Bearer tok-leg", mediaReq.headers["Authorization"])

        client.disconnect()
    }
}
