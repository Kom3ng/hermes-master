package moe.okay.hermes_master.feature.settings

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
import moe.okay.hermes_master.core.model.CodeFontPreset
import moe.okay.hermes_master.core.model.DiagnosticStepStatus
import moe.okay.hermes_master.core.model.GatewayAuthMode
import moe.okay.hermes_master.core.model.HermesUserPreferences
import moe.okay.hermes_master.core.model.NodeKind
import moe.okay.hermes_master.core.network.HermesOkHttpFactory
import moe.okay.hermes_master.core.storage.HermesPreferencesStore
import moe.okay.hermes_master.core.storage.InMemoryCredentialVault
import moe.okay.hermes_master.data.hermes.HermesRepository
import moe.okay.hermes_master.data.hermes.MockHermesClient
import moe.okay.hermes_master.data.hermes.RealHermesClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    private val mainExecutor = Executors.newSingleThreadExecutor()
    private val mainDispatcher = mainExecutor.asCoroutineDispatcher()
    private lateinit var testScope: CoroutineScope
    private lateinit var tempDir: java.nio.file.Path
    private lateinit var vault: InMemoryCredentialVault
    private lateinit var repository: HermesRepository
    private lateinit var viewModel: SettingsViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        tempDir = Files.createTempDirectory("hermes-settings-test")
        val dataStore = PreferenceDataStoreFactory.create(
            scope = testScope,
            produceFile = { tempDir.resolve("prefs.preferences_pb").toFile() },
        )
        val prefsStore = HermesPreferencesStore(dataStore)
        vault = InMemoryCredentialVault()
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
        viewModel = SettingsViewModel(repository)
    }

    @After
    fun tearDown() {
        runBlocking { testScope.coroutineContext[Job]?.cancelAndJoin() }
        tempDir.toFile().deleteRecursively()
        Dispatchers.resetMain()
        mainDispatcher.close()
    }

    @Test
    fun addEditDeleteNodeWithVaultSecretsValidationAndDiagnostics(): Unit = runBlocking {
        val collector = testScope.launch { viewModel.uiState.collect {} }
        try {
            withTimeout(5_000L) {
                viewModel.uiState.first { it.preferences.nodes.size >= 2 }

                // Invalid input sets inline validation banner and stays in editor
                viewModel.openNewNodeEditor()
                viewModel.saveNode(
                    existingId = null,
                    name = "",
                    rawBaseUrl = "",
                    kind = NodeKind.TAILSCALE,
                    authMode = GatewayAuthMode.BEARER_TOKEN,
                    defaultProfile = "default",
                    allowCleartext = false,
                    newBearerToken = "",
                    newSessionToken = "",
                    clearExistingSecret = false,
                    savedNotice = "Saved",
                    invalidInputMessage = "Invalid node input",
                )
                val invalid = viewModel.uiState.first { it.errorBanner == "Invalid node input" }
                assertTrue(invalid.isNodeEditorOpen)

                // Valid Tailscale node + Bearer token stores encrypted vault entry
                viewModel.saveNode(
                    existingId = null,
                    name = "Studio Mac Tailnet",
                    rawBaseUrl = "https://studio.tailnet.ts.net/",
                    kind = NodeKind.TAILSCALE,
                    authMode = GatewayAuthMode.BEARER_TOKEN,
                    defaultProfile = "ops",
                    allowCleartext = false,
                    newBearerToken = "hermes-secret-xyz",
                    newSessionToken = "",
                    clearExistingSecret = false,
                    savedNotice = "Saved Studio Mac Tailnet",
                    invalidInputMessage = "Invalid node input",
                )

                val added = viewModel.uiState.first { state ->
                    state.preferences.nodes.any { it.name == "Studio Mac Tailnet" } &&
                        !state.isNodeEditorOpen
                }
                val createdNode = added.preferences.nodes.first { it.name == "Studio Mac Tailnet" }
                assertEquals("https://studio.tailnet.ts.net", createdNode.baseUrl)
                assertTrue(createdNode.id in added.configuredSecretNodeIds)
                assertEquals("hermes-secret-xyz", vault.getSecret(createdNode.id)?.bearerToken)

                // Built-in Mock node deletion is prevented; custom node deletion also deletes secret
                viewModel.deleteNode(HermesUserPreferences.DEFAULT_MOCK_NODE_ID, "Deleted")
                viewModel.deleteNode(createdNode.id, "Deleted")
                val afterDelete = viewModel.uiState.first { state ->
                    state.preferences.nodes.none { it.id == createdNode.id } &&
                        createdNode.id !in state.configuredSecretNodeIds
                }
                assertTrue(
                    afterDelete.preferences.nodes.any { it.id == HermesUserPreferences.DEFAULT_MOCK_NODE_ID },
                )
                assertNull(vault.getSecret(createdNode.id))

                // Diagnostics run populates HTTP/Auth/WS steps
                viewModel.runDiagnostics(HermesUserPreferences.DEFAULT_MOCK_NODE_ID)
                val diagState = viewModel.uiState.first {
                    !it.isRunningDiagnostics && (it.diagnostics?.steps?.size == 3)
                }
                assertFalse(diagState.isRunningDiagnostics)
                assertTrue(diagState.diagnostics!!.steps.all { it.status == DiagnosticStepStatus.PASSED })
            }
        } finally {
            collector.cancelAndJoin()
        }
    }

    @Test
    fun codeFontPresetSizeAndCustomFontLifecyclePersistCorrectly(): Unit = runBlocking {
        val collector = testScope.launch { viewModel.uiState.collect {} }
        try {
            withTimeout(5_000L) {
                val initial = viewModel.uiState.first()
                assertEquals(CodeFontPreset.IOSEVKA, initial.preferences.codeFontPreset)
                assertEquals(HermesUserPreferences.DEFAULT_CODE_FONT_SIZE_SP, initial.preferences.codeFontSizeSp)
                assertNull(initial.preferences.customCodeFontPath)

                viewModel.updateCodeFontPreset(CodeFontPreset.JETBRAINS_MONO)
                val jetbrains = viewModel.uiState.first {
                    it.preferences.codeFontPreset == CodeFontPreset.JETBRAINS_MONO
                }
                assertEquals(CodeFontPreset.JETBRAINS_MONO, jetbrains.preferences.codeFontPreset)

                // Verify font size is clamped cleanly to MIN..MAX
                viewModel.updateCodeFontSizeSp(42)
                val clampedMax = viewModel.uiState.first {
                    it.preferences.codeFontSizeSp == HermesUserPreferences.MAX_CODE_FONT_SIZE_SP
                }
                assertEquals(HermesUserPreferences.MAX_CODE_FONT_SIZE_SP, clampedMax.preferences.codeFontSizeSp)

                viewModel.applyCustomCodeFont(
                    path = "/data/user/0/moe.okay.hermes_master/files/custom_fonts/test.ttf",
                    displayName = "MapleMono",
                    notice = "Applied custom font \"MapleMono\"",
                )
                val customApplied = viewModel.uiState.first {
                    it.preferences.codeFontPreset == CodeFontPreset.CUSTOM &&
                        it.preferences.customCodeFontName == "MapleMono"
                }
                assertEquals(
                    "/data/user/0/moe.okay.hermes_master/files/custom_fonts/test.ttf",
                    customApplied.preferences.customCodeFontPath,
                )

                viewModel.clearCustomCodeFont(notice = "Removed custom font")
                val reverted = viewModel.uiState.first {
                    it.preferences.customCodeFontPath == null &&
                        it.preferences.codeFontPreset == CodeFontPreset.IOSEVKA
                }
                assertEquals(CodeFontPreset.IOSEVKA, reverted.preferences.codeFontPreset)
                assertNull(reverted.preferences.customCodeFontName)
            }
        } finally {
            collector.cancelAndJoin()
        }
    }
}
