package moe.okay.hermes_master.feature.chat

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import moe.okay.hermes_master.core.designsystem.components.HermesApprovalDecision
import moe.okay.hermes_master.core.model.ApprovalChoice
import moe.okay.hermes_master.core.model.ApprovalMode
import moe.okay.hermes_master.core.model.ApprovalPath
import moe.okay.hermes_master.core.model.ApprovalStatus
import moe.okay.hermes_master.core.model.ChatRole
import moe.okay.hermes_master.core.model.ConnectionState
import moe.okay.hermes_master.core.model.GatewayAuthMode
import moe.okay.hermes_master.core.model.GatewayNodeConfig
import moe.okay.hermes_master.core.model.HermesUserPreferences
import moe.okay.hermes_master.core.model.MessageStatus
import moe.okay.hermes_master.core.model.NodeKind
import moe.okay.hermes_master.core.model.PendingApproval
import moe.okay.hermes_master.core.model.ToolCallStatus
import moe.okay.hermes_master.core.network.HermesJsonRpcCodec
import moe.okay.hermes_master.core.network.HermesOkHttpFactory
import moe.okay.hermes_master.core.storage.HermesPreferencesStore
import moe.okay.hermes_master.core.storage.InMemoryCredentialVault
import moe.okay.hermes_master.data.hermes.HermesRepository
import moe.okay.hermes_master.data.hermes.MockHermesClient
import moe.okay.hermes_master.data.hermes.RealHermesClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatWorkbenchEndToEndTest {
    private val mainExecutor = Executors.newSingleThreadExecutor()
    private val mainDispatcher = mainExecutor.asCoroutineDispatcher()
    private lateinit var testScope: CoroutineScope
    private lateinit var tempDir: java.nio.file.Path
    private lateinit var repository: HermesRepository
    private lateinit var mockClient: MockHermesClient
    private lateinit var viewModel: ChatViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        tempDir = Files.createTempDirectory("hermes-chat-e2e")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = testScope,
            produceFile = { tempDir.resolve("prefs.preferences_pb").toFile() },
        )
        val prefsStore = HermesPreferencesStore(dataStore)
        val vault = InMemoryCredentialVault()
        val realClient = RealHermesClient(
            okHttpClient = HermesOkHttpFactory.create(enableHttpLogging = false),
            credentialVault = vault,
            appScope = testScope,
        )
        mockClient = MockHermesClient(scope = testScope, stepDelayMs = 15L)
        repository = HermesRepository(
            preferencesStore = prefsStore,
            credentialVault = vault,
            realClient = realClient,
            mockClient = mockClient,
            appScope = testScope,
        )
        viewModel = ChatViewModel(repository)
    }

    @After
    fun tearDown() {
        runBlocking { testScope.coroutineContext[Job]?.cancelAndJoin() }
        tempDir.toFile().deleteRecursively()
        Dispatchers.resetMain()
        mainDispatcher.close()
    }

    @Test
    fun endToEnd_selectNodeHandshakeStreamApproveAndComplete(): Unit = runBlocking {
        val collector = testScope.launch { viewModel.uiState.collect {} }
        try {
            withTimeout(5_000L) {
                // 1. Select Mock node & wait for Ready handshake
                viewModel.selectNode(HermesUserPreferences.DEFAULT_MOCK_NODE_ID)
                val readyState = viewModel.uiState.first { it.connectionState is ConnectionState.Ready }
                assertTrue((readyState.connectionState as ConnectionState.Ready).isMock)

                // 2. Send dangerous prompt -> Thinking + ToolCall + PendingApproval surface
                viewModel.sendOrDispatch("sudo deploy release")
                val awaitingApproval = viewModel.uiState.first {
                    it.sessionPendingApprovals.isNotEmpty() &&
                        it.messages.lastOrNull()?.reasoningText?.isNotBlank() == true
                }
                val approval = awaitingApproval.sessionPendingApprovals.first()
                assertEquals("shell_exec", approval.toolName)

                // 3. Approve once -> execution finishes & streams Markdown table + Kotlin block
                viewModel.respondApproval(approval.key, HermesApprovalDecision.Once)
                val completed = viewModel.uiState.first { state ->
                    val last = state.messages.lastOrNull()
                    state.sessionPendingApprovals.isEmpty() &&
                        last?.status == MessageStatus.COMPLETE &&
                        last.content.contains("```kotlin")
                }
                val finalMsg = completed.messages.last()
                assertTrue(finalMsg.content.contains("| Check | Scope | Result |"))
                assertEquals(ToolCallStatus.COMPLETED, finalMsg.toolCalls.first().status)
            }
        } finally {
            collector.cancelAndJoin()
        }
    }

    @Test
    fun endToEnd_denyInterruptAndSlashDispatch(): Unit = runBlocking {
        val collector = testScope.launch { viewModel.uiState.collect {} }
        try {
            withTimeout(5_000L) {
                viewModel.selectNode(HermesUserPreferences.DEFAULT_MOCK_NODE_ID)
                viewModel.uiState.first { it.connectionState is ConnectionState.Ready }

                // 1. Create a second session and deny a dangerous command
                viewModel.createSession("Deny & Slash Audit")
                viewModel.uiState.first { it.activeSession?.title == "Deny & Slash Audit" }

                viewModel.sendOrDispatch("rm -rf /tmp/demo")
                val pending = viewModel.uiState.first { it.sessionPendingApprovals.isNotEmpty() }
                viewModel.respondApproval(pending.sessionPendingApprovals.first().key, HermesApprovalDecision.Deny)

                val denied = viewModel.uiState.first { state ->
                    val last = state.messages.lastOrNull()
                    last?.status == MessageStatus.COMPLETE && last.content.contains("blocked (`deny`)")
                }
                assertEquals(ToolCallStatus.FAILED, denied.messages.last().toolCalls.first().status)

                // 2. Slash autocomplete prefix and /status RPC dispatch
                viewModel.onComposerChanged("/st")
                val paletteOpen = viewModel.uiState.first { it.showSlashPalette }
                assertTrue(paletteOpen.slashSuggestions.any { it.name == "/status" })

                viewModel.sendOrDispatch("/status")
                val noticeState = viewModel.uiState.first { it.slashOutputNotice != null }
                assertTrue(noticeState.slashOutputNotice!!.contains("/status"))

                // 3. Interrupt an active streaming turn cleanly
                viewModel.sendOrDispatch("Summarize architecture")
                viewModel.uiState.first { it.messages.lastOrNull()?.status == MessageStatus.STREAMING }
                viewModel.interruptActiveTurn()
                val interrupted = viewModel.uiState.first {
                    it.messages.lastOrNull()?.status == MessageStatus.INTERRUPTED
                }
                assertEquals(MessageStatus.INTERRUPTED, interrupted.messages.last().status)
            }
        } finally {
            collector.cancelAndJoin()
        }
    }

    @Test
    fun chatViewModel_hidesResolvedCancelledTimedOutApprovals_andMapsAllowedDecisions(): Unit = runBlocking {
        val restricted = PendingApproval(
            key = "pathA:keep",
            path = ApprovalPath.PATH_A_SERVER_REQUEST,
            sessionId = "s-1",
            requestId = "keep",
            command = "systemctl restart nginx",
            choices = listOf(ApprovalChoice.ONCE, ApprovalChoice.DENY),
            allowSession = false,
            allowPermanent = false,
            status = ApprovalStatus.PENDING,
        )
        val allowed = restricted.toAllowedDecisions()
        assertTrue(HermesApprovalDecision.Once in allowed)
        assertTrue(HermesApprovalDecision.Deny in allowed)
        assertFalse(HermesApprovalDecision.Session in allowed)
        assertFalse(HermesApprovalDecision.Always in allowed)

        val smartDeniedApproval = restricted.copy(
            choices = listOf(ApprovalChoice.ONCE, ApprovalChoice.SESSION, ApprovalChoice.ALWAYS, ApprovalChoice.DENY),
            allowSession = true,
            allowPermanent = true,
            smartDenied = true,
        )
        val smartAllowed = smartDeniedApproval.toAllowedDecisions()
        assertFalse(HermesApprovalDecision.Session in smartAllowed)
        assertFalse(HermesApprovalDecision.Always in smartAllowed)

        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse.Builder()
                    .setHeader("Sec-WebSocket-Protocol", "hermes-gateway-v1")
                    .webSocketUpgrade(
                        object : WebSocketListener() {
                            override fun onOpen(webSocket: WebSocket, response: Response) {
                                webSocket.send(
                                    """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"heartbeat":false,"resumed_handshake":true,"session_authority":true,"replay_epoch":"ep-appr","version":"2026.12.0"}}}""",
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
                                        """{"jsonrpc":"2.0","id":"$id","result":{"capabilities_result":{"server_requests":["approval"]},"per_session_replay":[],"open_requests":[]}}""",
                                    )
                                    "runtime.describe" -> webSocket.send(
                                        """{"jsonrpc":"2.0","id":"$id","result":{"version":"2026.12.0"}}""",
                                    )
                                    "session.list" -> webSocket.send(
                                        """{"jsonrpc":"2.0","id":"$id","result":{"sessions":[{"session_id":"s-appr","title":"Approval UI Test"}],"scope":"stored"}}""",
                                    )
                                    "inbox.list" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"items":[],"unread_count":0}}""")
                                    "commands.catalog" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"categories":[]}}""")
                                    "session.resume" -> webSocket.send(
                                        """{"jsonrpc":"2.0","id":"$id","result":{"session_id":"s-appr","stored_session_id":"s-appr","messages":[],"message_count":0,"running":false,"authority_epoch":1,"replay_epoch":"ep-appr","last_sequence":0,"subscription_id":"sub-appr","revision":1,"execution_generation":4,"pending":[],"prompts":[],"open_requests":[{"id":"srq-live-1","method":"approval","params":{"session_id":"s-appr","request_id":"req-live-1","tool_name":"terminal","command":"systemctl restart nginx","choices":["once","deny"]}}],"info":{"title":"Approval UI Test"}}}""",
                                    )
                                    "approval.respond" -> webSocket.send(
                                        """{"jsonrpc":"2.0","id":"$id","result":{"ok":true}}""",
                                    )
                                }
                            }
                        },
                    )
                    .build(),
            )

            val realClient = RealHermesClient(
                okHttpClient = HermesOkHttpFactory.create(enableHttpLogging = false),
                credentialVault = InMemoryCredentialVault(),
                appScope = testScope,
            )
            val realNode = GatewayNodeConfig(
                id = "real-appr-node",
                name = "Real Approval Gateway",
                baseUrl = server.url("/").toString(),
                kind = NodeKind.LOCAL_LOOPBACK,
                authMode = GatewayAuthMode.NONE,
            )
            val prefsStore = HermesPreferencesStore(
                PreferenceDataStoreFactory.create(
                    scope = testScope,
                    produceFile = { tempDir.resolve("prefs-filter.preferences_pb").toFile() },
                ),
                allowMockMode = false,
            )
            prefsStore.upsertNode(realNode, selectIfNew = true)
            val repo = HermesRepository(
                preferencesStore = prefsStore,
                credentialVault = InMemoryCredentialVault(),
                realClient = realClient,
                mockClient = null,
                appScope = testScope,
            )
            val vm = ChatViewModel(repo)
            val collector = testScope.launch { vm.uiState.collect {} }
            try {
                withTimeout(5_000L) {
                    vm.reconnect()
                    val readyWithApproval = vm.uiState.first {
                        it.connectionState is ConnectionState.Ready && it.sessionPendingApprovals.size == 1
                    }
                    val approval = readyWithApproval.sessionPendingApprovals.single()
                    assertEquals("pathA:req-live-1", approval.key)
                    assertEquals("systemctl restart nginx", approval.command)
                    assertEquals(
                        setOf(HermesApprovalDecision.Once, HermesApprovalDecision.Deny),
                        approval.toAllowedDecisions(),
                    )

                    vm.respondApproval(approval.key, HermesApprovalDecision.Once)
                    val cleared = vm.uiState.first {
                        it.pendingApprovals.isEmpty() && it.sessionPendingApprovals.isEmpty()
                    }
                    assertTrue(cleared.pendingApprovals.isEmpty())
                    assertTrue(cleared.sessionPendingApprovals.isEmpty())
                    // RealHermesClient keeps resolved entry in history while ChatViewModel hides it
                    assertEquals(ApprovalStatus.RESOLVED, realClient.pendingApprovals.value.single().status)
                }
            } finally {
                collector.cancelAndJoin()
                realClient.disconnect()
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun endToEnd_pinUnpinAndDeleteSession_inMockMode(): Unit = runBlocking {
        val collector = testScope.launch { viewModel.uiState.collect {} }
        try {
            withTimeout(5_000L) {
                viewModel.selectNode(HermesUserPreferences.DEFAULT_MOCK_NODE_ID)
                viewModel.uiState.first { it.connectionState is ConnectionState.Ready && it.sessions.size >= 2 }

                // Initial order: mock-session-1 (newer) before mock-session-2 (older)
                assertEquals("mock-session-1", viewModel.uiState.value.sessions.first().sessionId)

                // Pin mock-session-2 -> moves to top
                viewModel.togglePinSession("mock-session-2")
                val pinnedState = viewModel.uiState.first {
                    it.sessions.firstOrNull()?.sessionId == "mock-session-2" && it.sessions.first().pinned
                }
                assertTrue(pinnedState.sessions.first().pinned)

                // Switch active session to mock-session-2, then delete it -> switches back to mock-session-1
                viewModel.selectSession("mock-session-2")
                viewModel.uiState.first { it.activeSessionId == "mock-session-2" }

                viewModel.deleteSession("mock-session-2")
                val afterDelete = viewModel.uiState.first { state ->
                    state.sessions.none { it.sessionId == "mock-session-2" }
                }
                assertEquals("mock-session-1", afterDelete.activeSessionId)
                assertEquals(listOf("mock-session-1"), afterDelete.sessions.map { it.sessionId })
            }
        } finally {
            collector.cancelAndJoin()
        }
    }

    @Test
    fun endToEnd_sessionYoloAndSmartApprovalMode_inMockMode(): Unit = runBlocking {
        val collector = testScope.launch { viewModel.uiState.collect {} }
        try {
            withTimeout(5_000L) {
                viewModel.selectNode(HermesUserPreferences.DEFAULT_MOCK_NODE_ID)
                viewModel.uiState.first { it.connectionState is ConnectionState.Ready }

                // 1. Arm session YOLO -> dangerous prompt runs immediately without approval card
                viewModel.setSessionYolo(enabled = true)
                val armed = viewModel.uiState.first { it.isSessionYolo }
                assertTrue(armed.isEffectiveYolo)

                viewModel.sendOrDispatch("sudo deploy release")
                val yoloCompleted = viewModel.uiState.first { state ->
                    val last = state.messages.lastOrNull()
                    last != null && last.status == MessageStatus.COMPLETE && last.toolCalls.isNotEmpty()
                }
                assertTrue(yoloCompleted.sessionPendingApprovals.isEmpty())
                assertEquals(
                    "Auto-approved (YOLO mode)",
                    yoloCompleted.messages.last().toolCalls.first().resultSummary,
                )

                // 2. Disarm session YOLO & enable AI Smart Review
                viewModel.setSessionYolo(enabled = false)
                viewModel.uiState.first { !it.isSessionYolo }
                viewModel.setApprovalMode(ApprovalMode.SMART)
                viewModel.uiState.first { it.approvalMode == ApprovalMode.SMART }

                // 3. Benign flagged command -> auto-approved by Smart AI reviewer
                val beforeBenign = viewModel.uiState.value.messages.size
                viewModel.sendOrDispatch("sudo ls -la")
                val smartAuto = viewModel.uiState.first { state ->
                    state.messages.size >= beforeBenign + 2 &&
                        state.messages.last().status == MessageStatus.COMPLETE
                }
                assertTrue(smartAuto.sessionPendingApprovals.isEmpty())
                assertEquals(
                    "Auto-approved by Smart AI reviewer",
                    smartAuto.messages.last().toolCalls.first().resultSummary,
                )

                // 4. Destructive command -> Smart AI blocks & escalates single-use override only
                viewModel.sendOrDispatch("rm -rf /etc/shadow")
                val smartDenied = viewModel.uiState.first { it.sessionPendingApprovals.isNotEmpty() }
                val approval = smartDenied.sessionPendingApprovals.single()
                assertTrue(approval.smartDenied)
                assertEquals(
                    setOf(HermesApprovalDecision.Deny, HermesApprovalDecision.Once),
                    approval.toAllowedDecisions(),
                )
                viewModel.respondApproval(approval.key, HermesApprovalDecision.Deny)
                viewModel.uiState.first { it.sessionPendingApprovals.isEmpty() }

                // 5. Slash commands /approvals manual -> switches back to manual mode
                viewModel.sendOrDispatch("/approvals manual")
                viewModel.uiState.first { it.approvalMode == ApprovalMode.MANUAL }
            }
        } finally {
            collector.cancelAndJoin()
        }
    }

    @Test
    fun chatViewModel_keepsActiveSessionMessages_whenSessionListTemporarilyOmitsActiveSession_andEnsureConnectedIsIdempotent(): Unit = runBlocking {
        val wsUpgrades = AtomicInteger(0)
        val listCalls = AtomicInteger(0)
        var socketRef: WebSocket? = null
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse.Builder()
                    .setHeader("Sec-WebSocket-Protocol", "hermes-gateway-v1")
                    .webSocketUpgrade(
                        object : WebSocketListener() {
                            override fun onOpen(webSocket: WebSocket, response: Response) {
                                wsUpgrades.incrementAndGet()
                                socketRef = webSocket
                                webSocket.send(
                                    """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"heartbeat":false,"resumed_handshake":true,"session_authority":true,"replay_epoch":"ep-vm","version":"2026.12.0"}}}""",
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
                                    "session.list" -> {
                                        val n = listCalls.incrementAndGet()
                                        val rows = if (n <= 2) {
                                            """[{"session_id":"s-chat","title":"Main Chat","source":"gui","last_active_at":2000.0}]"""
                                        } else {
                                            """[{"session_id":"s-other","title":"Other Chat","source":"gui","last_active_at":3000.0}]"""
                                        }
                                        webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"sessions":$rows}}""")
                                    }
                                    "inbox.list" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"items":[],"unread_count":0}}""")
                                    "commands.catalog" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"categories":[]}}""")
                                    "session.resume" -> webSocket.send(
                                        """{"jsonrpc":"2.0","id":"$id","result":{"session_id":"s-chat","stored_session_id":"s-chat","messages":[],"message_count":0,"running":false,"authority_epoch":1,"replay_epoch":"ep-vm","last_sequence":0,"subscription_id":"sub-vm","revision":1,"execution_generation":1,"pending":[],"prompts":[],"info":{"title":"Main Chat","source":"gui"}}}""",
                                    )
                                    "prompt.submit" -> webSocket.send(
                                        """{"jsonrpc":"2.0","id":"$id","result":{"status":"queued","admission_id":"adm-vm"}}""",
                                    )
                                }
                            }
                        },
                    )
                    .build(),
            )

            val realClient = RealHermesClient(
                okHttpClient = HermesOkHttpFactory.create(enableHttpLogging = false),
                credentialVault = InMemoryCredentialVault(),
                appScope = testScope,
            )
            val realNode = GatewayNodeConfig(
                id = "real-vm-node",
                name = "VM Stability Gateway",
                baseUrl = server.url("/").toString(),
                kind = NodeKind.LOCAL_LOOPBACK,
                authMode = GatewayAuthMode.NONE,
            )
            val prefsStore = HermesPreferencesStore(
                PreferenceDataStoreFactory.create(
                    scope = testScope,
                    produceFile = { tempDir.resolve("prefs-vm.preferences_pb").toFile() },
                ),
                allowMockMode = false,
            )
            prefsStore.upsertNode(realNode, selectIfNew = true)
            val repo = HermesRepository(
                preferencesStore = prefsStore,
                credentialVault = InMemoryCredentialVault(),
                realClient = realClient,
                mockClient = null,
                appScope = testScope,
            )
            val vm = ChatViewModel(repo)
            val collector = testScope.launch { vm.uiState.collect {} }
            try {
                withTimeout(5_000L) {
                    vm.ensureConnected()
                    vm.uiState.first {
                        it.connectionState is ConnectionState.Ready && it.activeSessionId == "s-chat"
                    }

                    vm.sendOrDispatch("Hello")
                    vm.uiState.first { state ->
                        state.messages.any { it.role == ChatRole.USER && it.content == "Hello" }
                    }
                    socketRef?.send(
                        """{"jsonrpc":"2.0","method":"event","params":{"type":"message.start","session_id":"s-chat","seq":1,"replay_epoch":"ep-vm","execution_generation":2,"payload":{"turn_id":"t-vm-1"}}}""",
                    )
                    socketRef?.send(
                        """{"jsonrpc":"2.0","method":"event","params":{"type":"message.delta","session_id":"s-chat","seq":2,"replay_epoch":"ep-vm","execution_generation":2,"payload":{"turn_id":"t-vm-1","text":"Still visible"}}}""",
                    )
                    vm.uiState.first { state ->
                        state.messages.lastOrNull()?.content == "Still visible"
                    }

                    // Remote session.list refresh omits s-chat -> ViewModel must stay pinned to s-chat and keep cards.
                    check(realClient.refreshSessions().isSuccess)
                    val refreshed = vm.uiState.first { state ->
                        state.sessions.any { it.sessionId == "s-other" }
                    }
                    assertEquals("s-chat", refreshed.activeSessionId)
                    assertEquals("Still visible", refreshed.messages.last().content)

                    // Repeated ensureConnectedActiveNode (e.g. Activity recreation) must be idempotent.
                    repo.ensureConnectedActiveNode()
                    vm.ensureConnected()
                    assertEquals(1, wsUpgrades.get())
                    assertEquals("s-chat", vm.uiState.value.activeSessionId)
                    assertEquals("Still visible", vm.uiState.value.messages.last().content)
                }
            } finally {
                collector.cancelAndJoin()
                realClient.disconnect()
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun chatViewModel_dismissesCanonicalApprovalImmediately_ignoresDuplicateAndStaleError_andRevertsOnRetryableFailure(): Unit =
        runBlocking {
            var socketRef: WebSocket? = null
            val respondCount = AtomicInteger(0)
            val secondRespondLatch = CountDownLatch(1)
            val staleReplyLatch = CountDownLatch(1)
            val server = MockWebServer()
            server.start()
            try {
                server.enqueue(
                    MockResponse.Builder()
                        .setHeader("Sec-WebSocket-Protocol", "hermes-gateway-v1")
                        .webSocketUpgrade(
                            object : WebSocketListener() {
                                override fun onOpen(webSocket: WebSocket, response: Response) {
                                    socketRef = webSocket
                                    webSocket.send(
                                        """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"heartbeat":false,"resumed_handshake":true,"session_authority":true,"replay_epoch":"ep-pb","version":"2026.12.0"}}}""",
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
                                            """{"jsonrpc":"2.0","id":"$id","result":{"capabilities_result":{"server_requests":["approval"]},"per_session_replay":[],"open_requests":[]}}""",
                                        )
                                        "runtime.describe" -> webSocket.send(
                                            """{"jsonrpc":"2.0","id":"$id","result":{"version":"2026.12.0"}}""",
                                        )
                                        "session.list" -> webSocket.send(
                                            """{"jsonrpc":"2.0","id":"$id","result":{"sessions":[{"session_id":"s-pb","title":"Canonical Approval Test"}],"scope":"stored"}}""",
                                        )
                                        "inbox.list" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"items":[],"unread_count":0}}""")
                                        "commands.catalog" -> webSocket.send("""{"jsonrpc":"2.0","id":"$id","result":{"categories":[]}}""")
                                        "session.resume" -> webSocket.send(
                                            """{"jsonrpc":"2.0","id":"$id","result":{"session_id":"s-pb","stored_session_id":"s-pb","messages":[],"message_count":0,"running":false,"authority_epoch":1,"replay_epoch":"ep-pb","last_sequence":0,"subscription_id":"sub-pb","revision":1,"execution_generation":4,"pending":[],"prompts":[],"info":{"title":"Canonical Approval Test"}}}""",
                                        )
                                        "approval.respond" -> {
                                            val count = respondCount.incrementAndGet()
                                            if (count == 1) {
                                                // Hold reply until client verifies optimistic dismissal and receives duplicate event
                                                Thread {
                                                    staleReplyLatch.await(3, TimeUnit.SECONDS)
                                                    webSocket.send(
                                                        """{"jsonrpc":"2.0","id":"$id","error":{"code":4001,"message":"stale_generation","data":{"reason":"stale_generation"}}}""",
                                                    )
                                                }.start()
                                            } else {
                                                secondRespondLatch.countDown()
                                                webSocket.send(
                                                    """{"jsonrpc":"2.0","id":"$id","error":{"code":5001,"message":"storage_unavailable","data":{"reason":"storage_unavailable"}}}""",
                                                )
                                            }
                                        }
                                    }
                                }
                            },
                        )
                        .build(),
                )

                val realClient = RealHermesClient(
                    okHttpClient = HermesOkHttpFactory.create(enableHttpLogging = false),
                    credentialVault = InMemoryCredentialVault(),
                    appScope = testScope,
                )
                val realNode = GatewayNodeConfig(
                    id = "real-pb-node",
                    name = "Canonical Approval Gateway",
                    baseUrl = server.url("/").toString(),
                    kind = NodeKind.LOCAL_LOOPBACK,
                    authMode = GatewayAuthMode.NONE,
                )
                val prefsStore = HermesPreferencesStore(
                    PreferenceDataStoreFactory.create(
                        scope = testScope,
                        produceFile = { tempDir.resolve("prefs-pb.preferences_pb").toFile() },
                    ),
                    allowMockMode = false,
                )
                prefsStore.upsertNode(realNode, selectIfNew = true)
                val repo = HermesRepository(
                    preferencesStore = prefsStore,
                    credentialVault = InMemoryCredentialVault(),
                    realClient = realClient,
                    mockClient = null,
                    appScope = testScope,
                )
                val vm = ChatViewModel(repo)
                val collector = testScope.launch { vm.uiState.collect {} }
                try {
                    withTimeout(5_000L) {
                        vm.ensureConnected()
                        vm.uiState.first {
                            it.connectionState is ConnectionState.Ready && it.activeSessionId == "s-pb"
                        }

                        // Emit canonical Path B approval.request
                        socketRef?.send(
                            """{"jsonrpc":"2.0","method":"event","params":{"type":"approval.request","session_id":"s-pb","seq":1,"replay_epoch":"ep-pb","execution_generation":4,"payload":{"prompt_id":"p-canon-1","execution_generation":4,"command":"rm -rf /tmp/work","choices":["once","session","always","deny"]}}}""",
                        )
                        val withApproval = vm.uiState.first { it.sessionPendingApprovals.size == 1 }
                        assertEquals("pathB:p-canon-1", withApproval.sessionPendingApprovals.single().key)

                        // Tap -> disappears immediately BEFORE RPC completes (SUBMITTED)
                        vm.respondApproval("pathB:p-canon-1", HermesApprovalDecision.Once)
                        val dismissedImmediately = vm.uiState.first {
                            it.pendingApprovals.isEmpty() && it.sessionPendingApprovals.isEmpty()
                        }
                        assertTrue(dismissedImmediately.sessionPendingApprovals.isEmpty())

                        // Re-deliver duplicate approval.request while SUBMITTED -> must stay dismissed
                        socketRef?.send(
                            """{"jsonrpc":"2.0","method":"event","params":{"type":"approval.request","session_id":"s-pb","seq":2,"replay_epoch":"ep-pb","execution_generation":4,"payload":{"prompt_id":"p-canon-1","execution_generation":4,"command":"rm -rf /tmp/work","choices":["once","session","always","deny"]}}}""",
                        )
                        // Release stale_generation RPC error -> stays dismissed and sets NO errorBanner
                        staleReplyLatch.countDown()
                        val settled = vm.uiState.first {
                            it.submittingApprovalKeys.isEmpty() &&
                                realClient.pendingApprovals.value.firstOrNull()?.status == ApprovalStatus.CANCELLED
                        }
                        assertTrue(settled.sessionPendingApprovals.isEmpty())
                        assertNull(settled.errorBanner)

                        // Second approval with retryable 5001 failure -> reverts to PENDING with errorBanner
                        socketRef?.send(
                            """{"jsonrpc":"2.0","method":"event","params":{"type":"approval.request","session_id":"s-pb","seq":3,"replay_epoch":"ep-pb","execution_generation":4,"payload":{"prompt_id":"p-canon-2","execution_generation":4,"command":"sudo reboot","choices":["once","deny"]}}}""",
                        )
                        vm.uiState.first { state ->
                            state.sessionPendingApprovals.any { it.key == "pathB:p-canon-2" }
                        }
                        vm.respondApproval("pathB:p-canon-2", HermesApprovalDecision.Once)
                        val reverted = vm.uiState.first { state ->
                            state.errorBanner != null &&
                                state.sessionPendingApprovals.any { it.key == "pathB:p-canon-2" }
                        }
                        assertTrue(secondRespondLatch.await(1, TimeUnit.SECONDS))
                        assertTrue(reverted.sessionPendingApprovals.any { it.key == "pathB:p-canon-2" })
                    }
                } finally {
                    staleReplyLatch.countDown()
                    collector.cancelAndJoin()
                    realClient.disconnect()
                }
            } finally {
                server.close()
            }
        }

    @Test
    fun chatViewModel_loadingStatesSettleCleanly_acrossConnectOpenSendAndInterrupt(): Unit = runBlocking {
        val collector = testScope.launch { viewModel.uiState.collect {} }
        try {
            withTimeout(5_000L) {
                viewModel.selectNode(HermesUserPreferences.DEFAULT_MOCK_NODE_ID)
                val ready = viewModel.uiState.first {
                    it.connectionState is ConnectionState.Ready &&
                        !it.isSwitchingNode &&
                        !it.isBootstrapping
                }
                assertNull(ready.openingSessionId)
                assertFalse(ready.isCreatingSession)
                assertFalse(ready.isSendingPrompt)
                assertFalse(ready.isAwaitingFirstAssistantToken)

                viewModel.selectSession("mock-session-2")
                val opened = viewModel.uiState.first {
                    it.activeSessionId == "mock-session-2" && it.openingSessionId == null
                }
                assertFalse(opened.hasTopBarActivity)

                viewModel.createSession("Loading Check")
                val created = viewModel.uiState.first {
                    it.activeSession?.title == "Loading Check" && !it.isCreatingSession
                }
                assertFalse(created.hasTopBarActivity)

                viewModel.sendOrDispatch("Summarize architecture")
                val awaitingOrStreaming = viewModel.uiState.first { it.isStreaming }
                if (awaitingOrStreaming.messages.lastOrNull()?.role == ChatRole.USER) {
                    assertTrue(awaitingOrStreaming.isAwaitingFirstAssistantToken)
                }
                val settled = viewModel.uiState.first { state ->
                    !state.isStreaming &&
                        !state.isSendingPrompt &&
                        state.messages.lastOrNull()?.status == MessageStatus.COMPLETE
                }
                assertFalse(settled.isAwaitingFirstAssistantToken)
                assertFalse(settled.hasTopBarActivity)
            }
        } finally {
            collector.cancelAndJoin()
        }
    }
}
