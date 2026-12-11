package moe.okay.hermes_master.feature.chat

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.nio.file.Files
import java.util.concurrent.Executors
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
import moe.okay.hermes_master.core.designsystem.components.HermesApprovalDecision
import moe.okay.hermes_master.core.model.ConnectionState
import moe.okay.hermes_master.core.model.HermesUserPreferences
import moe.okay.hermes_master.core.model.MessageStatus
import moe.okay.hermes_master.core.model.ToolCallStatus
import moe.okay.hermes_master.core.network.HermesOkHttpFactory
import moe.okay.hermes_master.core.storage.HermesPreferencesStore
import moe.okay.hermes_master.core.storage.InMemoryCredentialVault
import moe.okay.hermes_master.data.hermes.HermesRepository
import moe.okay.hermes_master.data.hermes.MockHermesClient
import moe.okay.hermes_master.data.hermes.RealHermesClient
import org.junit.After
import org.junit.Assert.assertEquals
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
}
