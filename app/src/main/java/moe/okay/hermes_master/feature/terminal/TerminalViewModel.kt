package moe.okay.hermes_master.feature.terminal

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import moe.okay.hermes_master.BuildConfig
import moe.okay.hermes_master.core.model.ConnectionState
import moe.okay.hermes_master.core.model.HostTerminalMeta
import moe.okay.hermes_master.core.model.TerminalProcessEntry
import moe.okay.hermes_master.core.model.TerminalTransportMode
import moe.okay.hermes_master.data.hermes.HermesRepository
import moe.okay.hermes_master.data.hermes.MockHermesClient

data class TerminalUiState(
    val connectionState: ConnectionState = ConnectionState.Idle,
    val mode: TerminalTransportMode = if (BuildConfig.DEBUG) {
        TerminalTransportMode.MOCK_PTY
    } else {
        TerminalTransportMode.HOST_PTY
    },
    val rawOutput: String = "",
    val visibleOutput: String = "",
    val meta: HostTerminalMeta? = null,
    val processes: List<TerminalProcessEntry> = emptyList(),
    val isMockClient: Boolean = false,
    val simulatedRpcFallback: Boolean = false,
    val commandHistory: List<String> = emptyList(),
    val isConnecting: Boolean = false,
    val isSendingCommand: Boolean = false,
    val isRefreshingProcesses: Boolean = false,
    val killingProcessIds: Set<String> = emptySet(),
    val errorBanner: String? = null,
    val noticeBanner: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class TerminalViewModel(
    private val repository: HermesRepository,
) : ViewModel() {

    private data class LocalTerminalState(
        val clearedOffset: Int = 0,
        val simulatedRpcFallback: Boolean = false,
        val commandHistory: List<String> = emptyList(),
        val historyCursor: Int? = null,
        val isConnecting: Boolean = false,
        val isSendingCommand: Boolean = false,
        val isRefreshingProcesses: Boolean = false,
        val killingProcessIds: Set<String> = emptySet(),
        val errorBanner: String? = null,
        val noticeBanner: String? = null,
    )

    private val localState = MutableStateFlow(LocalTerminalState())

    private val clientConnectionFlow = repository.activeClient.flatMapLatest { it.connectionState }
    private val modeFlow = repository.activeClient.flatMapLatest { it.terminalMode }
    private val outputFlow = repository.activeClient.flatMapLatest { it.terminalOutput }
    private val metaFlow = repository.activeClient.flatMapLatest { it.terminalMeta }
    private val processesFlow = repository.activeClient.flatMapLatest { it.terminalProcesses }
    private val isMockFlow = repository.activeClient.map { BuildConfig.DEBUG && it is MockHermesClient }

    private val transportSnapshotFlow = combine(
        clientConnectionFlow,
        modeFlow,
        outputFlow,
        metaFlow,
        processesFlow,
    ) { conn, mode, output, meta, procs ->
        TransportSnapshot(conn, mode, output, meta, procs)
    }

    val uiState: StateFlow<TerminalUiState> = combine(
        transportSnapshotFlow,
        isMockFlow,
        localState,
    ) { snapshot, isMock, local ->
        val safeOffset = local.clearedOffset.coerceIn(0, snapshot.output.length)
        val visible = snapshot.output.substring(safeOffset)
        TerminalUiState(
            connectionState = snapshot.connectionState,
            mode = snapshot.mode,
            rawOutput = snapshot.output,
            visibleOutput = visible,
            meta = snapshot.meta,
            processes = snapshot.processes,
            isMockClient = isMock,
            simulatedRpcFallback = local.simulatedRpcFallback ||
                (isMock && snapshot.mode == TerminalTransportMode.RPC_FALLBACK),
            commandHistory = local.commandHistory,
            isConnecting = local.isConnecting,
            isSendingCommand = local.isSendingCommand,
            isRefreshingProcesses = local.isRefreshingProcesses,
            killingProcessIds = local.killingProcessIds,
            errorBanner = local.errorBanner,
            noticeBanner = local.noticeBanner,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = TerminalUiState(),
    )

    fun ensureOpened() {
        viewModelScope.launch {
            localState.update { it.copy(isConnecting = true, errorBanner = null) }
            try {
                val client = repository.activeClient.value
                val openResult = client.openTerminal(cols = 96, rows = 28)
                val procsResult = client.refreshProcesses()
                val error = openResult.exceptionOrNull()?.message ?: procsResult.exceptionOrNull()?.message
                localState.update { it.copy(errorBanner = error) }
            } finally {
                localState.update { it.copy(isConnecting = false) }
            }
        }
    }

    fun submitCommand(rawCommand: String) {
        val trimmed = rawCommand.trimEnd('\r', '\n')
        viewModelScope.launch {
            if (trimmed.isNotBlank()) {
                localState.update { state ->
                    state.copy(
                        commandHistory = (state.commandHistory + trimmed).takeLast(50),
                        historyCursor = null,
                        errorBanner = null,
                    )
                }
            }
            localState.update { it.copy(isSendingCommand = true) }
            try {
                repository.activeClient.value.sendTerminalInput("$trimmed\n")
                    .onFailure { cause ->
                        localState.update { it.copy(errorBanner = cause.message ?: "Failed to send command") }
                    }
            } finally {
                localState.update { it.copy(isSendingCommand = false) }
            }
        }
    }

    fun sendCtrlC() {
        viewModelScope.launch {
            repository.activeClient.value.sendTerminalCtrlC()
                .onFailure { cause ->
                    localState.update { it.copy(errorBanner = cause.message ?: "Failed to send Ctrl+C") }
                }
        }
    }

    fun sendTab() = sendControlSequence("\t")

    fun sendEsc() = sendControlSequence("\u001b")

    fun sendArrowUp() = sendControlSequence("\u001b[A")

    fun sendArrowDown() = sendControlSequence("\u001b[B")

    fun sendArrowLeft() = sendControlSequence("\u001b[D")

    fun sendArrowRight() = sendControlSequence("\u001b[C")

    fun recallPreviousCommand(): String? {
        val history = localState.value.commandHistory
        if (history.isEmpty()) return null
        val nextCursor = (localState.value.historyCursor ?: history.size) - 1
        val clamped = nextCursor.coerceIn(0, history.lastIndex)
        localState.update { it.copy(historyCursor = clamped) }
        return history[clamped]
    }

    fun recallNextCommand(): String? {
        val history = localState.value.commandHistory
        val current = localState.value.historyCursor ?: return null
        val next = current + 1
        return if (next >= history.size) {
            localState.update { it.copy(historyCursor = null) }
            ""
        } else {
            localState.update { it.copy(historyCursor = next) }
            history[next]
        }
    }

    fun clearViewport() {
        val len = repository.activeClient.value.terminalOutput.value.length
        localState.update { it.copy(clearedOffset = len) }
    }

    fun toggleSimulatedFallback(enabled: Boolean) {
        if (!BuildConfig.DEBUG) return
        val client = repository.activeClient.value
        if (client is MockHermesClient) {
            client.setSimulatedFallbackMode(enabled)
            localState.update { it.copy(simulatedRpcFallback = enabled) }
        }
    }

    fun refreshProcesses() {
        viewModelScope.launch {
            localState.update { it.copy(isRefreshingProcesses = true, errorBanner = null) }
            try {
                repository.activeClient.value.refreshProcesses()
                    .onFailure { cause ->
                        localState.update { it.copy(errorBanner = cause.message ?: "Failed to refresh processes") }
                    }
            } finally {
                localState.update { it.copy(isRefreshingProcesses = false) }
            }
        }
    }

    fun killProcess(processId: String) {
        if (processId in localState.value.killingProcessIds) return
        viewModelScope.launch {
            localState.update { it.copy(killingProcessIds = it.killingProcessIds + processId, errorBanner = null) }
            try {
                repository.activeClient.value.killProcess(processId)
                    .onSuccess { refreshProcesses() }
                    .onFailure { cause ->
                        localState.update { it.copy(errorBanner = cause.message ?: "Failed to kill process") }
                    }
            } finally {
                localState.update { it.copy(killingProcessIds = it.killingProcessIds - processId) }
            }
        }
    }

    fun dismissBanner() {
        localState.update { it.copy(errorBanner = null, noticeBanner = null) }
    }

    private fun sendControlSequence(sequence: String) {
        viewModelScope.launch {
            repository.activeClient.value.sendTerminalInput(sequence)
                .onFailure { cause ->
                    localState.update {
                        it.copy(errorBanner = cause.message ?: "Failed to write control sequence")
                    }
                }
        }
    }

    private data class TransportSnapshot(
        val connectionState: ConnectionState,
        val mode: TerminalTransportMode,
        val output: String,
        val meta: HostTerminalMeta?,
        val processes: List<TerminalProcessEntry>,
    )
}
