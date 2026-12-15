package moe.okay.hermes_master.feature.inbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import moe.okay.hermes_master.core.model.ConnectionState
import moe.okay.hermes_master.core.model.CronJob
import moe.okay.hermes_master.core.model.InboxItem
import moe.okay.hermes_master.data.hermes.HermesRepository

enum class InboxFilter {
    ALL,
    UNREAD,
    RUNNING,
}

data class InboxUiState(
    val connectionState: ConnectionState = ConnectionState.Idle,
    val allItems: List<InboxItem> = emptyList(),
    val filteredItems: List<InboxItem> = emptyList(),
    val cronJobs: List<CronJob> = emptyList(),
    val filter: InboxFilter = InboxFilter.ALL,
    val unreadCount: Int = 0,
    val selectedSessionId: String? = null,
    val selectedItem: InboxItem? = null,
    val isRefreshing: Boolean = false,
    val promotingSessionId: String? = null,
    val markingReadSessionIds: Set<String> = emptySet(),
    val busyJobIds: Set<String> = emptySet(),
    val errorBanner: String? = null,
    val noticeBanner: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class InboxViewModel(
    private val repository: HermesRepository,
) : ViewModel() {

    private data class LocalInboxState(
        val filter: InboxFilter = InboxFilter.ALL,
        val selectedSessionId: String? = null,
        val isRefreshing: Boolean = false,
        val promotingSessionId: String? = null,
        val markingReadSessionIds: Set<String> = emptySet(),
        val busyJobIds: Set<String> = emptySet(),
        val errorBanner: String? = null,
        val noticeBanner: String? = null,
    )

    private val localState = MutableStateFlow(LocalInboxState())

    private val clientConnectionFlow = repository.activeClient.flatMapLatest { it.connectionState }
    private val inboxItemsFlow = repository.activeClient.flatMapLatest { it.inboxItems }
    private val cronJobsFlow = repository.activeClient.flatMapLatest { it.cronJobs }

    val uiState: StateFlow<InboxUiState> = combine(
        clientConnectionFlow,
        inboxItemsFlow,
        cronJobsFlow,
        localState,
    ) { connectionState, items, jobs, local ->
        val filtered = when (local.filter) {
            InboxFilter.ALL -> items
            InboxFilter.UNREAD -> items.filter { it.unread }
            InboxFilter.RUNNING -> items.filter { it.running }
        }
        val selected = filtered.firstOrNull { it.sessionId == local.selectedSessionId }
            ?: items.firstOrNull { it.sessionId == local.selectedSessionId }
            ?: filtered.firstOrNull()

        InboxUiState(
            connectionState = connectionState,
            allItems = items,
            filteredItems = filtered,
            cronJobs = jobs,
            filter = local.filter,
            unreadCount = items.count { it.unread },
            selectedSessionId = selected?.sessionId,
            selectedItem = selected,
            isRefreshing = local.isRefreshing,
            promotingSessionId = local.promotingSessionId,
            markingReadSessionIds = local.markingReadSessionIds,
            busyJobIds = local.busyJobIds,
            errorBanner = local.errorBanner,
            noticeBanner = local.noticeBanner,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = InboxUiState(),
    )

    fun refresh() {
        viewModelScope.launch {
            localState.update { it.copy(isRefreshing = true, errorBanner = null) }
            try {
                val client = repository.activeClient.value
                val inboxResult = client.refreshInbox()
                val cronResult = client.refreshCronJobs()
                val error = inboxResult.exceptionOrNull()?.message ?: cronResult.exceptionOrNull()?.message
                localState.update { it.copy(errorBanner = error) }
            } finally {
                localState.update { it.copy(isRefreshing = false) }
            }
        }
    }

    fun setFilter(filter: InboxFilter) {
        localState.update { it.copy(filter = filter) }
    }

    fun selectItem(sessionId: String) {
        localState.update { it.copy(selectedSessionId = sessionId, errorBanner = null) }
    }

    fun markRead(sessionId: String, read: Boolean) {
        if (sessionId in localState.value.markingReadSessionIds) return
        viewModelScope.launch {
            localState.update {
                it.copy(markingReadSessionIds = it.markingReadSessionIds + sessionId, errorBanner = null)
            }
            try {
                repository.activeClient.value.markInboxRead(sessionId, read)
                    .onFailure { cause ->
                        localState.update { it.copy(errorBanner = cause.message ?: "Failed to update inbox state") }
                    }
            } finally {
                localState.update {
                    it.copy(markingReadSessionIds = it.markingReadSessionIds - sessionId)
                }
            }
        }
    }

    fun promoteToChat(
        sessionId: String,
        followUpPrompt: String? = null,
        onPromoted: (String) -> Unit,
    ) {
        if (localState.value.promotingSessionId != null) return
        viewModelScope.launch {
            val target = uiState.value.allItems.firstOrNull { it.sessionId == sessionId }
            if (target?.running == true) {
                localState.update {
                    it.copy(errorBanner = "Running cron session is read-only until completed")
                }
                return@launch
            }
            localState.update { it.copy(promotingSessionId = sessionId, errorBanner = null) }
            try {
                val trimmedPrompt = followUpPrompt?.trim()?.takeIf { it.isNotEmpty() }
                repository.activeClient.value.promoteInboxToChat(sessionId, trimmedPrompt)
                    .onSuccess { session ->
                        onPromoted(session.sessionId)
                    }
                    .onFailure { cause ->
                        localState.update {
                            it.copy(errorBanner = cause.message ?: "Failed to promote cron session")
                        }
                    }
            } finally {
                localState.update { it.copy(promotingSessionId = null) }
            }
        }
    }

    fun toggleCronPaused(jobId: String, paused: Boolean) {
        if (jobId in localState.value.busyJobIds) return
        viewModelScope.launch {
            localState.update { it.copy(busyJobIds = it.busyJobIds + jobId, errorBanner = null) }
            try {
                repository.activeClient.value.setCronPaused(jobId, paused)
                    .onFailure { cause ->
                        localState.update {
                            it.copy(errorBanner = cause.message ?: "Failed to update scheduled routine")
                        }
                    }
            } finally {
                localState.update { it.copy(busyJobIds = it.busyJobIds - jobId) }
            }
        }
    }

    fun triggerCronJob(jobId: String, triggeredNotice: String) {
        if (jobId in localState.value.busyJobIds) return
        viewModelScope.launch {
            localState.update { it.copy(busyJobIds = it.busyJobIds + jobId, errorBanner = null) }
            try {
                repository.activeClient.value.triggerCronJob(jobId)
                    .onSuccess {
                        localState.update { it.copy(noticeBanner = triggeredNotice) }
                    }
                    .onFailure { cause ->
                        localState.update {
                            it.copy(errorBanner = cause.message ?: "Failed to trigger scheduled routine")
                        }
                    }
            } finally {
                localState.update { it.copy(busyJobIds = it.busyJobIds - jobId) }
            }
        }
    }

    fun reconnect() {
        viewModelScope.launch {
            repository.connectActiveNode()
            refresh()
        }
    }

    fun dismissBanner() {
        localState.update { it.copy(errorBanner = null, noticeBanner = null) }
    }
}
