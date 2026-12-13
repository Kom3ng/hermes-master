package moe.okay.hermes_master.data.hermes

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import moe.okay.hermes_master.core.model.ConnectionState
import moe.okay.hermes_master.core.model.GatewayNodeConfig
import moe.okay.hermes_master.core.model.GatewayNodeSecret
import moe.okay.hermes_master.core.model.HermesUserPreferences
import moe.okay.hermes_master.core.model.NodeKind
import moe.okay.hermes_master.core.storage.CredentialVault
import moe.okay.hermes_master.core.storage.HermesPreferencesStore

/**
 * Coordinates user preferences, Tink-encrypted node secrets, and switching cleanly
 * between [RealHermesClient] and [MockHermesClient].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HermesRepository(
    val preferencesStore: HermesPreferencesStore,
    val credentialVault: CredentialVault,
    val realClient: RealHermesClient,
    val mockClient: MockHermesClient? = null,
    private val appScope: CoroutineScope,
) {
    val isMockModeEnabled: Boolean
        get() = mockClient != null

    val preferences: StateFlow<HermesUserPreferences> = preferencesStore.preferences.stateIn(
        scope = appScope,
        started = SharingStarted.Eagerly,
        initialValue = HermesUserPreferences.defaultFor(allowMockMode = isMockModeEnabled),
    )

    private val _activeClient = MutableStateFlow<HermesClient>(mockClient ?: realClient)
    val activeClient: StateFlow<HermesClient> = _activeClient.asStateFlow()

    @Volatile
    private var lastConnectedNodeId: String? = null

    @Volatile
    private var lastConnectedProfile: String? = null

    val configuredSecretNodeIds: Flow<Set<String>> = credentialVault.observeConfiguredNodeIds()

    init {
        appScope.launch {
            preferencesStore.preferences.collect { prefs ->
                val shouldUseMock = mockClient != null &&
                    (prefs.useMockMode || prefs.activeNode?.kind == NodeKind.MOCK)
                val target: HermesClient = if (shouldUseMock) mockClient else realClient
                if (_activeClient.value !== target) {
                    _activeClient.value.disconnect()
                    lastConnectedNodeId = null
                    lastConnectedProfile = null
                    _activeClient.value = target
                }
            }
        }
    }

    fun <T> observeFromActiveClient(selector: (HermesClient) -> StateFlow<T>): Flow<T> =
        activeClient.flatMapLatest { selector(it) }

    suspend fun ensureConnectedActiveNode() {
        val prefs = preferencesStore.preferences.first()
        val (node, client) = resolveNodeAndClient(prefs)
        val currentState = _activeClient.value.connectionState.value
        val alreadyConnected = _activeClient.value === client &&
            lastConnectedNodeId == node.id &&
            lastConnectedProfile == prefs.activeProfile &&
            currentState !is ConnectionState.Idle &&
            currentState !is ConnectionState.Disconnected
        if (alreadyConnected) return
        connectActiveNode()
    }

    suspend fun connectActiveNode() {
        val prefs = preferencesStore.preferences.first()
        val (node, client) = resolveNodeAndClient(prefs)
        if (_activeClient.value !== client) {
            _activeClient.value.disconnect()
            _activeClient.value = client
        }
        lastConnectedNodeId = node.id
        lastConnectedProfile = prefs.activeProfile
        client.connect(node = node, profile = prefs.activeProfile)
    }

    private fun resolveNodeAndClient(prefs: HermesUserPreferences): Pair<GatewayNodeConfig, HermesClient> {
        val candidateNode = prefs.activeNode
        val node = if (mockClient == null && candidateNode?.kind == NodeKind.MOCK) {
            prefs.nodes.firstOrNull { it.kind != NodeKind.MOCK }
                ?: HermesUserPreferences.defaultGatewayNodes(includeMock = false).first()
        } else {
            candidateNode ?: HermesUserPreferences.defaultGatewayNodes(includeMock = isMockModeEnabled).first()
        }
        val useMock = mockClient != null && (prefs.useMockMode || node.kind == NodeKind.MOCK)
        val client = if (useMock) mockClient else realClient
        return node to client
    }

    suspend fun switchNode(nodeId: String) {
        val prefs = preferencesStore.preferences.first()
        val targetNode = prefs.nodes.firstOrNull { it.id == nodeId } ?: return
        if (mockClient == null && targetNode.kind == NodeKind.MOCK) return
        preferencesStore.selectNode(nodeId)
        val useMock = mockClient != null && targetNode.kind == NodeKind.MOCK
        preferencesStore.setMockMode(useMock)
        val client = if (useMock) mockClient else realClient
        _activeClient.value.disconnect()
        _activeClient.value = client
        lastConnectedNodeId = targetNode.id
        lastConnectedProfile = prefs.activeProfile
        client.connect(targetNode, prefs.activeProfile)
    }

    suspend fun setMockMode(enabled: Boolean) {
        if (mockClient == null) {
            preferencesStore.setMockMode(false)
            return
        }
        preferencesStore.setMockMode(enabled)
        connectActiveNode()
    }

    suspend fun saveNodeWithSecret(node: GatewayNodeConfig, secret: GatewayNodeSecret?) {
        preferencesStore.upsertNode(node, selectIfNew = true)
        if (secret != null) {
            credentialVault.saveSecret(secret.copy(nodeId = node.id))
        }
    }

    suspend fun deleteNode(nodeId: String) {
        if (mockClient != null && nodeId == HermesUserPreferences.DEFAULT_MOCK_NODE_ID) return
        preferencesStore.deleteNode(nodeId)
        credentialVault.deleteSecret(nodeId)
        connectActiveNode()
    }

    suspend fun clearNodeSecret(nodeId: String) {
        credentialVault.deleteSecret(nodeId)
    }

    suspend fun updateActiveProfile(profile: String) {
        preferencesStore.selectProfile(profile)
        connectActiveNode()
    }
}
