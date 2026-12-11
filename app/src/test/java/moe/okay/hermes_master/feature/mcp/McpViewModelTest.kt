package moe.okay.hermes_master.feature.mcp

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
import moe.okay.hermes_master.core.model.McpServerStatus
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
class McpViewModelTest {
    private val mainExecutor = Executors.newSingleThreadExecutor()
    private val mainDispatcher = mainExecutor.asCoroutineDispatcher()
    private lateinit var testScope: CoroutineScope
    private lateinit var tempDir: java.nio.file.Path
    private lateinit var repository: HermesRepository
    private lateinit var viewModel: McpViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        tempDir = Files.createTempDirectory("hermes-mcp-test")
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
        viewModel = McpViewModel(repository)
    }

    @After
    fun tearDown() {
        runBlocking { testScope.coroutineContext[Job]?.cancelAndJoin() }
        tempDir.toFile().deleteRecursively()
        Dispatchers.resetMain()
        mainDispatcher.close()
    }

    @Test
    fun toggleServerToolPolicyTestProbeAndExposeOAuthUrl(): Unit = runBlocking {
        val collector = testScope.launch { viewModel.uiState.collect {} }
        try {
            withTimeout(5_000L) {
                viewModel.refresh()
                val initial = viewModel.uiState.first { it.servers.size == 2 }
                assertEquals("github-mcp", initial.selectedServerName)

                // Toggle individual tool policy
                viewModel.toggleToolEnabled("github-mcp", "create_issue", enabled = true)
                val toolEnabled = viewModel.uiState.first { state ->
                    state.selectedServer?.tools?.first { it.name == "create_issue" }?.enabled == true
                }
                assertTrue(toolEnabled.selectedServer!!.tools.first { it.name == "create_issue" }.enabled)

                // Probe server
                viewModel.testServer("github-mcp")
                val probed = viewModel.uiState.first {
                    it.lastProbeMessageByServer["github-mcp"]?.contains("18 ms") == true
                }
                assertTrue(probed.lastProbeMessageByServer["github-mcp"]!!.contains("github-mcp"))

                // Toggle server off & verify DISABLED status
                viewModel.toggleServerEnabled("github-mcp", enabled = false)
                val disabled = viewModel.uiState.first { state ->
                    state.servers.first { it.name == "github-mcp" }.status == McpServerStatus.DISABLED
                }
                assertFalse(disabled.servers.first { it.name == "github-mcp" }.enabled)

                // Select OAuth-needed server
                viewModel.selectServer("sentry-remote")
                val oauthServer = viewModel.uiState.first { it.selectedServerName == "sentry-remote" }
                assertEquals(McpServerStatus.NEEDS_AUTH, oauthServer.selectedServer?.status)
                assertEquals("https://sentry.example/oauth/authorize", oauthServer.selectedServer?.authUrl)
            }
        } finally {
            collector.cancelAndJoin()
        }
    }
}
