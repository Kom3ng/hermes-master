package moe.okay.hermes_master.feature.mcp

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
import moe.okay.hermes_master.core.model.McpServerInfo
import moe.okay.hermes_master.core.model.McpToolInfo
import moe.okay.hermes_master.data.hermes.HermesRepository

data class McpUiState(
    val servers: List<McpServerInfo> = emptyList(),
    val selectedServerName: String? = null,
    val selectedServer: McpServerInfo? = null,
    val toolSearchQuery: String = "",
    val filteredTools: List<McpToolInfo> = emptyList(),
    val isRefreshing: Boolean = false,
    val testingServerName: String? = null,
    val busyKeys: Set<String> = emptySet(),
    val lastProbeMessageByServer: Map<String, String> = emptyMap(),
    val errorBanner: String? = null,
    val noticeBanner: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class McpViewModel(
    private val repository: HermesRepository,
) : ViewModel() {

    private data class LocalMcpState(
        val selectedServerName: String? = null,
        val toolSearchQuery: String = "",
        val isRefreshing: Boolean = false,
        val testingServerName: String? = null,
        val busyKeys: Set<String> = emptySet(),
        val lastProbeMessageByServer: Map<String, String> = emptyMap(),
        val errorBanner: String? = null,
        val noticeBanner: String? = null,
    )

    private val localState = MutableStateFlow(LocalMcpState())
    private val serversFlow = repository.activeClient.flatMapLatest { it.mcpServers }

    val uiState: StateFlow<McpUiState> = combine(
        serversFlow,
        localState,
    ) { servers, local ->
        val selected = servers.firstOrNull { it.name == local.selectedServerName }
            ?: servers.firstOrNull()
        val query = local.toolSearchQuery.trim()
        val tools = selected?.tools.orEmpty().filter { tool ->
            query.isEmpty() ||
                tool.name.contains(query, ignoreCase = true) ||
                tool.description.contains(query, ignoreCase = true)
        }
        McpUiState(
            servers = servers,
            selectedServerName = selected?.name,
            selectedServer = selected,
            toolSearchQuery = local.toolSearchQuery,
            filteredTools = tools,
            isRefreshing = local.isRefreshing,
            testingServerName = local.testingServerName,
            busyKeys = local.busyKeys,
            lastProbeMessageByServer = local.lastProbeMessageByServer,
            errorBanner = local.errorBanner,
            noticeBanner = local.noticeBanner,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = McpUiState(),
    )

    fun refresh() {
        viewModelScope.launch {
            localState.update { it.copy(isRefreshing = true, errorBanner = null) }
            try {
                repository.activeClient.value.refreshMcpServers()
                    .onFailure { cause ->
                        localState.update {
                            it.copy(errorBanner = cause.message ?: "Failed to refresh MCP servers")
                        }
                    }
            } finally {
                localState.update { it.copy(isRefreshing = false) }
            }
        }
    }

    fun selectServer(name: String) {
        localState.update { it.copy(selectedServerName = name, toolSearchQuery = "", errorBanner = null) }
    }

    fun onToolSearchChanged(query: String) {
        localState.update { it.copy(toolSearchQuery = query) }
    }

    fun toggleServerEnabled(name: String, enabled: Boolean) {
        val key = "srv:$name"
        if (key in localState.value.busyKeys) return
        viewModelScope.launch {
            localState.update { it.copy(busyKeys = it.busyKeys + key, errorBanner = null) }
            try {
                repository.activeClient.value.setMcpServerEnabled(name, enabled)
                    .onFailure { cause ->
                        localState.update {
                            it.copy(errorBanner = cause.message ?: "Failed to toggle MCP server")
                        }
                    }
            } finally {
                localState.update { it.copy(busyKeys = it.busyKeys - key) }
            }
        }
    }

    fun toggleToolEnabled(serverName: String, toolName: String, enabled: Boolean) {
        val key = "tool:$serverName:$toolName"
        if (key in localState.value.busyKeys) return
        viewModelScope.launch {
            localState.update { it.copy(busyKeys = it.busyKeys + key, errorBanner = null) }
            try {
                repository.activeClient.value.setMcpToolEnabled(serverName, toolName, enabled)
                    .onFailure { cause ->
                        localState.update {
                            it.copy(errorBanner = cause.message ?: "Failed to update tool filter")
                        }
                    }
            } finally {
                localState.update { it.copy(busyKeys = it.busyKeys - key) }
            }
        }
    }

    fun testServer(name: String) {
        if (localState.value.testingServerName == name) return
        viewModelScope.launch {
            localState.update { it.copy(testingServerName = name, errorBanner = null) }
            try {
                repository.activeClient.value.testMcpServer(name)
                    .onSuccess { message ->
                        localState.update {
                            it.copy(
                                lastProbeMessageByServer = it.lastProbeMessageByServer + (name to message),
                                noticeBanner = message,
                            )
                        }
                    }
                    .onFailure { cause ->
                        localState.update {
                            it.copy(errorBanner = cause.message ?: "MCP server probe failed")
                        }
                    }
            } finally {
                localState.update { state ->
                    if (state.testingServerName == name) {
                        state.copy(testingServerName = null)
                    } else {
                        state
                    }
                }
            }
        }
    }

    fun notifyCopiedUrl(message: String) {
        localState.update { it.copy(noticeBanner = message) }
    }

    fun dismissBanner() {
        localState.update { it.copy(errorBanner = null, noticeBanner = null) }
    }
}
