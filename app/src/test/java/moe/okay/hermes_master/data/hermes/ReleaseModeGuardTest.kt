package moe.okay.hermes_master.data.hermes

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.navigation3.runtime.NavKey
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import moe.okay.hermes_master.app.ui.HermesBackStackController
import moe.okay.hermes_master.core.model.GatewayNodeConfig
import moe.okay.hermes_master.core.model.HermesRoute
import moe.okay.hermes_master.core.model.HermesUserPreferences
import moe.okay.hermes_master.core.model.NodeKind
import moe.okay.hermes_master.core.network.HermesOkHttpFactory
import moe.okay.hermes_master.core.storage.HermesPreferencesStore
import moe.okay.hermes_master.core.storage.InMemoryCredentialVault
import moe.okay.hermes_master.feature.chat.SlashCommandHelper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ReleaseModeGuardTest {
    private lateinit var testScope: CoroutineScope
    private lateinit var tempDir: java.nio.file.Path

    @Before
    fun setUp() {
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        tempDir = Files.createTempDirectory("hermes-release-guard-test")
    }

    @After
    fun tearDown() {
        runBlocking { testScope.coroutineContext[Job]?.cancelAndJoin() }
        tempDir.toFile().deleteRecursively()
    }

    @Test
    fun preferencesStore_withAllowMockFalse_filtersMockNodesAndDisablesMockMode(): Unit = runBlocking {
        val dataStoreFile = tempDir.resolve("prefs.preferences_pb").toFile()

        // First seed persisted DataStore with mock mode and an extra custom mock node (as if migrated from debug).
        val debugDataStore = PreferenceDataStoreFactory.create(
            scope = testScope,
            produceFile = { dataStoreFile },
        )
        val debugStore = HermesPreferencesStore(dataStore = debugDataStore, allowMockMode = true)
        debugStore.setMockMode(true)
        debugStore.upsertNode(
            GatewayNodeConfig(
                id = "custom-mock",
                name = "Custom Mock",
                baseUrl = "https://mock.local",
                kind = NodeKind.MOCK,
            ),
            selectIfNew = true,
        )

        // Reuse the same backing DataStore in release mode (allowMockMode = false).
        val releaseStore = HermesPreferencesStore(dataStore = debugDataStore, allowMockMode = false)
        val initial = releaseStore.preferences.first()
        assertFalse(initial.useMockMode)
        assertEquals(HermesUserPreferences.DEFAULT_LOCAL_NODE_ID, initial.activeNodeId)
        assertTrue(initial.nodes.none { it.kind == NodeKind.MOCK || it.id == HermesUserPreferences.DEFAULT_MOCK_NODE_ID })

        // Attempting to turn mock mode on or insert a mock node in release mode is ignored.
        releaseStore.setMockMode(true)
        releaseStore.upsertNode(
            GatewayNodeConfig(
                id = HermesUserPreferences.DEFAULT_MOCK_NODE_ID,
                name = "Mock",
                baseUrl = "https://mock.hermes.local",
                kind = NodeKind.MOCK,
            ),
            selectIfNew = true,
        )
        val afterMutation = releaseStore.preferences.first()
        assertFalse(afterMutation.useMockMode)
        assertEquals(HermesUserPreferences.DEFAULT_LOCAL_NODE_ID, afterMutation.activeNodeId)
        assertTrue(afterMutation.nodes.none { it.kind == NodeKind.MOCK })
    }

    @Test
    fun repository_withoutMockClient_staysBoundToRealClient(): Unit = runBlocking {
        val dataStore = PreferenceDataStoreFactory.create(
            scope = testScope,
            produceFile = { tempDir.resolve("repo.preferences_pb").toFile() },
        )
        val prefsStore = HermesPreferencesStore(dataStore = dataStore, allowMockMode = false)
        val vault = InMemoryCredentialVault()
        val realClient = RealHermesClient(
            okHttpClient = HermesOkHttpFactory.create(enableHttpLogging = false),
            credentialVault = vault,
            appScope = testScope,
        )
        val repository = HermesRepository(
            preferencesStore = prefsStore,
            credentialVault = vault,
            realClient = realClient,
            mockClient = null,
            appScope = testScope,
        )

        assertFalse(repository.isMockModeEnabled)
        assertSame(realClient, repository.activeClient.value)

        repository.setMockMode(true)
        repository.switchNode(HermesUserPreferences.DEFAULT_MOCK_NODE_ID)

        assertSame(realClient, repository.activeClient.value)
        assertFalse(repository.preferences.first().useMockMode)
    }

    @Test
    fun navigationAndSlashGuards_disableGalleryAndDebugDangerInRelease() {
        val backStack = mutableListOf<NavKey>(HermesRoute.Settings)
        HermesBackStackController.openGallery(backStack, allowDebugFeatures = false)
        assertEquals(listOf<NavKey>(HermesRoute.Settings), backStack)

        assertTrue(SlashCommandHelper.shouldDispatchAsRpcSlash("/danger", allowDebugDangerPrompt = false))
    }
}
