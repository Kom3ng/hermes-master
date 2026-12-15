package moe.okay.hermes_master.feature.skills

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.nio.file.Files
import java.util.concurrent.Executors
import kotlinx.coroutines.CompletableDeferred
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
import moe.okay.hermes_master.core.model.MemoryKind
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
class SkillsViewModelTest {
    private val mainExecutor = Executors.newSingleThreadExecutor()
    private val mainDispatcher = mainExecutor.asCoroutineDispatcher()
    private lateinit var testScope: CoroutineScope
    private lateinit var tempDir: java.nio.file.Path
    private lateinit var repository: HermesRepository
    private lateinit var viewModel: SkillsViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        tempDir = Files.createTempDirectory("hermes-skills-test")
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
        viewModel = SkillsViewModel(repository)
    }

    @After
    fun tearDown() {
        runBlocking { testScope.coroutineContext[Job]?.cancelAndJoin() }
        tempDir.toFile().deleteRecursively()
        Dispatchers.resetMain()
        mainDispatcher.close()
    }

    @Test
    fun searchCategoryFilterToggleSkillAndSaveSoulMemory(): Unit = runBlocking {
        val collector = testScope.launch { viewModel.uiState.collect {} }
        try {
            withTimeout(5_000L) {
                viewModel.refresh()
                val loaded = viewModel.uiState.first { it.allSkills.size == 2 && it.memoryOverview.documents.size == 3 }
                assertEquals(listOf("data", "devops"), loaded.categories)

                // Filter by query + category
                viewModel.onSearchQueryChanged("postgres")
                val searched = viewModel.uiState.first { it.filteredSkills.size == 1 }
                assertEquals("postgres-read-audit", searched.filteredSkills.first().name)

                viewModel.setCategory("devops")
                val emptyFilter = viewModel.uiState.first { it.filteredSkills.isEmpty() }
                assertTrue(emptyFilter.filteredSkills.isEmpty())

                viewModel.clearFilters()
                viewModel.uiState.first { it.filteredSkills.size == 2 }

                // Toggle skill enabled & lock
                viewModel.selectSkill("git-release-guard")
                viewModel.toggleSkillEnabled("git-release-guard", enabled = false)
                val disabled = viewModel.uiState.first { state ->
                    state.allSkills.first { it.name == "git-release-guard" }.enabled.not()
                }
                assertFalse(disabled.allSkills.first { it.name == "git-release-guard" }.enabled)

                viewModel.toggleSkillLocked("git-release-guard", locked = true)
                val locked = viewModel.uiState.first { state ->
                    state.allSkills.first { it.name == "git-release-guard" }.locked
                }
                assertTrue(locked.allSkills.first { it.name == "git-release-guard" }.locked)

                // Switch to Memory & update SOUL.md
                viewModel.selectSection(SkillsSection.MEMORY)
                viewModel.selectMemoryDocument(MemoryKind.SOUL)
                viewModel.saveMemoryDocument(
                    kind = MemoryKind.SOUL,
                    content = "# Updated Soul\nStrict production verification.",
                    savedMessage = "Saved SOUL.md",
                )
                val saved = viewModel.uiState.first {
                    it.selectedMemoryKind == MemoryKind.SOUL &&
                        it.noticeBanner == "Saved SOUL.md" &&
                        it.selectedMemoryDoc?.content?.contains("Strict production verification.") == true
                }
                assertEquals("Saved SOUL.md", saved.noticeBanner)

                // Ask about skill in Chat creates session, opens it, and clears loading flag
                val openedSessionDeferred = CompletableDeferred<String>()
                viewModel.askAboutSkillInChat(
                    prompt = "Explain postgres-read-audit",
                    onOpenChat = { sid -> openedSessionDeferred.complete(sid) },
                )
                val openedSessionId = openedSessionDeferred.await()
                val afterAsk = viewModel.uiState.first { !it.isStartingSkillChat }
                assertFalse(afterAsk.isStartingSkillChat)
                val messages = repository.activeClient.value.messagesBySession.value[openedSessionId].orEmpty()
                assertTrue(messages.any { it.content.contains("Explain postgres-read-audit") })
            }
        } finally {
            collector.cancelAndJoin()
        }
    }
}
