package moe.okay.hermes_master.feature.terminal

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
import moe.okay.hermes_master.core.model.TerminalTransportMode
import moe.okay.hermes_master.core.network.HermesOkHttpFactory
import moe.okay.hermes_master.core.storage.HermesPreferencesStore
import moe.okay.hermes_master.core.storage.InMemoryCredentialVault
import moe.okay.hermes_master.data.hermes.HermesRepository
import moe.okay.hermes_master.data.hermes.MockHermesClient
import moe.okay.hermes_master.data.hermes.RealHermesClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TerminalViewModelTest {
    private val mainExecutor = Executors.newSingleThreadExecutor()
    private val mainDispatcher = mainExecutor.asCoroutineDispatcher()
    private lateinit var testScope: CoroutineScope
    private lateinit var tempDir: java.nio.file.Path
    private lateinit var repository: HermesRepository
    private lateinit var viewModel: TerminalViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        tempDir = Files.createTempDirectory("hermes-terminal-test")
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
        val mockClient = MockHermesClient(scope = testScope, stepDelayMs = 10L)
        repository = HermesRepository(
            preferencesStore = prefsStore,
            credentialVault = vault,
            realClient = realClient,
            mockClient = mockClient,
            appScope = testScope,
        )
        viewModel = TerminalViewModel(repository)
    }

    @After
    fun tearDown() {
        runBlocking { testScope.coroutineContext[Job]?.cancelAndJoin() }
        tempDir.toFile().deleteRecursively()
        Dispatchers.resetMain()
        mainDispatcher.close()
    }

    @Test
    fun executeCommandsSendShortcutSequencesFallbackAndKillProcess(): Unit = runBlocking {
        val collector = testScope.launch { viewModel.uiState.collect {} }
        try {
            withTimeout(5_000L) {
                viewModel.ensureOpened()
                val opened = viewModel.uiState.first {
                    it.isMockClient && it.processes.size == 2 && it.mode == TerminalTransportMode.MOCK_PTY
                }
                assertEquals("/bin/zsh", opened.meta?.shell)

                viewModel.submitCommand("hermes status")
                val afterStatus = viewModel.uiState.first {
                    it.visibleOutput.contains("gateway: 127.0.0.1:9119")
                }
                assertEquals(listOf("hermes status"), afterStatus.commandHistory)

                viewModel.sendTab()
                viewModel.sendCtrlC()
                val afterCtrl = viewModel.uiState.first {
                    it.visibleOutput.contains("[Tab]") && it.visibleOutput.contains("^C")
                }
                assertTrue(afterCtrl.visibleOutput.contains("^C"))

                viewModel.clearViewport()
                val cleared = viewModel.uiState.first { it.visibleOutput.isEmpty() }
                assertTrue(cleared.visibleOutput.isEmpty())

                // Switch simulated PTY -> RPC fallback and recall history
                viewModel.toggleSimulatedFallback(true)
                val fallback = viewModel.uiState.first {
                    it.mode == TerminalTransportMode.RPC_FALLBACK && it.simulatedRpcFallback
                }
                assertEquals(TerminalTransportMode.RPC_FALLBACK, fallback.mode)
                assertEquals("hermes status", viewModel.recallPreviousCommand())

                // Kill tracked background process
                viewModel.killProcess("proc-9204")
                val killed = viewModel.uiState.first { state ->
                    state.processes.first { it.processId == "proc-9204" }.running.not() &&
                        state.killingProcessIds.isEmpty() &&
                        !state.isRefreshingProcesses
                }
                val target = killed.processes.first { it.processId == "proc-9204" }
                assertFalse(target.running)
                assertEquals(137, target.exitCode)
                assertFalse(killed.isConnecting)
                assertFalse(killed.isSendingCommand)
            }
        } finally {
            collector.cancelAndJoin()
        }
    }
}
