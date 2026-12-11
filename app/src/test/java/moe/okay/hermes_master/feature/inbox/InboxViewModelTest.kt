package moe.okay.hermes_master.feature.inbox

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
import moe.okay.hermes_master.core.network.HermesOkHttpFactory
import moe.okay.hermes_master.core.storage.HermesPreferencesStore
import moe.okay.hermes_master.core.storage.InMemoryCredentialVault
import moe.okay.hermes_master.data.hermes.HermesRepository
import moe.okay.hermes_master.data.hermes.MockHermesClient
import moe.okay.hermes_master.data.hermes.RealHermesClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class InboxViewModelTest {
    private val mainExecutor = Executors.newSingleThreadExecutor()
    private val mainDispatcher = mainExecutor.asCoroutineDispatcher()
    private lateinit var testScope: CoroutineScope
    private lateinit var tempDir: java.nio.file.Path
    private lateinit var repository: HermesRepository
    private lateinit var viewModel: InboxViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        testScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        tempDir = Files.createTempDirectory("hermes-inbox-test")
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
        viewModel = InboxViewModel(repository)
    }

    @After
    fun tearDown() {
        runBlocking { testScope.coroutineContext[Job]?.cancelAndJoin() }
        tempDir.toFile().deleteRecursively()
        Dispatchers.resetMain()
        mainDispatcher.close()
    }

    @Test
    fun filterMarkReadAndPromoteCompletedDigest(): Unit = runBlocking {
        val collector = testScope.launch { viewModel.uiState.collect {} }
        try {
            withTimeout(5_000L) {
                viewModel.refresh()
                val initial = viewModel.uiState.first { it.allItems.size == 3 && it.cronJobs.size == 2 }
                assertEquals(2, initial.unreadCount)

                viewModel.setFilter(InboxFilter.UNREAD)
                val unreadOnly = viewModel.uiState.first { it.filteredItems.size == 2 }
                assertTrue(unreadOnly.filteredItems.all { it.unread })

                // Promote completed digest with follow-up prompt
                var promotedSessionId: String? = null
                viewModel.promoteToChat(
                    sessionId = "inbox-cron-nightly",
                    followUpPrompt = "Summarize the 2 minor updates",
                ) { sid ->
                    promotedSessionId = sid
                }
                val afterPromote = viewModel.uiState.first { state ->
                    promotedSessionId == "inbox-cron-nightly" &&
                        state.allItems.first { it.sessionId == "inbox-cron-nightly" }.unread.not()
                }
                assertEquals(1, afterPromote.unreadCount)

                val messages = repository.activeClient.value.messagesBySession.value["inbox-cron-nightly"].orEmpty()
                assertTrue(messages.any { it.content.contains("Nightly Security Audit") })
                assertTrue(messages.any { it.content.contains("Summarize the 2 minor updates") })
            }
        } finally {
            collector.cancelAndJoin()
        }
    }

    @Test
    fun promoteRunningCronBlockedAndCronPauseTriggerUpdate(): Unit = runBlocking {
        val collector = testScope.launch { viewModel.uiState.collect {} }
        try {
            withTimeout(5_000L) {
                viewModel.refresh()
                viewModel.uiState.first { it.allItems.isNotEmpty() && it.cronJobs.isNotEmpty() }

                var promoted: String? = null
                viewModel.promoteToChat("inbox-cron-live") { promoted = it }
                val errorState = viewModel.uiState.first { !it.errorBanner.isNullOrBlank() }
                assertNull(promoted)
                assertTrue(errorState.errorBanner!!.contains("read-only", ignoreCase = true))

                viewModel.dismissBanner()
                viewModel.toggleCronPaused("cron-nightly-audit", paused = true)
                val pausedState = viewModel.uiState.first { state ->
                    state.cronJobs.first { it.id == "cron-nightly-audit" }.paused
                }
                assertTrue(pausedState.cronJobs.first { it.id == "cron-nightly-audit" }.paused)

                viewModel.triggerCronJob("cron-nightly-audit", "Triggered routine")
                val triggered = viewModel.uiState.first { state ->
                    state.cronJobs.first { it.id == "cron-nightly-audit" }.lastRunSummary == "Triggered from Android" &&
                        state.noticeBanner == "Triggered routine"
                }
                assertNotNull(triggered.noticeBanner)
            }
        } finally {
            collector.cancelAndJoin()
        }
    }
}
